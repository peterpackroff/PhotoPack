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

func TestTheFavoritesAreEachUsersOwnAndHaveTheirFilters(t *testing.T) {
	env := newPeopleLibrary(t)
	if rec := peopleCall(env.h, http.MethodPost, "/api/v1/photos/favorite", "parent", `{"photo_ids":["`+famPic+`"],"favorite":true}`); rec.Code != 200 {
		t.Fatalf("favorite: %d %s", rec.Code, rec.Body)
	}
	if got, code := list(t, env.h, "/api/v1/photos?favorite=true", "parent"); code != 200 || len(got.Items) != 1 || got.Items[0].ID != famPic {
		t.Errorf("only the favorite: %d %+v", code, got)
	}
	if got, code := list(t, env.h, "/api/v1/photos?favorite=true", "guest"); code != 200 || len(got.Items) != 0 {
		t.Errorf("the guest has none: %d %+v", code, got)
	}
	if _, code := list(t, env.h, "/api/v1/photos?day=13-01", "parent"); code != http.StatusBadRequest {
		t.Errorf("a day that is not one: %d", code)
	}
	all, _ := list(t, env.h, "/api/v1/photos", "parent")
	day := all.Items[0].TakenAt[5:10]
	if got, code := list(t, env.h, "/api/v1/photos?day="+day, "parent"); code != 200 || len(got.Items) == 0 {
		t.Errorf("the photos of %s: %d %+v", day, code, got)
	}
	rec := peopleCall(env.h, http.MethodGet, "/api/v1/favorites/filters", "parent", "")
	var filters personFiltersJSON
	if err := json.Unmarshal(rec.Body.Bytes(), &filters); err != nil {
		t.Fatal(err)
	}
	if !slices.Equal(filters.Photos, []string{famPic}) || len(filters.Places) != 1 {
		t.Errorf("the filters of the favorites: %+v", filters)
	}
}
