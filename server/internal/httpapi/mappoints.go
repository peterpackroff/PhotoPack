package httpapi

import (
	"math"
	"net/http"
	"strconv"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

type mapPointJSON struct {
	Count     int     `json:"count"`
	Latitude  float64 `json:"latitude"`
	Longitude float64 `json:"longitude"`
	South     float64 `json:"south"`
	West      float64 `json:"west"`
	North     float64 `json:"north"`
	East      float64 `json:"east"`
}

// mapPoints tells where on the earth the photos of the user were taken, for the pins of a map (requirement R61). Only
// the photos in folders that the user may read are counted.
func (s *Server) mapPoints(w http.ResponseWriter, r *http.Request, u access.User) {
	visible, err := s.visibleFolders(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	if !s.onlyPerson(w, r, visible) {
		return
	}
	ids := make([]string, 0, len(visible))
	for _, f := range visible {
		ids = append(ids, f.ID)
	}
	points, err := s.deps.Store.MapPoints(r.Context(), ids)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the positions")
		return
	}
	out := make([]mapPointJSON, 0, len(points))
	for _, p := range points {
		out = append(out, mapPointJSON{
			Count: p.Count, Latitude: p.Latitude, Longitude: p.Longitude,
			South: p.Area.South, West: p.Area.West, North: p.Area.North, East: p.Area.East,
		})
	}
	writeJSON(w, http.StatusOK, out)
}

// parseArea reads "south,west,north,east" in degrees.
func parseArea(v string) (*store.Area, bool) {
	parts := strings.Split(v, ",")
	if len(parts) != 4 {
		return nil, false
	}
	var n [4]float64
	for i, p := range parts {
		f, err := strconv.ParseFloat(p, 64)
		if err != nil || math.IsNaN(f) || math.IsInf(f, 0) {
			return nil, false
		}
		n[i] = f
	}
	if n[0] > n[2] || n[1] > n[3] {
		return nil, false
	}
	return &store.Area{South: n[0], West: n[1], North: n[2], East: n[3]}, true
}
