package httpapi

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

type ownLogAnswer struct {
	On    bool            `json:"on"`
	Size  int             `json:"size"`
	Items []ownChangeJSON `json:"items"`
}

func readOwnLog(t *testing.T, h http.Handler, user string) ownLogAnswer {
	t.Helper()
	var out ownLogAnswer
	rec := get(h, "/api/v1/log", user)
	if rec.Code != http.StatusOK || json.Unmarshal(rec.Body.Bytes(), &out) != nil {
		t.Fatal(rec.Code, rec.Body.String())
	}
	return out
}

func sendAs(h http.Handler, method, path, user, body string) *httptest.ResponseRecorder {
	r := httptest.NewRequest(method, path, strings.NewReader(body))
	r.Header.Set("X-Test-User", user)
	r.Header.Set("Content-Type", "application/json")
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, r)
	return rec
}

func TestTheOwnLogIsKeptAsTheUserChooses(t *testing.T) {
	h, _ := filesLibrary(t, true)
	if rec := postAs(h, "/api/v1/tags", "admin", `{"photo_ids":["ph-a.jpg","ph-b.jpg"],"tags":["Beach"]}`); rec.Code != http.StatusOK {
		t.Fatal(rec.Code, rec.Body.String())
	}
	rename := func(from, to string) {
		t.Helper()
		if rec := postAs(h, "/api/v1/admin/tags/change", "admin", `{"from":["`+from+`"],"to":"`+to+`"}`); rec.Code != http.StatusOK {
			t.Fatal(rec.Code, rec.Body.String())
		}
		settled(t, h)
	}
	undoOffered := func() bool {
		return strings.Contains(get(h, "/api/v1/admin/activity", "admin").Body.String(), `/undo"`)
	}

	rename("Beach", "Kyst")
	got := readOwnLog(t, h, "admin")
	if !got.On || got.Size != store.DefaultLogSize || len(got.Items) != 1 {
		t.Fatalf("%+v", got)
	}
	x := got.Items[0]
	if x.Kind != "tags" || x.From[0] != "Beach" || x.To != "Kyst" || x.Changed != 2 || x.Failed != 0 || x.Undo != "admin/tags/runs/"+x.ID+"/undo" {
		t.Fatalf("%+v", x)
	}
	if other := readOwnLog(t, h, "parent"); len(other.Items) != 0 {
		t.Fatalf("the change of another user is shown: %+v", other)
	}

	// Somebody else clears only their own.
	if rec := sendAs(h, "DELETE", "/api/v1/log", "parent", ""); rec.Code != http.StatusNoContent || len(readOwnLog(t, h, "admin").Items) != 1 {
		t.Fatal(rec.Code)
	}
	if !undoOffered() {
		t.Fatal("the administrator's log does not offer to undo")
	}
	if rec := sendAs(h, "DELETE", "/api/v1/log", "admin", ""); rec.Code != http.StatusNoContent || len(readOwnLog(t, h, "admin").Items) != 0 {
		t.Fatal(rec.Code)
	}
	if undoOffered() {
		t.Fatal("a change that is deleted is still offered to be undone")
	}
	if rec := postAs(h, "/api/v1/"+x.Undo, "admin", `{}`); rec.Code != http.StatusNotFound {
		t.Fatal("undone after it was deleted", rec.Code)
	}

	// Without a log the change is made, and leaves nothing behind.
	if rec := sendAs(h, "PUT", "/api/v1/log", "admin", `{"on":false}`); rec.Code != http.StatusOK {
		t.Fatal(rec.Code, rec.Body.String())
	}
	rename("Kyst", "Strand")
	if got := readOwnLog(t, h, "admin"); got.On || got.Size != 100 || len(got.Items) != 0 {
		t.Fatalf("%+v", got)
	}
	if tags, _ := settled(t, h); len(tags) != 1 || tags[0].Name != "Strand" || undoOffered() {
		t.Fatalf("%+v", tags)
	}
	// The page of tags is told, so that the bar with the log is not there.
	if page := get(h, "/api/v1/admin/tags", "admin").Body.String(); !strings.Contains(page, `"log":false`) {
		t.Fatal(page)
	}
	for _, body := range []string{`{"size":7}`, `{"size":-1}`} {
		if rec := sendAs(h, "PUT", "/api/v1/log", "admin", body); rec.Code != http.StatusBadRequest {
			t.Fatal(body, rec.Code)
		}
	}
}

func TestTheOwnLogTellsOfPlaces(t *testing.T) {
	h, _ := filesLibrary(t, true)
	change := func(body string) {
		t.Helper()
		if rec := postAs(h, "/api/v1/geotags", "admin", body); rec.Code != http.StatusOK {
			t.Fatal(rec.Code, rec.Body.String())
		}
	}
	change(`{"photo_ids":["ph-a.jpg","ph-b.jpg"],"action":"set","country":"DK","place":"Billund"}`)
	got := readOwnLog(t, h, "admin").Items
	if len(got) != 1 || got[0].Kind != "places" || got[0].Action != "set" || got[0].To != "Billund" || got[0].CountryName != "Denmark" || got[0].Changed != 2 || got[0].Undo == "" {
		t.Fatalf("%+v", got)
	}
	if other := readOwnLog(t, h, "parent").Items; len(other) != 0 {
		t.Fatalf("the change of another user is shown: %+v", other)
	}
	if rec := postAs(h, "/api/v1/"+got[0].Undo, "admin", `{}`); rec.Code != http.StatusOK {
		t.Fatal(rec.Code, rec.Body.String())
	}
	if got = readOwnLog(t, h, "admin").Items; got[0].State != store.TagRunUndone || got[0].Undo != "" {
		t.Fatalf("%+v", got)
	}
	sendAs(h, "DELETE", "/api/v1/log", "admin", "")
	sendAs(h, "PUT", "/api/v1/log", "admin", `{"on":false}`)
	change(`{"photo_ids":["ph-a.jpg"],"action":"clear"}`)
	if got = readOwnLog(t, h, "admin").Items; len(got) != 0 {
		t.Fatalf("cleared and switched off: %+v", got)
	}
}

func TestTheOldestChangesGoWhenThereAreMore(t *testing.T) {
	st, err := store.Open(t.TempDir() + "/index.sqlite")
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	ctx := t.Context()
	add := func(id, user, state string, at int64) {
		t.Helper()
		if err := st.AddTagRun(ctx, store.TagRun{ID: id, User: user, CreatedAt: time.Unix(at, 0), From: []string{"a"}, To: "b", State: state},
			[]store.TagItem{{PhotoID: "p", Name: "p.jpg", State: store.TagItemDone}}); err != nil {
			t.Fatal(err)
		}
	}
	add("going", "peter", store.TagRunRunning, 1)
	add("old", "peter", store.TagRunDone, 2)
	add("new", "peter", store.TagRunDone, 3)
	add("other", "ellen", store.TagRunDone, 1)
	if err := st.SetLogSettings(ctx, "peter", store.LogSettings{On: true, Size: 1}); err != nil {
		t.Fatal(err)
	}
	ids := func(user string) (out string) {
		list, err := st.OwnLog(ctx, user, 0)
		if err != nil {
			t.Fatal(err)
		}
		for _, c := range list {
			out += c.ID + " "
		}
		return out
	}
	if ids("peter") != "new going " || ids("ellen") != "other " {
		t.Fatal(ids("peter"), ids("ellen"))
	}
	if items, err := st.TagItems(ctx, "old"); err != nil || len(items) != 0 {
		t.Fatal(items, err)
	}
	// When the one that was going on is over, it is the oldest.
	if err := st.SetTagRunState(ctx, "going", store.TagRunDone); err != nil || ids("peter") != "new " {
		t.Fatal(err, ids("peter"))
	}
}
