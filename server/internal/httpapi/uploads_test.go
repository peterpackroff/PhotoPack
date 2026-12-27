package httpapi

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

// binTrash stands for File Station: it moves the files into #recycle next to them.
type binTrash struct{ moved []string }

func (b *binTrash) Trash(_ context.Context, _ access.User, paths []string) error {
	for _, p := range paths {
		p = filepath.FromSlash(p)
		bin := filepath.Join(filepath.Dir(p), "#recycle")
		if err := os.MkdirAll(bin, 0o755); err != nil {
			return err
		}
		if err := os.Rename(p, filepath.Join(bin, filepath.Base(p))); err != nil {
			return err
		}
		b.moved = append(b.moved, filepath.Base(p))
	}
	return nil
}

func TestUploadAndDelete(t *testing.T) {
	f := newAttach(t)
	bin := &binTrash{}
	f.server.deps.Trash = bin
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

	send := func(user, name, conflict, body string) (int, uploadedJSON) {
		q := url.Values{"name": {name}, "on_conflict": {conflict}, "taken_at": {"2020-05-06T07:08:09Z"}}
		req := httptest.NewRequest(http.MethodPut, "/api/v1/folders/"+folder.ID+"/files?"+q.Encode(), strings.NewReader(body))
		req.Header.Set("X-Test-User", user)
		w := httptest.NewRecorder()
		f.handler.ServeHTTP(w, req)
		var out uploadedJSON
		_ = json.Unmarshal(w.Body.Bytes(), &out)
		return w.Code, out
	}

	if code, _ := send("guest", "n.jpg", "", "one"); code != http.StatusForbidden {
		t.Fatalf("a reader uploaded: %d", code)
	}
	if code, _ := send("parent", "../n.jpg", "", "one"); code != http.StatusBadRequest {
		t.Fatalf("a name that leaves the folder: %d", code)
	}
	code, first := send("parent", "n.jpg", "", "one")
	if code != http.StatusCreated || first.Size != 3 || first.PhotoID == "" {
		t.Fatalf("upload: %d %+v", code, first)
	}
	if code, again := send("parent", "n.jpg", "", "one"); code != http.StatusOK || again.PhotoID != first.PhotoID {
		t.Fatalf("sent again: %d %+v", code, again)
	}
	if code, _ := send("parent", "n.jpg", "", "two"); code != http.StatusConflict {
		t.Fatalf("another file of that name: %d", code)
	}
	if code, both := send("parent", "n.jpg", "keep_both", "two"); code != http.StatusCreated || both.Name != "n (2).jpg" {
		t.Fatalf("keep both: %d %+v", code, both)
	}
	if code, _ := send("parent", "n.jpg", "replace", "three"); code != http.StatusForbidden {
		t.Fatalf("replaced without the Delete right: %d", code)
	}

	check := post(f.handler, "/api/v1/folders/"+folder.ID+"/uploads/check", "parent", `{"items":[{"name":"n.jpg"},{"name":"none.jpg"}]}`)
	var checked struct{ Items []checkedJSON }
	_ = json.Unmarshal(check.Body.Bytes(), &checked)
	if len(checked.Items) != 2 || !checked.Items[0].Exists || checked.Items[0].SHA256 != first.SHA256 || checked.Items[0].Photo == nil || checked.Items[1].Exists {
		t.Fatalf("check: %d %s", check.Code, check.Body)
	}

	del := func(user string) deleteResultJSON {
		var out deleteResultJSON
		_ = json.Unmarshal(post(f.handler, "/api/v1/photos/delete", user, `{"photo_ids":["`+first.PhotoID+`"]}`).Body.Bytes(), &out)
		return out
	}
	if out := del("parent"); out.Deleted != 0 || len(out.Failed) != 1 || len(bin.moved) != 0 {
		t.Fatalf("deleted without the right: %+v", out)
	}
	f.grants["parent"][id] = access.Rights{Read: true, Upload: true, Delete: true}
	if code, replaced := send("parent", "n.jpg", "replace", "three"); code != http.StatusCreated || replaced.Name != "n.jpg" {
		t.Fatalf("replace: %d %+v", code, replaced)
	}
	if out := del("parent"); out.Deleted != 1 || len(bin.moved) != 2 {
		t.Fatalf("delete: %+v %v", out, bin.moved)
	}
	if _, err := os.Stat(filepath.Join(f.root, "photo", "n.jpg")); !os.IsNotExist(err) {
		t.Fatalf("the file is still there: %v", err)
	}
}

func TestUploadIntoAlbumAndMove(t *testing.T) {
	f := newAttach(t)
	rec := post(f.handler, "/api/v1/folders", "admin", `{"name":"Photos","path":"`+filepath.ToSlash(filepath.Join(f.root, "photo"))+`"}`)
	if rec.Code != http.StatusCreated {
		t.Fatalf("attach: %d %s", rec.Code, rec.Body)
	}
	var folder folderJSON
	if err := json.Unmarshal(rec.Body.Bytes(), &folder); err != nil {
		t.Fatal(err)
	}
	f.grants["parent"][access.FolderID(folder.ID)] = access.Rights{Read: true, Upload: true}
	f.scanner.Wait()

	send := func(name, album, body string) uploadedJSON {
		q := url.Values{"name": {name}, "album": {album}}
		req := httptest.NewRequest(http.MethodPut, "/api/v1/folders/"+folder.ID+"/files?"+q.Encode(), strings.NewReader(body))
		req.Header.Set("X-Test-User", "parent")
		w := httptest.NewRecorder()
		f.handler.ServeHTTP(w, req)
		if w.Code != http.StatusCreated {
			t.Fatalf("upload %s into %q: %d %s", name, album, w.Code, w.Body)
		}
		var out uploadedJSON
		_ = json.Unmarshal(w.Body.Bytes(), &out)
		return out
	}
	there := func(rel string) {
		t.Helper()
		if _, err := os.Stat(filepath.Join(f.root, "photo", rel)); err != nil {
			t.Fatalf("%s: %v", rel, err)
		}
	}

	if got := send("a.png", "Screenshots", "one"); got.Name != "a.png" || got.PhotoID == "" {
		t.Fatalf("into the album: %+v", got)
	}
	there("Screenshots/a.png")
	old := send("b.png", "", "two")
	rec = post(f.handler, "/api/v1/albums/move", "parent",
		`{"folder_id":"`+folder.ID+`","path":"Screenshots","create":true,"unsorted_only":true,"photo_ids":["`+old.PhotoID+`"]}`)
	var moved moveResultJSON
	if err := json.Unmarshal(rec.Body.Bytes(), &moved); err != nil || moved.Moved != 1 || moved.IDs[old.PhotoID] == "" {
		t.Fatalf("move: %d %s", rec.Code, rec.Body)
	}
	there("Screenshots/b.png")
}
