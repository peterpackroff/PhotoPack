package httpapi

import (
	"context"
	"errors"
	"io/fs"
	"log"
	"net/http"
	"path"
	"slices"
	"strings"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/albums"
	"github.com/Vandmollevej/PhotoPack/server/internal/indexer"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"github.com/Vandmollevej/PhotoPack/server/internal/rename"
)

// maxMovedPhotos is how many photos one request may move: a copy between shared folders takes a while, and a request that
// takes minutes is cut by the web server of DSM.
const maxMovedPhotos = 500

func (s *Server) albumRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /api/v1/albums", s.withUser(s.listAlbums))
	mux.HandleFunc("POST /api/v1/albums", s.withUser(s.createAlbum))
	mux.HandleFunc("POST /api/v1/albums/delete", s.withUser(s.deleteAlbum))
	mux.HandleFunc("POST /api/v1/albums/move", s.withUser(s.moveToAlbum))
	mux.HandleFunc("POST /api/v1/photos/rename", s.withUser(s.renamePhotos))
}

// albumJSON is an album: a folder below an attached folder (requirement R68). Count and Covers (the ids of the newest four
// photos) take in the folders below it. Created is when the folder was made; where the system cannot tell, when its oldest
// photo was taken.
type albumJSON struct {
	FolderID string   `json:"folder_id"`
	Path     string   `json:"path"`
	Name     string   `json:"name"`
	Count    int      `json:"count"`
	Covers   []string `json:"covers"`
	Writable bool     `json:"writable"`
	Created  string   `json:"created,omitempty"`
	// Day is set ("2006-01-02") when all the photos of the album were taken on that one day.
	Day string `json:"day,omitempty"`
}

// listAlbums lists, in every folder the user may read, the folders that hold photos and the empty ones (new albums).
func (s *Server) listAlbums(w http.ResponseWriter, r *http.Request, u access.User) {
	visible, err := s.shownFolders(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	out := []albumJSON{}
	team, err := s.teamFolders(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	for _, v := range visible {
		if team[v.ID] {
			continue // shown on their own, under the shared albums
		}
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
		paths := make([]string, len(dirs))
		for i, d := range dirs {
			paths[i] = d.Path
		}
		denied, err := access.Denied(r.Context(), s.deps.Access, u, access.FolderID(v.ID), paths, true)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not check the rights")
			return
		}
		skip := map[string]bool{}
		for _, p := range denied {
			skip[p] = true
		}
		stats, err := s.deps.Store.AlbumStatsOf(r.Context(), v.ID, skip)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not count the photos")
			return
		}
		// A folder is an album when it, or one below it, holds photos or is a new, empty one.
		shown := map[string]bool{}
		for _, d := range dirs {
			if skip[d.Path] || (stats[d.Path].Count == 0 && !d.Empty) {
				continue
			}
			for p := d.Path; p != "."; p = path.Dir(p) {
				shown[p] = true
			}
		}
		for _, d := range dirs {
			if skip[d.Path] || !shown[d.Path] {
				continue
			}
			a := stats[d.Path]
			created := d.Created
			if created.IsZero() && a.Count > 0 {
				created = time.Unix(a.Oldest, 0)
			}
			if created.IsZero() {
				created = d.Modified
			}
			day := ""
			if a.Count > 0 {
				first, last := time.Unix(a.Oldest, 0).UTC().Format(time.DateOnly), time.Unix(a.Newest, 0).UTC().Format(time.DateOnly)
				if first == last {
					day = first
				}
			}
			covers := a.Covers
			if covers == nil {
				covers = []string{}
			}
			out = append(out, albumJSON{
				FolderID: v.ID, Path: d.Path, Name: path.Base(d.Path), Count: a.Count, Covers: covers, Writable: v.Rights.Upload,
				Created: created.UTC().Format(time.RFC3339), Day: day,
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
const noWriteMessage = "PhotoPack is not allowed to save in this folder. Ask the person who set up your server to give permission."

type createAlbumRequest struct {
	FolderID string `json:"folder_id"`
	Name     string `json:"name"`
}

// createAlbum makes a new folder directly in an attached folder.
func (s *Server) createAlbum(w http.ResponseWriter, r *http.Request, u access.User) {
	var req createAlbumRequest
	if !decodeJSON(w, r, &req) {
		return
	}
	// In a shared album the right to make folders is one of its own.
	if team, err := s.teamAlbum(r.Context(), req.FolderID); err != nil {
		writeError(w, http.StatusInternalServerError, "could not check the rights")
		return
	} else if team == nil && !s.mayWrite(w, r, u, req.FolderID) {
		return
	}
	f, err := s.deps.Store.Folder(r.Context(), req.FolderID)
	if err != nil {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	if !s.mayMkdir(w, r, u, req.FolderID) {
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

type deleteAlbumRequest struct {
	FolderID string `json:"folder_id"`
	Path     string `json:"path"`
}

// deleteAlbum moves an album that holds nothing to the recycle bin. One with anything in it is left alone.
func (s *Server) deleteAlbum(w http.ResponseWriter, r *http.Request, u access.User) {
	var req deleteAlbumRequest
	if !decodeJSON(w, r, &req) {
		return
	}
	switch err := access.Authorize(r.Context(), s.deps.Access, u, access.FolderID(req.FolderID), access.Delete); {
	case errors.Is(err, access.ErrNotFound):
		writeError(w, http.StatusNotFound, "not found")
		return
	case errors.Is(err, access.ErrForbidden):
		writeError(w, http.StatusForbidden, "you may not change this folder")
		return
	case err != nil:
		writeError(w, http.StatusInternalServerError, "could not check the rights")
		return
	}
	// The shared albums have rules of their own.
	if team, err := s.teamAlbum(r.Context(), req.FolderID); err != nil {
		writeError(w, http.StatusInternalServerError, "could not check the rights")
		return
	} else if team != nil {
		writeError(w, http.StatusForbidden, "you may not change this folder")
		return
	}
	f, err := s.deps.Store.Folder(r.Context(), req.FolderID)
	if err != nil || !albums.IsAlbum(f.RootPath, req.Path) {
		writeError(w, http.StatusNotFound, "there is no such album")
		return
	}
	denied, err := access.Denied(r.Context(), s.deps.Access, u, access.FolderID(f.ID), []string{req.Path}, true)
	if err != nil || len(denied) > 0 {
		writeError(w, http.StatusNotFound, "there is no such album")
		return
	}
	s.moveMu.Lock()
	defer s.moveMu.Unlock()
	if !albums.IsEmpty(f.RootPath, req.Path) {
		writeError(w, http.StatusConflict, "the album is not empty")
		return
	}
	if s.deps.Trash == nil {
		writeError(w, http.StatusConflict, "there is no recycle bin")
		return
	}
	switch err := s.deps.Trash.TrashFolder(context.WithoutCancel(r.Context()), u, path.Join(f.RootPath, req.Path)); {
	case errors.Is(err, access.ErrNoRecycleBin):
		writeError(w, http.StatusConflict, "there is no recycle bin")
	case errors.Is(err, access.ErrForbidden):
		writeError(w, http.StatusForbidden, "you may not change this folder")
	case err != nil:
		log.Printf("albums: could not delete an album: %v", err)
		writeError(w, http.StatusInternalServerError, "could not delete the album")
	default:
		writeJSON(w, http.StatusOK, map[string]any{"deleted": 1})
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
			if p, err := s.deps.Store.PhotoByID(ctx, id); err == nil && (p.FolderID != target.ID || path.Dir(p.RelPath) != path.Dir(req.Path)) {
				continue
			}
		}
		why, err := check.check(id)
		if err != nil {
			why = "could not move"
		}
		if why == "" {
			// To take a photo out of a shared album is to delete it there.
			if p, err := s.deps.Store.PhotoByID(ctx, id); err == nil && p.FolderID != target.ID {
				if ok, err := s.mayDeleteIn(ctx, u, p); err != nil {
					why = "could not move"
				} else if !ok {
					why = "not allowed"
				}
			}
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

type renameItem struct {
	PhotoID string `json:"photo_id"`
	// Name is the new name without its ending: the file keeps the ending it has.
	Name    string `json:"name"`
}

type renameItemsRequest struct {
	Items []renameItem `json:"items"`
}

type renameItemsJSON struct {
	Renamed int          `json:"renamed"`
	Failed  []failedJSON `json:"failed"`
}

// renamePhotos gives photos a new name where they are. It takes the right to write there, never writes over another file,
// and a photo keeps its id.
func (s *Server) renamePhotos(w http.ResponseWriter, r *http.Request, u access.User) {
	var req renameItemsRequest
	if !decodeBigJSON(w, r, &req) {
		return
	}
	if len(req.Items) == 0 || len(req.Items) > maxMovedPhotos {
		writeError(w, http.StatusBadRequest, "items must name 1 to 500 photos")
		return
	}
	s.moveMu.Lock()
	defer s.moveMu.Unlock()
	// A request that is cut off must not leave a renamed file that the index does not know of.
	ctx := context.WithoutCancel(r.Context())
	check := &changeCheck{s: s, r: r, u: u, byFolder: map[string]error{}}
	result := renameItemsJSON{Failed: []failedJSON{}}
	for _, item := range req.Items {
		why, err := check.check(item.PhotoID)
		if err != nil {
			why = "could not rename"
		}
		changed := false
		if why == "" {
			changed, why = s.renameOne(ctx, item.PhotoID, item.Name)
		}
		if why != "" {
			result.Failed = append(result.Failed, failedJSON{PhotoID: item.PhotoID, Error: why})
		} else if changed {
			result.Renamed++
		}
	}
	writeJSON(w, http.StatusOK, result)
}

// renameOne renames one photo, and tells in a word why it could not.
func (s *Server) renameOne(ctx context.Context, id, name string) (bool, string) {
	p, err := s.deps.Store.PhotoByID(ctx, id)
	if err != nil {
		return false, "not found"
	}
	folder, err := s.deps.Store.Folder(ctx, p.FolderID)
	if err != nil {
		return false, "not found"
	}
	file := name + path.Ext(p.RelPath)
	if !validFileName(file) {
		return false, "not a valid name"
	}
	to, video := path.Join(path.Dir(p.RelPath), file), ""
	if p.VideoPath != "" {
		video = path.Join(path.Dir(p.VideoPath), name+path.Ext(p.VideoPath))
	}
	if to == p.RelPath {
		return false, ""
	}
	root, err := pathsafe.OpenRoot(folder.RootPath)
	if err != nil {
		return false, "could not rename"
	}
	defer root.Close()
	switch err := rename.MovePair(root, p.RelPath, to, p.VideoPath, video); {
	case errors.Is(err, fs.ErrExist):
		return false, "exists"
	case errors.Is(err, fs.ErrPermission):
		return false, "no write access"
	case errors.Is(err, fs.ErrNotExist):
		return false, "not found"
	case err != nil:
		log.Printf("rename: could not rename a photo: %v", err)
		return false, "could not rename"
	}
	if err := s.deps.Store.RenamePhoto(ctx, id, to, video); err != nil {
		log.Printf("rename: the index could not be told: %v", err) // the next reading of the folder finds the file
	}
	return true, ""
}
