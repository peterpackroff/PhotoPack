package httpapi

// Shared albums (requirements R74 and R75). A shared album is an attached folder that belongs to a DSM group: its members
// see it, DSM decides what they may read and write, and PhotoPack adds who may delete, edit and make folders. Sharing a
// photo copies its file, so that the original stays where it is, and notes the copy in a history that is never cleared.

import (
	"context"
	"errors"
	"io"
	"io/fs"
	"log"
	"net/http"
	"os"
	"path"
	"slices"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/albums"
	"github.com/Vandmollevej/PhotoPack/server/internal/folders"
	"github.com/Vandmollevej/PhotoPack/server/internal/indexer"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

func (s *Server) teamRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /api/v1/team", s.withUser(s.teamList))
	mux.HandleFunc("GET /api/v1/team/people", s.withUser(s.teamInvitable))
	mux.HandleFunc("POST /api/v1/team/share", s.withUser(s.teamShare))
	mux.HandleFunc("POST /api/v1/team/revoke", s.withUser(s.teamRevoke))
	mux.HandleFunc("PUT /api/v1/team/auto", s.withUser(s.teamSetAuto))
	mux.HandleFunc("POST /api/v1/team/folders", s.withUser(s.teamMkdir))
	mux.HandleFunc("PUT /api/v1/team/name", s.withUser(s.teamRename))
	admin := func(h userHandler) http.HandlerFunc {
		return s.withUser(func(w http.ResponseWriter, r *http.Request, u access.User) {
			if requireAdmin(w, u) {
				h(w, r, u)
			}
		})
	}
	mux.HandleFunc("GET /api/v1/admin/team", admin(s.teamAdminList))
	mux.HandleFunc("PUT /api/v1/admin/team", admin(s.teamAdminSave))
	mux.HandleFunc("DELETE /api/v1/admin/team", admin(s.teamAdminRemove))
	mux.HandleFunc("PUT /api/v1/admin/team/rule", admin(s.teamAdminRule))
	mux.HandleFunc("GET /api/v1/admin/rules", admin(s.getRules))
	mux.HandleFunc("PUT /api/v1/admin/rules", admin(s.putRules))
}

// member reports whether the user is in the group.
func member(u access.User, group string) bool {
	return slices.ContainsFunc(u.Groups, func(g string) bool { return strings.EqualFold(g, group) })
}

// teamAlbum returns the shared album of a folder, nil when the folder is an ordinary one.
func (s *Server) teamAlbum(ctx context.Context, folderID string) (*store.TeamAlbum, error) {
	all, err := s.deps.Store.TeamAlbums(ctx)
	if err != nil {
		return nil, err
	}
	for _, a := range all {
		if a.FolderID == folderID {
			return &a, nil
		}
	}
	return nil, nil
}

// teamFolders are the ids of the folders that are shared albums.
func (s *Server) teamFolders(ctx context.Context) (map[string]bool, error) {
	all, err := s.deps.Store.TeamAlbums(ctx)
	if err != nil {
		return nil, err
	}
	out := make(map[string]bool, len(all))
	for _, a := range all {
		out[a.FolderID] = true
	}
	return out, nil
}

// mayEditIn reports whether the user may change the photos of a folder, as the administrator has chosen.
func (s *Server) mayEditIn(ctx context.Context, u access.User, folderID string) (bool, error) {
	p, _, err := s.rightsIn(ctx, u, folderID)
	return p.CanEdit, err
}

// mayDeleteIn reports whether the user may delete the photo: in a shared album only what is the user's own.
func (s *Server) mayDeleteIn(ctx context.Context, u access.User, p store.Photo) (bool, error) {
	who, team, err := s.rightsIn(ctx, u, p.FolderID)
	if err != nil || !team || who.Admin {
		return err == nil, err
	}
	if !who.Member {
		return false, nil // who has been invited never deletes
	}
	flags, err := s.deps.Store.FlagsOf(ctx, u.ID, []string{p.ID})
	if err != nil {
		return false, err
	}
	if flags[p.ID].Uploaded {
		return true, nil
	}
	lines, err := s.deps.Store.TeamSharesOf(ctx, []string{p.ID})
	if err != nil {
		return false, err
	}
	return slices.ContainsFunc(lines, func(l store.TeamShare) bool { return l.CopyID == p.ID && l.OwnerID == u.ID }), nil
}

// mayMkdir answers the request itself when the user may not make a folder here.
func (s *Server) mayMkdir(w http.ResponseWriter, r *http.Request, u access.User, folderID string) bool {
	p, _, err := s.rightsIn(r.Context(), u, folderID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not check the rights")
		return false
	}
	if p.CanMkdir {
		return true
	}
	writeError(w, http.StatusForbidden, "you may not make folders in this shared album")
	return false
}

// markShared says which of the photos the user has shared, and where to.
func (s *Server) markShared(ctx context.Context, u access.User, ids []string, out []photoJSON) error {
	lines, err := s.deps.Store.TeamSharesOf(ctx, ids)
	if err != nil || len(lines) == 0 {
		return err
	}
	all, err := s.deps.Store.TeamAlbums(ctx)
	if err != nil {
		return err
	}
	group := map[string]string{}
	for _, a := range all {
		group[a.FolderID] = a.Group
	}
	in := map[string][]string{}
	for _, l := range lines {
		g := group[l.FolderID]
		if l.OwnerID != u.ID || g == "" {
			continue
		}
		where := path.Join(g, path.Dir(l.RelPath))
		for _, id := range []string{l.SourceID, l.CopyID} {
			if id != "" && !slices.Contains(in[id], where) {
				in[id] = append(in[id], where)
			}
		}
	}
	for i, id := range ids {
		out[i].SharedIn = in[id]
	}
	return nil
}

// reconcile keeps the history true to the folder: a file that was renamed outside PhotoPack is found again by what is in
// it, and a file that was put there outside PhotoPack gets a line of its own.
func (s *Server) reconcile(ctx context.Context, a store.TeamAlbum) error {
	f, err := s.deps.Store.Folder(ctx, a.FolderID)
	if err != nil {
		return err
	}
	photos, err := s.deps.Store.PhotosOfFolder(ctx, a.FolderID)
	if err != nil {
		return err
	}
	lines, err := s.deps.Store.TeamSharesIn(ctx, a.FolderID)
	if err != nil {
		return err
	}
	byID := make(map[string]store.Photo, len(photos))
	for _, p := range photos {
		byID[p.ID] = p
	}
	noted := map[string]bool{}
	var lost []store.TeamShare
	for _, l := range lines {
		p, ok := byID[l.CopyID]
		if !ok {
			lost = append(lost, l)
			continue
		}
		noted[p.ID] = true
		if p.RelPath != l.RelPath {
			if err := s.deps.Store.MoveTeamShare(ctx, l.ID, p.ID, p.RelPath); err != nil {
				return err
			}
		}
	}
	root, err := pathsafe.OpenRoot(f.RootPath)
	if err != nil {
		return err
	}
	defer root.Close()
	for _, p := range photos {
		if noted[p.ID] {
			continue
		}
		size, sum, err := hashFile(root, p.RelPath)
		if err != nil {
			continue // it is looked at again the next time
		}
		at := slices.IndexFunc(lost, func(l store.TeamShare) bool { return l.Size == size && l.SHA256 == sum })
		if at >= 0 {
			if err := s.deps.Store.MoveTeamShare(ctx, lost[at].ID, p.ID, p.RelPath); err != nil {
				return err
			}
			lost = slices.Delete(lost, at, at+1)
			continue
		}
		if err := s.deps.Store.AddTeamShare(ctx, store.TeamShare{CopyID: p.ID, FolderID: a.FolderID, RelPath: p.RelPath, Size: size, SHA256: sum, SharedAt: s.now()}); err != nil {
			return err
		}
	}
	return nil
}

type teamFolderJSON struct {
	Path  string `json:"path"`
	Count int    `json:"count"`
}

type teamAlbumJSON struct {
	Group    string           `json:"group"`
	FolderID string           `json:"folder_id"`
	Name     string           `json:"name"`
	Count    int              `json:"count"`
	Covers   []string         `json:"covers"`
	Folders  []teamFolderJSON `json:"folders"`
	// CanUpload is false in an album that the user only looks at.
	CanUpload bool `json:"can_upload"`
	CanEdit   bool `json:"can_edit"`
	CanMkdir  bool `json:"can_mkdir"`
	// CanInvite is true for a member, who may invite somebody to see the album.
	CanInvite bool `json:"can_invite"`
}

type teamAutoJSON struct {
	Enabled      bool              `json:"enabled"`
	Destinations map[string]string `json:"destinations"`
}

// myTeamAlbums are the shared albums that the user sees: those of the user's groups, and those where a guest may do more
// than look.
func (s *Server) myTeamAlbums(r *http.Request, u access.User) ([]store.TeamAlbum, []folderJSON, error) {
	visible, err := s.visibleFolders(r, u)
	if err != nil {
		return nil, nil, err
	}
	all, err := s.deps.Store.TeamAlbums(r.Context())
	if err != nil {
		return nil, nil, err
	}
	var out []store.TeamAlbum
	var rights []folderJSON
	for _, a := range all {
		at := slices.IndexFunc(visible, func(f folderJSON) bool { return f.ID == a.FolderID })
		if at >= 0 {
			out, rights = append(out, a), append(rights, visible[at])
		}
	}
	return out, rights, nil
}

func (s *Server) teamList(w http.ResponseWriter, r *http.Request, u access.User) {
	fail := func() { writeError(w, http.StatusInternalServerError, "could not read the shared albums") }
	mine, rights, err := s.myTeamAlbums(r, u)
	if err != nil {
		fail()
		return
	}
	out := []teamAlbumJSON{}
	for i, a := range mine {
		s.moveMu.Lock()
		err := s.reconcile(context.WithoutCancel(r.Context()), a)
		s.moveMu.Unlock()
		if err != nil {
			log.Printf("shared albums: the history could not follow a folder: %v", err)
		}
		f, err := s.deps.Store.Folder(r.Context(), a.FolderID)
		if err != nil {
			fail()
			return
		}
		dirs, err := albums.Dirs(f.RootPath)
		if err != nil {
			log.Printf("shared albums: could not list a folder: %v", err)
		}
		paths := make([]string, len(dirs))
		for i, d := range dirs {
			paths[i] = d.Path
		}
		denied, err := access.Denied(r.Context(), s.deps.Access, u, access.FolderID(a.FolderID), paths, true)
		if err != nil {
			fail()
			return
		}
		skip := map[string]bool{}
		for _, p := range denied {
			skip[p] = true
		}
		stats, err := s.deps.Store.AlbumStatsOf(r.Context(), a.FolderID, skip)
		if err != nil {
			fail()
			return
		}
		page, _, err := s.deps.Store.ListPhotos(r.Context(), store.Query{FolderIDs: []string{a.FolderID}, Limit: 4})
		if err != nil {
			fail()
			return
		}
		who, err := s.placeIn(r.Context(), u, a)
		if err != nil {
			fail()
			return
		}
		j := teamAlbumJSON{Group: a.Group, FolderID: a.FolderID, Name: a.Name, Covers: []string{}, Folders: []teamFolderJSON{},
			CanUpload: who.CanUpload, CanEdit: who.CanEdit, CanMkdir: who.CanMkdir,
			CanInvite: who.Member && rights[i].Rights.Share && s.deps.Shares != nil}
		for _, p := range page {
			j.Covers = append(j.Covers, p.ID)
		}
		lines, err := s.deps.Store.TeamSharesIn(r.Context(), a.FolderID)
		if err != nil {
			fail()
			return
		}
		for _, l := range lines {
			if !skip[path.Dir(l.RelPath)] {
				j.Count++
			}
		}
		for _, d := range dirs {
			if !skip[d.Path] {
				j.Folders = append(j.Folders, teamFolderJSON{Path: d.Path, Count: stats[d.Path].Count})
			}
		}
		out = append(out, j)
	}
	auto, err := s.deps.Store.TeamAutoOf(r.Context(), u.ID)
	if err != nil {
		fail()
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"albums": out, "auto": teamAutoJSON{auto.Enabled, auto.Destinations}})
}

// teamInvitable lists who the user can invite to see a shared album: those who may use PhotoPack, are not in the group and
// have not been invited already.
func (s *Server) teamInvitable(w http.ResponseWriter, r *http.Request, u access.User) {
	a, f, ok := s.myTeamAlbum(w, r, u, r.URL.Query().Get("group"), false)
	if !ok || !s.shareable(w, r, u, f.ID) {
		return
	}
	fail := func() { writeError(w, http.StatusInternalServerError, "could not list the users") }
	_, guests, err := s.teamPeople(r.Context(), a)
	if err != nil {
		fail()
		return
	}
	out := []string{}
	if s.deps.Directory != nil {
		for _, name := range s.deps.Directory.People() {
			id := strings.ToLower(name)
			groups, err := s.deps.Directory.GroupsOf(name)
			if err != nil || id == strings.ToLower(u.ID) || member(access.User{Groups: groups}, a.Group) ||
				slices.ContainsFunc(guests, func(g teamPersonJSON) bool { return strings.EqualFold(g.User, id) }) {
				continue
			}
			may, err := s.permission(r.Context(), access.User{ID: id, Admin: slices.Contains(groups, "administrators")})
			if err != nil {
				fail()
				return
			}
			if may.UseApp {
				out = append(out, name)
			}
		}
	}
	slices.SortFunc(out, func(a, b string) int { return strings.Compare(strings.ToLower(a), strings.ToLower(b)) })
	writeJSON(w, http.StatusOK, out)
}

// myTeamAlbum finds the shared album that the user sees, and answers itself when there is none, or when the user may not
// put photos into it and upload is asked for.
func (s *Server) myTeamAlbum(w http.ResponseWriter, r *http.Request, u access.User, group string, upload bool) (store.TeamAlbum, store.Folder, bool) {
	mine, rights, err := s.myTeamAlbums(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the shared albums")
		return store.TeamAlbum{}, store.Folder{}, false
	}
	for i, a := range mine {
		if !strings.EqualFold(a.Group, group) {
			continue
		}
		if upload && !rights[i].Rights.Upload {
			writeError(w, http.StatusForbidden, "you may not change this folder")
			return store.TeamAlbum{}, store.Folder{}, false
		}
		f, err := s.deps.Store.Folder(r.Context(), a.FolderID)
		if err != nil {
			break
		}
		return a, f, true
	}
	writeError(w, http.StatusNotFound, "there is no such shared album")
	return store.TeamAlbum{}, store.Folder{}, false
}

// copyIn copies one photo into a folder of a shared album and notes it. A photo that is in the album already is left as
// it is, except that the video of a Live Photo that has come since is added. It returns "" or why not.
func (s *Server) copyIn(ctx context.Context, u access.User, p store.Photo, a store.TeamAlbum, target store.Folder, dir string) string {
	source, err := s.deps.Store.Folder(ctx, p.FolderID)
	if err != nil {
		return "not found"
	}
	lines, err := s.deps.Store.TeamSharesOf(ctx, []string{p.ID})
	if err != nil {
		return "could not share"
	}
	for _, l := range lines {
		if l.SourceID == p.ID && l.FolderID == a.FolderID {
			if p.VideoPath != "" {
				s.addVideo(ctx, source, p, l)
			}
			return ""
		}
	}
	to, err := albums.CopyTo(albums.Move{SourceRoot: source.RootPath, File: p.RelPath, Video: p.VideoPath, TargetRoot: target.RootPath, Dir: dir, ToRoot: true})
	switch {
	case errors.Is(err, albums.ErrNoAccess):
		return "no write access"
	case errors.Is(err, albums.ErrNotFound):
		return "not found"
	case err != nil:
		log.Printf("shared albums: could not copy a photo: %v", err)
		return "could not share"
	}
	rels := []string{to.File}
	if to.Video != "" {
		rels = append(rels, to.Video)
	}
	// From here on the copy is there: what cannot be indexed now is found by the next reading of the folder.
	items, err := indexer.Files(target.ID, target.RootPath, rels)
	if err != nil {
		log.Printf("shared albums: could not index a copy: %v", err)
	}
	copyID := indexer.ID(target.ID, to.File)
	for _, c := range items {
		if c.RelPath != to.File {
			continue
		}
		copyID = c.ID
		if err := s.deps.Store.SavePhotos(ctx, []store.Photo{c}); err != nil {
			log.Printf("shared albums: could not index a copy: %v", err)
		} else if err := s.deps.Store.CopyPhotoState(ctx, p.ID, c.ID); err != nil {
			log.Printf("shared albums: could not copy the date and place: %v", err)
		}
	}
	root, err := pathsafe.OpenRoot(target.RootPath)
	if err != nil {
		return "could not share"
	}
	defer root.Close()
	size, sum, err := hashFile(root, to.File)
	if err != nil {
		log.Printf("shared albums: could not read a copy: %v", err)
	}
	if err := s.deps.Store.AddTeamShare(ctx, store.TeamShare{OwnerID: u.ID, OwnerName: u.Name, SourceID: p.ID, CopyID: copyID,
		FolderID: a.FolderID, RelPath: to.File, Size: size, SHA256: sum, SharedAt: s.now()}); err != nil {
		log.Printf("shared albums: could not note a shared photo: %v", err)
		return "could not share"
	}
	return ""
}

// addVideo puts the video of a Live Photo beside the copy that was made before the video had come. It never writes over
// a file that is there.
func (s *Server) addVideo(ctx context.Context, source store.Folder, p store.Photo, l store.TeamShare) {
	target, err := s.deps.Store.Folder(ctx, l.FolderID)
	if err != nil {
		return
	}
	from, err := pathsafe.OpenRoot(source.RootPath)
	if err != nil {
		return
	}
	defer from.Close()
	to, err := pathsafe.OpenRoot(target.RootPath)
	if err != nil {
		return
	}
	defer to.Close()
	in, err := from.Open(p.VideoPath)
	if err != nil {
		return
	}
	defer in.Close()
	rel := strings.TrimSuffix(l.RelPath, path.Ext(l.RelPath)) + path.Ext(p.VideoPath)
	out, err := to.OpenFile(rel, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0o644)
	if err != nil {
		return
	}
	_, err = io.Copy(out, in)
	if closeErr := out.Close(); err == nil {
		err = closeErr
	}
	if err != nil {
		log.Printf("shared albums: could not copy the video of a Live Photo: %v", err)
		_ = to.Remove(rel)
		return
	}
	items, err := indexer.Files(target.ID, target.RootPath, []string{l.RelPath, rel})
	if err == nil {
		err = s.deps.Store.SavePhotos(ctx, items)
	}
	if err != nil {
		log.Printf("shared albums: could not index a copy: %v", err)
	}
}

// afterUpload notes a photo that was sent straight into a shared album, or shares it on when the user has asked for that.
// The caller holds moveMu. Nothing that goes wrong here may make the upload fail.
func (s *Server) afterUpload(ctx context.Context, r *http.Request, u access.User, f store.Folder, id string) {
	p, err := s.deps.Store.PhotoByID(ctx, id)
	if err != nil {
		return
	}
	team, err := s.teamAlbum(ctx, f.ID)
	if err != nil {
		log.Printf("shared albums: %v", err)
		return
	}
	if team != nil {
		if err := s.reconcile(ctx, *team); err != nil {
			log.Printf("shared albums: the history could not follow a folder: %v", err)
		}
		return
	}
	auto, err := s.deps.Store.TeamAutoOf(ctx, u.ID)
	if err != nil || !auto.Enabled || len(auto.Destinations) == 0 {
		return
	}
	mine, rights, err := s.myTeamAlbums(r.Clone(ctx), u)
	if err != nil {
		log.Printf("shared albums: %v", err)
		return
	}
	for group, dir := range auto.Destinations {
		for i, a := range mine {
			if !strings.EqualFold(a.Group, group) || !rights[i].Rights.Upload {
				continue
			}
			target, err := s.deps.Store.Folder(ctx, a.FolderID)
			if err != nil || (dir != "." && !albums.IsAlbum(target.RootPath, dir)) {
				continue // the folder is gone; the user chooses a new one
			}
			if why := s.copyIn(ctx, u, p, a, target, dir); why != "" {
				log.Printf("shared albums: a new photo was not shared: %s", why)
			}
		}
	}
}

type teamShareRequest struct {
	Group string `json:"group"`
	// Path is the folder below the shared album, "." or empty for the album itself. Create makes it first.
	Path     string   `json:"path"`
	Create   bool     `json:"create,omitempty"`
	PhotoIDs []string `json:"photo_ids,omitempty"`
	// SourceFolderID and SourceAlbum share a whole album instead of single photos.
	SourceFolderID string `json:"source_folder_id,omitempty"`
	SourceAlbum    string `json:"source_album,omitempty"`
}

// maxAlbumShare is how many photos a whole album may hold to be shared in one go.
const maxAlbumShare = 5000

// teamShare copies photos, or a whole album, into a shared album.
func (s *Server) teamShare(w http.ResponseWriter, r *http.Request, u access.User) {
	var req teamShareRequest
	if !decodeBigJSON(w, r, &req) {
		return
	}
	dir := path.Clean(req.Path)
	if dir != "." && !albums.ValidPath(dir) {
		writeError(w, http.StatusBadRequest, "album must be the name of a folder")
		return
	}
	a, target, ok := s.myTeamAlbum(w, r, u, req.Group, true)
	if !ok {
		return
	}
	ids := req.PhotoIDs
	if req.SourceAlbum != "" {
		visible, err := s.visibleFolders(r, u)
		if err != nil || !slices.ContainsFunc(visible, func(f folderJSON) bool { return f.ID == req.SourceFolderID }) {
			writeError(w, http.StatusNotFound, "there is no such album")
			return
		}
		all, err := s.deps.Store.PhotosOfFolder(r.Context(), req.SourceFolderID)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not read the album")
			return
		}
		ids = nil
		for _, p := range all {
			if strings.HasPrefix(p.RelPath, req.SourceAlbum+"/") {
				ids = append(ids, p.ID)
			}
		}
		if len(ids) > maxAlbumShare {
			writeError(w, http.StatusBadRequest, "the album holds too many photos to share at once")
			return
		}
	} else if len(ids) > maxMovedPhotos {
		writeError(w, http.StatusBadRequest, "photo_ids must name 1 to 500 photos")
		return
	}
	if len(ids) == 0 {
		writeError(w, http.StatusBadRequest, "there are no photos to share")
		return
	}
	if dir != "." {
		if req.Create {
			if !s.openAlbum(w, r, u, target, dir) {
				return
			}
		} else if !albums.IsAlbum(target.RootPath, dir) {
			writeError(w, http.StatusNotFound, "there is no such album")
			return
		}
		denied, err := access.Denied(r.Context(), s.deps.Access, u, access.FolderID(target.ID), []string{dir}, true)
		if err != nil || len(denied) > 0 {
			writeError(w, http.StatusNotFound, "there is no such album")
			return
		}
	}

	s.moveMu.Lock()
	defer s.moveMu.Unlock()
	ctx := context.WithoutCancel(r.Context())
	check := &changeCheck{s: s, r: r, u: u, byFolder: map[string]error{}, need: access.Read}
	result := changedJSON{Failed: []failedJSON{}}
	for _, id := range ids {
		why, err := check.check(id)
		if err != nil {
			why = "could not share"
		}
		if why == "" {
			p, err := s.deps.Store.PhotoByID(ctx, id)
			switch {
			case err != nil:
				why = "not found"
			case p.FolderID != a.FolderID:
				why = s.copyIn(ctx, u, p, a, target, dir)
			}
		}
		if why != "" {
			result.Failed = append(result.Failed, failedJSON{PhotoID: id, Error: why})
			continue
		}
		result.Changed++
	}
	writeJSON(w, http.StatusOK, result)
}

// teamRevoke takes photos back: the copies are removed from the shared album for good, the originals stay. Only the one
// who shared a photo, or an administrator of the album, can.
func (s *Server) teamRevoke(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		PhotoIDs []string `json:"photo_ids"`
	}
	if !decodeBigJSON(w, r, &req) {
		return
	}
	if len(req.PhotoIDs) == 0 || len(req.PhotoIDs) > maxMovedPhotos {
		writeError(w, http.StatusBadRequest, "photo_ids must name 1 to 500 photos")
		return
	}
	s.moveMu.Lock()
	defer s.moveMu.Unlock()
	ctx := context.WithoutCancel(r.Context())
	lines, err := s.deps.Store.TeamSharesOf(ctx, req.PhotoIDs)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the shared albums")
		return
	}
	result := changedJSON{Failed: []failedJSON{}}
	for _, l := range lines {
		who, _, err := s.rightsIn(ctx, u, l.FolderID)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not check the rights")
			return
		}
		if l.SourceID == "" || (l.OwnerID != u.ID && !who.Admin) {
			result.Failed = append(result.Failed, failedJSON{PhotoID: l.CopyID, Error: "not allowed"})
			continue
		}
		if why := s.removeCopy(ctx, l); why != "" {
			result.Failed = append(result.Failed, failedJSON{PhotoID: l.CopyID, Error: why})
			continue
		}
		result.Changed++
	}
	writeJSON(w, http.StatusOK, result)
}

// removeCopy removes the files of one copy and ends its line in the history.
func (s *Server) removeCopy(ctx context.Context, l store.TeamShare) string {
	f, err := s.deps.Store.Folder(ctx, l.FolderID)
	if err != nil {
		return "not found"
	}
	rels := []string{l.RelPath}
	p, err := s.deps.Store.PhotoByID(ctx, l.CopyID)
	if err == nil && p.FolderID == l.FolderID {
		rels = []string{p.RelPath}
		if p.VideoPath != "" {
			rels = append(rels, p.VideoPath)
		}
	}
	root, err := pathsafe.OpenRoot(f.RootPath)
	if err != nil {
		return "could not delete"
	}
	defer root.Close()
	// A file that another one has taken the name of since is not the copy.
	if size, sum, err := hashFile(root, rels[0]); err == nil && (size != l.Size || sum != l.SHA256) && p.ID != l.CopyID {
		return "not found"
	}
	for _, rel := range rels {
		if err := root.Remove(rel); err != nil && !errors.Is(err, fs.ErrNotExist) {
			log.Printf("shared albums: could not take a photo back: %v", err)
			return "no write access"
		}
	}
	if err := s.deps.Store.ForgetPhoto(ctx, l.CopyID); err != nil {
		log.Printf("shared albums: the index did not follow: %v", err)
	}
	if err := s.deps.Store.EndTeamShare(ctx, l.ID, s.now()); err != nil {
		return "could not delete"
	}
	return ""
}

// teamSetAuto saves whether new photos are shared by themself, and to which folder of each group.
func (s *Server) teamSetAuto(w http.ResponseWriter, r *http.Request, u access.User) {
	var req teamAutoJSON
	if !decodeJSON(w, r, &req) {
		return
	}
	mine, _, err := s.myTeamAlbums(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the shared albums")
		return
	}
	a := store.TeamAuto{Enabled: req.Enabled, Destinations: map[string]string{}}
	for group, dir := range req.Destinations {
		dir = path.Clean(dir)
		if dir != "." && !albums.ValidPath(dir) || !slices.ContainsFunc(mine, func(x store.TeamAlbum) bool { return strings.EqualFold(x.Group, group) }) {
			writeError(w, http.StatusBadRequest, "there is no such shared album")
			return
		}
		a.Destinations[group] = dir
	}
	if err := s.deps.Store.SetTeamAuto(r.Context(), u.ID, a); err != nil {
		writeError(w, http.StatusInternalServerError, "could not save")
		return
	}
	writeJSON(w, http.StatusOK, teamAutoJSON{a.Enabled, a.Destinations})
}

// teamMkdir makes a folder in a shared album.
func (s *Server) teamMkdir(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		Group string `json:"group"`
		Path  string `json:"path"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	_, f, ok := s.myTeamAlbum(w, r, u, req.Group, false)
	if !ok || !s.mayMkdir(w, r, u, f.ID) || !s.openAlbum(w, r, u, f, req.Path) {
		return
	}
	writeJSON(w, http.StatusCreated, teamFolderJSON{Path: req.Path})
}

// teamRename changes what the apps call a shared album. The shared folder, and so every link and every sync, stays.
func (s *Server) teamRename(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		Group string `json:"group"`
		Name  string `json:"name"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	a, _, ok := s.myTeamAlbum(w, r, u, req.Group, false)
	if !ok {
		return
	}
	if may, err := s.mayEditIn(r.Context(), u, a.FolderID); err != nil {
		writeError(w, http.StatusInternalServerError, "could not check the rights")
		return
	} else if !may {
		writeError(w, http.StatusForbidden, "you may not rename this shared album")
		return
	}
	a.Name = strings.TrimSpace(req.Name)
	if !validName(a.Name) {
		writeError(w, http.StatusBadRequest, "name must be 1 to 100 characters without control characters")
		return
	}
	if err := s.deps.Store.SaveTeamAlbum(r.Context(), a); err != nil {
		writeError(w, http.StatusInternalServerError, "could not save")
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"name": a.Name})
}

type teamAdminJSON struct {
	Group string `json:"group"`
	Name  string `json:"name"`
	Path  string `json:"path"`
	store.TeamRights
	// Rules are the members who have a choice of their own; Guests have been invited by a member.
	Rules  []teamPersonJSON `json:"rules"`
	Guests []teamPersonJSON `json:"guests"`
	// Shared is how many photos are in the history of the album and still there.
	Shared int `json:"shared"`
}

func (s *Server) teamAdminList(w http.ResponseWriter, r *http.Request, _ access.User) {
	all, err := s.deps.Store.TeamAlbums(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the shared albums")
		return
	}
	out := []teamAdminJSON{}
	for _, a := range all {
		f, err := s.deps.Store.Folder(r.Context(), a.FolderID)
		if err != nil {
			continue
		}
		lines, err := s.deps.Store.TeamSharesIn(r.Context(), a.FolderID)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not read the shared albums")
			return
		}
		rules, guests, err := s.teamPeople(r.Context(), a)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not read the shared albums")
			return
		}
		out = append(out, teamAdminJSON{Group: a.Group, Name: a.Name, Path: f.RootPath, TeamRights: a.TeamRights, Rules: rules, Guests: guests, Shared: len(lines)})
	}
	writeJSON(w, http.StatusOK, out)
}

// teamAdminSave gives a group its shared album: the shared folder at path is attached and belongs to the group.
func (s *Server) teamAdminSave(w http.ResponseWriter, r *http.Request, _ access.User) {
	var req struct {
		Group string `json:"group"`
		Path  string `json:"path"`
		store.TeamRights
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	group := strings.TrimSpace(req.Group)
	if !validName(group) || (s.deps.Directory != nil && !s.deps.Directory.Shareable(group)) {
		writeError(w, http.StatusBadRequest, "there is no such group")
		return
	}
	all, err := s.deps.Store.TeamAlbums(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the shared albums")
		return
	}
	a := store.TeamAlbum{Group: group, Name: group}
	at := slices.IndexFunc(all, func(x store.TeamAlbum) bool { return strings.EqualFold(x.Group, group) })
	if at >= 0 {
		a = all[at] // the folder and the name that are there stay
	} else {
		real, err := folders.Resolve(req.Path, s.cfg.AllowedRoots, s.cfg.DataDir)
		if err != nil {
			writeError(w, http.StatusBadRequest, unreadableMessage)
			return
		}
		f := store.Folder{ID: store.NewID(), Name: group, RootPath: real}
		switch err := s.deps.Store.AddFolder(r.Context(), f); {
		case errors.Is(err, store.ErrExists):
			writeError(w, http.StatusConflict, "this folder is already attached")
			return
		case err != nil:
			writeError(w, http.StatusInternalServerError, "could not attach the folder")
			return
		}
		a.FolderID = f.ID
		if s.deps.Scanner != nil {
			s.deps.Scanner.Queue(f.ID)
		}
	}
	old := a
	a.TeamRights = req.TeamRights
	if err := s.deps.Store.SaveTeamAlbum(r.Context(), a); err != nil {
		writeError(w, http.StatusInternalServerError, "could not save")
		return
	}
	if at >= 0 {
		if err := s.followGroup(r.Context(), old, a); err != nil {
			writeError(w, http.StatusInternalServerError, "could not save")
			return
		}
	}
	writeJSON(w, http.StatusOK, teamAdminJSON{Group: a.Group, Name: a.Name, Path: req.Path, TeamRights: a.TeamRights, Rules: []teamPersonJSON{}, Guests: []teamPersonJSON{}})
}

// teamAdminRemove stops a folder being a shared album. Its files stay.
func (s *Server) teamAdminRemove(w http.ResponseWriter, r *http.Request, _ access.User) {
	if err := s.deps.Store.DeleteTeamAlbum(r.Context(), r.URL.Query().Get("group")); err != nil {
		writeError(w, http.StatusInternalServerError, "could not save")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}
