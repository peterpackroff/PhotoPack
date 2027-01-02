package httpapi

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"hash"
	"net/http"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// ownListFolders are the folders whose photos make up a user's whole list. The copies in the shared albums are not among a
// user's own photos: each would be there twice.
func (s *Server) ownListFolders(ctx context.Context, u access.User, visible []folderJSON) ([]string, error) {
	team, err := s.teamFolders(ctx)
	if err != nil {
		return nil, err
	}
	hidden, err := s.viewHidden(ctx, u, visible)
	if err != nil {
		return nil, err
	}
	var ids []string
	for _, f := range visible {
		if !team[f.ID] && !hidden[f.ID] {
			ids = append(ids, f.ID)
		}
	}
	return ids, nil
}

type monthJSON struct {
	Month string `json:"month"` // "2006-01", in UTC, as taken_at is written
	Hash  string `json:"hash"`
}

// photoMonths says, for each month of the user's whole list, what its photos hash to. The app and the web keep the list and
// ask again only for the months whose hash is another one: everything that a photo is listed with goes into it.
func (s *Server) photoMonths(w http.ResponseWriter, r *http.Request, u access.User) {
	fail := func() { writeError(w, http.StatusInternalServerError, "could not list photos") }
	visible, err := s.visibleFolders(r, u)
	if err != nil {
		fail()
		return
	}
	ids, err := s.ownListFolders(r.Context(), u, visible)
	if err != nil {
		fail()
		return
	}
	out := []monthJSON{}
	var sum hash.Hash
	end := func() {
		if sum != nil {
			out[len(out)-1].Hash = hex.EncodeToString(sum.Sum(nil)[:16])
		}
	}
	query := store.Query{FolderIDs: ids, Limit: 500}
	for {
		items, next, err := s.deps.Store.ListPhotos(r.Context(), query) // newest first, so a month comes in one run
		if err != nil {
			fail()
			return
		}
		listed, err := s.photosJSON(r.Context(), u, items)
		if err != nil {
			fail()
			return
		}
		for i, p := range listed {
			month := items[i].TakenAt.UTC().Format("2006-01")
			if len(out) == 0 || out[len(out)-1].Month != month {
				end()
				out = append(out, monthJSON{Month: month})
				sum = sha256.New()
			}
			if err := json.NewEncoder(sum).Encode(p); err != nil {
				fail()
				return
			}
		}
		if next == "" {
			break
		}
		query.Cursor = next
	}
	end()
	writeJSON(w, http.StatusOK, map[string]any{"items": out})
}
