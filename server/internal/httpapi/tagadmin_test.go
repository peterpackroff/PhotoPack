package httpapi

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/exif"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

func postAs(h http.Handler, path, user, body string) *httptest.ResponseRecorder {
	r := httptest.NewRequest(http.MethodPost, path, strings.NewReader(body))
	r.Header.Set("X-Test-User", user)
	r.Header.Set("Content-Type", "application/json")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, r)
	return rec
}

// settled waits until no change of tags is running.
func settled(t *testing.T, h http.Handler) (tags []tagJSON, runs []store.TagRun) {
	t.Helper()
	for range 200 {
		rec := get(h, "/api/v1/admin/tags", "admin")
		var out struct {
			Tags []tagJSON      `json:"tags"`
			Runs []store.TagRun `json:"runs"`
		}
		if rec.Code != http.StatusOK || json.Unmarshal(rec.Body.Bytes(), &out) != nil {
			t.Fatal(rec.Code, rec.Body.String())
		}
		if !slices.ContainsFunc(out.Runs, func(r store.TagRun) bool {
			return r.State == store.TagRunRunning || r.State == store.TagRunUndoing
		}) {
			return out.Tags, out.Runs
		}
		time.Sleep(10 * time.Millisecond)
	}
	t.Fatal("the run does not end")
	return nil, nil
}

func TestAnAdministratorMergesTagsAndTakesItBack(t *testing.T) {
	h, root := filesLibrary(t, true)
	for body, ids := range map[string]string{`"Beach"`: `"ph-a.jpg","ph-c.heic"`, `"Strand"`: `"ph-b.jpg","ph-c.heic"`} {
		if rec := postAs(h, "/api/v1/tags", "parent", `{"photo_ids":[`+ids+`],"tags":[`+body+`]}`); rec.Code != http.StatusOK {
			t.Fatal(rec.Code, rec.Body.String())
		}
	}
	tagsOf := func(name string) []string {
		data, _ := fileOf(t, root, name)
		got := exif.ReadKeywords(strings.NewReader(string(data)), int64(len(data)))
		slices.Sort(got)
		return got
	}

	if rec := postAs(h, "/api/v1/admin/tags/change", "parent", `{"from":["Beach"],"to":""}`); rec.Code != http.StatusForbidden {
		t.Fatal("somebody who is no administrator changed tags", rec.Code)
	}
	if rec := postAs(h, "/api/v1/admin/tags/change", "admin", `{"from":["Beach","Strand"],"to":"Kyst"}`); rec.Code != http.StatusOK {
		t.Fatal(rec.Code, rec.Body.String())
	}
	tags, runs := settled(t, h)
	if len(tags) != 1 || tags[0] != (tagJSON{"Kyst", 3}) || runs[0].State != store.TagRunDone || runs[0].Changed != 3 || runs[0].Failed != 0 {
		t.Fatalf("%+v %+v", tags, runs)
	}
	for _, n := range []string{"a.jpg", "b.jpg", "c.heic"} {
		if got := tagsOf(n); !slices.Equal(got, []string{"Kyst"}) {
			t.Fatalf("%s has %q", n, got)
		}
	}

	if rec := postAs(h, "/api/v1/admin/tags/runs/"+runs[0].ID+"/undo", "admin", `{}`); rec.Code != http.StatusOK {
		t.Fatal(rec.Code, rec.Body.String())
	}
	_, runs = settled(t, h)
	if runs[0].State != store.TagRunUndone || runs[0].Failed != 0 {
		t.Fatalf("%+v", runs)
	}
	if a, c := tagsOf("a.jpg"), tagsOf("c.heic"); !slices.Equal(a, []string{"Beach"}) || !slices.Equal(c, []string{"Beach", "Strand"}) {
		t.Fatalf("%q %q", a, c)
	}
}

func TestAUserWhoMayManageTagsChangesThem(t *testing.T) {
	h, _ := filesLibrary(t, true)
	if rec := postAs(h, "/api/v1/tags", "parent", `{"photo_ids":["ph-a.jpg"],"tags":["Beach"]}`); rec.Code != http.StatusOK {
		t.Fatal(rec.Code, rec.Body.String())
	}
	if rec := get(h, "/api/v1/admin/tags", "parent"); rec.Code != http.StatusForbidden {
		t.Fatal("tags without the right", rec.Code)
	}
	get(h, "/api/v1/me", "parent") // the administrator chooses among those who have been here
	put := httptest.NewRequest(http.MethodPut, "/api/v1/admin/permissions", strings.NewReader(`{"id":"parent","create_places":false,"edit_shared":true,"create_tags":true,"manage_tags":true}`))
	put.Header.Set("X-Test-User", "admin")
	put.Header.Set("Content-Type", "application/json")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, put)
	if rec.Code != http.StatusNoContent {
		t.Fatal(rec.Code, rec.Body.String())
	}
	if rec := postAs(h, "/api/v1/admin/tags/change", "parent", `{"from":["Beach"],"to":"Kyst"}`); rec.Code != http.StatusOK {
		t.Fatal(rec.Code, rec.Body.String())
	}
	tags, runs := settled(t, h)
	if len(tags) != 1 || tags[0].Name != "Kyst" || len(runs) != 1 {
		t.Fatalf("%+v %+v", tags, runs)
	}
}

func TestATagGetsACategoryWithoutAnyFileBeingWritten(t *testing.T) {
	h, _ := filesLibrary(t, true)
	if rec := postAs(h, "/api/v1/tags", "parent", `{"photo_ids":["ph-a.jpg"],"tags":["Beach"]}`); rec.Code != http.StatusOK {
		t.Fatal(rec.Code, rec.Body.String())
	}
	if rec := postAs(h, "/api/v1/admin/tags/change", "admin", `{"from":["Beach"],"to":"Beach","category":"nothing"}`); rec.Code != http.StatusBadRequest {
		t.Fatal("an unknown category", rec.Code)
	}
	if rec := postAs(h, "/api/v1/admin/tags/change", "admin", `{"from":["Beach"],"to":"Beach","category":"beach_access"}`); rec.Code != http.StatusOK {
		t.Fatal(rec.Code, rec.Body.String())
	}
	rec := get(h, "/api/v1/admin/tags", "admin")
	if !strings.Contains(rec.Body.String(), `"category":"beach_access"`) || strings.Contains(rec.Body.String(), `"from"`) {
		t.Fatal(rec.Body.String())
	}
}
