package httpapi

// Tags that are made on the page of all tags, before any photo has them, and the location that a tag of the category Places
// has of its own.

import (
	"context"
	"log"
	"net/http"
	"slices"
	"strings"
	"unicode"
	"unicode/utf8"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/geo"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

const placeCategory = "location_on"

const maxTagAddress = 300

func validTagPlace(p *store.TagPlace) bool {
	return validPosition(p.Latitude, p.Longitude) && !(p.Latitude == 0 && p.Longitude == 0) && p.Radius >= 10 && p.Radius <= 100_000 &&
		utf8.ValidString(p.Address) && utf8.RuneCountInString(p.Address) <= maxTagAddress && strings.IndexFunc(p.Address, unicode.IsControl) < 0
}

// isMade says whether a tag was made without a photo.
func (s *Server) isMade(ctx context.Context, tag string) (bool, error) {
	made, err := s.deps.Store.TagsMade(ctx)
	return slices.ContainsFunc(made, func(m string) bool { return strings.EqualFold(m, tag) }), err
}

// newTag makes a tag that no photo has yet, in a category; one of the category Places can have a location.
func (s *Server) newTag(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		Name     string          `json:"name"`
		Category string          `json:"category"`
		Place    *store.TagPlace `json:"place"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	req.Name = strings.TrimSpace(req.Name)
	if !validTag(req.Name) {
		writeError(w, http.StatusBadRequest, "a tag is 1 to 64 characters without control characters")
		return
	}
	if req.Category != "" && !slices.Contains(tagCategories, req.Category) {
		writeError(w, http.StatusBadRequest, "there is no such category")
		return
	}
	if req.Place != nil && (req.Category != placeCategory || !validTagPlace(req.Place)) {
		writeError(w, http.StatusBadRequest, "only a place has a location: a position and a radius of 10 m to 100 km")
		return
	}
	folders, err := s.visibleFolderIDs(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	tags, err := s.deps.Store.Tags(r.Context(), folders)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list tags")
		return
	}
	known, err := s.categorizedTags(r.Context(), folders, tags)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list tags")
		return
	}
	if slices.ContainsFunc(known, func(t adminTagJSON) bool { return strings.EqualFold(t.Name, req.Name) }) {
		writeError(w, http.StatusConflict, "there is already a tag with that name")
		return
	}
	// What an earlier tag of the same name had is not this one's.
	err = s.deps.Store.SetTagPlace(r.Context(), req.Name, req.Place)
	if err == nil {
		err = s.deps.Store.SetTagCategory(r.Context(), req.Name, req.Category)
	}
	if err == nil {
		err = s.deps.Store.SetTagCreated(r.Context(), req.Name, s.now().Unix())
	}
	if err == nil {
		err = s.deps.Store.SetTagMade(r.Context(), req.Name, true)
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not save the tag")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// movePlace gives to the place of the tags of from, as categorize does with the category. A place that is given goes before
// the one to has, and that before those of from.
func (s *Server) movePlace(ctx context.Context, from []string, to string, given *store.TagPlace) error {
	have, err := s.deps.Store.TagPlaces(ctx)
	if err != nil {
		return err
	}
	place := given
	for _, t := range append([]string{to}, from...) {
		if p, ok := have[strings.ToLower(t)]; ok && place == nil {
			place = &p
		}
	}
	for _, f := range from {
		if !strings.EqualFold(f, to) {
			if err := s.deps.Store.SetTagPlace(ctx, f, nil); err != nil {
				return err
			}
		}
	}
	if place == nil {
		return nil
	}
	return s.deps.Store.SetTagPlace(ctx, to, place)
}

// moveMade lets a tag that was made without a photo follow a change: it gets the new name, or is forgotten.
func (s *Server) moveMade(ctx context.Context, from []string, to string) error {
	was := false
	for _, f := range from {
		made, err := s.isMade(ctx, f)
		if err != nil {
			return err
		}
		if !made {
			continue
		}
		was = true
		if err := s.deps.Store.SetTagMade(ctx, f, false); err != nil {
			return err
		}
	}
	if !was || to == "" {
		return nil
	}
	return s.deps.Store.SetTagMade(ctx, to, true)
}

// locateTagged gives the photos that just got the tags the location of the first of them that has one. A photo that has a
// location already keeps it. The caller has checked that the user may change the photos.
func (s *Server) locateTagged(ctx context.Context, u access.User, ids, tags []string, quiet bool) {
	if len(ids) == 0 {
		return
	}
	places, err := s.deps.Store.TagPlaces(ctx)
	if err != nil {
		log.Printf("tags: reading the places: %v", err)
		return
	}
	for _, t := range tags {
		at, ok := places[strings.ToLower(t)]
		if !ok {
			continue
		}
		without, err := s.deps.Store.WithoutPosition(ctx, ids)
		if err != nil {
			log.Printf("tags: finding photos without a place: %v", err)
			return
		}
		if len(without) == 0 {
			return
		}
		lookup, err := geo.Default()
		if err != nil {
			log.Printf("tags: %v", err)
			return
		}
		found := lookup.Find(at.Latitude, at.Longitude)
		batch, err := s.deps.Store.EditPlaces(ctx, store.PlaceEdit{
			UserID: u.ID, User: u.Name, Quiet: quiet, Action: store.PlaceSet, Country: found.Country, Place: found.City,
			Latitude: &at.Latitude, Longitude: &at.Longitude, PhotoID: without,
		})
		if err != nil {
			log.Printf("tags: giving photos a place: %v", err)
			return
		}
		s.writeFiles(ctx, batch, without, at.Latitude, at.Longitude)
		return
	}
}

// nameBack gives the tag was the category and the place of now, which it was renamed to, unless it has some already.
func (s *Server) nameBack(ctx context.Context, was, now string) error {
	categories, err := s.deps.Store.TagCategories(ctx)
	if err != nil {
		return err
	}
	places, err := s.deps.Store.TagPlaces(ctx)
	if err != nil {
		return err
	}
	from, to := strings.ToLower(now), strings.ToLower(was)
	if c := categories[from]; c != "" && categories[to] == "" {
		if err := s.deps.Store.SetTagCategory(ctx, was, c); err != nil {
			return err
		}
	}
	if p, ok := places[from]; ok {
		if _, has := places[to]; !has {
			return s.deps.Store.SetTagPlace(ctx, was, &p)
		}
	}
	return nil
}
