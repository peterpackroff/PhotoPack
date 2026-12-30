package httpapi

import (
	"context"
	"errors"
	"log"
	"net/http"
	"path"
	"regexp"
	"slices"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/albums"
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
	mux.HandleFunc("POST /api/v1/tags/icon", s.withUser(s.setTagIcon))
	mux.HandleFunc("POST /api/v1/photos/{id}/caption", s.withUser(s.setCaption))
	mux.HandleFunc("POST /api/v1/photos/{id}/name", s.withUser(s.renamePhoto))
}

type tagJSON struct {
	Name  string `json:"name"`
	Count int    `json:"count"`
}

// listedTagJSON is a tag of the list of tags, with its icon when it has one.
type listedTagJSON struct {
	tagJSON
	Icon     string `json:"icon,omitempty"`
	Category string `json:"category,omitempty"`
	// Created is when the tag was made, only to sort by: for one that was in the files already, the oldest photo.
	Created int64 `json:"created"`
}

func (s *Server) listTags(w http.ResponseWriter, r *http.Request, u access.User) {
	visible, err := s.shownFolders(r, u)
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
	icons, err := s.deps.Store.TagIcons(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list tags")
		return
	}
	categorized, err := s.categorizedTags(r.Context(), ids, tags)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list tags")
		return
	}
	made, err := s.deps.Store.TagsCreated(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list tags")
		return
	}
	first := map[string]int64{}
	for _, t := range tags {
		first[strings.ToLower(t.Name)] = t.First
	}
	out := []listedTagJSON{}
	for _, t := range categorized {
		// The names that no photo has as a tag stand only on the page of all tags; a tag that was made there can be given.
		if t.Count == 0 && !t.Made {
			continue
		}
		key := strings.ToLower(t.Name)
		created, ok := made[key]
		if !ok {
			created = first[key]
		}
		out = append(out, listedTagJSON{t.tagJSON, icons[key], t.Category, created})
	}
	writeJSON(w, http.StatusOK, out)
}

func validTag(t string) bool {
	return t != "" && utf8.ValidString(t) && utf8.RuneCountInString(t) <= maxTagLength &&
		strings.IndexFunc(t, unicode.IsControl) < 0
}

// addTags writes tags into the files of photos, as the native tags of each file, and reads the file again. A file that
// cannot be written is said; it gets no tag. A photo without a location gets that of the tag, when the tag is a place with one.
func (s *Server) addTags(w http.ResponseWriter, r *http.Request, u access.User) {
	s.writeTags(w, r, u, true, filewrite.AddKeywords)
}

// removeTags takes tags out of the files of photos; the other tags of each file stay.
func (s *Server) removeTags(w http.ResponseWriter, r *http.Request, u access.User) {
	s.writeTags(w, r, u, false, func(root, rel string, tags []string) error {
		return filewrite.EditKeywords(root, rel, func(have []string) ([]string, error) {
			return slices.DeleteFunc(have, func(h string) bool {
				return slices.ContainsFunc(tags, func(t string) bool { return strings.EqualFold(t, h) })
			}), nil
		})
	})
}

type keywordWriter func(root, rel string, tags []string) error

func (s *Server) writeTags(w http.ResponseWriter, r *http.Request, u access.User, locate bool, write keywordWriter) {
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
	allowed, err := s.permission(r.Context(), u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not check the rights")
		return
	}
	if !allowed.CreateTags {
		if unknown, err := s.hasNewTag(r, u, tags); err != nil {
			writeError(w, http.StatusInternalServerError, "could not list tags")
			return
		} else if unknown {
			writeError(w, http.StatusForbidden, "you may not create new tags")
			return
		}
	}
	var made []string
	for _, t := range tags {
		unknown, err := s.hasNewTag(r, u, []string{t})
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not list tags")
			return
		}
		if unknown {
			made = append(made, t)
		}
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
	var tagged []string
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
			why = s.tagFile(ctx, folders, id, tags, write)
		}
		if why != "" {
			result.Failed = append(result.Failed, failedJSON{PhotoID: id, Error: why})
			continue
		}
		result.Tagged++
		tagged = append(tagged, id)
	}
	// Only adding gives a location, and only to who may change that of shared photos.
	if locate && allowed.EditShared {
		s.locateTagged(ctx, u, tagged, tags, false)
	}
	if result.Tagged > 0 {
		for _, t := range made {
			if err := s.deps.Store.SetTagCreated(ctx, t, time.Now().Unix()); err != nil {
				writeError(w, http.StatusInternalServerError, "could not save the tag")
				return
			}
		}
	}
	writeJSON(w, http.StatusOK, result)
}

// tagFile writes the tags into the file of one photo and reads it into the index again. It returns "" or why not.
func (s *Server) tagFile(ctx context.Context, folders map[string]store.Folder, id string, tags []string, write keywordWriter) string {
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
	if err := write(root, rel, tags); err != nil {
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

const maxCaption = 1000

var iconName = regexp.MustCompile(`^[a-z0-9_]{0,80}$`)

// setTagIcon gives a tag its icon (the name of a Material Symbol), for whoever may add photos somewhere.
func (s *Server) setTagIcon(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		Name string `json:"name"`
		Icon string `json:"icon"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	name := strings.TrimSpace(req.Name)
	if !validTag(name) || !iconName.MatchString(req.Icon) {
		writeError(w, http.StatusBadRequest, "name a tag and an icon")
		return
	}
	visible, err := s.visibleFolders(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	may := slices.ContainsFunc(visible, func(f folderJSON) bool {
		return access.Authorize(r.Context(), s.deps.Access, u, access.FolderID(f.ID), access.Upload) == nil
	})
	if !may {
		writeError(w, http.StatusForbidden, "you may not change tags")
		return
	}
	if err := s.deps.Store.SetTagIcon(r.Context(), name, req.Icon); err != nil {
		writeError(w, http.StatusInternalServerError, "could not save the icon")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// mayChange checks that the user may change the photo of the address. On failure it has already answered.
func (s *Server) mayChange(w http.ResponseWriter, r *http.Request, u access.User) (string, bool) {
	id := r.PathValue("id")
	check := &changeCheck{s: s, r: r, u: u, byFolder: map[string]error{}}
	why, err := check.check(id)
	switch {
	case err != nil:
		writeError(w, http.StatusInternalServerError, "could not check the rights")
	case why == "not found":
		writeError(w, http.StatusNotFound, "not found")
	case why != "":
		writeError(w, http.StatusForbidden, "you may not change this folder")
	default:
		return id, true
	}
	return "", false
}

// setCaption writes the text of a photo. It is kept by PhotoPack; the file is not touched.
func (s *Server) setCaption(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		Caption string `json:"caption"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	caption := strings.TrimSpace(req.Caption)
	if !utf8.ValidString(caption) || utf8.RuneCountInString(caption) > maxCaption {
		writeError(w, http.StatusBadRequest, "a caption is at most 1000 characters")
		return
	}
	id, ok := s.mayChange(w, r, u)
	if !ok {
		return
	}
	if err := s.deps.Store.SetCaption(r.Context(), id, caption); err != nil {
		writeError(w, http.StatusInternalServerError, "could not save the caption")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// renamePhoto gives the file of a photo (and the video of a Live Photo) a new name in the same folder. The ending stays,
// and no file is ever written over.
func (s *Server) renamePhoto(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		Name string `json:"name"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	id, ok := s.mayChange(w, r, u)
	if !ok {
		return
	}
	if !s.cfg.WriteFiles {
		writeError(w, http.StatusConflict, "changing files is switched off")
		return
	}
	s.moveMu.Lock()
	defer s.moveMu.Unlock()
	// A request that is cut off must not leave a renamed file that the index does not know of.
	ctx := context.WithoutCancel(r.Context())
	p, err := s.deps.Store.PhotoByID(ctx, id)
	if err != nil {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	f, err := s.deps.Store.Folder(ctx, p.FolderID)
	if err != nil {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	// The ending may be written or left out.
	name := strings.TrimSpace(req.Name)
	if ext := path.Ext(p.RelPath); len(name) > len(ext) && strings.EqualFold(name[len(name)-len(ext):], ext) {
		name = name[:len(name)-len(ext)]
	}
	moved, err := albums.Rename(f.RootPath, p.RelPath, p.VideoPath, name)
	switch {
	case errors.Is(err, albums.ErrName):
		writeError(w, http.StatusBadRequest, `a file name is 1 to 100 characters, without / \ : * ? " < > | and not starting with . @ or #`)
	case errors.Is(err, albums.ErrExists):
		writeError(w, http.StatusConflict, "there is already a file with that name")
	case errors.Is(err, albums.ErrNoAccess):
		writeError(w, http.StatusForbidden, noWriteMessage)
	case errors.Is(err, albums.ErrNotFound):
		writeError(w, http.StatusNotFound, "not found")
	case err != nil:
		writeError(w, http.StatusInternalServerError, "could not rename")
	default:
		if err := s.deps.Store.RenamePhoto(ctx, id, moved.File, moved.Video); err != nil {
			// The file has its new name; the next reading of the folder finds it.
			log.Printf("rename: the index did not follow: %v", err)
		}
		writeJSON(w, http.StatusOK, map[string]string{"name": path.Base(moved.File)})
	}
}
