package httpapi

import (
	"net/http"
	"path"
	"slices"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/geo"
	"github.com/Vandmollevej/PhotoPack/server/internal/people"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// filterChoiceJSON is one line of a filter: what it is called and which photos have it, as places in the list of photos.
type filterChoiceJSON struct {
	ID        string `json:"id"` // unique within its filter
	Name      string `json:"name"`
	CoverFace string `json:"cover_face_id,omitempty"`
	Path      string `json:"path,omitempty"` // of an album, in its folder
	In        []int  `json:"in"`
}

type personFiltersJSON struct {
	Photos []string           `json:"photos"`
	People []filterChoiceJSON `json:"people"`
	Places []filterChoiceJSON `json:"places"` // the one with an empty id and name is the photos without a place, and stands last
	Albums []filterChoiceJSON `json:"albums"`
	Tags   []filterChoiceJSON `json:"tags"`
}

// personFilters lists what the photos of a person can be narrowed to: who is in them too, and their places, albums and
// tags. Only what those photos have is listed.
func (s *Server) personFilters(w http.ResponseWriter, r *http.Request, _ access.User, readable []string) {
	ids, companions, err := s.deps.People.Together(r.Context(), readable, r.PathValue("id"))
	if err != nil {
		peopleError(w, err)
		return
	}
	s.writeFilters(w, r, ids, companions)
}

// favoriteFilters is the same for the user's favourites: the persons, places, albums and tags that they have.
func (s *Server) favoriteFilters(w http.ResponseWriter, r *http.Request, u access.User) {
	ctx := r.Context()
	failed := func() { writeError(w, http.StatusInternalServerError, "could not read the photos") }
	shown, err := s.shownFolders(r, u)
	if err != nil {
		failed()
		return
	}
	team, err := s.teamFolders(ctx)
	if err != nil {
		failed()
		return
	}
	var readable []string
	for _, f := range shown {
		if !team[f.ID] {
			readable = append(readable, f.ID)
		}
	}
	// shownFolders may have narrowed what may be seen to single files.
	ctx = r.Context()
	query := store.Query{FolderIDs: readable, FavoriteOf: u.ID, Limit: 500}
	var ids []string
	for {
		items, next, err := s.deps.Store.ListPhotos(ctx, query)
		if err != nil {
			failed()
			return
		}
		for _, p := range items {
			ids = append(ids, p.ID)
		}
		if next == "" {
			break
		}
		query.Cursor = next
	}
	var companions []people.Companion
	if s.deps.People != nil && len(ids) > 0 {
		companions, err = s.deps.People.Among(ctx, readable, ids)
		if err != nil {
			peopleError(w, err)
			return
		}
	}
	s.writeFilters(w, r, ids, companions)
}

// writeFilters answers with what the photos of ids can be narrowed to; companions are the persons who are in them.
func (s *Server) writeFilters(w http.ResponseWriter, r *http.Request, ids []string, companions []people.Companion) {
	ctx := r.Context()
	failed := func() { writeError(w, http.StatusInternalServerError, "could not read the photos") }
	var photos []store.Photo
	for part := range slices.Chunk(ids, 500) {
		found, err := s.deps.Store.PhotosByIDs(ctx, part)
		if err != nil {
			failed()
			return
		}
		photos = append(photos, found...)
	}
	out := personFiltersJSON{Photos: make([]string, len(photos)), People: []filterChoiceJSON{}}
	at := make(map[string]int, len(photos))
	for i, p := range photos {
		out.Photos[i], at[p.ID] = p.ID, i
	}
	places, err := s.deps.Store.PlacesOf(ctx, out.Photos)
	if err != nil {
		failed()
		return
	}
	tags, err := s.deps.Store.TagsOf(ctx, out.Photos)
	if err != nil {
		failed()
		return
	}

	for _, c := range companions {
		choice := filterChoiceJSON{ID: c.ID, Name: c.Name, CoverFace: c.CoverFace}
		for _, id := range c.Photos {
			if i, ok := at[id]; ok { // else it has gone from the index since the face was found
				choice.In = append(choice.In, i)
			}
		}
		if len(choice.In) > 0 {
			slices.Sort(choice.In)
			out.People = append(out.People, choice)
		}
	}
	lookup, _ := geo.Default() // without the data the countries are named by their codes
	byPlace, byAlbum, byTag := map[string]*filterChoiceJSON{}, map[string]*filterChoiceJSON{}, map[string]*filterChoiceJSON{}
	put := func(to map[string]*filterChoiceJSON, choice filterChoiceJSON, i int) {
		c := to[choice.ID]
		if c == nil {
			c = &choice
			to[choice.ID] = c
		}
		c.In = append(c.In, i)
	}
	for i, p := range photos {
		where := places[p.ID]
		name := where.Place
		if name == "" && where.Country != "" {
			name = where.Country
			if lookup != nil {
				if n := lookup.Name(where.Country); n != "" {
					name = n
				}
			}
		}
		id := ""
		if name != "" {
			id = where.Country + "/" + where.Place
		}
		put(byPlace, filterChoiceJSON{ID: id, Name: name}, i)
		if dir := path.Dir(p.RelPath); dir != "." {
			put(byAlbum, filterChoiceJSON{ID: p.FolderID + "/" + dir, Name: path.Base(dir), Path: dir}, i)
		}
		for _, tag := range tags[p.ID] {
			put(byTag, filterChoiceJSON{ID: strings.ToLower(tag), Name: tag}, i)
		}
	}
	out.Places, out.Albums, out.Tags = sortedChoices(byPlace), sortedChoices(byAlbum), sortedChoices(byTag)
	writeJSON(w, http.StatusOK, out)
}

// sortedChoices is the choices A to Z, with the one that has no name last.
func sortedChoices(choices map[string]*filterChoiceJSON) []filterChoiceJSON {
	out := make([]filterChoiceJSON, 0, len(choices))
	for _, c := range choices {
		out = append(out, *c)
	}
	slices.SortFunc(out, func(a, b filterChoiceJSON) int {
		if (a.Name == "") != (b.Name == "") {
			if a.Name == "" {
				return 1
			}
			return -1
		}
		if c := strings.Compare(strings.ToLower(a.Name), strings.ToLower(b.Name)); c != 0 {
			return c
		}
		return strings.Compare(a.ID, b.ID)
	})
	return out
}
