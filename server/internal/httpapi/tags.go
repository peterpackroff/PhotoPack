package httpapi

import (
	"context"
	"net/http"
	"slices"
	"strings"
	"unicode"
	"unicode/utf8"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/filewrite"
	"github.com/Vandmollevej/PhotoPack/server/internal/indexer"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

const (
	maxTaggedPhotos = 500
	maxTags         = 20
	maxTagLength    = 64
)

func (s *Server) tagRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /api/v1/tags", s.withUser(s.listTags))
	mux.HandleFunc("POST /api/v1/tags", s.withUser(s.addTags))
	mux.HandleFunc("POST /api/v1/tags/remove", s.withUser(s.removeTags))
}

type tagJSON struct {
	Name  string `json:"name"`
	Count int    `json:"count"`
}

func (s *Server) listTags(w http.ResponseWriter, r *http.Request, u access.User) {
	visible, err := s.visibleFolders(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	ids := make([]string, len(visible))
	for i, f := range visible {
		ids[i] = f.ID
	}
	tags, err := s.deps.Store.Tags(r.Context(), ids)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list tags")
		return
	}
	out := make([]tagJSON, len(tags))
	for i, t := range tags {
		out[i] = tagJSON{t.Name, t.Count}
	}
	writeJSON(w, http.StatusOK, out)
}

func validTag(t string) bool {
	return t != "" && utf8.ValidString(t) && utf8.RuneCountInString(t) <= maxTagLength &&
		strings.IndexFunc(t, unicode.IsControl) < 0
}

// addTags writes tags into the files of photos, as the native tags of each file, and reads the file again. A file that
// cannot be written is said; it gets no tag.
func (s *Server) addTags(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		PhotoIDs []string `json:"photo_ids"`
		Tags     []string `json:"tags"`
	}
	if !decodeBigJSON(w, r, &req) {
		return
	}
	if len(req.PhotoIDs) == 0 || len(req.PhotoIDs) > maxTaggedPhotos {
		writeError(w, http.StatusBadRequest, "photo_ids must name 1 to 500 photos")
		return
	}
	var tags []string
	for _, t := range req.Tags {
		t = strings.TrimSpace(t)
		if !validTag(t) {
			writeError(w, http.StatusBadRequest, "a tag is 1 to 64 characters without control characters")
			return
		}
		tags = append(tags, t)
	}
	if len(tags) == 0 || len(tags) > maxTags {
		writeError(w, http.StatusBadRequest, "tags must name 1 to 20 tags")
		return
	}
	// A request that is cut off must not leave a changed file that the index does not know of.
	ctx := context.WithoutCancel(r.Context())
	check := &changeCheck{s: s, r: r, u: u, byFolder: map[string]error{}}
	result := struct {
		Tagged int          `json:"tagged"`
		Failed []failedJSON `json:"failed"`
	}{Failed: []failedJSON{}}
	folders := map[string]store.Folder{}
	seen := map[string]bool{}
	for _, id := range req.PhotoIDs {
		if seen[id] {
			continue
		}
		seen[id] = true
		why, err := check.check(id)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not check the rights")
			return
		}
		if why == "" {
			why = s.tagFile(ctx, folders, id, tags)
		}
		if why != "" {
			result.Failed = append(result.Failed, failedJSON{PhotoID: id, Error: why})
			continue
		}
		result.Tagged++
	}
	writeJSON(w, http.StatusOK, result)
}

// removeTags takes tags out of the files of photos. A tag that no photo has any more is gone by itself.
func (s *Server) removeTags(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		PhotoIDs []string `json:"photo_ids"`
		Tags     []string `json:"tags"`
	}
	if !decodeBigJSON(w, r, &req) {
		return
	}
	if len(req.PhotoIDs) == 0 || len(req.PhotoIDs) > maxTaggedPhotos {
		writeError(w, http.StatusBadRequest, "photo_ids must name 1 to 500 photos")
		return
	}
	if len(req.Tags) == 0 || len(req.Tags) > maxTags || slices.ContainsFunc(req.Tags, func(t string) bool { return !validTag(t) }) {
		writeError(w, http.StatusBadRequest, "tags must name 1 to 20 tags")
		return
	}
	// A request that is cut off must not leave a changed file that the index does not know of.
	ctx := context.WithoutCancel(r.Context())
	check := &changeCheck{s: s, r: r, u: u, byFolder: map[string]error{}}
	result := struct {
		Removed int          `json:"removed"`
		Failed  []failedJSON `json:"failed"`
	}{Failed: []failedJSON{}}
	folders := map[string]store.Folder{}
	seen := map[string]bool{}
	for _, id := range req.PhotoIDs {
		if seen[id] {
			continue
		}
		seen[id] = true
		why, err := check.check(id)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not check the rights")
			return
		}
		if why == "" {
			why = s.untagFile(ctx, folders, id, req.Tags)
		}
		if why != "" {
			result.Failed = append(result.Failed, failedJSON{PhotoID: id, Error: why})
			continue
		}
		result.Removed++
	}
	writeJSON(w, http.StatusOK, result)
}

// untagFile takes the tags out of the file of one photo and reads it into the index again. It returns "" or why not.
func (s *Server) untagFile(ctx context.Context, folders map[string]store.Folder, id string, tags []string) string {
	if !s.cfg.WriteFiles {
		return "switched off"
	}
	p, err := s.deps.Store.PhotoByID(ctx, id)
	if err != nil {
		return "could not write"
	}
	root, rel, err := s.fileOf(ctx, folders, id)
	if err != nil {
		return "could not write"
	}
	if p.Media == "video" {
		return notWritten(filewrite.ErrNotSupported)
	}
	err = filewrite.EditKeywords(root, rel, func(have []string) ([]string, error) {
		want := have
		for _, t := range tags {
			want = mergedTags(want, []string{strings.TrimSpace(t)}, "")
		}
		return want, nil
	})
	if err != nil {
		return notWritten(err)
	}
	if err := s.readAgain(ctx, p, root, rel); err != nil {
		return "could not write"
	}
	return ""
}

// tagFile writes the tags into the file of one photo and reads it into the index again. It returns "" or why not.
func (s *Server) tagFile(ctx context.Context, folders map[string]store.Folder, id string, tags []string) string {
	if !s.cfg.WriteFiles {
		return "switched off"
	}
	p, err := s.deps.Store.PhotoByID(ctx, id)
	if err != nil {
		return "could not write"
	}
	root, rel, err := s.fileOf(ctx, folders, id)
	if err != nil {
		return "could not write"
	}
	if p.Media == "video" {
		return notWritten(filewrite.ErrNotSupported)
	}
	if err := filewrite.AddKeywords(root, rel, tags); err != nil {
		return notWritten(err)
	}
	if err := s.readAgain(ctx, p, root, rel); err != nil {
		return "could not write"
	}
	return ""
}

// readAgain reads the written file of a photo into the index again, and marks the photo as edited.
func (s *Server) readAgain(ctx context.Context, p store.Photo, root, rel string) error {
	files := []string{rel}
	if p.VideoPath != "" {
		files = append(files, p.VideoPath)
	}
	read, err := indexer.Files(p.FolderID, root, files)
	if err != nil {
		return err
	}
	for i := range read {
		if read[i].RelPath == rel {
			read[i].ID = p.ID // the photo keeps its id
			if err := s.deps.Store.SavePhotos(ctx, read[i:i+1]); err != nil {
				return err
			}
			if err := s.deps.Store.SetEdited(ctx, p.ID); err != nil {
				return err
			}
		}
	}
	return nil
}
