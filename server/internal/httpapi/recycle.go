package httpapi

// What a user has deleted through PhotoPack and that still lies in a recycle bin: the user's own, in the
// user's folder, or for other shared folders the one of DSM. Both are called "#recycle". Each user sees, and can put back, only what that user deleted. It also takes the right to delete in the
// folder and to read the folder that a file came from; putting back takes the right to upload too.
//
// A user may turn on rules that empty the recycle bin of what that user deleted. Nothing is removed for a user who has not
// turned one on, and only files that the user deleted through PhotoPack are removed, for good.
// The user can also delete those files for good, one by one or all of them.

import (
	"context"
	"errors"
	"io/fs"
	"log"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/albums"
	"github.com/Vandmollevej/PhotoPack/server/internal/dsm"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
	"github.com/Vandmollevej/PhotoPack/server/internal/thumb"
)

const maxRecycled = 500

var shareRootPattern = regexp.MustCompile(`^(/volume[0-9]+/[^/]+)(/.*)?$`)

type recycledJSON struct {
	FolderID  string `json:"folder_id"`
	Path      string `json:"path"` // as it lay below the attached folder
	Name      string `json:"name"`
	DeletedAt string `json:"deleted_at"`
	TakenAt   string `json:"taken_at"`
}

type restoreRequest struct {
	Items []struct {
		FolderID string `json:"folder_id"`
		Path     string `json:"path"`
	} `json:"items"`
}

type purgeRequest struct {
	All   bool `json:"all"` // everything of the user's, instead of the items
	Items []struct {
		FolderID string `json:"folder_id"`
		Path     string `json:"path"`
	} `json:"items"`
}

type purgeResultJSON struct {
	Purged int                 `json:"purged"`
	Failed []restoreFailedJSON `json:"failed"`
}

type restoreFailedJSON struct {
	FolderID string `json:"folder_id"`
	Path     string `json:"path"`
	Error    string `json:"error"`
}

type restoreResultJSON struct {
	Restored int                 `json:"restored"`
	Failed   []restoreFailedJSON `json:"failed"`
}

func (s *Server) recycleRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /api/v1/recycle", s.withUser(s.recycleList))
	mux.HandleFunc("GET /api/v1/recycle/thumbnail", s.withUser(s.recycleThumbnail))
	mux.HandleFunc("POST /api/v1/recycle/restore", s.withUser(s.recycleRestore))
	mux.HandleFunc("POST /api/v1/recycle/purge", s.withUser(s.recyclePurge))
	mux.HandleFunc("GET /api/v1/recycle/size", s.withUser(s.recycleSize))
	mux.HandleFunc("GET /api/v1/recycle/rules", s.withUser(s.recycleRulesGet))
	mux.HandleFunc("PUT /api/v1/recycle/rules", s.withUser(s.recycleRulesPut))
}

// The choices of the rules, the same in the app and on the web page. 0 is off.
var (
	ruleDays      = []int{0, 30, 90, 180, 365}
	ruleGigabytes = []int{0, 1, 5, 10, 50}
	rulePhotos    = []int{0, 100, 500, 1000, 5000}
)

func (s *Server) recycleRulesGet(w http.ResponseWriter, r *http.Request, u access.User) {
	rules, err := s.deps.Store.RecycleRulesOf(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the settings")
		return
	}
	writeJSON(w, http.StatusOK, rules)
}

func (s *Server) recycleRulesPut(w http.ResponseWriter, r *http.Request, u access.User) {
	var rules store.RecycleRules
	if !decodeJSON(w, r, &rules) {
		return
	}
	if !slices.Contains(ruleDays, rules.Days) || !slices.Contains(ruleGigabytes, rules.Gigabytes) || !slices.Contains(rulePhotos, rules.Photos) {
		writeError(w, http.StatusBadRequest, "there is no such choice")
		return
	}
	if err := s.deps.Store.SaveRecycleRules(r.Context(), u.ID, rules); err != nil {
		writeError(w, http.StatusInternalServerError, "could not save the settings")
		return
	}
	select {
	case s.emptyNow <- struct{}{}:
	default:
	}
	writeJSON(w, http.StatusOK, rules)
}

// recycleSize says how much room what the user has deleted takes, for the warning of the phone.
func (s *Server) recycleSize(w http.ResponseWriter, r *http.Request, u access.User) {
	s.moveMu.Lock()
	files, _, err := s.binnedOf(r.Context(), u.ID)
	s.moveMu.Unlock()
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the recycle bin")
		return
	}
	var total int64
	for _, f := range files {
		total += f.bytes
	}
	writeJSON(w, http.StatusOK, map[string]int64{"bytes": total})
}

// EmptyRecycleBins applies the rules of the users now, every hour and when rules are saved, until ctx ends.
func (s *Server) EmptyRecycleBins(ctx context.Context) {
	if s.deps.Store == nil {
		return
	}
	tick := time.NewTicker(time.Hour)
	defer tick.Stop()
	for {
		if err := s.emptyByRules(ctx); err != nil && ctx.Err() == nil {
			log.Printf("recycle bin: could not be emptied: %v", err)
		}
		s.tellAllRooms(ctx)
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		case <-s.emptyNow:
		}
	}
}

// binned is a deleted file that lies in the recycle bin, with the room that it and the video of its Live Photo take.
type binned struct {
	item  store.Recycled
	bytes int64
}

// overRules returns what the rules remove, of files listed newest first. Each rule counts for itself: a file goes when one
// of them takes it, and the newest are the ones that stay within a number or a size.
func overRules(files []binned, rules store.RecycleRules, now time.Time) []binned {
	var out []binned
	var total int64
	limit := int64(rules.Gigabytes) << 30
	for i, f := range files {
		total += f.bytes
		old := rules.Days > 0 && f.item.DeletedAt.Before(now.AddDate(0, 0, -rules.Days))
		many := rules.Photos > 0 && i >= rules.Photos
		big := rules.Gigabytes > 0 && total > limit
		if old || many || big {
			out = append(out, f)
		}
	}
	return out
}

func (s *Server) emptyByRules(ctx context.Context) error {
	users, err := s.deps.Store.AllRecycleRules(ctx)
	if err != nil {
		return err
	}
	for userID, rules := range users {
		if err := s.emptyFor(ctx, userID, rules); err != nil {
			return err
		}
	}
	return nil
}

func (s *Server) emptyFor(ctx context.Context, userID string, rules store.RecycleRules) error {
	if !rules.On() {
		return nil
	}
	// A file is not removed while it is being put back.
	s.moveMu.Lock()
	defer s.moveMu.Unlock()
	files, folders, err := s.binnedOf(ctx, userID)
	if err != nil {
		return err
	}
	gone := 0
	defer func() {
		if gone > 0 {
			s.note(ctx, userID, store.Activity{Event: "The rules deleted a photo in the recycle bin|The rules deleted {n} photos in the recycle bin", Count: gone})
		}
	}()
	for _, b := range overRules(files, rules, s.now()) {
		if ctx.Err() != nil {
			return ctx.Err()
		}
		if why := s.purgeOne(ctx, folders[b.item.FolderID], b.item); why != "" {
			log.Printf("recycle bin: a file stays: %s", why)
		} else {
			gone++
		}
	}
	return nil
}

// binnedOf lists what of the user still lies in the recycle bins, newest first, and the folders it came from.
func (s *Server) binnedOf(ctx context.Context, userID string) ([]binned, map[string]store.Folder, error) {
	all, err := s.deps.Store.RecycledBy(ctx, userID)
	if err != nil {
		return nil, nil, err
	}
	folders := map[string]store.Folder{}
	var files []binned
	for _, r := range all {
		f, ok := folders[r.FolderID]
		if !ok {
			if f, err = s.deps.Store.Folder(ctx, r.FolderID); errors.Is(err, store.ErrNotFound) {
				continue
			} else if err != nil {
				return nil, nil, err
			}
			folders[r.FolderID] = f
		}
		if !s.inBin(f, r) {
			continue
		}
		b := binned{item: r, bytes: r.Size}
		if r.VideoPath != "" && fs.ValidPath(r.VideoPath) {
			if info, err := os.Lstat(filepath.Join(recycleRoot(s.deps.OwnShare, f.RootPath), filepath.FromSlash(r.VideoPath))); err == nil && info.Mode().IsRegular() {
				b.bytes += info.Size()
			}
		}
		files = append(files, b)
	}
	return files, folders, nil
}

// recycleRoot is where the deleted files of an attached folder lie. For a user's own folder in PhotoPack's own share that
// is the recycle bin in the folder of the user; elsewhere it is the one of DSM at the root of the shared folder. Both keep
// the folders below them.
func recycleRoot(share, root string) string {
	if own := dsm.OwnBin(share, root); own != "" {
		return filepath.FromSlash(own)
	}
	m := shareRootPattern.FindStringSubmatch(filepath.ToSlash(root))
	if m == nil {
		return filepath.Join(root, "#recycle")
	}
	return filepath.Join(filepath.FromSlash(m[1]), "#recycle", filepath.FromSlash(m[2]))
}

// deletionOf notes what is about to be deleted, while the file is still there to be measured. Nil when it cannot be.
func deletionOf(u access.User, f store.Folder, name, video string, taken time.Time) *store.Recycled {
	info, err := os.Lstat(filepath.Join(f.RootPath, filepath.FromSlash(name)))
	if err != nil {
		return nil
	}
	r := &store.Recycled{FolderID: f.ID, RelPath: name, VideoPath: video, UserID: u.ID, Size: info.Size(), MTime: info.ModTime().Unix()}
	if !taken.IsZero() {
		r.TakenAt = taken.Unix()
	}
	return r
}

func (s *Server) rememberDeleted(ctx context.Context, r *store.Recycled) {
	if r == nil {
		return
	}
	r.DeletedAt = s.now()
	if err := s.deps.Store.SaveRecycled(ctx, *r); err != nil {
		log.Printf("recycle bin: could not remember a deletion: %v", err)
	}
	s.binSizes.Clear()
	s.tellRoom(ctx, r.UserID)
}

// inBin says whether the file that was deleted still lies in the recycle bin.
func (s *Server) inBin(f store.Folder, r store.Recycled) bool {
	if !fs.ValidPath(r.RelPath) {
		return false
	}
	root, err := pathsafe.OpenRoot(recycleRoot(s.deps.OwnShare, f.RootPath))
	if err != nil {
		return false
	}
	defer root.Close()
	info, err := root.Lstat(r.RelPath)
	return err == nil && info.Mode().IsRegular() && info.Size() == r.Size && info.ModTime().Unix() == r.MTime
}

// ownDeleted returns what the user deleted, is still in the recycle bin and may still be seen by the user; at most
// limit of them, or all of them when limit is 0.
func (s *Server) ownDeleted(ctx context.Context, u access.User, limit int) ([]store.Recycled, map[string]store.Folder, map[string]access.Rights, error) {
	all, err := s.deps.Store.RecycledBy(ctx, u.ID)
	if err != nil {
		return nil, nil, nil, err
	}
	folders, rights := map[string]store.Folder{}, map[string]access.Rights{}
	var out []store.Recycled
	for _, r := range all {
		f, ok := folders[r.FolderID]
		if !ok {
			if f, err = s.deps.Store.Folder(ctx, r.FolderID); errors.Is(err, store.ErrNotFound) {
				continue
			} else if err != nil {
				return nil, nil, nil, err
			}
			got, err := s.deps.Access.Rights(ctx, u, access.FolderID(f.ID))
			if err != nil {
				return nil, nil, nil, err
			}
			folders[f.ID], rights[f.ID] = f, got
		}
		if !rights[f.ID].Read || !rights[f.ID].Delete || !s.inBin(f, r) {
			continue
		}
		if dir := path.Dir(r.RelPath); dir != "." {
			denied, err := access.Denied(ctx, s.deps.Access, u, access.FolderID(f.ID), []string{dir}, true)
			if err != nil {
				return nil, nil, nil, err
			}
			if len(denied) > 0 {
				continue
			}
		}
		if out = append(out, r); len(out) == limit {
			break
		}
	}
	return out, folders, rights, nil
}

func (s *Server) recycleList(w http.ResponseWriter, r *http.Request, u access.User) {
	own, _, _, err := s.ownDeleted(r.Context(), u, maxRecycled)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list the recycle bin")
		return
	}
	out := []recycledJSON{}
	for _, item := range own {
		taken := item.TakenAt
		if taken == 0 {
			taken = item.MTime
		}
		out = append(out, recycledJSON{FolderID: item.FolderID, Path: item.RelPath, Name: path.Base(item.RelPath),
			DeletedAt: item.DeletedAt.UTC().Format(time.RFC3339), TakenAt: time.Unix(taken, 0).UTC().Format(time.RFC3339)})
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": out})
}

// recycleRestore puts files that the user deleted back where they lay. A file that has taken the name since is kept,
// and the returning one gets a number after its name.
func (s *Server) recycleRestore(w http.ResponseWriter, r *http.Request, u access.User) {
	var req restoreRequest
	if !decodeBigJSON(w, r, &req) {
		return
	}
	if len(req.Items) == 0 || len(req.Items) > maxDeleted {
		writeError(w, http.StatusBadRequest, "items must name 1 to 500 files")
		return
	}
	s.moveMu.Lock()
	defer s.moveMu.Unlock()
	ctx := context.WithoutCancel(r.Context())
	own, folders, rights, err := s.ownDeleted(ctx, u, 0)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list the recycle bin")
		return
	}
	found := map[string]store.Recycled{}
	for _, item := range own {
		found[item.FolderID+"/"+item.RelPath] = item
	}
	result := restoreResultJSON{Failed: []restoreFailedJSON{}}
	for _, want := range req.Items {
		key := want.FolderID + "/" + want.Path
		item, ok := found[key]
		why := "not found"
		switch {
		case ok && !rights[item.FolderID].Upload:
			why = "not allowed"
		case ok:
			why = s.restoreOne(ctx, folders[item.FolderID], item)
		}
		if why != "" {
			result.Failed = append(result.Failed, restoreFailedJSON{FolderID: want.FolderID, Path: want.Path, Error: why})
			continue
		}
		delete(found, key)
		result.Restored++
	}
	writeJSON(w, http.StatusOK, result)
}

// recyclePurge deletes files that the user deleted for good. Nothing else in the recycle bin is touched.
func (s *Server) recyclePurge(w http.ResponseWriter, r *http.Request, u access.User) {
	var req purgeRequest
	if !decodeBigJSON(w, r, &req) {
		return
	}
	if !req.All && (len(req.Items) == 0 || len(req.Items) > maxDeleted) {
		writeError(w, http.StatusBadRequest, "items must name 1 to 500 files")
		return
	}
	s.moveMu.Lock()
	defer s.moveMu.Unlock()
	ctx := context.WithoutCancel(r.Context())
	own, folders, _, err := s.ownDeleted(ctx, u, 0)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list the recycle bin")
		return
	}
	result := purgeResultJSON{Failed: []restoreFailedJSON{}}
	purge := func(item store.Recycled) {
		if why := s.purgeOne(ctx, folders[item.FolderID], item); why != "" {
			result.Failed = append(result.Failed, restoreFailedJSON{FolderID: item.FolderID, Path: item.RelPath, Error: why})
			return
		}
		result.Purged++
	}
	if req.All {
		for _, item := range own {
			purge(item)
		}
	} else {
		found := map[string]store.Recycled{}
		for _, item := range own {
			found[item.FolderID+"/"+item.RelPath] = item
		}
		for _, want := range req.Items {
			key := want.FolderID + "/" + want.Path
			item, ok := found[key]
			if !ok {
				result.Failed = append(result.Failed, restoreFailedJSON{FolderID: want.FolderID, Path: want.Path, Error: "not found"})
				continue
			}
			delete(found, key)
			purge(item)
		}
	}
	writeJSON(w, http.StatusOK, result)
}

// purgeOne removes one file, and the video of its Live Photo, from the recycle bin and tells why it could not, or "".
func (s *Server) purgeOne(ctx context.Context, f store.Folder, item store.Recycled) string {
	root, err := pathsafe.OpenRoot(recycleRoot(s.deps.OwnShare, f.RootPath))
	if err != nil {
		return "could not delete"
	}
	defer root.Close()
	for _, name := range []string{item.RelPath, item.VideoPath} {
		if name == "" || !fs.ValidPath(name) {
			continue
		}
		err := root.Remove(name)
		switch {
		case errors.Is(err, fs.ErrPermission):
			return "no write access"
		case err != nil && !errors.Is(err, fs.ErrNotExist):
			log.Printf("recycle bin: could not delete a file: %v", err)
			return "could not delete"
		}
	}
	if err := s.deps.Store.ForgetRecycled(ctx, f.ID, item.RelPath); err != nil {
		log.Printf("recycle bin: could not forget a deletion: %v", err)
	}
	s.binSizes.Clear()
	return ""
}

// restoreOne moves one file, and the video of its Live Photo, back and tells why it could not, or "".
func (s *Server) restoreOne(ctx context.Context, f store.Folder, item store.Recycled) string {
	root, err := pathsafe.OpenRoot(f.RootPath)
	if err != nil {
		return "could not restore"
	}
	defer root.Close()
	// The folder that the file came from may have been removed since.
	dir := path.Dir(item.RelPath)
	if dir != "." {
		made := ""
		for _, part := range strings.Split(dir, "/") {
			made = path.Join(made, part)
			if err := root.Mkdir(made, 0o755); errors.Is(err, fs.ErrPermission) {
				return "no write access"
			} else if err != nil && !errors.Is(err, fs.ErrExist) {
				return "could not restore"
			}
		}
	}
	bin := recycleRoot(s.deps.OwnShare, f.RootPath)
	video := item.VideoPath
	if video != "" {
		if _, err := os.Lstat(filepath.Join(bin, filepath.FromSlash(video))); err != nil {
			video = ""
		}
	}
	moved, err := albums.Run(albums.Move{SourceRoot: bin, File: item.RelPath, Video: video, TargetRoot: f.RootPath, Dir: dir, ToRoot: true})
	switch {
	case errors.Is(err, albums.ErrNoAccess):
		return "no write access"
	case errors.Is(err, albums.ErrNotFound):
		return "not found"
	case err != nil:
		log.Printf("recycle bin: could not restore a file: %v", err)
		return "could not restore"
	}
	if err := s.deps.Store.ForgetRecycled(ctx, f.ID, item.RelPath); err != nil {
		log.Printf("recycle bin: could not forget a deletion: %v", err)
	}
	s.binSizes.Clear()
	s.indexUpload(ctx, f, root, moved.File)
	return ""
}

func (s *Server) recycleThumbnail(w http.ResponseWriter, r *http.Request, u access.User) {
	folderID, rel := r.URL.Query().Get("folder_id"), r.URL.Query().Get("path")
	own, folders, _, err := s.ownDeleted(r.Context(), u, 0)
	if err != nil || !slices.ContainsFunc(own, func(i store.Recycled) bool { return i.FolderID == folderID && i.RelPath == rel }) {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	f := folders[folderID]
	file, err := pathsafe.Open(recycleRoot(s.deps.OwnShare, f.RootPath), rel)
	if err != nil {
		fileError(w, err)
		return
	}
	defer file.Close()
	if info, err := file.Stat(); err != nil || !info.Mode().IsRegular() {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	s.thumbSem <- struct{}{}
	defer func() { <-s.thumbSem }()
	// size=large is the whole picture in its own shape, for the large view.
	options := thumb.Options{Size: thumbSizes["medium"], Fit: thumb.FitSquare}
	if r.URL.Query().Get("size") == "large" {
		options = thumb.Options{Size: thumbSizes["large"], Fit: thumb.FitOriginal}
	}
	data, err := renderRecycled(file, options)
	if err != nil {
		writeError(w, http.StatusUnsupportedMediaType, "there is no thumbnail for this file type yet")
		return
	}
	w.Header().Set("Content-Type", "image/jpeg")
	w.Header().Set("Cache-Control", "private, max-age=3600")
	_, _ = w.Write(data)
}

func renderRecycled(file *os.File, options thumb.Options) ([]byte, error) {
	return thumb.Render(file, 1, options)
}
