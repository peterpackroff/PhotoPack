package httpapi

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"io/fs"
	"log"
	"net/http"
	"path"
	"regexp"
	"strings"
	"time"
	"unicode"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/dsm"
	"github.com/Vandmollevej/PhotoPack/server/internal/folders"
	"github.com/Vandmollevej/PhotoPack/server/internal/scan"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// unreadableMessage is what an administrator is told when PhotoPack may not read a folder. On a Synology the fix is in DSM.
const unreadableMessage = "PhotoPack is not allowed to read this folder. Ask the person who set up your server to give permission, then try again."

// maxBody keeps a request from using memory without limit. These bodies are a few hundred bytes.
const maxBody = 1 << 16

// homeFolders is where DSM keeps the folders of the users themselves.
var homeFolders = regexp.MustCompile(`(?i)^(/volume[0-9]+|/var/services)/homes(/|$)`)

// ownFolders are the folders of the users in PhotoPack's own shared folder.
var ownFolders = regexp.MustCompile(`^/volume[0-9]+/PhotoPack/([^/]+)(/[^/]+)?$`)

// folderKind is "personal" for a folder in a user's own home, and "shared" for any other.
func folderKind(root string) string {
	if homeFolders.MatchString(root) || ownFolders.MatchString(root) {
		return "personal"
	}
	return "shared"
}

// OwnRenamer gives the user's own folder another name on the disk. dsm.FileStation is one.
type OwnRenamer interface {
	RenameOwn(u access.User, root, name string) (moved string, own bool, err error)
}

// ownIn says whether a folder is the user's own in PhotoPack's own share, or in the user's home.
func ownIn(u access.User, root string) bool {
	if m := ownFolders.FindStringSubmatch(root); m != nil {
		return strings.EqualFold(m[1], u.Name)
	}
	return homeFolders.MatchString(root) && strings.EqualFold(path.Base(path.Dir(root)), u.Name) && path.Base(root) == dsm.PrivateName
}

// folderNamer returns what the user calls a folder, and whether it is the user's own.
func (s *Server) folderNamer(ctx context.Context, u access.User) (func(store.Folder) (string, bool), error) {
	names, err := s.deps.Store.FolderNames(ctx, u.ID)
	if err != nil {
		return nil, err
	}
	chosen, err := s.deps.Store.UserFolder(ctx, u.ID)
	if err != nil {
		return nil, err
	}
	return func(f store.Folder) (string, bool) {
		own := f.ID == chosen || ownIn(u, f.RootPath)
		if name := names[f.ID]; name != "" {
			return name, own
		}
		if own && f.Name == dsm.PrivateName {
			return dsm.PersonalName, own
		}
		return f.Name, own
	}, nil
}

// nameFolder gives a folder the name that the user wants. The user's own folder in PhotoPack's share gets it on the disk
// too; the name of any other folder is only the user's own, and nobody else sees it.
func (s *Server) nameFolder(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		Name string `json:"name"`
	}
	if decodeJSON(w, r, &req) {
		s.giveName(w, r, u, r.PathValue("id"), req.Name)
	}
}

func (s *Server) giveName(w http.ResponseWriter, r *http.Request, u access.User, id, name string) {
	name = strings.TrimSpace(name)
	if !validName(name) {
		writeError(w, http.StatusBadRequest, "name must be 1 to 100 characters without control characters")
		return
	}
	rights, err := s.deps.Access.Rights(r.Context(), u, access.FolderID(id))
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not check the rights")
		return
	}
	// The name and the photos must not part when the app goes away in the middle.
	ctx := context.WithoutCancel(r.Context())
	s.moveMu.Lock()
	defer s.moveMu.Unlock()
	f, err := s.deps.Store.Folder(ctx, id)
	if errors.Is(err, store.ErrNotFound) || err == nil && !rights.Read {
		writeError(w, http.StatusNotFound, "there is no such folder")
		return
	}
	own := false
	if disk, ok := s.deps.Private.(OwnRenamer); ok && err == nil {
		var root string
		root, own, err = disk.RenameOwn(u, f.RootPath, name)
		switch {
		case errors.Is(err, dsm.ErrFolderName):
			writeError(w, http.StatusBadRequest, "A folder cannot have this name. Choose another.")
			return
		case errors.Is(err, fs.ErrExist):
			writeError(w, http.StatusConflict, "There is already a folder with this name.")
			return
		case err == nil && own:
			err = s.deps.Store.MoveFolder(ctx, id, root, name)
		}
	}
	if err == nil {
		mine := name
		if own {
			mine = "" // the folder itself has the name now
		}
		err = s.deps.Store.SetFolderName(ctx, u.ID, id, mine)
	}
	if err != nil {
		log.Printf("the name of a folder: %v", err)
		writeError(w, http.StatusInternalServerError, "could not save")
		return
	}
	if own && s.deps.Scanner != nil {
		s.deps.Scanner.Queue(id)
	}
	writeJSON(w, http.StatusOK, map[string]string{"name": name})
}

// requireAdmin answers 403 unless the caller is a DSM administrator. Being an administrator is only about
// setting up PhotoPack (which folders it shows): it gives no access to what is in them.
func requireAdmin(w http.ResponseWriter, u access.User) bool {
	if !u.Admin {
		writeError(w, http.StatusForbidden, "only an administrator may do this")
		return false
	}
	return true
}

// decodeJSON reads exactly one JSON object and refuses fields it does not know.
func decodeJSON(w http.ResponseWriter, r *http.Request, v any) bool {
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, maxBody))
	dec.DisallowUnknownFields()
	if err := dec.Decode(v); err != nil {
		writeError(w, http.StatusBadRequest, "the request is not valid JSON of the expected shape")
		return false
	}
	if _, err := dec.Token(); !errors.Is(err, io.EOF) {
		writeError(w, http.StatusBadRequest, "the request has something after the JSON object")
		return false
	}
	return true
}

type attachRequest struct {
	Name string `json:"name"`
	Path string `json:"path"`
}

func validName(name string) bool {
	if name == "" || len([]rune(name)) > 100 {
		return false
	}
	for _, r := range name {
		if unicode.IsControl(r) {
			return false
		}
	}
	return true
}

// attachFolder attaches an existing folder on the NAS (administrators only) and starts reading it.
func (s *Server) attachFolder(w http.ResponseWriter, r *http.Request, u access.User) {
	if !requireAdmin(w, u) {
		return
	}
	var req attachRequest
	if !decodeJSON(w, r, &req) {
		return
	}
	name := strings.TrimSpace(req.Name)
	if !validName(name) {
		writeError(w, http.StatusBadRequest, "name must be 1 to 100 characters without control characters")
		return
	}
	real, err := folders.Resolve(req.Path, s.cfg.AllowedRoots, s.cfg.DataDir)
	switch {
	case errors.Is(err, folders.ErrNotFound):
		writeError(w, http.StatusBadRequest, "there is no such folder")
		return
	case errors.Is(err, folders.ErrNotAllowed):
		writeError(w, http.StatusBadRequest, "this folder cannot be attached: it must be a folder inside one of the allowed places, not a whole volume and not a system folder")
		return
	case errors.Is(err, folders.ErrUnreadable):
		writeError(w, http.StatusBadRequest, unreadableMessage)
		return
	case err != nil:
		writeError(w, http.StatusInternalServerError, "could not check the folder")
		return
	}
	f := store.Folder{ID: store.NewID(), Name: name, RootPath: real}
	switch err := s.deps.Store.AddFolder(r.Context(), f); {
	case errors.Is(err, store.ErrExists):
		writeError(w, http.StatusConflict, "this folder is already attached")
		return
	case err != nil:
		writeError(w, http.StatusInternalServerError, "could not attach the folder")
		return
	}
	if s.deps.Scanner != nil {
		s.deps.Scanner.Queue(f.ID)
	}
	rights, err := s.deps.Access.Rights(r.Context(), u, access.FolderID(f.ID))
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not check the rights")
		return
	}
	writeJSON(w, http.StatusCreated, folderJSON{
		ID: f.ID, Name: f.Name, Kind: folderKind(f.RootPath),
		Rights:  rightsJSON{Read: rights.Read, Upload: rights.Upload, Delete: rights.Delete, Share: rights.Share},
		Reading: s.deps.Scanner != nil, // its first reading has just been queued
	})
}

// scanFolder reads a folder again (administrators only). The answer comes at once; the reading happens in the background.
func (s *Server) scanFolder(w http.ResponseWriter, r *http.Request, u access.User) {
	if !requireAdmin(w, u) {
		return
	}
	f, err := s.deps.Store.Folder(r.Context(), r.PathValue("id"))
	if errors.Is(err, store.ErrNotFound) {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the folder")
		return
	}
	if s.deps.Scanner != nil {
		s.deps.Scanner.Queue(f.ID)
	}
	writeJSON(w, http.StatusAccepted, map[string]string{"status": "queued"})
}

// directories lists the folders an administrator can choose from when attaching one (administrators only).
// Without a path it lists the allowed places that exist on this NAS.
func (s *Server) directories(w http.ResponseWriter, r *http.Request, u access.User) {
	if !requireAdmin(w, u) {
		return
	}
	dir, names, err := folders.Browse(r.URL.Query().Get("path"), s.cfg.AllowedRoots)
	switch {
	case errors.Is(err, folders.ErrNotFound):
		writeError(w, http.StatusBadRequest, "there is no such folder")
		return
	case errors.Is(err, folders.ErrNotAllowed):
		writeError(w, http.StatusBadRequest, "this folder cannot be listed")
		return
	case errors.Is(err, folders.ErrUnreadable):
		writeError(w, http.StatusBadRequest, unreadableMessage)
		return
	case err != nil:
		writeError(w, http.StatusInternalServerError, "could not list the folder")
		return
	}
	if names == nil {
		names = []string{}
	}
	writeJSON(w, http.StatusOK, map[string]any{"path": dir, "directories": names})
}

// ScanReporter is a Scanner that can also tell how the reading of each folder went (scan.Scanner can).
type ScanReporter interface {
	Statuses() []scan.Status
}

type scanJSON struct {
	FolderID   string  `json:"folder_id"`
	Name       string  `json:"name"`
	State      string  `json:"state"`
	Items      int     `json:"items"`
	Read       int     `json:"read"`
	Reused     int     `json:"reused"`
	Unreadable int     `json:"unreadable"`
	StartedAt  string  `json:"started_at,omitempty"`
	Seconds    float64 `json:"seconds"`
	Error      string  `json:"error,omitempty"`
}

// markReading sets Reading on the folders that are being read for the first time: the list of their photos is still
// growing, and an app can say so instead of showing an unfinished library as if it were whole.
func (s *Server) markReading(ctx context.Context, folders []folderJSON) {
	reporter, ok := s.deps.Scanner.(ScanReporter)
	if !ok {
		return
	}
	going := map[string]bool{}
	for _, st := range reporter.Statuses() {
		if st.State == scan.Waiting || st.State == scan.Reading {
			going[st.FolderID] = true
		}
	}
	for i := range folders {
		if !going[folders[i].ID] {
			continue
		}
		if read, err := scan.HasBeenRead(ctx, s.deps.Store, folders[i].ID); err == nil && !read {
			folders[i].Reading = true
		}
	}
}

// scans tells an administrator how the reading of each attached folder went: whether it is waiting, being read, done
// or failed, how many photos it found, how many of them it had to read from the file and how many it kept from the
// last time, which sub-folders it could not read, how long it took, and why it failed. Without it a folder that cannot
// be read only shows as photos that never come (administrators only).
func (s *Server) scans(w http.ResponseWriter, r *http.Request, u access.User) {
	if !requireAdmin(w, u) {
		return
	}
	out := []scanJSON{}
	if reporter, ok := s.deps.Scanner.(ScanReporter); ok {
		all, err := s.deps.Store.Folders(r.Context())
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not read the folders")
			return
		}
		names := make(map[string]string, len(all))
		for _, f := range all {
			names[f.ID] = f.Name
		}
		for _, st := range reporter.Statuses() {
			name, attached := names[st.FolderID]
			if !attached {
				continue
			}
			item := scanJSON{
				FolderID: st.FolderID, Name: name, State: string(st.State), Items: st.Items, Read: st.Read,
				Reused: st.Reused, Unreadable: st.Unreadable, Seconds: st.Seconds, Error: st.Error,
			}
			if !st.StartedAt.IsZero() {
				item.StartedAt = st.StartedAt.UTC().Format(time.RFC3339)
			}
			out = append(out, item)
		}
	}
	writeJSON(w, http.StatusOK, out)
}

// PrivateFolders gives the folder of a user in the user's own home, "" when there is none. dsm.FileStation is one.
type PrivateFolders interface {
	PrivateFolder(ctx context.Context, u access.User) (string, error)
}

// attachPrivate attaches the user's private folder the first time the user comes by. Nothing that goes wrong here may
// keep the user from the other folders.
func (s *Server) attachPrivate(ctx context.Context, u access.User) {
	if s.deps.Private == nil {
		return
	}
	// Who has chosen a place has a folder. Who can choose, and has none in the home, is asked first.
	if id, err := s.deps.Store.UserFolder(ctx, u.ID); err != nil || id != "" {
		return
	}
	// Who has a folder in PhotoPack's own share, under whatever name, needs no other.
	if id, err := s.ownAttached(ctx, u); err != nil || id != "" {
		return
	}
	// A user who has been through the setup will not be asked again, and gets the folder in PhotoPack's own share.
	done, _ := s.deps.Store.Meta(ctx, setupDoneKey(u))
	if c, ok := s.deps.Private.(FolderChooser); ok && done == "" && c.ExistingFolder(u) == "" && c.CanChoose(ctx, u) {
		return
	}
	dir, err := s.deps.Private.PrivateFolder(ctx, u)
	if err != nil {
		log.Printf("private folder: %v", err)
		return
	}
	if dir == "" {
		return
	}
	real, err := folders.Resolve(dir, s.cfg.AllowedRoots, s.cfg.DataDir)
	if err != nil {
		log.Printf("private folder: %v", err)
		return
	}
	all, err := s.deps.Store.Folders(ctx)
	if err != nil {
		return
	}
	for _, f := range all {
		if f.RootPath == real {
			return
		}
	}
	f := store.Folder{ID: store.NewID(), Name: "PhotoPack", RootPath: real}
	if err := s.deps.Store.AddFolder(ctx, f); err != nil {
		if !errors.Is(err, store.ErrExists) {
			log.Printf("private folder: %v", err)
		}
		return
	}
	if s.deps.Scanner != nil {
		s.deps.Scanner.Queue(f.ID)
	}
}

// ownAttached is the id of the user's folder in PhotoPack's own share, "" when it has not been attached.
func (s *Server) ownAttached(ctx context.Context, u access.User) (string, error) {
	all, err := s.deps.Store.Folders(ctx)
	if err != nil {
		return "", err
	}
	for _, f := range all {
		if m := ownFolders.FindStringSubmatch(f.RootPath); m != nil && strings.EqualFold(m[1], u.Name) {
			return f.ID, nil
		}
	}
	return "", nil
}

// FolderChooser lets a user who may use File Station say where the PhotoPack folder is to be. dsm.FileStation is one.
type FolderChooser interface {
	ExistingFolder(u access.User) string
	Places(ctx context.Context, u access.User, parent string) ([]dsm.Place, error)
	MakeFolder(ctx context.Context, u access.User, parent string) (string, bool, error)
	RemoveFolder(ctx context.Context, u access.User, parent string) error
	CanChoose(ctx context.Context, u access.User) bool
}

const unusablePlace = "PhotoPack may not use this place. Choose another."

// cleanPlace accepts "" (the shared folders) or a folder path as File Station knows it.
func cleanPlace(p string) (string, bool) {
	if p == "" {
		return "", true
	}
	return p, strings.HasPrefix(p, "/") && path.Clean(p) == p && p != "/"
}

// myFolder says whether the user is to be asked where the PhotoPack folder shall be.
func (s *Server) myFolder(w http.ResponseWriter, r *http.Request, u access.User) {
	answer := map[string]bool{"ask": false, "can_choose": false}
	c, ok := s.deps.Private.(FolderChooser)
	if !ok {
		writeJSON(w, http.StatusOK, answer)
		return
	}
	id, err := s.deps.Store.UserFolder(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the folder")
		return
	}
	answer["can_choose"] = c.CanChoose(r.Context(), u)
	// Also with nothing to choose the user is told where the photos go.
	answer["ask"] = id == "" && c.ExistingFolder(u) == ""
	writeJSON(w, http.StatusOK, answer)
}

func (s *Server) myFolderPlaces(w http.ResponseWriter, r *http.Request, u access.User) {
	c, ok := s.deps.Private.(FolderChooser)
	parent, clean := cleanPlace(r.URL.Query().Get("path"))
	if !ok || !clean {
		writeError(w, http.StatusBadRequest, "there is no such folder")
		return
	}
	places, err := c.Places(r.Context(), u, parent)
	if err != nil {
		writeError(w, http.StatusForbidden, "this folder cannot be listed")
		return
	}
	writeJSON(w, http.StatusOK, places)
}

// makeMyFolder makes the PhotoPack folder where the user chose, attaches it and remembers that it is the user's.
func (s *Server) makeMyFolder(w http.ResponseWriter, r *http.Request, u access.User) {
	var in struct {
		Parent string `json:"parent"`
	}
	c, ok := s.deps.Private.(FolderChooser)
	if err := json.NewDecoder(io.LimitReader(r.Body, 1<<16)).Decode(&in); err != nil || !ok {
		writeError(w, http.StatusBadRequest, "there is no such folder")
		return
	}
	parent, clean := cleanPlace(in.Parent)
	if !clean || parent == "" {
		writeError(w, http.StatusBadRequest, "there is no such folder")
		return
	}
	if parent == dsm.OwnPlace {
		id, err := s.ownAttached(r.Context(), u)
		if err == nil && id != "" {
			err = s.deps.Store.SetUserFolder(r.Context(), u.ID, id)
		}
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not attach the folder")
			return
		}
		if id != "" {
			writeJSON(w, http.StatusOK, map[string]string{"id": id})
			return
		}
	}
	var dir string
	var created bool
	var err error
	if parent == "/home" && c.ExistingFolder(u) != "" {
		dir = c.ExistingFolder(u)
	} else if dir, created, err = c.MakeFolder(r.Context(), u, parent); err != nil {
		log.Printf("private folder: %v", err)
		writeError(w, http.StatusBadRequest, unusablePlace)
		return
	}
	real, err := folders.Resolve(dir, s.cfg.AllowedRoots, s.cfg.DataDir)
	if err != nil {
		log.Printf("private folder: %v", err)
		if created {
			if err := c.RemoveFolder(r.Context(), u, parent); err != nil {
				log.Printf("private folder: %v", err)
			}
		}
		writeError(w, http.StatusBadRequest, unusablePlace)
		return
	}
	all, err := s.deps.Store.Folders(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the folders")
		return
	}
	id := ""
	for _, f := range all {
		if f.RootPath == real {
			id = f.ID
		}
	}
	if id == "" {
		f := store.Folder{ID: store.NewID(), Name: "PhotoPack", RootPath: real}
		if err := s.deps.Store.AddFolder(r.Context(), f); err != nil {
			writeError(w, http.StatusInternalServerError, "could not attach the folder")
			return
		}
		id = f.ID
		if s.deps.Scanner != nil {
			s.deps.Scanner.Queue(id)
		}
	}
	if err := s.deps.Store.SetUserFolder(r.Context(), u.ID, id); err != nil {
		writeError(w, http.StatusInternalServerError, "could not attach the folder")
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"id": id})
}
