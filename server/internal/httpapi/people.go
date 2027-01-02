package httpapi

import (
	"context"
	"encoding/json"
	"errors"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"net/http"
	"os"
	"strconv"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
	"github.com/Vandmollevej/PhotoPack/server/internal/modelfetch"
	"github.com/Vandmollevej/PhotoPack/server/internal/people"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// FaceJob is the background job that reads the photos for faces. *people.Analyzer is one.
type FaceJob interface {
	State(ctx context.Context) people.State
	Progress() map[string]people.Progress
	Kick()
}

// ModelFetcher gets the face models onto the NAS the first time face recognition is switched on (the package does not carry
// them). *modelfetch.Manager is one.
type ModelFetcher interface {
	Status() modelfetch.Status
	// Start fetches what is missing, in the background. It does nothing when the models are ready or are being fetched.
	Start()
}

// modelsJSON is how far the face models are. The app shows it while they are fetched.
type modelsJSON struct {
	State string `json:"state"` // ready, missing, downloading or failed
	Done  int64  `json:"done"`  // bytes that are here
	Total int64  `json:"total"` // bytes of both files
	Error string `json:"error,omitempty"`
}

// models says where the face models are. Without a fetcher they are taken to be ready.
func (s *Server) models() modelsJSON {
	if s.deps.Models == nil {
		return modelsJSON{State: string(modelfetch.Ready)}
	}
	st := s.deps.Models.Status()
	return modelsJSON{State: string(st.State), Done: st.Done, Total: st.Total, Error: st.Error}
}

func (s *Server) peopleRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /api/v1/people", s.withPeople(s.peopleList))
	mux.HandleFunc("GET /api/v1/people/who", s.withPeople(s.peopleWho))
	mux.HandleFunc("POST /api/v1/people/who/name", s.withPeople(s.naming(s.peopleNameLinked)))
	mux.HandleFunc("POST /api/v1/people/{id}/unlink", s.withPeople(s.naming(s.personUnlink)))
	mux.HandleFunc("GET /api/v1/people-groups", s.withPeople(s.groupList))
	mux.HandleFunc("POST /api/v1/people-groups", s.withPeople(s.groupCreate))
	mux.HandleFunc("POST /api/v1/people-groups/{id}/name", s.withPeople(s.groupRename))
	mux.HandleFunc("DELETE /api/v1/people-groups/{id}", s.withPeople(s.groupDelete))
	mux.HandleFunc("PUT /api/v1/people-groups/{id}/people/{person}", s.withPeople(s.groupAdd))
	mux.HandleFunc("DELETE /api/v1/people-groups/{id}/people/{person}", s.withPeople(s.groupRemove))
	mux.HandleFunc("GET /api/v1/people/status", s.withPeople(s.peopleStatus))
	mux.HandleFunc("GET /api/v1/people/training/next", s.withPeople(s.trainingNext))
	mux.HandleFunc("GET /api/v1/people/{id}", s.withPeople(s.personOne))
	mux.HandleFunc("GET /api/v1/people/{id}/photos", s.withPeople(s.personPhotos))
	mux.HandleFunc("GET /api/v1/people/{id}/filters", s.withPeople(s.personFilters))
	mux.HandleFunc("GET /api/v1/people/{id}/faces", s.withPeople(s.personFaces))
	mux.HandleFunc("POST /api/v1/people/{id}/name", s.withPeople(s.naming(s.personName)))
	mux.HandleFunc("PUT /api/v1/people/{id}/dates", s.withPeople(s.naming(s.personDates)))
	mux.HandleFunc("POST /api/v1/people/{id}/merge", s.withPeople(s.naming(s.personMerge)))
	mux.HandleFunc("POST /api/v1/people/{id}/reject", s.withPeople(s.naming(s.personReject)))
	mux.HandleFunc("POST /api/v1/people/{id}/skip", s.withPeople(s.personSkip))
	mux.HandleFunc("POST /api/v1/people/{id}/ignore", s.withPeople(s.personIgnore))
	mux.HandleFunc("POST /api/v1/people/{id}/not-a-person", s.withPeople(s.personNotAPerson))
	mux.HandleFunc("GET /api/v1/people/{id}/check", s.withPeople(s.personCheck))
	mux.HandleFunc("POST /api/v1/faces/{id}/answer", s.withPeople(s.naming(s.faceAnswer)))
	mux.HandleFunc("DELETE /api/v1/faces/{id}/answer", s.withPeople(s.naming(s.faceUnanswer)))
	mux.HandleFunc("GET /api/v1/people/preferences", s.withPeople(s.preferencesGet))
	mux.HandleFunc("PUT /api/v1/people/preferences", s.withPeople(s.preferencesPut))
	mux.HandleFunc("DELETE /api/v1/people/choices", s.withPeople(s.peopleReset))
	mux.HandleFunc("DELETE /api/v1/people/{id}/choices", s.withPeople(s.personReset))
	mux.HandleFunc("GET /api/v1/faces/{id}/crop", s.withPeople(s.faceCrop))
	mux.HandleFunc("POST /api/v1/faces/{id}/unassign", s.withPeople(s.naming(s.faceUnassign)))
	mux.HandleFunc("POST /api/v1/faces/{id}/ignore", s.withPeople(s.faceIgnore))
	mux.HandleFunc("GET /api/v1/photos/{id}/people", s.withPeople(s.photoPeople))
	mux.HandleFunc("POST /api/v1/photos/{id}/people", s.withPeople(s.naming(s.addPhotoPerson)))
	mux.HandleFunc("GET /api/v1/admin/people", s.withUser(s.adminPeopleGet))
	mux.HandleFunc("PUT /api/v1/admin/people", s.withUser(s.adminPeoplePut))
	mux.HandleFunc("DELETE /api/v1/admin/people/data", s.withUser(s.adminPeopleWipe))
}

// peopleHandler is a handler for a logged-in user together with the folders that the user may read: everything about
// people is answered from those folders only (requirement R31).
type peopleHandler func(w http.ResponseWriter, r *http.Request, u access.User, readable []string)

func (s *Server) withPeople(h peopleHandler) http.HandlerFunc {
	return s.withUser(func(w http.ResponseWriter, r *http.Request, u access.User) {
		if s.deps.People == nil {
			writeError(w, http.StatusServiceUnavailable, "face recognition is not set up on this server")
			return
		}
		visible, err := s.shownFolders(r, u)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not list folders")
			return
		}
		ids := make([]string, len(visible))
		for i, f := range visible {
			ids[i] = f.ID
		}
		h(w, r, u, ids)
	})
}

type personJSON struct {
	ID        string  `json:"id"`
	Name      *string `json:"name"`
	Faces     int     `json:"faces"`
	Photos    int     `json:"photos"`
	CoverFace *string `json:"cover_face_id"`
	// Born and Died are YYYY-MM-DD. Only the one person that is asked for has them.
	Born string `json:"born,omitempty"`
	Died string `json:"died,omitempty"`
}

func toPersonJSON(p people.Person) personJSON {
	out := personJSON{ID: p.ID, Faces: p.Faces, Photos: p.Photos}
	if p.Name != "" {
		name := p.Name
		out.Name = &name
	}
	if p.CoverFace != "" {
		cover := p.CoverFace
		out.CoverFace = &cover
	}
	return out
}

// peopleError answers for an error of the people service.
func peopleError(w http.ResponseWriter, err error) {
	switch {
	case errors.Is(err, people.ErrNotFound):
		writeError(w, http.StatusNotFound, "not found")
	case errors.Is(err, people.ErrBadDay):
		writeError(w, http.StatusBadRequest, "the date is not valid")
	case errors.Is(err, people.ErrBadName):
		writeError(w, http.StatusBadRequest, "the name is not valid (it must have 1 to 80 characters, no control characters)")
	case errors.Is(err, people.ErrOtherScope):
		writeError(w, http.StatusConflict, "these two people are kept apart by the folder settings")
	default:
		writeError(w, http.StatusInternalServerError, "could not do that")
	}
}

func intParam(w http.ResponseWriter, r *http.Request, name string, def, lo, hi int) (int, bool) {
	v := r.URL.Query().Get(name)
	if v == "" {
		return def, true
	}
	n, err := strconv.Atoi(v)
	if err != nil || n < lo || n > hi {
		writeError(w, http.StatusBadRequest, name+" must be "+strconv.Itoa(lo)+" to "+strconv.Itoa(hi))
		return 0, false
	}
	return n, true
}

func (s *Server) preferencesGet(w http.ResponseWriter, r *http.Request, u access.User, _ []string) {
	n, err := s.deps.People.MinPhotos(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the settings")
		return
	}
	front, err := s.deps.People.FrontOnly(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the settings")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"min_photos": n, "front_only": front})
}

// preferencesPut saves the settings that are sent; the others stay.
func (s *Server) preferencesPut(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	var body struct {
		MinPhotos *int  `json:"min_photos"`
		FrontOnly *bool `json:"front_only"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1024)).Decode(&body); err != nil ||
		(body.MinPhotos == nil && body.FrontOnly == nil) || (body.MinPhotos != nil && (*body.MinPhotos < 1 || *body.MinPhotos > 100)) {
		writeError(w, http.StatusBadRequest, "min_photos must be from 1 to 100")
		return
	}
	if body.MinPhotos != nil {
		if err := s.deps.People.SetMinPhotos(r.Context(), u.ID, *body.MinPhotos); err != nil {
			writeError(w, http.StatusInternalServerError, "could not save the settings")
			return
		}
	}
	if body.FrontOnly != nil {
		if err := s.deps.People.SetFrontOnly(r.Context(), u.ID, *body.FrontOnly); err != nil {
			writeError(w, http.StatusInternalServerError, "could not save the settings")
			return
		}
	}
	s.preferencesGet(w, r, u, readable)
}

func (s *Server) peopleList(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	filter := r.URL.Query().Get("filter")
	switch filter {
	case "", "all", "named", "unnamed":
	case "names":
		// Every name, also those that no face has now: what there is to choose from when a name is typed.
		names, err := s.deps.People.Names(r.Context(), readable)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not list people")
			return
		}
		out := make([]personJSON, len(names))
		for i, p := range names {
			out[i] = toPersonJSON(p)
		}
		writeJSON(w, http.StatusOK, map[string]any{"items": out, "total": len(out)})
		return
	default:
		writeError(w, http.StatusBadRequest, "filter must be all, named, unnamed or names")
		return
	}
	limit, ok := intParam(w, r, "limit", 100, 1, 500)
	if !ok {
		return
	}
	// A group that nobody has named is listed when it holds at least this many photos (fewer are only asked about in Face training).
	chosen, err := s.deps.People.MinPhotos(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list people")
		return
	}
	minPhotos, ok := intParam(w, r, "min_photos", chosen, 1, 100)
	if !ok {
		return
	}
	offset := 0
	if c := r.URL.Query().Get("cursor"); c != "" {
		n, err := strconv.Atoi(c)
		if err != nil || n < 0 {
			writeError(w, http.StatusBadRequest, "bad cursor")
			return
		}
		offset = n
	}
	front, err := s.deps.People.FrontOnly(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list people")
		return
	}
	items, err := s.deps.People.People(r.Context(), readable, people.PeopleQuery{Filter: filter, MinPhotos: minPhotos, FrontOnly: front, Limit: limit + 1, Offset: offset})
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list people")
		return
	}
	total, err := s.deps.People.CountPeople(r.Context(), readable, people.PeopleQuery{Filter: filter, MinPhotos: minPhotos, FrontOnly: front})
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list people")
		return
	}
	resp := map[string]any{"total": total}
	if len(items) > limit {
		items = items[:limit]
		resp["next_cursor"] = strconv.Itoa(offset + limit)
	}
	out := make([]personJSON, len(items))
	for i, p := range items {
		out[i] = toPersonJSON(p)
	}
	resp["items"] = out
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) personOne(w http.ResponseWriter, r *http.Request, _ access.User, readable []string) {
	p, err := s.deps.People.Person(r.Context(), readable, r.PathValue("id"))
	if err != nil {
		peopleError(w, err)
		return
	}
	out := toPersonJSON(p)
	if out.Born, out.Died, err = s.deps.People.Dates(r.Context(), p.ID); err != nil {
		peopleError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, out)
}

// personDates saves the day a person was born and died; "" takes a day away.
func (s *Server) personDates(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	var req struct {
		Born string `json:"born"`
		Died string `json:"died"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	if err := s.deps.People.SetDates(r.Context(), readable, u.ID, r.PathValue("id"), req.Born, req.Died); err != nil {
		peopleError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"status": "ok"})
}

// onlyPerson narrows the rest of the request to the photos of the person in "person", when one is asked for. It is
// called after visibleFolders, and has answered the request itself when it returns false.
func (s *Server) onlyPerson(w http.ResponseWriter, r *http.Request, visible []folderJSON) bool {
	id := r.URL.Query().Get("person")
	if id == "" {
		return true
	}
	if s.deps.People == nil {
		writeError(w, http.StatusServiceUnavailable, "face recognition is not set up on this server")
		return false
	}
	readable := make([]string, len(visible))
	for i, f := range visible {
		readable[i] = f.ID
	}
	var photos []string
	for cursor := ""; ; {
		refs, next, err := s.deps.People.PersonPhotos(r.Context(), readable, id, cursor, 500)
		if err != nil {
			peopleError(w, err)
			return false
		}
		for _, ref := range refs {
			photos = append(photos, ref.ID)
		}
		if next == "" {
			break
		}
		cursor = next
	}
	*r = *r.WithContext(visibility.Only(r.Context(), photos))
	return true
}

func (s *Server) personPhotos(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	limit, ok := intParam(w, r, "limit", 100, 1, 500)
	if !ok {
		return
	}
	refs, next, err := s.deps.People.PersonPhotos(r.Context(), readable, r.PathValue("id"), r.URL.Query().Get("cursor"), limit)
	if err != nil {
		if err.Error() == "bad cursor" {
			writeError(w, http.StatusBadRequest, "bad cursor")
			return
		}
		peopleError(w, err)
		return
	}
	out := make([]photoJSON, 0, len(refs))
	items := make([]store.Photo, 0, len(refs))
	for _, ref := range refs {
		p, err := s.deps.Store.PhotoByID(r.Context(), ref.ID)
		if errors.Is(err, store.ErrNotFound) {
			continue // the photo has gone from the index since the face was found
		}
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not read a photo")
			return
		}
		out = append(out, toPhotoJSON(p))
		items = append(items, p)
	}
	if err := s.mark(r.Context(), u, items, out); err != nil {
		writeError(w, http.StatusInternalServerError, "could not read a photo")
		return
	}
	ids := make([]string, len(out))
	for i := range out {
		ids[i] = out[i].ID
	}
	turns := s.turns(r.Context(), ids)
	for i := range out {
		out[i].Turn = turns[out[i].ID]
	}
	resp := map[string]any{"items": out}
	if next != "" {
		resp["next_cursor"] = next
	}
	writeJSON(w, http.StatusOK, resp)
}

// personFaces lists the faces of a person that the user may see, so that a wrong one can be taken out.
func (s *Server) personFaces(w http.ResponseWriter, r *http.Request, _ access.User, readable []string) {
	limit, ok := intParam(w, r, "limit", 100, 1, 500)
	if !ok {
		return
	}
	offset := 0
	if c := r.URL.Query().Get("cursor"); c != "" {
		n, err := strconv.Atoi(c)
		if err != nil || n < 0 {
			writeError(w, http.StatusBadRequest, "bad cursor")
			return
		}
		offset = n
	}
	faces, err := s.deps.People.PersonFaces(r.Context(), readable, r.PathValue("id"), offset, limit+1)
	if err != nil {
		peopleError(w, err)
		return
	}
	type faceJSON struct {
		ID        string `json:"id"`
		PhotoID   string `json:"photo_id"`
		Confirmed bool   `json:"confirmed"`
	}
	resp := map[string]any{}
	if len(faces) > limit {
		faces = faces[:limit]
		resp["next_cursor"] = strconv.Itoa(offset + limit)
	}
	out := make([]faceJSON, len(faces))
	for i, f := range faces {
		out[i] = faceJSON{ID: f.ID, PhotoID: f.PhotoID, Confirmed: f.Confirmed}
	}
	resp["items"] = out
	writeJSON(w, http.StatusOK, resp)
}

// faceCrop sends the small picture of a face, if the user may read the photo that it is in.
func (s *Server) faceCrop(w http.ResponseWriter, r *http.Request, _ access.User, readable []string) {
	f, err := s.deps.People.VisibleFace(r.Context(), readable, r.PathValue("id"))
	if err != nil {
		peopleError(w, err)
		return
	}
	// The picture of a face of a photo whose file is gone is not sent.
	if !s.photoExists(r.Context(), f.PhotoID) {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	dir := s.deps.People.CropDir()
	if dir == "" {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	file, err := os.Open(people.CropPath(dir, f.ID))
	if errors.Is(err, os.ErrNotExist) {
		// A face that was found before the pictures were cut closer gets its new one when it is first asked for.
		if p, perr := s.deps.Store.PhotoByID(r.Context(), f.PhotoID); perr == nil {
			if folder, ferr := s.deps.Store.Folder(r.Context(), p.FolderID); ferr == nil {
				s.keepCrop(r, p, folder, f.ID, people.Box{X: f.X, Y: f.Y, W: f.W, H: f.H})
			}
		}
		file, err = os.Open(people.CropPath(dir, f.ID))
	}
	if errors.Is(err, os.ErrNotExist) {
		file, err = os.Open(people.OldCropPath(dir, f.ID))
	}
	if err != nil {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	defer file.Close()
	info, err := file.Stat()
	if err != nil {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	w.Header().Set("Content-Type", "image/jpeg")
	w.Header().Set("Cache-Control", "private, max-age=86400")
	http.ServeContent(w, r, "face.jpg", info.ModTime(), file)
}

type suggestionJSON struct {
	PersonID   string  `json:"person_id"`
	Name       string  `json:"name"`
	Similarity float64 `json:"similarity"`
	CoverFace  string  `json:"cover_face_id"`
}

type trainingJSON struct {
	PersonID    string           `json:"person_id"`
	FaceIDs     []string         `json:"face_ids"`
	Faces       int              `json:"faces"`
	Photos      int              `json:"photos"`
	Suggestions []suggestionJSON `json:"suggestions"`
	// PhotoID is the photo of the first face, so that the user can point at the right face on the whole picture.
	PhotoID string `json:"photo_id"`
	// PhotoIDs are the photos of the faces, in the same order.
	PhotoIDs []string `json:"photo_ids"`
}

func (s *Server) trainingNext(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	limit, ok := intParam(w, r, "limit", 5, 1, 20)
	if !ok {
		return
	}
	minPhotos, err := s.deps.People.MinPhotos(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not find faces to ask about")
		return
	}
	front, err := s.deps.People.FrontOnly(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not find faces to ask about")
		return
	}
	items, err := s.deps.People.Training(r.Context(), readable, u.ID, limit, minPhotos, front)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not find faces to ask about")
		return
	}
	out := make([]trainingJSON, len(items))
	for i, it := range items {
		t := trainingJSON{PersonID: it.PersonID, FaceIDs: it.Faces, Faces: it.FaceCnt, Photos: it.Photos, Suggestions: []suggestionJSON{}}
		if t.FaceIDs == nil {
			t.FaceIDs = []string{}
		}
		t.PhotoIDs = make([]string, len(t.FaceIDs))
		for j, id := range t.FaceIDs {
			if face, err := s.deps.People.VisibleFace(r.Context(), readable, id); err == nil {
				t.PhotoIDs[j] = face.PhotoID
			}
		}
		if len(t.PhotoIDs) > 0 {
			t.PhotoID = t.PhotoIDs[0]
		}
		for _, sg := range it.Suggest {
			t.Suggestions = append(t.Suggestions, suggestionJSON{PersonID: sg.PersonID, Name: sg.Name, Similarity: float64(sg.Similarity), CoverFace: sg.CoverFace})
		}
		out[i] = t
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": out})
}

// naming lets only those through who may say who is in the photos.
func (s *Server) naming(h peopleHandler) peopleHandler {
	return func(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
		may, err := s.permission(r.Context(), u)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not check the rights")
			return
		}
		if !may.NamePeople {
			writeError(w, http.StatusForbidden, "you may not name people")
			return
		}
		h(w, r, u, readable)
	}
}

func (s *Server) personName(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	var req struct {
		Name  string   `json:"name"`
		Faces []string `json:"faces"` // the faces that the user was shown
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	res, err := s.deps.People.Name(r.Context(), readable, u.ID, r.PathValue("id"), req.Name, req.Faces...)
	if err != nil {
		peopleError(w, err)
		return
	}
	resp := map[string]any{"person_id": res.PersonID}
	if res.MergedInto != "" {
		resp["merged_into"] = res.MergedInto
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) personMerge(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	var req struct {
		Into  string   `json:"into"`
		Faces []string `json:"faces"` // the faces that the user was shown
	}
	if !decodeJSON(w, r, &req) || req.Into == "" {
		if req.Into == "" {
			writeError(w, http.StatusBadRequest, "into is needed")
		}
		return
	}
	if err := s.deps.People.Merge(r.Context(), readable, u.ID, r.PathValue("id"), req.Into, req.Faces...); err != nil {
		peopleError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"person_id": req.Into})
}

func (s *Server) personReject(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	var req struct {
		PersonID string   `json:"person_id"`
		Faces    []string `json:"faces"` // the faces that the user was shown
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	if req.PersonID == "" {
		writeError(w, http.StatusBadRequest, "person_id is needed")
		return
	}
	if err := s.deps.People.Reject(r.Context(), readable, u.ID, r.PathValue("id"), req.PersonID, req.Faces...); err != nil {
		peopleError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"status": "ok"})
}

// shownFaces reads the faces that the user was shown from the body. The body may be left out, as an older app does.
func shownFaces(w http.ResponseWriter, r *http.Request) ([]string, bool) {
	var req struct {
		Faces []string `json:"faces"`
	}
	if r.ContentLength == 0 {
		return nil, true
	}
	ok := decodeJSON(w, r, &req)
	return req.Faces, ok
}

func (s *Server) personSkip(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	faces, ok := shownFaces(w, r)
	if !ok {
		return
	}
	if err := s.deps.People.Skip(r.Context(), readable, u.ID, r.PathValue("id"), faces...); err != nil {
		peopleError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"status": "ok"})
}

func (s *Server) personIgnore(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	faces, ok := shownFaces(w, r)
	if !ok {
		return
	}
	if err := s.deps.People.IgnorePerson(r.Context(), readable, u.ID, r.PathValue("id"), faces...); err != nil {
		peopleError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"status": "ok"})
}

// personNotAPerson ignores the shown faces of a group, which are not a person at all.
func (s *Server) personNotAPerson(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	faces, ok := shownFaces(w, r)
	if !ok {
		return
	}
	if err := s.deps.People.NotAPerson(r.Context(), readable, u.ID, r.PathValue("id"), faces...); err != nil {
		peopleError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"status": "ok"})
}

// personCheck lists the faces to ask "is this the person?" about.
func (s *Server) personCheck(w http.ResponseWriter, r *http.Request, _ access.User, readable []string) {
	limit, ok := intParam(w, r, "limit", 30, 1, 200)
	if !ok {
		return
	}
	ids, err := s.deps.People.CheckFaces(r.Context(), readable, r.PathValue("id"), limit)
	if err != nil {
		peopleError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"face_ids": ids})
}

func (s *Server) faceAnswer(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	var req struct {
		PersonID string `json:"person_id"`
		Yes      bool   `json:"yes"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	if req.PersonID == "" {
		writeError(w, http.StatusBadRequest, "person_id is needed")
		return
	}
	if err := s.deps.People.Answer(r.Context(), readable, u.ID, r.PathValue("id"), req.PersonID, req.Yes); err != nil {
		peopleError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"status": "ok"})
}

// faceUnanswer takes back the latest answer of the user about a face and a person.
func (s *Server) faceUnanswer(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	personID := r.URL.Query().Get("person_id")
	if personID == "" {
		writeError(w, http.StatusBadRequest, "person_id is needed")
		return
	}
	if err := s.deps.People.TakeBackAnswer(r.Context(), readable, u.ID, r.PathValue("id"), personID); err != nil {
		peopleError(w, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// personReset takes back the choices that the user has made about one person.
func (s *Server) personReset(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	if err := s.deps.People.ResetPersonChoices(r.Context(), readable, u.ID, r.PathValue("id")); err != nil {
		peopleError(w, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// peopleReset takes back the choices that the user has made about people.
func (s *Server) peopleReset(w http.ResponseWriter, r *http.Request, u access.User, _ []string) {
	if err := s.deps.People.ResetChoices(r.Context(), u.ID); err != nil {
		writeError(w, http.StatusInternalServerError, "could not reset the choices")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"status": "ok"})
}

func (s *Server) faceUnassign(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	if err := s.deps.People.Unassign(r.Context(), readable, u.ID, r.PathValue("id")); err != nil {
		peopleError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"status": "ok"})
}

func (s *Server) faceIgnore(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	if err := s.deps.People.Ignore(r.Context(), readable, u.ID, r.PathValue("id")); err != nil {
		peopleError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"status": "ok"})
}

type peopleStatusJSON struct {
	Enabled     bool   `json:"enabled"`
	State       string `json:"state"` // off, paused, preparing (the models are not here yet), working or idle
	PhotosTotal int    `json:"photos_total"`
	PhotosDone  int    `json:"photos_done"`
	Faces       int    `json:"faces"`
	PhotosWith  int    `json:"photos_with_faces"`
	CanSetUp    bool   `json:"can_set_up"` // the user is an administrator
	// Models is how far the face models are: they are fetched the first time face recognition is switched on.
	Models modelsJSON `json:"models"`
}

// peopleStatus tells whether face recognition is on and how far it has come, as far as the folders of the user go.
func (s *Server) peopleStatus(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	ctx := r.Context()
	enabled, err := s.deps.People.Enabled(ctx)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the settings")
		return
	}
	st := peopleStatusJSON{Enabled: enabled, State: string(people.StateOff), CanSetUp: u.Admin, Models: s.models()}
	if s.deps.Faces != nil {
		st.State = string(s.deps.Faces.State(ctx))
		modes, err := s.deps.People.FolderModes(ctx)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not read the settings")
			return
		}
		progress := s.deps.Faces.Progress()
		for _, id := range readable {
			if _, on := modes[id]; !on {
				continue
			}
			st.PhotosTotal += progress[id].Total
			st.PhotosDone += progress[id].Done
		}
	}
	faces, photos, _, err := s.deps.People.Counts(ctx, readable)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not count the faces")
		return
	}
	st.Faces, st.PhotosWith = faces, photos
	writeJSON(w, http.StatusOK, st)
}

type adminFolderJSON struct {
	FolderID    string `json:"folder_id"`
	Name        string `json:"name"`
	Mode        string `json:"mode"` // off, global or folder
	PhotosTotal int    `json:"photos_total"`
	PhotosDone  int    `json:"photos_done"`
}

type adminPeopleJSON struct {
	Enabled bool              `json:"enabled"`
	Paused  bool              `json:"paused"`
	State   string            `json:"state"`
	Models  modelsJSON        `json:"models"`
	Folders []adminFolderJSON `json:"folders"`
}

func (s *Server) adminPeopleState(ctx context.Context) (adminPeopleJSON, error) {
	out := adminPeopleJSON{State: string(people.StateOff), Models: s.models(), Folders: []adminFolderJSON{}}
	var err error
	if out.Enabled, err = s.deps.People.Enabled(ctx); err != nil {
		return out, err
	}
	if out.Paused, err = s.deps.People.Paused(ctx); err != nil {
		return out, err
	}
	modes, err := s.deps.People.FolderModes(ctx)
	if err != nil {
		return out, err
	}
	folders, err := s.deps.Store.Folders(ctx)
	if err != nil {
		return out, err
	}
	var progress map[string]people.Progress
	if s.deps.Faces != nil {
		out.State = string(s.deps.Faces.State(ctx))
		progress = s.deps.Faces.Progress()
	}
	for _, f := range folders {
		mode := modes[f.ID]
		if mode == "" {
			mode = "off"
		}
		out.Folders = append(out.Folders, adminFolderJSON{
			FolderID: f.ID, Name: f.Name, Mode: mode, PhotosTotal: progress[f.ID].Total, PhotosDone: progress[f.ID].Done,
		})
	}
	return out, nil
}

func (s *Server) adminPeopleGet(w http.ResponseWriter, r *http.Request, u access.User) {
	if !requireAdmin(w, u) {
		return
	}
	if s.deps.People == nil {
		writeError(w, http.StatusServiceUnavailable, "face recognition is not set up on this server")
		return
	}
	out, err := s.adminPeopleState(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the settings")
		return
	}
	writeJSON(w, http.StatusOK, out)
}

type adminPeopleRequest struct {
	Enabled *bool `json:"enabled"`
	Paused  *bool `json:"paused"`
	// AllFolders gives every attached folder the same mode: global, folder or off.
	AllFolders *string `json:"all_folders"`
	Folders    []struct {
		FolderID string `json:"folder_id"`
		Mode     string `json:"mode"`
	} `json:"folders"`
}

func validFolderMode(m string) (string, bool) {
	switch m {
	case "off":
		return "", true
	case people.ModeGlobal, people.ModeFolder:
		return m, true
	}
	return "", false
}

func (s *Server) adminPeoplePut(w http.ResponseWriter, r *http.Request, u access.User) {
	if !requireAdmin(w, u) {
		return
	}
	if s.deps.People == nil {
		writeError(w, http.StatusServiceUnavailable, "face recognition is not set up on this server")
		return
	}
	var req adminPeopleRequest
	if !decodeJSON(w, r, &req) {
		return
	}
	ctx := r.Context()
	// Check everything before anything is changed.
	type change struct{ folder, mode string }
	var changes []change
	if req.AllFolders != nil {
		mode, ok := validFolderMode(*req.AllFolders)
		if !ok {
			writeError(w, http.StatusBadRequest, "all_folders must be global, folder or off")
			return
		}
		folders, err := s.deps.Store.Folders(ctx)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not list folders")
			return
		}
		current, err := s.deps.People.FolderModes(ctx)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not read the settings")
			return
		}
		for _, f := range folders {
			// A folder that already has the mode keeps what was found in it. Off is always written: a folder that
			// nobody has chosen for would otherwise be switched on by itself.
			if mode == "" || current[f.ID] != mode {
				changes = append(changes, change{f.ID, mode})
			}
		}
	}
	for _, f := range req.Folders {
		mode, ok := validFolderMode(f.Mode)
		if !ok {
			writeError(w, http.StatusBadRequest, "mode must be global, folder or off")
			return
		}
		if _, err := s.deps.Store.Folder(ctx, f.FolderID); err != nil {
			writeError(w, http.StatusNotFound, "no such folder")
			return
		}
		changes = append(changes, change{f.FolderID, mode})
	}
	for _, c := range changes {
		if err := s.deps.People.SetFolderMode(ctx, c.folder, c.mode); err != nil {
			writeError(w, http.StatusInternalServerError, "could not change the folder")
			return
		}
	}
	if req.Enabled != nil {
		if err := s.deps.People.SetEnabled(ctx, *req.Enabled); err != nil {
			writeError(w, http.StatusInternalServerError, "could not save the setting")
			return
		}
	}
	if req.Paused != nil {
		if err := s.deps.People.SetPaused(ctx, *req.Paused); err != nil {
			writeError(w, http.StatusInternalServerError, "could not save the setting")
			return
		}
	}
	// The models are not in the package: they are fetched the first time face recognition is on (and again after a failure,
	// when an administrator asks once more). Start does nothing when they are here or on their way.
	if on, err := s.deps.People.Enabled(ctx); err == nil && on && s.deps.Models != nil {
		s.deps.Models.Start()
	}
	if s.deps.Faces != nil {
		s.deps.Faces.Kick()
	}
	out, err := s.adminPeopleState(ctx)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the settings")
		return
	}
	writeJSON(w, http.StatusOK, out)
}

// adminPeopleWipe removes everything that was found: faces, people, names and the small pictures. The settings stay.
func (s *Server) adminPeopleWipe(w http.ResponseWriter, r *http.Request, u access.User) {
	if !requireAdmin(w, u) {
		return
	}
	if s.deps.People == nil {
		writeError(w, http.StatusServiceUnavailable, "face recognition is not set up on this server")
		return
	}
	if err := s.deps.People.Wipe(r.Context()); err != nil {
		writeError(w, http.StatusInternalServerError, "could not remove the faces")
		return
	}
	if s.deps.Faces != nil {
		s.deps.Faces.Kick()
	}
	w.WriteHeader(http.StatusNoContent)
}

// photoExists says whether the photo is in the index and its file is still there.
func (s *Server) photoExists(ctx context.Context, id string) bool {
	p, err := s.deps.Store.PhotoByID(ctx, id)
	if err != nil {
		return false
	}
	folder, err := s.deps.Store.Folder(ctx, p.FolderID)
	if err != nil {
		return false
	}
	file, err := pathsafe.Open(folder.RootPath, p.RelPath)
	if err != nil {
		return false
	}
	file.Close()
	return true
}

type groupJSON struct {
	ID        string       `json:"id"`
	Name      string       `json:"name"`
	Mine      bool         `json:"mine"`
	OwnerName string       `json:"owner_name"`
	People    []personJSON `json:"people"`
}

func (s *Server) groupList(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	visible, err := s.visibleFolders(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	var shared []string
	for _, f := range visible {
		if f.Kind == "shared" {
			shared = append(shared, f.ID)
		}
	}
	groups, err := s.deps.People.Groups(r.Context(), u.ID, readable, shared)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list groups")
		return
	}
	out := make([]groupJSON, len(groups))
	for i, g := range groups {
		out[i] = groupJSON{ID: g.ID, Name: g.Name, Mine: g.Mine, OwnerName: g.OwnerName, People: make([]personJSON, len(g.People))}
		for j, p := range g.People {
			out[i].People[j] = toPersonJSON(p)
		}
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": out})
}

func (s *Server) groupCreate(w http.ResponseWriter, r *http.Request, u access.User, _ []string) {
	var req struct {
		Name string `json:"name"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	id, err := s.deps.People.CreateGroup(r.Context(), u.ID, u.Name, req.Name)
	if err != nil {
		peopleError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"id": id})
}

func (s *Server) groupRename(w http.ResponseWriter, r *http.Request, u access.User, _ []string) {
	var req struct {
		Name string `json:"name"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	s.groupDone(w, s.deps.People.RenameGroup(r.Context(), u.ID, r.PathValue("id"), req.Name))
}

func (s *Server) groupDelete(w http.ResponseWriter, r *http.Request, u access.User, _ []string) {
	s.groupDone(w, s.deps.People.DeleteGroup(r.Context(), u.ID, r.PathValue("id")))
}

func (s *Server) groupAdd(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	s.groupDone(w, s.deps.People.SetMember(r.Context(), u.ID, readable, r.PathValue("id"), r.PathValue("person"), true))
}

func (s *Server) groupRemove(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	s.groupDone(w, s.deps.People.SetMember(r.Context(), u.ID, readable, r.PathValue("id"), r.PathValue("person"), false))
}

func (s *Server) groupDone(w http.ResponseWriter, err error) {
	if err != nil {
		peopleError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{})
}

// peopleWho gives the page "Hvem er det?" in one answer: the people, and which of them look like the same one.
func (s *Server) peopleWho(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	chosen, err := s.deps.People.MinPhotos(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list people")
		return
	}
	front, err := s.deps.People.FrontOnly(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list people")
		return
	}
	list, err := s.deps.People.People(r.Context(), readable, people.PeopleQuery{MinPhotos: chosen, FrontOnly: front, Limit: 500})
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list people")
		return
	}
	links, err := s.deps.People.Links(r.Context(), list)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list people")
		return
	}
	items := make([]personJSON, len(list))
	for i, p := range list {
		items[i] = toPersonJSON(p)
	}
	if links == nil {
		links = [][]string{}
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": items, "links": links})
}

func (s *Server) personUnlink(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	var req struct {
		Others []string `json:"others"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	if err := s.deps.People.Unlink(r.Context(), readable, u.ID, r.PathValue("id"), req.Others); err != nil {
		peopleError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"status": "ok"})
}

func (s *Server) peopleNameLinked(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	var req struct {
		IDs  []string `json:"ids"`
		Name string   `json:"name"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	id, err := s.deps.People.NameLinked(r.Context(), readable, u.ID, req.IDs, req.Name)
	if err != nil {
		peopleError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"person_id": id})
}
