package httpapi

// Bulk renaming of the files of a folder: the API and the window that DSM's web server shows at /photopack/rename.
// Who may rename: the administrators and whom they name, and only in a folder they may add files to in DSM.

import (
	"context"
	"crypto/sha256"
	_ "embed"
	"encoding/base64"
	"errors"
	"net/http"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/rename"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

//go:embed rename.html
var renamePageHTML string

//go:embed rename.css
var renamePageCSS string

//go:embed rename.js
var renamePageJS string

// renamePolicy allows the window its own style and script, and requests to this NAS only.
var renamePolicy = func() string {
	hash := func(s string) string {
		sum := sha256.Sum256([]byte(s))
		return "'sha256-" + base64.StdEncoding.EncodeToString(sum[:]) + "'"
	}
	return "default-src 'none'; connect-src 'self'; style-src " + hash(renamePageCSS) + "; script-src " + hash(inlineScript(renamePageJS)) +
		"; form-action 'none'; frame-ancestors 'none'; base-uri 'none'"
}()

// maxPreview is how many lines of a preview or of a log are sent; the numbers count them all.
const maxPreview = 500

func (s *Server) renameRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /rename", func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Content-Security-Policy", renamePolicy)
		w.Header().Set("Cache-Control", "no-store")
		_, _ = w.Write([]byte("<!doctype html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n" +
			"<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n<title>PhotoPack - Batch rename</title>\n<style>" +
			renamePageCSS + "</style>\n</head>\n<body>\n" + renamePageHTML + "<script>" + inlineScript(renamePageJS) + "</script>\n</body>\n</html>\n"))
	})
	mux.HandleFunc("GET /api/v1/rename", s.withRename(s.renameState))
	mux.HandleFunc("POST /api/v1/rename/preview", s.withRename(s.renamePreview))
	mux.HandleFunc("POST /api/v1/rename/apply", s.withRename(s.renameApply))
	mux.HandleFunc("GET /api/v1/rename/runs/{id}", s.withRename(s.renameLog))
	mux.HandleFunc("POST /api/v1/rename/runs/{id}/undo", s.withRename(s.renameUndo))
	mux.HandleFunc("DELETE /api/v1/rename/rules/{id}", s.withRename(s.renameRuleStop))
	mux.HandleFunc("PUT /api/v1/admin/rename", s.withRename(s.renameGrant))
}

func (s *Server) withRename(h userHandler) http.HandlerFunc {
	return s.withUser(func(w http.ResponseWriter, r *http.Request, u access.User) {
		if s.deps.Rename == nil {
			writeError(w, http.StatusServiceUnavailable, "renaming is not configured")
			return
		}
		h(w, r, u)
	})
}

// renameFolders returns the folders in which the user may rename.
func (s *Server) renameFolders(ctx context.Context, u access.User) ([]store.Folder, error) {
	if !u.Admin {
		grant, err := s.deps.Rename.Grant(ctx)
		if err != nil {
			return nil, err
		}
		if !grant.Granted(u.ID, u.Groups) {
			return nil, nil
		}
	}
	all, err := s.deps.Store.Folders(ctx)
	if err != nil {
		return nil, err
	}
	var out []store.Folder
	for _, f := range all {
		rights, err := s.deps.Access.Rights(ctx, u, access.FolderID(f.ID))
		if err != nil {
			return nil, err
		}
		edit, err := s.mayEditIn(ctx, u, f.ID)
		if err != nil {
			return nil, err
		}
		if rights.Read && rights.Upload && edit {
			out = append(out, f)
		}
	}
	return out, nil
}

// renameFolder finds a folder the user may rename in. On failure it has already answered.
func (s *Server) renameFolder(w http.ResponseWriter, r *http.Request, u access.User, id string) (store.Folder, bool) {
	list, err := s.renameFolders(r.Context(), u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not check the rights")
		return store.Folder{}, false
	}
	for _, f := range list {
		if f.ID == id {
			return f, true
		}
	}
	writeError(w, http.StatusForbidden, "you may not rename in this folder")
	return store.Folder{}, false
}

func writeRenameError(w http.ResponseWriter, err error) {
	switch {
	case errors.Is(err, rename.ErrOptions):
		writeError(w, http.StatusBadRequest, err.Error())
	case errors.Is(err, rename.ErrBusy), errors.Is(err, rename.ErrNotRead):
		writeError(w, http.StatusConflict, err.Error())
	default:
		writeError(w, http.StatusInternalServerError, "it could not be done")
	}
}

type renameFolderJSON struct {
	ID   string `json:"id"`
	Name string `json:"name"`
}

func (s *Server) renameState(w http.ResponseWriter, r *http.Request, u access.User) {
	folders, err := s.renameFolders(r.Context(), u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not check the rights")
		return
	}
	mine := map[string]bool{}
	list := []renameFolderJSON{}
	for _, f := range folders {
		mine[f.ID] = true
		list = append(list, renameFolderJSON{ID: f.ID, Name: f.Name})
	}
	runs, err := s.deps.Rename.Runs(r.Context())
	if err != nil {
		writeRenameError(w, err)
		return
	}
	rules, err := s.deps.Rename.Rules(r.Context())
	if err != nil {
		writeRenameError(w, err)
		return
	}
	shownRuns, shownRules := []rename.Run{}, []rename.Rule{}
	for _, x := range runs {
		if mine[x.FolderID] {
			shownRuns = append(shownRuns, x)
		}
	}
	for _, x := range rules {
		if mine[x.FolderID] {
			shownRules = append(shownRules, x)
		}
	}
	out := map[string]any{"folders": list, "runs": shownRuns, "rules": shownRules, "admin": u.Admin, "template": rename.DefaultTemplate}
	if u.Admin {
		grant, err := s.deps.Rename.Grant(r.Context())
		if err != nil {
			writeRenameError(w, err)
			return
		}
		out["grant"] = grant
	}
	writeJSON(w, http.StatusOK, out)
}

type renameRequest struct {
	FolderID string         `json:"folder_id"`
	Options  rename.Options `json:"options"`
	// Scope is "new" (only the files that come from now on) or "all" (those that are there, and those that come).
	Scope string `json:"scope"`
}

func (s *Server) renamePreview(w http.ResponseWriter, r *http.Request, u access.User) {
	var req renameRequest
	if !decodeShareJSON(w, r, &req) {
		return
	}
	f, ok := s.renameFolder(w, r, u, req.FolderID)
	if !ok {
		return
	}
	changes, skipped, unchanged, err := s.deps.Rename.Preview(r.Context(), f, req.Options)
	if err != nil {
		writeRenameError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"total": len(changes), "changes": first(changes), "skipped_total": len(skipped), "skipped": first(skipped), "unchanged": unchanged,
	})
}

func first[T any](list []T) []T {
	if len(list) > maxPreview {
		return list[:maxPreview]
	}
	if list == nil {
		return []T{}
	}
	return list
}

func (s *Server) renameApply(w http.ResponseWriter, r *http.Request, u access.User) {
	var req renameRequest
	if !decodeShareJSON(w, r, &req) {
		return
	}
	if req.Scope != "new" && req.Scope != "all" {
		writeError(w, http.StatusBadRequest, "choose new files or all files")
		return
	}
	f, ok := s.renameFolder(w, r, u, req.FolderID)
	if !ok {
		return
	}
	runID := ""
	if req.Scope == "all" {
		id, err := s.deps.Rename.Start(r.Context(), f, u.Name, req.Options)
		if err != nil {
			writeRenameError(w, err)
			return
		}
		runID = id
	}
	// Both choices rename the files that come from now on.
	if err := s.deps.Rename.SetRule(r.Context(), f.ID, u.Name, req.Options); err != nil {
		writeRenameError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"run_id": runID})
}

// renameRun finds a run in a folder the user may rename in. On failure it has already answered.
func (s *Server) renameRun(w http.ResponseWriter, r *http.Request, u access.User) (rename.Run, store.Folder, bool) {
	run, err := s.deps.Rename.Run(r.Context(), r.PathValue("id"))
	if errors.Is(err, store.ErrNotFound) {
		writeError(w, http.StatusNotFound, "not found")
		return rename.Run{}, store.Folder{}, false
	}
	if err != nil {
		writeRenameError(w, err)
		return rename.Run{}, store.Folder{}, false
	}
	f, ok := s.renameFolder(w, r, u, run.FolderID)
	return run, f, ok
}

func (s *Server) renameLog(w http.ResponseWriter, r *http.Request, u access.User) {
	run, _, ok := s.renameRun(w, r, u)
	if !ok {
		return
	}
	items, err := s.deps.Rename.Items(r.Context(), run.ID)
	if err != nil {
		writeRenameError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"total": len(items), "items": first(items)})
}

func (s *Server) renameUndo(w http.ResponseWriter, r *http.Request, u access.User) {
	var none struct{}
	if !decodeShareJSON(w, r, &none) {
		return
	}
	run, f, ok := s.renameRun(w, r, u)
	if !ok {
		return
	}
	// The rule would give the files their new names again.
	if err := s.deps.Rename.DeleteRule(r.Context(), f.ID); err != nil {
		writeRenameError(w, err)
		return
	}
	if err := s.deps.Rename.Undo(r.Context(), f, run.ID); err != nil {
		writeRenameError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"run_id": run.ID})
}

func (s *Server) renameRuleStop(w http.ResponseWriter, r *http.Request, u access.User) {
	f, ok := s.renameFolder(w, r, u, r.PathValue("id"))
	if !ok {
		return
	}
	if err := s.deps.Rename.DeleteRule(r.Context(), f.ID); err != nil {
		writeRenameError(w, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) renameGrant(w http.ResponseWriter, r *http.Request, u access.User) {
	if !requireAdmin(w, u) {
		return
	}
	var g rename.Grant
	if !decodeShareJSON(w, r, &g) {
		return
	}
	if len(g.Users) > maxShareUsers || len(g.Groups) > maxShareUsers {
		writeError(w, http.StatusBadRequest, "too many names")
		return
	}
	if err := s.deps.Rename.SetGrant(r.Context(), g); err != nil {
		writeRenameError(w, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}
