package httpapi

import (
	"compress/gzip"
	"io"
	"net/http/httptest"
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

func TestAlbums(t *testing.T) {
	f := newAttach(t)
	rec := post(f.handler, "/api/v1/folders", "admin", `{"name":"Photos","path":"`+filepath.ToSlash(filepath.Join(f.root, "photo"))+`"}`)
	if rec.Code != http.StatusCreated {
		t.Fatalf("attach: %d %s", rec.Code, rec.Body)
	}
	var folder folderJSON
	if err := json.Unmarshal(rec.Body.Bytes(), &folder); err != nil {
		t.Fatal(err)
	}
	id := access.FolderID(folder.ID)
	f.grants["parent"][id] = access.Rights{Read: true, Upload: true}
	f.grants["guest"][id] = access.Rights{Read: true}
	f.scanner.Wait()
	albumsOf := func(user string) []albumJSON {
		var body struct{ Items []albumJSON }
		rec := get(f.handler, "/api/v1/albums", user)
		if rec.Code != http.StatusOK {
			t.Fatalf("albums: %d %s", rec.Code, rec.Body)
		}
		if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil {
			t.Fatal(err)
		}
		return body.Items
	}
	if a := albumsOf("parent"); len(a) != 1 || a[0].Name != "2024" || a[0].Count != 1 || len(a[0].Covers) != 1 || !a[0].Writable {
		t.Fatalf("%+v", a)
	}

	if rec := post(f.handler, "/api/v1/albums", "guest", `{"folder_id":"`+folder.ID+`","name":"Ferie"}`); rec.Code != http.StatusForbidden {
		t.Fatalf("a reader made an album: %d", rec.Code)
	}
	if rec := post(f.handler, "/api/v1/albums", "parent", `{"folder_id":"`+folder.ID+`","name":"Ferie"}`); rec.Code != http.StatusCreated {
		t.Fatalf("create: %d %s", rec.Code, rec.Body)
	}

	var all struct{ Items []photoJSON }
	_ = json.Unmarshal(get(f.handler, "/api/v1/photos", "parent").Body.Bytes(), &all)
	var moving string
	for _, p := range all.Items {
		if p.Name == "b.jpg" {
			moving = p.ID
		}
	}
	rec = post(f.handler, "/api/v1/albums/move", "parent", `{"folder_id":"`+folder.ID+`","path":"Ferie","photo_ids":["`+moving+`"]}`)
	var result moveResultJSON
	_ = json.Unmarshal(rec.Body.Bytes(), &result)
	if rec.Code != http.StatusOK || result.Moved != 1 || len(result.Failed) != 0 {
		t.Fatalf("move: %d %s", rec.Code, rec.Body)
	}
	if _, err := os.Stat(filepath.Join(f.root, "photo", "Ferie", "b.jpg")); err != nil {
		t.Fatal(err)
	}
	var in struct{ Items []photoJSON }
	_ = json.Unmarshal(get(f.handler, "/api/v1/photos?folder_id="+folder.ID+"&album=Ferie", "parent").Body.Bytes(), &in)
	if len(in.Items) != 1 || in.Items[0].Name != "b.jpg" || in.Items[0].ID == moving {
		t.Fatalf("%+v", in.Items)
	}

	f.grants["parent"][id] = access.Rights{Read: true, Upload: true, Delete: true}
	if rec := post(f.handler, "/api/v1/albums/delete", "parent", `{"folder_id":"`+folder.ID+`","path":"Ferie"}`); rec.Code != http.StatusConflict {
		t.Fatalf("an album with a photo was deleted: %d %s", rec.Code, rec.Body)
	}
	f.server.deps.Trash = &binTrash{}
	if err := os.Mkdir(filepath.Join(f.root, "photo", "Tom"), 0o755); err != nil {
		t.Fatal(err)
	}
	if rec := post(f.handler, "/api/v1/albums/delete", "parent", `{"folder_id":"`+folder.ID+`","path":"Tom"}`); rec.Code != http.StatusOK {
		t.Fatalf("delete an empty album: %d %s", rec.Code, rec.Body)
	}
	if _, err := os.Stat(filepath.Join(f.root, "photo", "Tom")); !os.IsNotExist(err) {
		t.Fatalf("the album is still there: %v", err)
	}

	// The months of the whole list, which the app and the web compare with what they have kept.
	var months struct{ Items []monthJSON }
	first := get(f.handler, "/api/v1/photos/months", "parent").Body.String()
	if err := json.Unmarshal([]byte(first), &months); err != nil || len(months.Items) == 0 || len(months.Items[0].Month) != 7 || months.Items[0].Hash == "" {
		t.Fatalf("months: %s", first)
	}
	req := httptest.NewRequest(http.MethodGet, "/api/v1/photos/months", nil)
	req.Header.Set("X-Test-User", "parent")
	req.Header.Set("Accept-Encoding", "gzip")
	packed := httptest.NewRecorder()
	f.handler.ServeHTTP(packed, req)
	if packed.Header().Get("Content-Encoding") != "gzip" {
		t.Fatalf("not compressed: %v", packed.Header())
	}
	zip, err := gzip.NewReader(packed.Body)
	if err != nil {
		t.Fatal(err)
	}
	if plain, err := io.ReadAll(zip); err != nil || string(plain) != first {
		t.Fatalf("the same list twice is the same months: %s %v", plain, err)
	}
}
