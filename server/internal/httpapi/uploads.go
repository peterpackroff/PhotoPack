package httpapi

// Upload of photos from the phone (requirements R17 to R20, R55 and R62). A file is written next to its final name,
// checked, and only then given its name, and it never writes over another file. The answer says the size and the SHA-256
// of what is now on the NAS, so that the phone removes a photo only when the server has it whole.

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"log"
	"net/http"
	"os"
	"path"
	"strings"
	"time"
	"unicode"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/albums"
	"github.com/Vandmollevej/PhotoPack/server/internal/geo"
	"github.com/Vandmollevej/PhotoPack/server/internal/indexer"
	"github.com/Vandmollevej/PhotoPack/server/internal/media"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// Trash deletes files as the user, so that they go to the recycle bin of the shared folder. *dsm.FileStation is one.
type Trash interface {
	Trash(ctx context.Context, u access.User, realPaths []string) error
	// TrashFolder deletes a folder that has been seen to be empty.
	TrashFolder(ctx context.Context, u access.User, realPath string) error
}

const (
	maxCheckedNames = 200
	maxDeleted      = 500
	noRecycleBin    = "this folder has no recycle bin. Ask the person who set up your server to turn it on first"
)

func (s *Server) uploadRoutes(mux *http.ServeMux) {
	mux.HandleFunc("POST /api/v1/folders/{id}/uploads/check", s.withUser(s.checkUploads))
	mux.HandleFunc("PUT /api/v1/folders/{id}/files", s.withUser(s.upload))
	mux.HandleFunc("POST /api/v1/photos/delete", s.withUser(s.deletePhotos))
	mux.HandleFunc("POST /api/v1/photos/favorite", s.withUser(s.favoritePhotos))
	mux.HandleFunc("POST /api/v1/photos/duplicate", s.withUser(s.duplicatePhotos))
	mux.HandleFunc("POST /api/v1/photos/{id}/edit", s.withUser(s.editPhoto))
	mux.HandleFunc("POST /api/v1/photos/date", s.withUser(s.datePhotos))
}

// validFileName reports whether an uploaded file can have the name: a photo or a video, directly in the folder.
func validFileName(name string) bool {
	if name == "" || name != strings.TrimSpace(name) || len(name) > 200 || strings.ContainsAny(name, `/\:*?"<>|`) {
		return false
	}
	if strings.HasPrefix(name, ".") || strings.HasPrefix(name, "@") || strings.HasPrefix(name, "#") {
		return false
	}
	for _, r := range name {
		if unicode.IsControl(r) {
			return false
		}
	}
	return media.Classify(name) != media.Other
}

type checkItem struct {
	Name string `json:"name"`
	// Album is a folder below the folder, such as the one for screenshots; empty is the folder itself.
	Album     string   `json:"album,omitempty"`
	Latitude  *float64 `json:"latitude,omitempty"`
	Longitude *float64 `json:"longitude,omitempty"`
}

type checkRequest struct {
	Items []checkItem `json:"items"`
}

type checkedJSON struct {
	Name   string     `json:"name"`
	Album  string     `json:"album,omitempty"`
	Exists bool       `json:"exists"`
	Size   int64      `json:"size,omitempty"`
	SHA256 string     `json:"sha256,omitempty"`
	Photo  *photoJSON `json:"photo,omitempty"`
	// Where the position that the phone sent is, for the comparison of the two pictures.
	Country string `json:"country,omitempty"`
	Place   string `json:"place,omitempty"`
}

// checkUploads says which names are taken in the folder, and what is there, so that the phone can tell a photo that is
// already uploaded from another one with the same name.
func (s *Server) checkUploads(w http.ResponseWriter, r *http.Request, u access.User) {
	var req checkRequest
	if !decodeBigJSON(w, r, &req) || !s.mayWrite(w, r, u, r.PathValue("id")) {
		return
	}
	if len(req.Items) == 0 || len(req.Items) > maxCheckedNames {
		writeError(w, http.StatusBadRequest, "items must name 1 to 200 files")
		return
	}
	folder, root, ok := s.openFolder(w, r)
	if !ok {
		return
	}
	defer root.Close()
	out := make([]checkedJSON, 0, len(req.Items))
	for _, it := range req.Items {
		c := checkedJSON{Name: it.Name, Album: it.Album}
		if validFileName(it.Name) && (it.Album == "" || albums.ValidPath(it.Album)) {
			rel := path.Join(it.Album, it.Name)
			readable, err := s.mayReadFile(r.Context(), u, store.Photo{FolderID: folder.ID, RelPath: rel})
			if err != nil {
				writeError(w, http.StatusInternalServerError, "could not check the rights")
				return
			}
			if !readable {
				// DSM denies the user this file: only that the name is taken is said.
				if _, err := root.Lstat(rel); err == nil {
					c.Exists = true
				}
			} else if size, sum, err := hashFile(root, rel); err == nil {
				c.Exists, c.Size, c.SHA256 = true, size, sum
				c.Photo = s.photoAt(r.Context(), u, folder, rel)
				if it.Latitude != nil && it.Longitude != nil {
					if lookup, err := geo.Default(); err == nil {
						p := lookup.Find(*it.Latitude, *it.Longitude)
						c.Country, c.Place = p.Country, p.City
					}
				}
			}
		}
		out = append(out, c)
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": out})
}

// photoAt is the indexed photo with the file name, or nil.
func (s *Server) photoAt(ctx context.Context, u access.User, f store.Folder, name string) *photoJSON {
	p, err := s.deps.Store.PhotoByID(ctx, indexer.ID(f.ID, name))
	if err != nil || p.RelPath != name {
		return nil
	}
	out, err := s.photosJSON(ctx, u, []store.Photo{p})
	if err != nil || len(out) != 1 {
		return nil
	}
	return &out[0]
}

func (s *Server) openFolder(w http.ResponseWriter, r *http.Request) (store.Folder, *os.Root, bool) {
	folder, err := s.deps.Store.Folder(r.Context(), r.PathValue("id"))
	if err != nil {
		writeError(w, http.StatusNotFound, "not found")
		return store.Folder{}, nil, false
	}
	root, err := pathsafe.OpenRoot(folder.RootPath)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not open the folder")
		return store.Folder{}, nil, false
	}
	return folder, root, true
}

// hashFile is the size and the SHA-256 of a regular file in root.
func hashFile(root *os.Root, name string) (int64, string, error) {
	info, err := root.Lstat(name)
	if err != nil {
		return 0, "", err
	}
	if !info.Mode().IsRegular() {
		return 0, "", fs.ErrInvalid
	}
	f, err := root.Open(name)
	if err != nil {
		return 0, "", err
	}
	defer f.Close()
	h := sha256.New()
	n, err := io.Copy(h, f)
	if err != nil {
		return 0, "", err
	}
	return n, hex.EncodeToString(h.Sum(nil)), nil
}

type uploadedJSON struct {
	Name    string `json:"name"`
	Size    int64  `json:"size"`
	SHA256  string `json:"sha256"`
	PhotoID string `json:"photo_id,omitempty"`
}

// upload stores the body as a file in the folder, or with album in that folder below it, which is made when it
// is not there. The query says its name, when it was taken (which becomes the time of the file) and what to do when another file has the name: fail (the default), keep both, or replace, which moves the old
// file to the recycle bin and takes the Delete right too.
func (s *Server) upload(w http.ResponseWriter, r *http.Request, u access.User) {
	folderID := r.PathValue("id")
	if !s.mayWrite(w, r, u, folderID) {
		return
	}
	q := r.URL.Query()
	name := q.Get("name")
	if !validFileName(name) {
		writeError(w, http.StatusBadRequest, "name must be the name of a photo or a video")
		return
	}
	album := q.Get("album")
	if album != "" && !albums.ValidPath(album) {
		writeError(w, http.StatusBadRequest, "album must be the name of a folder")
		return
	}
	conflict := q.Get("on_conflict")
	switch conflict {
	case "", "fail", "keep_both":
	case "replace":
		if who, team, err := s.rightsIn(r.Context(), u, folderID); err != nil || (team && !who.Admin) {
			writeError(w, http.StatusForbidden, "you may not delete in this folder, so the old file cannot be replaced")
			return
		}
		if err := access.Authorize(r.Context(), s.deps.Access, u, access.FolderID(folderID), access.Delete); err != nil {
			writeError(w, http.StatusForbidden, "you may not delete in this folder, so the old file cannot be replaced")
			return
		}
	default:
		writeError(w, http.StatusBadRequest, "on_conflict must be fail, keep_both or replace")
		return
	}
	var taken time.Time
	if v := q.Get("taken_at"); v != "" {
		t, err := time.Parse(time.RFC3339, v)
		if err != nil {
			writeError(w, http.StatusBadRequest, "taken_at must be an RFC 3339 time")
			return
		}
		taken = t
	}
	if r.ContentLength < 0 {
		writeError(w, http.StatusLengthRequired, "the length of the file must be said")
		return
	}
	folder, root, ok := s.openFolder(w, r)
	if !ok {
		return
	}
	defer root.Close()
	if !s.roomFor(w, r, u, folder.RootPath, r.ContentLength) {
		return
	}
	if album != "" && !s.openAlbum(w, r, u, folder, album) {
		return
	}

	var random [12]byte
	if _, err := rand.Read(random[:]); err != nil {
		writeError(w, http.StatusInternalServerError, "could not store the file")
		return
	}
	// The scanner skips names that start with a dot.
	temp := ".photopack-upload-" + hex.EncodeToString(random[:])
	size, sum, err := receive(root, temp, r.Body)
	defer func() { _ = root.Remove(temp) }() // gone already when the file got its name
	if errors.Is(err, fs.ErrPermission) {
		writeError(w, http.StatusForbidden, noWriteMessage)
		return
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not store the file")
		return
	}
	if size != r.ContentLength {
		writeError(w, http.StatusBadRequest, "the file did not arrive whole")
		return
	}
	if !taken.IsZero() {
		if err := root.Chtimes(temp, taken, taken); err != nil {
			log.Printf("upload: could not set the time of a file: %v", err)
		}
	}

	s.moveMu.Lock()
	defer s.moveMu.Unlock()
	ctx := context.WithoutCancel(r.Context())
	target := path.Join(album, name)
	final, existing := target, false
	switch oldSize, oldSum, err := hashFile(root, target); {
	case errors.Is(err, fs.ErrNotExist):
	case err != nil:
		writeError(w, http.StatusInternalServerError, "could not store the file")
		return
	case oldSize == size && oldSum == sum:
		existing = true // sent before: the phone did not hear the answer
	case conflict == "keep_both":
		final, existing, err = freeName(root, target, size, sum)
		if err != nil {
			writeError(w, http.StatusConflict, "there are too many files with that name")
			return
		}
	case conflict == "replace":
		if err := s.trashFile(ctx, u, folder, target); err != nil {
			writeTrashError(w, err)
			return
		}
	default:
		writeError(w, http.StatusConflict, "there is already another file with that name")
		return
	}
	if !existing {
		if err := root.Rename(temp, final); err != nil {
			writeError(w, http.StatusInternalServerError, "could not store the file")
			return
		}
	}
	id := s.indexUpload(ctx, folder, root, final)
	if id != "" && !existing {
		select {
		case s.warmNew <- id:
		default: // many are waiting: the next round of the warmer finds it
		}
		if err := s.deps.Store.SetUploaded(ctx, id, u.ID); err != nil {
			log.Printf("upload: could not note who uploaded a file: %v", err)
		}
		s.afterUpload(ctx, r, u, folder, id)
		s.notifyUpload(ctx, folderID, id)
		s.tellRoom(ctx, u.ID)
	}
	status := http.StatusCreated
	if existing {
		status = http.StatusOK
	}
	writeJSON(w, status, uploadedJSON{Name: path.Base(final), Size: size, SHA256: sum, PhotoID: id})
}

// openAlbum makes the folder of an upload when it is not there, and answers the request itself when the user may not use
// it: DSM can deny a user a folder below one that the user may write in.
func (s *Server) openAlbum(w http.ResponseWriter, r *http.Request, u access.User, f store.Folder, album string) bool {
	if !albums.ValidPath(album) {
		writeError(w, http.StatusBadRequest, "album must be the name of a folder")
		return false
	}
	// One level at a time, so that nothing is made below a folder that the user may not change.
	parts := strings.Split(album, "/")
	for i := range parts {
		rel := strings.Join(parts[:i+1], "/")
		if !albums.IsAlbum(f.RootPath, rel) && !s.mayMkdir(w, r, u, f.ID) {
			return false
		}
		switch err := albums.Mkdir(f.RootPath, rel); {
		case errors.Is(err, albums.ErrName):
			writeError(w, http.StatusBadRequest, "album must be the name of a folder")
			return false
		case errors.Is(err, albums.ErrNoAccess):
			writeError(w, http.StatusForbidden, noWriteMessage)
			return false
		case err != nil && !errors.Is(err, albums.ErrExists):
			writeError(w, http.StatusInternalServerError, "could not make the album")
			return false
		}
		if !albums.IsAlbum(f.RootPath, rel) {
			writeError(w, http.StatusConflict, "a file has the name of the album")
			return false
		}
		denied, err := access.Denied(r.Context(), s.deps.Access, u, access.FolderID(f.ID), []string{rel}, true)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not check the rights")
			return false
		}
		if len(denied) > 0 {
			writeError(w, http.StatusForbidden, "you may not change this folder")
			return false
		}
	}
	return true
}

// receive writes body into the new file name, and returns its size and SHA-256.
func receive(root *os.Root, name string, body io.Reader) (int64, string, error) {
	f, err := root.OpenFile(name, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0o666)
	if err != nil {
		return 0, "", err
	}
	h := sha256.New()
	n, err := io.Copy(io.MultiWriter(f, h), body)
	if err == nil {
		err = f.Sync()
	}
	if closeErr := f.Close(); err == nil {
		err = closeErr
	}
	return n, hex.EncodeToString(h.Sum(nil)), err
}

// freeName finds "name (2).ext" and so on. existing says that a file of that name already holds the same bytes.
func freeName(root *os.Root, name string, size int64, sum string) (string, bool, error) {
	ext := path.Ext(name)
	stem := strings.TrimSuffix(name, ext)
	for n := 2; n <= 1000; n++ {
		next := fmt.Sprintf("%s (%d)%s", stem, n, ext)
		oldSize, oldSum, err := hashFile(root, next)
		switch {
		case errors.Is(err, fs.ErrNotExist):
			return next, false, nil
		case err == nil && oldSize == size && oldSum == sum:
			return next, true, nil
		}
	}
	return "", false, fs.ErrExist
}

// indexUpload puts the file, with the other half of a Live Photo, into the index, and returns the id of the item. A file
// that cannot be indexed now is found by the next reading of the folder, so it is not an error for the phone.
func (s *Server) indexUpload(ctx context.Context, f store.Folder, root *os.Root, name string) string {
	rels := []string{name}
	stem := strings.TrimSuffix(name, path.Ext(name))
	for _, ext := range []string{".heic", ".HEIC", ".jpg", ".JPG", ".jpeg", ".JPEG", ".mov", ".MOV"} {
		if other := stem + ext; other != name {
			if info, err := root.Lstat(other); err == nil && info.Mode().IsRegular() {
				rels = append(rels, other)
			}
		}
	}
	items, err := indexer.Files(f.ID, f.RootPath, rels)
	if err != nil {
		log.Printf("upload: could not index a file: %v", err)
		return ""
	}
	for _, p := range items {
		if p.RelPath != name && p.VideoPath != name {
			continue
		}
		// The video of a Live Photo may have been indexed alone before its picture came.
		if p.Media == "live" {
			_ = s.deps.Store.DeletePhoto(ctx, indexer.ID(f.ID, p.VideoPath))
		}
		if err := s.deps.Store.SavePhotos(ctx, []store.Photo{p}); err != nil {
			log.Printf("upload: could not index a file: %v", err)
			return ""
		}
		if p.HasPosition {
			if err := s.deps.Store.SavePositions(ctx, []store.Photo{p}); err != nil {
				log.Printf("upload: could not index a position: %v", err)
			}
		}
		return p.ID
	}
	return ""
}

// trashFile moves a file of the folder, and the video of its Live Photo, to the recycle bin.
func (s *Server) trashFile(ctx context.Context, u access.User, f store.Folder, name string) error {
	if s.deps.Trash == nil {
		return access.ErrNoRecycleBin
	}
	paths := []string{path.Join(f.RootPath, name)}
	id := indexer.ID(f.ID, name)
	video := ""
	var taken time.Time
	if p, err := s.deps.Store.PhotoByID(ctx, id); err == nil && p.RelPath == name {
		taken = p.TakenAt
		if p.VideoPath != "" {
			video = p.VideoPath
			paths = append(paths, path.Join(f.RootPath, video))
		}
	}
	deleted := deletionOf(u, f, name, video, taken)
	if err := s.deps.Trash.Trash(ctx, u, paths); err != nil {
		return err
	}
	s.rememberDeleted(ctx, deleted)
	return s.deps.Store.ForgetPhoto(ctx, id)
}

func writeTrashError(w http.ResponseWriter, err error) {
	switch {
	case errors.Is(err, access.ErrNoRecycleBin):
		writeError(w, http.StatusConflict, noRecycleBin)
	case errors.Is(err, access.ErrForbidden):
		writeError(w, http.StatusForbidden, "you are not allowed to delete this")
	default:
		log.Printf("upload: could not delete: %v", err)
		writeError(w, http.StatusInternalServerError, "could not delete the file")
	}
}

type deleteRequest struct {
	PhotoIDs []string `json:"photo_ids"`
}

type deleteResultJSON struct {
	Changed int          `json:"changed"`
	Deleted int          `json:"deleted"`
	Failed  []failedJSON `json:"failed"`
}

// deletePhotos moves the files of photos to the recycle bin of their shared folder (requirement R19). It takes the Delete
// right in the folder of each photo, and DSM itself deletes as the user.
func (s *Server) deletePhotos(w http.ResponseWriter, r *http.Request, u access.User) {
	var req deleteRequest
	if !decodeBigJSON(w, r, &req) {
		return
	}
	if len(req.PhotoIDs) == 0 || len(req.PhotoIDs) > maxDeleted {
		writeError(w, http.StatusBadRequest, "photo_ids must name 1 to 500 photos")
		return
	}
	s.moveMu.Lock()
	defer s.moveMu.Unlock()
	ctx := context.WithoutCancel(r.Context())
	result := deleteResultJSON{Failed: []failedJSON{}}
	run := store.NewID()
	for _, id := range req.PhotoIDs {
		why := s.deleteOne(ctx, u, run, id)
		if why != "" {
			result.Failed = append(result.Failed, failedJSON{PhotoID: id, Error: why})
			continue
		}
		result.Deleted++
		result.Changed++
	}
	if err := s.deps.Store.AddDeletion(ctx, run, u.Name, s.now()); err != nil {
		log.Printf("log: %v", err)
	}
	writeJSON(w, http.StatusOK, result)
}

// deleteOne deletes one photo, as part of the deletion run, and tells why it could not, or "". A photo that is not there is deleted already.
func (s *Server) deleteOne(ctx context.Context, u access.User, run, id string) string {
	p, err := s.deps.Store.PhotoByID(ctx, id)
	if errors.Is(err, store.ErrNotFound) {
		return ""
	}
	if err != nil {
		return "could not delete"
	}
	switch err := access.Authorize(ctx, s.deps.Access, u, access.FolderID(p.FolderID), access.Delete); {
	case errors.Is(err, access.ErrNotFound):
		return "not found"
	case errors.Is(err, access.ErrForbidden):
		return "not allowed"
	case err != nil:
		return "could not delete"
	}
	switch ok, err := s.mayReadFile(ctx, u, p); {
	case err != nil:
		return "could not delete"
	case !ok:
		return "not found"
	}
	// In a shared album a member deletes only what is the member's own.
	switch ok, err := s.mayDeleteIn(ctx, u, p); {
	case err != nil:
		return "could not delete"
	case !ok:
		return "not allowed"
	}
	f, err := s.deps.Store.Folder(ctx, p.FolderID)
	if err != nil {
		return "not found"
	}
	if s.deps.Trash == nil {
		return "no recycle bin"
	}
	paths := []string{path.Join(f.RootPath, p.RelPath)}
	if p.VideoPath != "" {
		paths = append(paths, path.Join(f.RootPath, p.VideoPath))
	}
	deleted := deletionOf(u, f, p.RelPath, p.VideoPath, p.TakenAt)
	if deleted != nil {
		deleted.Run = run
	}
	switch err := s.deps.Trash.Trash(ctx, u, paths); {
	case errors.Is(err, access.ErrNoRecycleBin):
		return "no recycle bin"
	case errors.Is(err, access.ErrForbidden):
		return "not allowed"
	case err != nil:
		log.Printf("upload: could not delete: %v", err)
		return "could not delete"
	}
	s.rememberDeleted(ctx, deleted)
	if err := s.deps.Store.ForgetPhoto(ctx, id); err != nil {
		log.Printf("upload: the index did not follow a deleted photo: %v", err)
	}
	return ""
}

// maxChangedPhotos is how many photos one change of favorites, dates or copies may name, as for tags.
const maxChangedPhotos = maxTaggedPhotos

type changedJSON struct {
	Changed int          `json:"changed"`
	Failed  []failedJSON `json:"failed"`
}

// changeEach does one thing to each of the photos that the user has the right need for, and answers with how many it did
// and why not the others. one returns "" or why not.
func (s *Server) changeEach(w http.ResponseWriter, r *http.Request, u access.User, ids []string, need access.Right, one func(ctx context.Context, id string) string) {
	if len(ids) == 0 || len(ids) > maxChangedPhotos {
		writeError(w, http.StatusBadRequest, "photo_ids must name 1 to 500 photos")
		return
	}
	// A request that is cut off must not leave a new file that the index does not know of.
	ctx := context.WithoutCancel(r.Context())
	check := &changeCheck{s: s, r: r, u: u, byFolder: map[string]error{}, need: need}
	result := changedJSON{Failed: []failedJSON{}}
	seen := make(map[string]bool, len(ids))
	for _, id := range ids {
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
			why = one(ctx, id)
		}
		if why != "" {
			result.Failed = append(result.Failed, failedJSON{PhotoID: id, Error: why})
			continue
		}
		result.Changed++
	}
	writeJSON(w, http.StatusOK, result)
}

func (s *Server) favoritePhotos(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		PhotoIDs []string `json:"photo_ids"`
		Favorite *bool    `json:"favorite"`
	}
	if !decodeBigJSON(w, r, &req) {
		return
	}
	if req.Favorite == nil {
		writeError(w, http.StatusBadRequest, "favorite must be true or false")
		return
	}
	s.changeEach(w, r, u, req.PhotoIDs, access.Read, func(ctx context.Context, id string) string {
		if err := s.deps.Store.SetFavorite(ctx, id, u.ID, *req.Favorite); err != nil {
			return "could not change"
		}
		return ""
	})
}

// datePhotos gives photos the date that PhotoPack uses for them. The files are not changed.
func (s *Server) datePhotos(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		PhotoIDs []string `json:"photo_ids"`
		TakenAt  string   `json:"taken_at"`
	}
	if !decodeBigJSON(w, r, &req) {
		return
	}
	at, err := time.Parse(time.RFC3339, req.TakenAt)
	if err != nil || at.Year() < 1800 || at.Year() > 2200 {
		writeError(w, http.StatusBadRequest, "taken_at must be an RFC 3339 time")
		return
	}
	s.changeEach(w, r, u, req.PhotoIDs, "", func(ctx context.Context, id string) string {
		if err := s.deps.Store.SetTakenAt(ctx, id, at); err != nil {
			return "could not change"
		}
		return ""
	})
}

// duplicatePhotos copies the files of photos next to themselves.
func (s *Server) duplicatePhotos(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		PhotoIDs []string `json:"photo_ids"`
	}
	if !decodeBigJSON(w, r, &req) {
		return
	}
	s.moveMu.Lock()
	defer s.moveMu.Unlock()
	s.changeEach(w, r, u, req.PhotoIDs, access.Upload, s.duplicateOne)
}

// duplicateOne copies one photo and indexes the copy, or tells in a word why it could not.
func (s *Server) duplicateOne(ctx context.Context, id string) string {
	p, err := s.deps.Store.PhotoByID(ctx, id)
	if err != nil {
		return "not found"
	}
	f, err := s.deps.Store.Folder(ctx, p.FolderID)
	if err != nil {
		return "not found"
	}
	to, err := albums.Copy(f.RootPath, p.RelPath, p.VideoPath)
	switch {
	case errors.Is(err, albums.ErrNoAccess):
		return "no write access"
	case errors.Is(err, albums.ErrNotFound):
		return "not found"
	case err != nil:
		log.Printf("duplicate: could not copy a photo: %v", err)
		return "could not copy"
	}
	rels := []string{to.File}
	if to.Video != "" {
		rels = append(rels, to.Video)
	}
	// From here on the copy is there: what cannot be indexed now is found by the next reading of the folder.
	items, err := indexer.Files(f.ID, f.RootPath, rels)
	if err != nil {
		log.Printf("duplicate: could not index a copy: %v", err)
		return ""
	}
	for _, c := range items {
		if c.RelPath != to.File {
			continue
		}
		// A photo that has been renamed keeps the id of its old name: the copy must not take it over.
		if other, err := s.deps.Store.PhotoByID(ctx, c.ID); err == nil && other.RelPath != c.RelPath {
			c.ID = indexer.ID(f.ID, c.RelPath+"\x00"+p.ID)
		}
		if err := s.deps.Store.SavePhotos(ctx, []store.Photo{c}); err != nil {
			log.Printf("duplicate: could not index a copy: %v", err)
			return ""
		}
		if err := s.deps.Store.CopyPhotoState(ctx, p.ID, c.ID); err != nil {
			log.Printf("duplicate: could not copy the date and place: %v", err)
		}
	}
	return ""
}
