package httpapi

// The page Log under Settings, app and web: what the user has changed and can take back, whether it is kept, and how much
// of it. Undoing goes to the addresses of tagadmin.go and rename.go.

import (
	"net/http"
	"slices"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// logSizes are how many changes can be kept; 0 is all of them.
var logSizes = []int{100, 500, 1000, 0}

// maxLogLines is how many changes are shown when all are kept.
const maxLogLines = 1000

func (s *Server) ownLogRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /api/v1/log", s.withUser(s.ownLog))
	mux.HandleFunc("PUT /api/v1/log", s.withUser(s.setOwnLog))
	mux.HandleFunc("DELETE /api/v1/log", s.withUser(s.clearOwnLog))
}

type ownChangeJSON struct {
	ID      string   `json:"id"`
	Kind    string   `json:"kind"` // "tags" or "names"
	At      string   `json:"at"`
	User    string   `json:"user"`
	State   string   `json:"state"`
	From    []string `json:"from,omitempty"`
	To      string   `json:"to,omitempty"`
	Folder  string   `json:"folder,omitempty"`
	Changed int      `json:"changed"`
	Failed  int      `json:"failed"`
	Undo    string   `json:"undo,omitempty"` // the address below /api/v1/ that takes it back
}

func (s *Server) ownLog(w http.ResponseWriter, r *http.Request, u access.User) {
	ctx := r.Context()
	fail := func(err error) bool {
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not read the log")
		}
		return err != nil
	}
	set, err := s.deps.Store.LogSettings(ctx, u.Name)
	if fail(err) {
		return
	}
	list, err := s.deps.Store.OwnLog(ctx, u.Name, maxLogLines)
	if fail(err) {
		return
	}
	allowed, err := s.permission(ctx, u)
	if fail(err) {
		return
	}
	folders := map[string]bool{}
	if s.deps.Rename != nil {
		may, err := s.renameFolders(ctx, u)
		if fail(err) {
			return
		}
		for _, f := range may {
			folders[f.ID] = true
		}
	}
	names := map[string]string{}
	all, err := s.deps.Store.Folders(ctx)
	if fail(err) {
		return
	}
	for _, f := range all {
		names[f.ID] = f.Name
	}
	busy := slices.ContainsFunc(list, func(c store.OwnChange) bool {
		return c.State == store.TagRunRunning || c.State == store.TagRunUndoing
	})
	out := []ownChangeJSON{}
	for _, c := range list {
		x := ownChangeJSON{ID: c.ID, Kind: "tags", At: c.CreatedAt.Format(time.RFC3339), User: u.Name, State: c.State, From: c.From, To: c.To,
			Folder: names[c.FolderID], Changed: c.Changed, Failed: c.Failed}
		undo, may := "admin/tags/runs/", allowed.ManageTags && s.cfg.WriteFiles
		if c.Names {
			x.Kind = "names"
			undo, may = "rename/runs/", folders[c.FolderID]
		}
		// One that was stopped may have changed a file more than it has counted.
		if may && !busy && (c.State == store.TagRunStopped || (c.State == store.TagRunDone && c.Changed > 0)) {
			x.Undo = undo + c.ID + "/undo"
		}
		out = append(out, x)
	}
	writeJSON(w, http.StatusOK, map[string]any{"on": set.On, "size": set.Size, "items": out})
}

func (s *Server) setOwnLog(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		On   *bool `json:"on"`
		Size *int  `json:"size"`
	}
	if !decodeShareJSON(w, r, &req) {
		return
	}
	if req.Size != nil && !slices.Contains(logSizes, *req.Size) {
		writeError(w, http.StatusBadRequest, "size is 100, 500, 1000 or 0")
		return
	}
	set, err := s.deps.Store.LogSettings(r.Context(), u.Name)
	if err == nil {
		if req.On != nil {
			set.On = *req.On
		}
		if req.Size != nil {
			set.Size = *req.Size
		}
		err = s.deps.Store.SetLogSettings(r.Context(), u.Name, set)
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "it could not be done")
		return
	}
	writeJSON(w, http.StatusOK, set)
}

func (s *Server) clearOwnLog(w http.ResponseWriter, r *http.Request, u access.User) {
	if err := s.deps.Store.ClearLog(r.Context(), u.Name); err != nil {
		writeError(w, http.StatusInternalServerError, "it could not be done")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}
