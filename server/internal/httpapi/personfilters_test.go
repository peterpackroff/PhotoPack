package httpapi

import (
	"encoding/json"
	"net/http"
	"slices"
	"testing"
)

func TestTheFiltersOfAPersonHoldOnlyWhatTheUserMaySee(t *testing.T) {
	env := newPeopleLibrary(t)
	var a, b personJSON
	for _, p := range listPeopleAs(t, env.h, "parent", "?min_photos=1").Items {
		if p.Faces == 3 {
			b = p
		} else {
			a = p
		}
	}
	read := func(user, id string) (personFiltersJSON, int) {
		rec := peopleCall(env.h, http.MethodGet, "/api/v1/people/"+id+"/filters", user, "")
		var out personFiltersJSON
		if rec.Code == http.StatusOK {
			if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
				t.Fatal(err)
			}
		}
		return out, rec.Code
	}
	if got, code := read("parent", a.ID); code != 200 || len(got.Photos) != 2 || len(got.People) != 0 {
		t.Errorf("who has no name is not listed: %d %+v", code, got)
	}
	if rec := peopleCall(env.h, http.MethodPost, "/api/v1/people/"+b.ID+"/name", "parent", `{"name":"Bo"}`); rec.Code != 200 {
		t.Fatalf("naming: %d %s", rec.Code, rec.Body)
	}
	got, _ := read("parent", a.ID)
	if len(got.People) != 1 || got.People[0].Name != "Bo" || len(got.People[0].In) != 1 || got.Photos[got.People[0].In[0]] != famPic {
		t.Errorf("Bo is in one photo of A: %+v", got)
	}
	if len(got.Places) != 1 || got.Places[0].Name != "" || !slices.Equal(got.Places[0].In, []int{0, 1}) || len(got.Albums) != 0 || len(got.Tags) != 0 {
		t.Errorf("the photos have no place, album or tag: %+v", got)
	}
	if got, code := read("guest", a.ID); code != 200 || !slices.Equal(got.Photos, []string{pubPic}) || len(got.People) != 0 {
		t.Errorf("the guest sees nothing of the private folder: %d %+v", code, got)
	}
	if _, code := read("guest", b.ID); code != http.StatusNotFound {
		t.Errorf("B is only in the private folder: %d", code)
	}
}
