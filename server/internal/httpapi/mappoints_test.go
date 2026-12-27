package httpapi

import (
	"encoding/json"
	"fmt"
	"net/http"
	"testing"
)

func TestTheMapPointsLeadToTheirPhotos(t *testing.T) {
	h := placesLibrary(t)
	rec := send(h, http.MethodGet, "/api/v1/places/map", "admin", "")
	if rec.Code != http.StatusOK {
		t.Fatalf("answered %d", rec.Code)
	}
	var points []mapPointJSON
	if err := json.Unmarshal(rec.Body.Bytes(), &points); err != nil {
		t.Fatal(err)
	}
	for _, p := range points {
		path := fmt.Sprintf("/api/v1/photos?bbox=%g,%g,%g,%g", p.South, p.West, p.North, p.East)
		got, code := list(t, h, path, "admin")
		if code != http.StatusOK || len(got.Items) < p.Count {
			t.Fatalf("%s: %d, %d photos, want %d", path, code, len(got.Items), p.Count)
		}
	}
	if _, code := list(t, h, "/api/v1/photos?bbox=1,2,3", "admin"); code != http.StatusBadRequest {
		t.Fatalf("a bad bbox answered %d", code)
	}
}
