package httpapi

import (
	"context"
	"errors"
	"log"
	"net/http"
	"path"
	"slices"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/albums"
	"github.com/Vandmollevej/PhotoPack/server/internal/indexer"
)

// maxMovedPhotos is how many photos one request may move: a copy between shared folders takes a while, and a request that
// takes minutes is cut by the web server of DSM.
const maxMovedPhotos = 500

func (s *Server) albumRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /api/v1/albums", s.withUser(s.listAlbums))
	mux.HandleFunc("POST /api/v1/albums", s.withUser(s.createAlbum))
	mux.HandleFunc("POST /api/v1/albums/move", s.withUser(s.moveToAlbum))
}

// albumJSON is an album: a folder below an attached folder (requirement R68). Covers are the ids of its newest four photos.
type albumJSON struct {
	FolderID string   `json:"folder_id"`
	Path     string   `json:"path"`
	Name     string   `json:"name"`
	Count    int      `json:"count"`
	Covers   []string `json:"covers"`
	Writable bool     `json:"writable"`
}

// listAlbums lists, in every folder the user may read, the folders that hold photos and the empty ones (new albums).
func (s *Server) listAlbums(w http.ResponseWriter, r *http.Request, u access.User) {
	visible, err := s.visibleFolders(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	out := []albumJSON{}
	for _, v := range visible {
		f, err := s.deps.Store.Folder(r.Context(), v.ID)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not read the folder")
			return
		}
		dirs, err := albums.Dirs(f.RootPath)
		if err != nil {
			log.Printf("albums: could not list the folder %s: %v", v.ID, err)
			continue // the other folders are still shown
		}
		stats, err := s.deps.Store.AlbumStatsOf(r.Context(), v.ID)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not count the photos")
			return
		}
		paths := make([]string, len(dirs))
		for i, d := range dirs {
			paths[i] = d.Path
		}
		denied, err := access.Denied(r.Context(), s.deps.Access, u, access.FolderID(v.ID), paths, true)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not check the rights")
			return
		}
		for _, d := range dirs {
			if slices.Contains(denied, d.Path) {
				continue
			}
			a := stats[d.Path]
			if a.Count == 0 && !d.Empty {
				continue
			}
			covers := a.Covers
			if covers == nil {
				covers = []string{}
			}
			out = append(out, albumJSON{
				FolderID: v.ID, Path: d.Path, Name: path.Base(d.Path), Count: a.Count, Covers: covers, Writable: v.Rights.Upload,
			})
		}
	}
	slices.SortStableFunc(out, func(a, b albumJSON) int { return strings.Compare(strings.ToLower(a.Name), strings.ToLower(b.Name)) })
	writeJSON(w, http.StatusOK, map[string]any{"items": out})
}

// mayWrite answers the request itself unless the user may write in the folder.
func (s *Server) mayWrite(w http.ResponseWriter, r *http.Request, u access.User, folderID string) bool {
	err := access.Authorize(r.Context(), s.deps.Access, u, access.FolderID(folderID), access.Upload)
	switch {
	case err == nil:
		return true
	case errors.Is(err, access.ErrNotFound):
		writeError(w, http.StatusNotFound, "not found")
	case errors.Is(err, access.ErrForbidden):
		writeError(w, http.StatusForbidden, "you may not change this folder")
	default:
		writeError(w, http.StatusInternalServerError, "could not check the rights")
	}
	return false
}

// noWriteMessage is what the user is told when PhotoPack may not write. On a Synology the fix is in DSM.
const noWriteMessage = "PhotoPack is not allowed to write in this folder: in DSM, give the user PhotoPack read and write access to the shared folder"

type createAlbumRequest struct {
	FolderID string `json:"folder_id"`
	Name     string `json:"name"`
}

// createAlbum makes a new folder directly in an attached folder.
func (s *Server) createAlbum(w http.ResponseWriter, r *http.Request, u access.User) {
	var req createAlbumRequest
	if !decodeJSON(w, r, &req) || !s.mayWrite(w, r, u, req.FolderID) {
		return
	}
	f, err := s.deps.Store.Folder(r.Context(), req.FolderID)
	if err != nil {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	name := strings.TrimSpace(req.Name)
	switch err := albums.Create(f.RootPath, name); {
	case errors.Is(err, albums.ErrName):
		writeError(w, http.StatusBadRequest, `the name must be 1 to 100 characters, without / \ : * ? " < > | and not start with . @ or #`)
	case errors.Is(err, albums.ErrExists):
		writeError(w, http.StatusConflict, "there is already an album with that name")
	case errors.Is(err, albums.ErrNoAccess):
		writeError(w, http.StatusForbidden, noWriteMessage)
	case err != nil:
		writeError(w, http.StatusInternalServerError, "could not make the album")
	default:
		writeJSON(w, http.StatusCreated, albumJSON{FolderID: f.ID, Path: name, Name: name, Covers: []string{}, Writable: true})
	}
}

type moveRequest struct {
	FolderID string   `json:"folder_id"`
	Path     string   `json:"path"`
	PhotoIDs []string `json:"photo_ids"`
	// Create makes the album first when it is not there.
	Create bool `json:"create,omitempty"`
	// UnsortedOnly leaves every photo that is not directly in the folder where it is: one that is in an album has been
	// put there by someone.
	UnsortedOnly bool `json:"unsorted_only,omitempty"`
}

type moveResultJSON struct {
	Moved  int          `json:"moved"`
	Failed []failedJSON `json:"failed"`
	// IDs are the new ids of the moved photos, by the old ones.
	IDs map[string]string `json:"ids"`
}

// moveToAlbum moves the files of photos into an album. It takes the right to write both where a photo is and where it goes.
func (s *Server) moveToAlbum(w http.ResponseWriter, r *http.Request, u access.User) {
	var req moveRequest
	if !decodeBigJSON(w, r, &req) {
		return
	}
	if len(req.PhotoIDs) == 0 || len(req.PhotoIDs) > maxMovedPhotos {
		writeError(w, http.StatusBadRequest, "photo_ids must name 1 to 500 photos")
		return
	}
	if !s.mayWrite(w, r, u, req.FolderID) {
		return
	}
	target, err := s.deps.Store.Folder(r.Context(), req.FolderID)
	if err == nil && req.Create && !s.openAlbum(w, r, u, target, req.Path) {
		return
	}
	if err != nil || !albums.IsAlbum(target.RootPath, req.Path) {
		writeError(w, http.StatusNotFound, "there is no such album")
		return
	}
	denied, err := access.Denied(r.Context(), s.deps.Access, u, access.FolderID(target.ID), []string{req.Path}, true)
	if err != nil || len(denied) > 0 {
		writeError(w, http.StatusNotFound, "there is no such album")
		return
	}

	s.moveMu.Lock()
	defer s.moveMu.Unlock()
	// A request that is cut off must not leave a moved file that the index does not know of.
	ctx := context.WithoutCancel(r.Context())
	check := &changeCheck{s: s, r: r, u: u, byFolder: map[string]error{}}
	result := moveResultJSON{Failed: []failedJSON{}, IDs: map[string]string{}}
	seen := make(map[string]bool, len(req.PhotoIDs))
	for _, id := range req.PhotoIDs {
		if seen[id] {
			continue
		}
		seen[id] = true
		if req.UnsortedOnly {
			if p, err := s.deps.Store.PhotoByID(ctx, id); err == nil && (p.FolderID != target.ID || path.Dir(p.RelPath) != ".") {
				continue
			}
		}
		why, err := check.check(id)
		if err != nil {
			why = "could not move"
		}
		var newID string
		if why == "" {
			newID, why = s.moveOne(ctx, id, target.ID, target.RootPath, req.Path)
		}
		if why != "" {
			result.Failed = append(result.Failed, failedJSON{PhotoID: id, Error: why})
			continue
		}
		result.Moved++
		result.IDs[id] = newID
	}
	writeJSON(w, http.StatusOK, result)
}

// moveOne moves one photo and gives its new id, or tells in a word why it could not.
func (s *Server) moveOne(ctx context.Context, id, targetID, targetRoot, dir string) (string, string) {
	p, err := s.deps.Store.PhotoByID(ctx, id)
	if err != nil {
		return "", "not found"
	}
	source, err := s.deps.Store.Folder(ctx, p.FolderID)
	if err != nil {
		return "", "not found"
	}
	m := albums.Move{SourceRoot: source.RootPath, File: p.RelPath, Video: p.VideoPath, TargetRoot: targetRoot, Dir: dir}
	moved, err := albums.Run(m)
	switch {
	case errors.Is(err, albums.ErrNoAccess):
		return "", "no write access"
	case errors.Is(err, albums.ErrNotFound):
		return "", "not found"
	case err != nil:
		log.Printf("albums: could not move a photo: %v", err)
		return "", "could not move"
	}
	oldID, sameFolder := p.ID, p.FolderID == targetID
	newID := indexer.ID(targetID, moved.File)
	// A photo that has been renamed keeps the id of its old name: a file that is moved to that name must not take it over.
	if other, err := s.deps.Store.PhotoByID(ctx, newID); err == nil && other.ID != oldID && (other.FolderID != targetID || other.RelPath != moved.File) {
		newID = indexer.ID(targetID, moved.File+"\x00"+oldID)
	}
	p.ID, p.FolderID, p.RelPath, p.VideoPath = newID, targetID, moved.File, moved.Video
	if err := s.deps.Store.MovePhoto(ctx, oldID, p); err != nil {
		// The file is in the album; the next reading of the folder finds it there.
		log.Printf("albums: the index did not follow a moved photo: %v", err)
		return p.ID, ""
	}
	if s.deps.People != nil {
		if err := s.deps.People.MovePhoto(ctx, oldID, p.ID, sameFolder); err != nil {
			log.Printf("albums: the faces did not follow a moved photo: %v", err)
		}
	}
	return p.ID, ""
}
