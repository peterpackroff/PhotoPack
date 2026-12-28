package httpapi

// What lies in the recycle bin of the shared folders (DSM's "#recycle"), for looking at. PhotoPack changes nothing
// there. Who may see it in a folder: whoever may delete in it, and may read the folder that a file came from.

import (
	"context"
	"io/fs"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
	"github.com/Vandmollevej/PhotoPack/server/internal/thumb"
)

const maxRecycled = 500

var shareRootPattern = regexp.MustCompile(`^(/volume[0-9]+/[^/]+)(/.*)?$`)

var recycledTypes = []string{".jpg", ".jpeg", ".png", ".gif", ".heic", ".heif", ".tif", ".tiff", ".webp", ".mp4", ".mov"}

type recycledJSON struct {
	FolderID  string `json:"folder_id"`
	Path      string `json:"path"` // as it lay below the attached folder
	Name      string `json:"name"`
	DeletedAt string `json:"deleted_at"`
}

func (s *Server) recycleRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /api/v1/recycle", s.withUser(s.recycleList))
	mux.HandleFunc("GET /api/v1/recycle/thumbnail", s.withUser(s.recycleThumbnail))
}

// recycleRoot is where the deleted files of an attached folder lie: the recycle bin is at the root of the shared
// folder, and keeps the folders below it.
func recycleRoot(root string) string {
	m := shareRootPattern.FindStringSubmatch(filepath.ToSlash(root))
	if m == nil {
		return filepath.Join(root, "#recycle")
	}
	return filepath.Join(filepath.FromSlash(m[1]), "#recycle", filepath.FromSlash(m[2]))
}

// deletedReadable says which of the folders, that files were deleted from, the user may not read.
func (s *Server) deletedDenied(ctx context.Context, u access.User, folderID string, dirs []string) ([]string, error) {
	return access.Denied(ctx, s.deps.Access, u, access.FolderID(folderID), dirs, true)
}

func (s *Server) recycleList(w http.ResponseWriter, r *http.Request, u access.User) {
	all, err := s.deps.Store.Folders(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	out := []recycledJSON{}
	for _, f := range all {
		rights, err := s.deps.Access.Rights(r.Context(), u, access.FolderID(f.ID))
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not check the rights")
			return
		}
		if !rights.Read || !rights.Delete {
			continue
		}
		found, dirs := recycled(f)
		denied, err := s.deletedDenied(r.Context(), u, f.ID, dirs)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not check the rights")
			return
		}
		for _, item := range found {
			if !underAny(path.Dir(item.Path), denied) {
				out = append(out, item)
			}
		}
	}
	slices.SortFunc(out, func(a, b recycledJSON) int { return strings.Compare(b.DeletedAt, a.DeletedAt) })
	if len(out) > maxRecycled {
		out = out[:maxRecycled]
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": out})
}

func underAny(dir string, denied []string) bool {
	for _, d := range denied {
		if dir == d || strings.HasPrefix(dir, d+"/") {
			return true
		}
	}
	return false
}

// recycled reads the photos and videos in the recycle bin of a folder, and the folders that they came from.
func recycled(f store.Folder) (items []recycledJSON, dirs []string) {
	root := recycleRoot(f.RootPath)
	seen := map[string]bool{}
	_ = filepath.WalkDir(root, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return nil // what cannot be read is not shown
		}
		if d.IsDir() {
			if p != root && (strings.HasPrefix(d.Name(), "@") || strings.HasPrefix(d.Name(), ".")) {
				return fs.SkipDir
			}
			return nil
		}
		if !d.Type().IsRegular() || !slices.Contains(recycledTypes, strings.ToLower(path.Ext(d.Name()))) {
			return nil
		}
		info, err := d.Info()
		if err != nil {
			return nil
		}
		rel, err := filepath.Rel(root, p)
		if err != nil {
			return nil
		}
		rel = filepath.ToSlash(rel)
		if dir := path.Dir(rel); dir != "." && !seen[dir] {
			seen[dir] = true
			dirs = append(dirs, dir)
		}
		items = append(items, recycledJSON{FolderID: f.ID, Path: rel, Name: d.Name(), DeletedAt: info.ModTime().UTC().Format(time.RFC3339)})
		return nil
	})
	return items, dirs
}

func (s *Server) recycleThumbnail(w http.ResponseWriter, r *http.Request, u access.User) {
	folderID, rel := r.URL.Query().Get("folder_id"), r.URL.Query().Get("path")
	f, err := s.deps.Store.Folder(r.Context(), folderID)
	if err != nil {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	rights, err := s.deps.Access.Rights(r.Context(), u, access.FolderID(f.ID))
	if err != nil || !rights.Read || !rights.Delete {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	if dir := path.Dir(rel); dir != "." {
		denied, err := s.deletedDenied(r.Context(), u, f.ID, []string{dir})
		if err != nil || len(denied) > 0 {
			writeError(w, http.StatusNotFound, "not found")
			return
		}
	}
	file, err := pathsafe.Open(recycleRoot(f.RootPath), rel)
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
	data, err := renderRecycled(file)
	if err != nil {
		writeError(w, http.StatusUnsupportedMediaType, "there is no thumbnail for this file type yet")
		return
	}
	w.Header().Set("Content-Type", "image/jpeg")
	w.Header().Set("Cache-Control", "private, max-age=3600")
	_, _ = w.Write(data)
}

func renderRecycled(file *os.File) ([]byte, error) {
	return thumb.Render(file, 1, thumb.Options{Size: thumbSizes["medium"], Fit: thumb.FitSquare})
}
