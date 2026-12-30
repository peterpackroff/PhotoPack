package httpapi

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

func TestSharedAlbum(t *testing.T) {
	f := newAttach(t)
	f.server.deps.Auth = headerAuth{
		"admin":  {ID: "admin", Name: "admin", Admin: true},
		"parent": {ID: "parent", Name: "parent", Groups: []string{"family"}},
		"guest":  {ID: "guest", Name: "guest", Groups: []string{"family"}},
	}
	send := func(method, path, user, body string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(method, path, strings.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("X-Test-User", user)
		rec := httptest.NewRecorder()
		f.handler.ServeHTTP(rec, req)
		return rec
	}
	ok := func(rec *httptest.ResponseRecorder, status int) *httptest.ResponseRecorder {
		t.Helper()
		if rec.Code != status {
			t.Fatalf("%d %s", rec.Code, rec.Body)
		}
		return rec
	}

	var own folderJSON
	_ = json.Unmarshal(ok(post(f.handler, "/api/v1/folders", "admin", attachBody("Photos", filepath.Join(f.root, "photo"))), http.StatusCreated).Body.Bytes(), &own)
	shared := filepath.Join(f.root, "family")
	if err := os.Mkdir(shared, 0o755); err != nil {
		t.Fatal(err)
	}
	ok(send("PUT", "/api/v1/admin/team", "admin", `{"group":"family","path":"`+filepath.ToSlash(shared)+`","can_read":true,"can_upload":true,"can_edit":false,"can_mkdir":true}`), http.StatusOK)
	all, err := f.server.deps.Store.TeamAlbums(t.Context())
	if err != nil || len(all) != 1 {
		t.Fatalf("%v %v", all, err)
	}
	team := access.FolderID(all[0].FolderID)
	for _, user := range []string{"parent", "guest"} {
		f.grants[user][access.FolderID(own.ID)] = access.Rights{Read: true, Upload: true, Delete: true}
		f.grants[user][team] = access.Rights{Read: true, Upload: true, Delete: true}
	}
	f.scanner.Wait()

	photos := func(user, query string) []photoJSON {
		var body struct{ Items []photoJSON }
		_ = json.Unmarshal(ok(get(f.handler, "/api/v1/photos"+query, user), http.StatusOK).Body.Bytes(), &body)
		return body.Items
	}
	var id string
	for _, p := range photos("parent", "") {
		if p.Name == "b.jpg" {
			id = p.ID
		}
	}

	// Sharing copies into a new folder; the original stays and is marked.
	ok(send("POST", "/api/v1/team/share", "parent", `{"group":"family","path":"Trip","create":true,"photo_ids":["`+id+`"]}`), http.StatusOK)
	if _, err := os.Stat(filepath.Join(shared, "Trip", "b.jpg")); err != nil {
		t.Fatal(err)
	}
	if n := len(photos("parent", "")); n != 2 {
		t.Fatalf("the copy is among the own photos: %d", n)
	}
	copies := photos("guest", "?folder_id="+all[0].FolderID)
	if len(copies) != 1 {
		t.Fatalf("%+v", copies)
	}
	for _, p := range photos("parent", "") {
		if p.ID == id && (len(p.SharedIn) != 1 || p.SharedIn[0] != "family/Trip") {
			t.Fatalf("%+v", p.SharedIn)
		}
	}

	// Another member may not delete it, and any member may call the album something else, for themselves.
	rec := ok(send("POST", "/api/v1/photos/delete", "guest", `{"photo_ids":["`+copies[0].ID+`"]}`), http.StatusOK)
	if !strings.Contains(rec.Body.String(), "not allowed") {
		t.Fatalf("%s", rec.Body)
	}
	ok(send("PUT", "/api/v1/team/name", "guest", `{"group":"family","name":"Ours"}`), http.StatusOK)

	// A file renamed outside PhotoPack is found again, and can still be taken back.
	if err := os.Rename(filepath.Join(shared, "Trip", "b.jpg"), filepath.Join(shared, "Trip", "beach.jpg")); err != nil {
		t.Fatal(err)
	}
	ok(send("POST", "/api/v1/folders/"+all[0].FolderID+"/scan", "admin", ""), http.StatusAccepted)
	f.scanner.Wait()
	ok(get(f.handler, "/api/v1/team", "parent"), http.StatusOK)
	ok(send("POST", "/api/v1/team/revoke", "parent", `{"photo_ids":["`+id+`"]}`), http.StatusOK)
	if _, err := os.Stat(filepath.Join(shared, "Trip", "beach.jpg")); !os.IsNotExist(err) {
		t.Fatalf("the copy is still there: %v", err)
	}
	if _, err := os.Stat(filepath.Join(f.root, "photo", "b.jpg")); err != nil {
		t.Fatal(err)
	}
}
