package httpapi

// The tags of all photos, for the administrators and those who may manage tags: the API and the window that DSM's web server shows at /photopack/tags.
// Tags can be merged, renamed and deleted. Each is written into the files, one file at a time, and logged so that it can be
// undone.

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	_ "embed"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"log"
	"net/http"
	"path"
	"slices"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/exif"
	"github.com/Vandmollevej/PhotoPack/server/internal/filewrite"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

//go:embed tags.html
var tagsPageHTML string

//go:embed tags.js
var tagsPageJS string

// The window looks like the one for renaming; the photos of a tag are shown as on the page of a link.
var tagsPageCSS = renamePageCSS +
	".grid{display:grid;grid-template-columns:repeat(3,1fr);gap:4px}\n" +
	".frame{display:flex;align-items:center;justify-content:center;aspect-ratio:1;background:#E0D0C0;overflow:hidden;overflow-wrap:anywhere}\n" +
	".frame img{width:100%;height:100%;object-fit:cover}\n"

var tagsPolicy = func() string {
	hash := func(s string) string {
		sum := sha256.Sum256([]byte(s))
		return "'sha256-" + base64.StdEncoding.EncodeToString(sum[:]) + "'"
	}
	return "default-src 'none'; connect-src 'self'; img-src blob:; style-src " + hash(tagsPageCSS) + "; script-src " + hash(inlineScript(tagsPageJS)) +
		"; form-action 'none'; frame-ancestors 'none'; base-uri 'none'"
}()

// maxMergedTags is how many tags can be changed at once.
const maxMergedTags = 100

func (s *Server) tagAdminRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /tags", func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Content-Security-Policy", tagsPolicy)
		w.Header().Set("Cache-Control", "no-store")
		_, _ = w.Write([]byte("<!doctype html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n" +
			"<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n<title>PhotoPack - Tags</title>\n<style>" +
			tagsPageCSS + "</style>\n</head>\n<body>\n" + tagsPageHTML + "<script>" + inlineScript(tagsPageJS) + "</script>\n</body>\n</html>\n"))
	})
	admin := func(h userHandler) http.HandlerFunc {
		return s.withUser(func(w http.ResponseWriter, r *http.Request, u access.User) {
			allowed, err := s.permission(r.Context(), u)
			if err != nil {
				writeError(w, http.StatusInternalServerError, "could not check the rights")
				return
			}
			if !allowed.ManageTags {
				writeError(w, http.StatusForbidden, "you may not manage tags")
				return
			}
			h(w, r, u)
		})
	}
	mux.HandleFunc("GET /api/v1/admin/tags", admin(s.tagState))
	mux.HandleFunc("POST /api/v1/admin/tags/new", admin(s.newTag))
	mux.HandleFunc("POST /api/v1/admin/tags/change", admin(s.changeTags))
	mux.HandleFunc("GET /api/v1/admin/tags/runs/{id}", admin(s.tagLog))
	mux.HandleFunc("POST /api/v1/admin/tags/runs/{id}/undo", admin(s.undoTags))
}

func (s *Server) visibleFolderIDs(r *http.Request, u access.User) ([]string, error) {
	visible, err := s.visibleFolders(r, u)
	if err != nil {
		return nil, err
	}
	ids := make([]string, len(visible))
	for i, f := range visible {
		ids[i] = f.ID
	}
	return ids, nil
}

func (s *Server) tagState(w http.ResponseWriter, r *http.Request, u access.User) {
	ids, err := s.visibleFolderIDs(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	// The runs before the tags: who sees that a run is over stops asking, and must have the tags as the run left them.
	runs, err := s.deps.Store.TagRuns(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the log")
		return
	}
	tags, err := s.deps.Store.Tags(r.Context(), ids)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list tags")
		return
	}
	out, err := s.categorizedTags(r.Context(), ids, tags)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list tags")
		return
	}
	// The log names files; who is not an administrator sees only their own changes.
	runs = slices.DeleteFunc(runs, func(run store.TagRun) bool { return !ownRun(u, run) })
	set, err := s.deps.Store.LogSettings(r.Context(), u.Name)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the log")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"tags": out, "runs": runs, "log": set.On, "write_files": s.cfg.WriteFiles})
}

// The main categories a tag can have, each by the name of its icon.
var tagCategories = []string{"location_on", "beach_access", "celebration", "person"}

const personCategory = "person"

type adminTagJSON struct {
	tagJSON
	Category string `json:"category,omitempty"`
	// Made says that the tag was made without a photo, so that it can be deleted also when no photo has it.
	Made  bool            `json:"made,omitempty"`
	Place *store.TagPlace `json:"place,omitempty"`
}

// names are the names of the people that the folders have; none when faces are not set up.
func (s *Server) names(ctx context.Context, folders []string) ([]string, error) {
	if s.deps.People == nil {
		return nil, nil
	}
	people, err := s.deps.People.Names(ctx, folders)
	if err != nil {
		return nil, err
	}
	out := make([]string, len(people))
	for i, p := range people {
		out[i] = p.Name
	}
	return out, nil
}

// categorizedTags is every tag with its category and place, and with them the tags and names made in PhotoPack that no file
// has as a tag. A name is a person unless it has been given another category.
func (s *Server) categorizedTags(ctx context.Context, folders []string, tags []store.TagCount) ([]adminTagJSON, error) {
	categories, err := s.deps.Store.TagCategories(ctx)
	if err != nil {
		return nil, err
	}
	names, err := s.names(ctx, folders)
	if err != nil {
		return nil, err
	}
	places, err := s.deps.Store.TagPlaces(ctx)
	if err != nil {
		return nil, err
	}
	created, err := s.deps.Store.TagsMade(ctx)
	if err != nil {
		return nil, err
	}
	made := map[string]bool{}
	for _, n := range created {
		made[strings.ToLower(n)] = true
	}
	seen := map[string]bool{}
	person := map[string]bool{}
	for _, n := range names {
		person[strings.ToLower(n)] = true
	}
	out := []adminTagJSON{}
	add := func(name string, count int) {
		key := strings.ToLower(name)
		category := categories[key]
		if category == "" && person[key] {
			category = personCategory
		}
		seen[key] = true
		t := adminTagJSON{tagJSON: tagJSON{name, count}, Category: category, Made: made[key]}
		if p, ok := places[key]; ok && category == placeCategory {
			t.Place = &p
		}
		out = append(out, t)
	}
	for _, t := range tags {
		add(t.Name, t.Count)
	}
	for _, n := range append(created, names...) {
		if !seen[strings.ToLower(n)] {
			add(n, 0)
		}
	}
	slices.SortStableFunc(out, func(a, b adminTagJSON) int { return strings.Compare(strings.ToLower(a.Name), strings.ToLower(b.Name)) })
	return out, nil
}

// mergedTags returns have with the tags of from replaced by to ("" for none). A list without any of them stays as it is.
func mergedTags(have, from []string, to string) []string {
	among := func(t string) bool {
		return slices.ContainsFunc(from, func(f string) bool { return strings.EqualFold(f, t) })
	}
	if !slices.ContainsFunc(have, among) {
		return have
	}
	out := []string{}
	for _, t := range have {
		if !among(t) && !strings.EqualFold(t, to) {
			out = append(out, t)
		}
	}
	if to != "" {
		out = append(out, to)
	}
	return out
}

func hadTag(have []string, tag string) bool {
	return slices.ContainsFunc(have, func(t string) bool { return strings.EqualFold(t, tag) })
}

// checkTagRights says for each photo of the items why the user may not change it, if so.
func (s *Server) checkTagRights(r *http.Request, u access.User, items []store.TagItem) error {
	check := &changeCheck{s: s, r: r, u: u, byFolder: map[string]error{}}
	for i := range items {
		why, err := check.check(items[i].PhotoID)
		if err != nil {
			return err
		}
		if why != "" {
			items[i].State, items[i].Error = store.TagItemFailed, why
		}
	}
	return nil
}

// changeTags merges, renames or deletes tags: the tags in "from" become "to", and are taken away when "to" is empty. The
// files are written in the background; the answer names the run. "category" is the main category "to" gets; when it is
// "person", names made in PhotoPack are renamed and become one too. Without a change of the name no file is written.
func (s *Server) changeTags(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		From     []string `json:"from"`
		To       string   `json:"to"`
		Category string   `json:"category"`
		// Place is where "to" is, when it is a place; without it "to" keeps the location it has or gets that of "from".
		Place *store.TagPlace `json:"place"`
	}
	if !decodeBigJSON(w, r, &req) {
		return
	}
	req.To = strings.TrimSpace(req.To)
	if len(req.From) == 0 || len(req.From) > maxMergedTags || slices.ContainsFunc(req.From, func(t string) bool { return !validTag(t) }) {
		writeError(w, http.StatusBadRequest, "choose 1 to 100 tags")
		return
	}
	if req.To != "" && !validTag(req.To) {
		writeError(w, http.StatusBadRequest, "a tag is 1 to 64 characters without control characters")
		return
	}
	if req.Category != "" && !slices.Contains(tagCategories, req.Category) {
		writeError(w, http.StatusBadRequest, "there is no such category")
		return
	}
	if req.Place != nil && (req.To == "" || req.Category != placeCategory || !validTagPlace(req.Place)) {
		writeError(w, http.StatusBadRequest, "only a place has a location: a position and a radius of 10 m to 100 km")
		return
	}
	folders, err := s.visibleFolderIDs(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	// Only a category is given when the one tag keeps its name.
	rename := req.To == "" || len(req.From) > 1 || req.From[0] != req.To
	var ids []string
	if rename {
		if ids, err = s.deps.Store.Tagged(r.Context(), folders, req.From); err != nil {
			writeError(w, http.StatusInternalServerError, "could not list photos")
			return
		}
	}
	names, err := s.names(r.Context(), folders)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list people")
		return
	}
	named := slices.ContainsFunc(req.From, func(f string) bool {
		return slices.ContainsFunc(names, func(n string) bool { return strings.EqualFold(f, n) })
	})
	join := rename && req.To != "" && named && (req.Category == "" || req.Category == personCategory)
	anyMade := false
	for _, f := range req.From {
		made, err := s.isMade(r.Context(), f)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not list tags")
			return
		}
		anyMade = anyMade || made
	}
	if rename && len(ids) == 0 && !join && !anyMade {
		writeError(w, http.StatusNotFound, "no photo has these tags")
		return
	}
	if len(ids) > 0 && !s.cfg.WriteFiles {
		writeError(w, http.StatusConflict, "writing into the files is switched off")
		return
	}
	if !s.tagMu.TryLock() {
		writeError(w, http.StatusConflict, "another change of tags is running")
		return
	}
	started := false
	defer func() {
		if !started {
			s.tagMu.Unlock()
		}
	}()
	if join {
		if err := s.deps.People.JoinNames(r.Context(), folders, u.ID, req.From, req.To); err != nil {
			peopleError(w, err)
			return
		}
	}
	if err := s.categorize(r.Context(), req.From, req.To, req.Category); err != nil {
		writeError(w, http.StatusInternalServerError, "could not save the category")
		return
	}
	if req.To != "" {
		if err := s.movePlace(r.Context(), req.From, req.To, req.Place); err != nil {
			writeError(w, http.StatusInternalServerError, "could not save the location")
			return
		}
	}
	if rename {
		if err := s.moveMade(r.Context(), req.From, req.To); err != nil {
			writeError(w, http.StatusInternalServerError, "could not save the tag")
			return
		}
	}
	if len(ids) == 0 {
		writeJSON(w, http.StatusOK, map[string]string{"run_id": ""})
		return
	}
	items := make([]store.TagItem, len(ids))
	for i, id := range ids {
		p, err := s.deps.Store.PhotoByID(r.Context(), id)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not list photos")
			return
		}
		items[i] = store.TagItem{PhotoID: id, Name: path.Base(p.RelPath), State: store.TagItemPending}
	}
	if err := s.checkTagRights(r, u, items); err != nil {
		writeError(w, http.StatusInternalServerError, "could not check the rights")
		return
	}
	var b [12]byte
	if _, err := rand.Read(b[:]); err != nil {
		writeError(w, http.StatusInternalServerError, "it could not be done")
		return
	}
	run := store.TagRun{ID: hex.EncodeToString(b[:]), User: u.Name, CreatedAt: s.now(), From: req.From, To: req.To, State: store.TagRunRunning}
	if err := s.deps.Store.AddTagRun(r.Context(), run, items); err != nil {
		writeError(w, http.StatusInternalServerError, "it could not be done")
		return
	}
	started = true
	s.runTags(r.Context(), run.ID, store.TagRunDone, items, func(ctx context.Context, it store.TagItem) store.TagItem {
		if it.State != store.TagItemPending {
			return it
		}
		it = s.writeTagItem(ctx, run.ID, it, func(have []string) ([]string, error) {
			return mergedTags(have, run.From, run.To), nil
		})
		// Tags that are merged into a place give their photos its tag, and so its location.
		if it.State == store.TagItemDone && len(run.From) > 1 && run.To != "" && !hadTag(it.Before, run.To) {
			s.locateTagged(ctx, u, []string{it.PhotoID}, []string{run.To}, true)
		}
		return it
	})
	writeJSON(w, http.StatusOK, map[string]string{"run_id": run.ID})
}

// categorize moves the category from the tags of from to to, which gets category when one is chosen.
func (s *Server) categorize(ctx context.Context, from []string, to, category string) error {
	if to == "" {
		return nil
	}
	have, err := s.deps.Store.TagCategories(ctx)
	if err != nil {
		return err
	}
	if category == "" {
		category = have[strings.ToLower(to)]
	}
	for _, f := range from {
		if category == "" {
			category = have[strings.ToLower(f)]
		}
		if !strings.EqualFold(f, to) {
			if err := s.deps.Store.SetTagCategory(ctx, f, ""); err != nil {
				return err
			}
		}
	}
	if category == "" {
		return nil
	}
	return s.deps.Store.SetTagCategory(ctx, to, category)
}

// runTags handles the items one at a time, in the background and while no folder is being read. The caller holds tagMu;
// it is given back when the run is over.
func (s *Server) runTags(ctx context.Context, runID, end string, items []store.TagItem, one func(context.Context, store.TagItem) store.TagItem) {
	// The run goes on when the window is closed.
	ctx = context.WithoutCancel(ctx)
	s.tagJobs.Add(1)
	go func() {
		defer s.tagJobs.Done()
		defer s.tagMu.Unlock()
		work := func() {
			for _, it := range items {
				it = one(ctx, it)
				if err := s.deps.Store.SaveTagItem(ctx, runID, it); err != nil {
					log.Printf("tags: keeping the log: %v", err)
				}
			}
		}
		if ex, ok := s.deps.Scanner.(interface {
			Exclusive(context.Context, func()) error
		}); ok {
			if err := ex.Exclusive(ctx, work); err != nil {
				log.Printf("tags: %v", err)
				end = store.TagRunStopped
			}
		} else {
			work()
		}
		if err := s.deps.Store.SetTagRunState(ctx, runID, end); err != nil {
			log.Printf("tags: %v", err)
		}
	}()
}

var errNotLogged = errors.New("the log cannot be written")

// writeTagItem changes the tags in the file of one photo. What the file has is kept in the log before it is written.
func (s *Server) writeTagItem(ctx context.Context, runID string, it store.TagItem, edit func([]string) ([]string, error)) store.TagItem {
	fail := func(why string) store.TagItem {
		it.State, it.Error = store.TagItemFailed, why
		return it
	}
	p, err := s.deps.Store.PhotoByID(ctx, it.PhotoID)
	if err != nil {
		return fail("not found")
	}
	if p.Media == "video" {
		return fail(notWritten(filewrite.ErrNotSupported))
	}
	root, rel, err := s.fileOf(ctx, map[string]store.Folder{}, it.PhotoID)
	if err != nil {
		return fail("could not write")
	}
	same := false
	err = filewrite.EditKeywords(root, rel, func(have []string) ([]string, error) {
		want, err := edit(have)
		if err != nil {
			return nil, err
		}
		if same = exif.SameKeywords(have, want); same {
			return have, nil
		}
		it.Before, it.After, it.State, it.Error = have, want, store.TagItemWriting, ""
		if s.deps.Store.SaveTagItem(ctx, runID, it) != nil {
			return nil, errNotLogged
		}
		return want, nil
	})
	if err != nil {
		return fail(notWritten(err))
	}
	// Also a file that stays as it is may have other tags than the index thinks.
	if err := s.readAgain(ctx, p, root, rel); err != nil {
		log.Printf("tags: reading a file again: %v", err)
	}
	it.State, it.Error = store.TagItemDone, ""
	if same {
		it.State = store.TagItemSame
	}
	return it
}

// ownRun says whether the user may see and undo a run.
func ownRun(u access.User, run store.TagRun) bool { return u.Admin || run.User == u.Name }

// tagRun finds a run that the user may see. On failure it has already answered.
func (s *Server) tagRun(w http.ResponseWriter, r *http.Request, u access.User) (store.TagRun, []store.TagItem, bool) {
	run, err := s.deps.Store.TagRunByID(r.Context(), r.PathValue("id"))
	if errors.Is(err, store.ErrNotFound) || (err == nil && !ownRun(u, run)) {
		writeError(w, http.StatusNotFound, "not found")
		return run, nil, false
	}
	var items []store.TagItem
	if err == nil {
		items, err = s.deps.Store.TagItems(r.Context(), run.ID)
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the log")
		return run, nil, false
	}
	return run, items, true
}

type tagItemJSON struct {
	Name  string `json:"name"`
	State string `json:"state"`
	Error string `json:"error,omitempty"`
}

// tagLog lists the photos of a run, those that failed first.
func (s *Server) tagLog(w http.ResponseWriter, r *http.Request, u access.User) {
	_, items, ok := s.tagRun(w, r, u)
	if !ok {
		return
	}
	out := make([]tagItemJSON, len(items))
	for i, it := range items {
		out[i] = tagItemJSON{it.Name, it.State, it.Error}
	}
	slices.SortStableFunc(out, func(a, b tagItemJSON) int {
		rank := func(x tagItemJSON) int {
			if x.Error != "" {
				return 0
			}
			return 1
		}
		return rank(a) - rank(b)
	})
	writeJSON(w, http.StatusOK, map[string]any{"total": len(out), "items": first(out)})
}

// undoTags gives the files of a run the tags that they had. A file whose tags were changed since is left alone.
func (s *Server) undoTags(w http.ResponseWriter, r *http.Request, u access.User) {
	var none struct{}
	if !decodeShareJSON(w, r, &none) {
		return
	}
	if !s.cfg.WriteFiles {
		writeError(w, http.StatusConflict, "writing into the files is switched off")
		return
	}
	if !s.tagMu.TryLock() {
		writeError(w, http.StatusConflict, "another change of tags is running")
		return
	}
	started := false
	defer func() {
		if !started {
			s.tagMu.Unlock()
		}
	}()
	run, all, ok := s.tagRun(w, r, u)
	if !ok {
		return
	}
	var items []store.TagItem
	for _, it := range all {
		// A file that an earlier undo could not give back is tried again.
		if it.State == store.TagItemDone || it.State == store.TagItemWriting || (it.State == store.TagItemFailed && it.Before != nil) {
			items = append(items, it)
		}
	}
	if len(items) == 0 {
		writeError(w, http.StatusConflict, "there is nothing to undo")
		return
	}
	check := &changeCheck{s: s, r: r, u: u, byFolder: map[string]error{}}
	refused := map[string]string{}
	for _, it := range items {
		why, err := check.check(it.PhotoID)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not check the rights")
			return
		}
		if why != "" {
			refused[it.PhotoID] = why
		}
	}
	if err := s.deps.Store.SetTagRunState(r.Context(), run.ID, store.TagRunUndoing); err != nil {
		writeError(w, http.StatusInternalServerError, "it could not be done")
		return
	}
	// A tag that was renamed gets back its category and its place with its name.
	if len(run.From) == 1 && run.To != "" {
		if err := s.nameBack(r.Context(), run.From[0], run.To); err != nil {
			log.Printf("tags: giving a tag back what it had: %v", err)
		}
	}
	started = true
	s.runTags(r.Context(), run.ID, store.TagRunUndone, items, func(ctx context.Context, it store.TagItem) store.TagItem {
		before, after := it.Before, it.After
		if why := refused[it.PhotoID]; why != "" {
			it.State, it.Error = store.TagItemFailed, why
			return it
		}
		done := s.writeTagItem(ctx, run.ID, it, func(have []string) ([]string, error) {
			if exif.SameKeywords(have, before) {
				return have, nil
			}
			if !exif.SameKeywords(have, after) {
				return nil, filewrite.ErrChanged
			}
			return before, nil
		})
		// The log keeps what the change was, not what the undo did.
		done.Before, done.After = before, after
		if done.State != store.TagItemFailed {
			done.State = store.TagItemUndone
		}
		return done
	})
	writeJSON(w, http.StatusOK, map[string]string{"run_id": run.ID})
}
