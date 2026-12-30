package httpapi

import (
	"encoding/json"
	"maps"
	"net/http/httptest"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/shares"
)

type everyone map[string][]string

func (e everyone) GroupsOf(user string) ([]string, error) {
	if g, ok := e[strings.ToLower(user)]; ok {
		return g, nil
	}
	return nil, os.ErrNotExist
}
func (everyone) GroupExists(string) bool { return true }
func (everyone) Shareable(string) bool   { return true }
func (e everyone) People() []string      { return slices.Sorted(maps.Keys(e)) }

func TestAccessToSharedAlbum(t *testing.T) {
	f := newAttach(t)
	st := f.server.deps.Store
	people := everyone{"mum": {"family"}, "child": {"family"}, "gran": {"elders"}, "boss": {"administrators"}, "uncle": {"elders"}}
	svc, err := shares.New(st.DB(), shares.Options{GroupsOf: people.GroupsOf})
	if err != nil {
		t.Fatal(err)
	}
	f.server.deps.Shares, f.server.deps.Directory = svc, people
	f.server.deps.Auth = headerAuth{
		"boss":  {ID: "boss", Name: "boss", Admin: true, Groups: []string{"administrators"}},
		"mum":   {ID: "mum", Name: "mum", Groups: []string{"family"}},
		"child": {ID: "child", Name: "child", Groups: []string{"family"}},
		"gran":  {ID: "gran", Name: "gran", Groups: []string{"elders"}},
		"uncle": {ID: "uncle", Name: "uncle", Groups: []string{"elders"}},
	}
	call := func(status int, method, path, user, body string) *httptest.ResponseRecorder {
		t.Helper()
		req := httptest.NewRequest(method, path, strings.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("X-Test-User", user)
		rec := httptest.NewRecorder()
		f.handler.ServeHTTP(rec, req)
		if rec.Code != status {
			t.Fatalf("%s %s as %s: %d %s", method, path, user, rec.Code, rec.Body)
		}
		return rec
	}
	shared := filepath.Join(f.root, "photo")
	call(200, "PUT", "/api/v1/admin/team", "boss", `{"group":"family","path":"`+filepath.ToSlash(shared)+`","can_read":true}`)
	f.scanner.Wait()
	all, _ := st.TeamAlbums(t.Context())
	id := all[0].FolderID
	full := access.Rights{Read: true, Upload: true, Delete: true}
	for _, u := range []string{"boss", "mum", "child", "gran"} {
		f.grants[u] = map[access.FolderID]access.Rights{access.FolderID(id): full}
	}
	folder := func(user string) *folderJSON {
		var list []folderJSON
		_ = json.Unmarshal(call(200, "GET", "/api/v1/folders", user, "").Body.Bytes(), &list)
		for _, x := range list {
			if x.ID == id {
				return &x
			}
		}
		return nil
	}

	// Only the members see it: not even the administrator of the NAS, whom DSM lets in.
	if folder("boss") != nil || folder("gran") != nil {
		t.Fatal("somebody outside the group sees the album")
	}
	if x := folder("child"); x == nil || x.Rights.Upload {
		t.Fatalf("%+v", x)
	}

	// One member is made the administrator of the album, the other is not.
	call(204, "PUT", "/api/v1/admin/team/rule", "boss", `{"group":"family","user":"mum","guest":false,"admin":true}`)
	call(403, "PUT", "/api/v1/admin/team/rule", "mum", `{"group":"family","user":"mum","guest":false,"admin":true}`)
	if x := folder("mum"); x == nil || !x.Rights.Upload {
		t.Fatalf("%+v", x)
	}
	call(200, "PUT", "/api/v1/team/name", "mum", `{"group":"family","name":"Ours"}`)
	call(403, "PUT", "/api/v1/team/name", "child", `{"group":"family","name":"Mine"}`)
	call(403, "POST", "/api/v1/shares", "child", `{"kind":"link","folder_id":"`+id+`"}`)
	call(201, "POST", "/api/v1/shares", "mum", `{"kind":"link","folder_id":"`+id+`"}`)

	// Who a member can invite: those who are not members and have not been invited, and who may use PhotoPack.
	call(200, "GET", "/api/v1/me", "uncle", "")
	call(204, "PUT", "/api/v1/admin/permissions", "boss", `{"id":"uncle","use_app":false}`)
	invitable := func() string {
		return strings.TrimSpace(call(200, "GET", "/api/v1/team/people?group=family", "child", "").Body.String())
	}
	if got := invitable(); got != `["boss","gran"]` {
		t.Fatal(got)
	}
	call(404, "GET", "/api/v1/team/people?group=family", "gran", "")
	if rec := call(200, "GET", "/api/v1/team", "child", ""); !strings.Contains(rec.Body.String(), `"can_invite":true`) {
		t.Fatal(rec.Body)
	}

	// A member invites somebody of another group, who can only look.
	call(201, "POST", "/api/v1/shares", "child", `{"kind":"users","folder_id":"`+id+`","user_ids":["gran"],"expires_in_hours":0}`)
	if got := invitable(); got != `["boss"]` {
		t.Fatal(got)
	}
	var with []shareJSON
	_ = json.Unmarshal(call(200, "GET", "/api/v1/shares?scope=with_me", "gran", "").Body.Bytes(), &with)
	if len(with) != 1 || folder("gran") != nil {
		t.Fatalf("%+v", with)
	}
	var seen struct{ Items []photoJSON }
	_ = json.Unmarshal(call(200, "GET", "/api/v1/shares/"+with[0].ID+"/photos", "gran", "").Body.Bytes(), &seen)
	if len(seen.Items) != 2 {
		t.Fatalf("%+v", seen)
	}
	gone := `{"photo_ids":["` + seen.Items[0].ID + `"]}`
	if rec := call(200, "POST", "/api/v1/photos/delete", "gran", gone); !strings.Contains(rec.Body.String(), "not found") {
		t.Fatal(rec.Body)
	}
	var admin []teamAdminJSON
	_ = json.Unmarshal(call(200, "GET", "/api/v1/admin/team", "boss", "").Body.Bytes(), &admin)
	if g := admin[0].Guests; len(g) != 1 || g[0].User != "gran" || g[0].By != "child" || !g[0].CanRead || g[0].CanUpload {
		t.Fatalf("%+v", g)
	}

	// The administrator gives the guest more, but never the right to delete, and then takes everything away.
	call(204, "PUT", "/api/v1/admin/team/rule", "boss", `{"group":"family","user":"gran","guest":true,"can_read":true,"can_upload":true,"can_edit":true}`)
	if x := folder("gran"); x == nil || !x.Rights.Upload || x.Rights.Delete || x.Rights.Share {
		t.Fatalf("%+v", x)
	}
	if rec := call(200, "POST", "/api/v1/photos/delete", "gran", gone); !strings.Contains(rec.Body.String(), "not allowed") {
		t.Fatal(rec.Body)
	}
	call(204, "PUT", "/api/v1/admin/team/rule", "boss", `{"group":"family","user":"gran","guest":true}`)
	call(404, "GET", "/api/v1/shares/"+with[0].ID+"/photos", "gran", "")

	// What is changed for the group follows for its members, except the administrator of the album.
	call(204, "PUT", "/api/v1/admin/team/rule", "boss", `{"group":"family","user":"child","guest":false,"can_read":true}`)
	call(200, "PUT", "/api/v1/admin/team", "boss", `{"group":"family","path":"","can_read":true,"can_upload":true}`)
	if x := folder("child"); x == nil || !x.Rights.Upload {
		t.Fatalf("%+v", x)
	}

	// Who may not use PhotoPack is not let in.
	call(200, "GET", "/api/v1/me", "child", "")
	call(204, "PUT", "/api/v1/admin/permissions", "boss", `{"id":"child","use_app":false}`)
	call(403, "GET", "/api/v1/folders", "child", "")

	var lines struct{ Items []activityJSON }
	_ = json.Unmarshal(call(200, "GET", "/api/v1/admin/activity", "boss", "").Body.Bytes(), &lines)
	call(403, "GET", "/api/v1/admin/activity", "mum", "")
	text, _ := json.Marshal(lines)
	for _, want := range []string{"Invited {0} to see {1}", `["gran","Ours"]`, "Changed access for {0} in {1}", "Renamed the shared album {0} to {1}"} {
		if !strings.Contains(string(text), want) {
			t.Errorf("not in the log: %s\n%s", want, text)
		}
	}
}

// Every address that changes something is either called something in the log, or left out on purpose.
func TestEveryChangeHasAName(t *testing.T) {
	files, _ := filepath.Glob("*.go")
	route := regexp.MustCompile(`HandleFunc\("((POST|PUT|PATCH|DELETE) /api/[^"]+)"`)
	for _, name := range files {
		text, err := os.ReadFile(name)
		if err != nil {
			t.Fatal(err)
		}
		for _, m := range route.FindAllStringSubmatch(string(text), -1) {
			if events[m[1]] == nil && !unlogged[m[1]] {
				t.Errorf("%s is not named in the log", m[1])
			}
		}
	}
	for pattern := range events {
		found := false
		for _, name := range files {
			text, _ := os.ReadFile(name)
			found = found || (name != "activity.go" && strings.Contains(string(text), `"`+pattern+`"`))
		}
		if !found {
			t.Errorf("%s does not exist", pattern)
		}
	}
}
