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
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

func TestOverRules(t *testing.T) {
	now := time.Date(2026, 6, 1, 0, 0, 0, 0, time.UTC)
	file := func(name string, daysAgo int, bytes int64) binned {
		return binned{item: store.Recycled{RelPath: name, DeletedAt: now.AddDate(0, 0, -daysAgo)}, bytes: bytes}
	}
	files := []binned{file("a", 1, 1<<29), file("b", 40, 1<<29), file("c", 100, 1<<29)}
	for _, c := range []struct {
		rules store.RecycleRules
		want  string
	}{
		{store.RecycleRules{}, ""},
		{store.RecycleRules{Days: 30}, "bc"},
		{store.RecycleRules{Days: 365}, ""},
		{store.RecycleRules{Gigabytes: 1}, "c"},
		{store.RecycleRules{Photos: 1}, "bc"},
		{store.RecycleRules{Days: 90, Photos: 2}, "c"},
		{store.RecycleRules{Days: 30, Gigabytes: 5}, "bc"},
	} {
		got := ""
		for _, f := range overRules(files, c.rules, now) {
			got += f.item.RelPath
		}
		if got != c.want {
			t.Errorf("%+v removes %q, want %q", c.rules, got, c.want)
		}
	}
}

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

func (b *binTrash) TrashFolder(_ context.Context, _ access.User, dir string) error {
	return os.RemoveAll(filepath.FromSlash(dir))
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

	// Only who deleted a file sees it in the recycle bin, and can put it back.
	f.grants["guest"][id] = access.Rights{Read: true, Upload: true, Delete: true}
	binned := func(user string) []recycledJSON {
		var out struct{ Items []recycledJSON }
		_ = json.Unmarshal(get(f.handler, "/api/v1/recycle", user).Body.Bytes(), &out)
		return out.Items
	}
	restore := func(user string) restoreResultJSON {
		var out restoreResultJSON
		_ = json.Unmarshal(post(f.handler, "/api/v1/recycle/restore", user, `{"items":[{"folder_id":"`+folder.ID+`","path":"n.jpg"}]}`).Body.Bytes(), &out)
		return out
	}
	if items := binned("parent"); len(items) != 1 || items[0].Path != "n.jpg" {
		t.Fatalf("own deletions: %+v", items)
	}
	if items := binned("guest"); len(items) != 0 {
		t.Fatalf("another user's deletions: %+v", items)
	}
	if out := restore("guest"); out.Restored != 0 || len(out.Failed) != 1 {
		t.Fatalf("restored another user's file: %+v", out)
	}
	if out := restore("parent"); out.Restored != 1 {
		t.Fatalf("restore: %+v", out)
	}

	// The log of the user says so too, and takes the last deletion back; the one before was restored in the recycle bin.
	del("parent")
	lines := readOwnLog(t, f.handler, "parent").Items
	if len(lines) != 2 || lines[0].Kind != "deleted" || lines[0].Changed != 1 || lines[0].Undo == "" || lines[1].Undo != "" {
		t.Fatalf("the log: %+v", lines)
	}
	if rec := post(f.handler, "/api/v1/"+lines[0].Undo, "guest", "{}"); rec.Code != http.StatusNotFound {
		t.Fatalf("undid the deletion of another user: %d", rec.Code)
	}
	if rec := post(f.handler, "/api/v1/"+lines[0].Undo, "parent", "{}"); rec.Code != http.StatusOK {
		t.Fatalf("undo: %d %s", rec.Code, rec.Body)
	}
	if lines = readOwnLog(t, f.handler, "parent").Items; lines[0].State != store.TagRunUndone || lines[0].Undo != "" || len(binned("parent")) != 0 {
		t.Fatalf("after undo: %+v", lines)
	}
	// Clearing the log leaves what is in the recycle bin there.
	del("parent")
	sendAs(f.handler, "DELETE", "/api/v1/log", "parent", "")
	if left := readOwnLog(t, f.handler, "parent").Items; len(left) != 0 || len(binned("parent")) != 1 {
		t.Fatalf("after clearing: %+v", left)
	}
	if out := restore("parent"); out.Restored != 1 {
		t.Fatalf("restore after clearing: %+v", out)
	}
	if data, err := os.ReadFile(filepath.Join(f.root, "photo", "n.jpg")); err != nil || string(data) != "three" {
		t.Fatalf("not back: %q %v", data, err)
	}
	if items := binned("parent"); len(items) != 0 {
		t.Fatalf("still in the bin: %+v", items)
	}

	// Emptying deletes for good what the user deleted, and nothing else in the bin.
	if out := del("parent"); out.Deleted != 1 {
		t.Fatalf("delete again: %+v", out)
	}
	items := binned("parent")
	if len(items) != 1 || items[0].TakenAt == "" {
		t.Fatalf("deleted again: %+v", items)
	}
	other := filepath.Join(f.root, "photo", "#recycle", "other.jpg")
	if err := os.WriteFile(other, []byte("x"), 0o644); err != nil {
		t.Fatal(err)
	}
	purge := func(user, body string) purgeResultJSON {
		var out purgeResultJSON
		_ = json.Unmarshal(post(f.handler, "/api/v1/recycle/purge", user, body).Body.Bytes(), &out)
		return out
	}
	if out := purge("guest", `{"all":true}`); out.Purged != 0 {
		t.Fatalf("purged another user's file: %+v", out)
	}
	if out := purge("parent", `{"all":true}`); out.Purged != 1 || len(out.Failed) != 0 {
		t.Fatalf("purge: %+v", out)
	}
	if _, err := os.Stat(filepath.Join(f.root, "photo", "#recycle", "n.jpg")); !os.IsNotExist(err) {
		t.Fatalf("still in the recycle bin: %v", err)
	}
	if _, err := os.Stat(other); err != nil {
		t.Fatalf("deleted more than the user's own: %v", err)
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

func TestFavoriteHideDateAndDuplicate(t *testing.T) {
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
	f.grants["guest"][access.FolderID(folder.ID)] = access.Rights{Read: true}
	f.scanner.Wait()

	photos := func(user string) map[string]photoJSON {
		got, code := list(t, f.handler, "/api/v1/photos", user)
		if code != http.StatusOK {
			t.Fatalf("list: %d", code)
		}
		out := map[string]photoJSON{}
		for _, p := range got.Items {
			out[p.Name] = p
		}
		return out
	}
	change := func(path, user, body string) changedJSON {
		w := post(f.handler, "/api/v1/photos/"+path, user, body)
		if w.Code != http.StatusOK {
			t.Fatalf("%s: %d %s", path, w.Code, w.Body)
		}
		var out changedJSON
		_ = json.Unmarshal(w.Body.Bytes(), &out)
		return out
	}

	before := photos("parent")
	a, b := before["a.jpg"], before["b.jpg"]
	if a.AddedAt == "" || !a.InAlbum || b.InAlbum || a.Edited || a.Mine || a.SharedWithMe {
		t.Fatalf("new photos: %+v %+v", a, b)
	}
	ids := `{"photo_ids":["` + a.ID + `","nothing"]`
	if out := change("favorite", "guest", ids+`,"favorite":true}`); out.Changed != 1 || len(out.Failed) != 1 || out.Failed[0].Error != "not found" {
		t.Fatalf("favorite: %+v", out)
	}
	// Nothing can be hidden: the route is gone.
	if w := post(f.handler, "/api/v1/photos/hide", "guest", ids+`,"hidden":true}`); w.Code == http.StatusOK {
		t.Fatalf("hide is still there: %s", w.Body)
	}
	if g, p := photos("guest")["a.jpg"], photos("parent")["a.jpg"]; !g.Favorite || p.Favorite {
		t.Fatalf("marks are per user: %+v %+v", g, p)
	}
	date := `{"photo_ids":["` + a.ID + `"],"taken_at":"2001-02-03T04:05:06Z"}`
	if out := change("date", "guest", date); out.Changed != 0 || out.Failed[0].Error != "not allowed" {
		t.Fatalf("a reader changed a date: %+v", out)
	}
	change("date", "parent", date)
	if out := change("duplicate", "parent", `{"photo_ids":["`+a.ID+`"]}`); out.Changed != 1 {
		t.Fatalf("duplicate: %+v", out)
	}
	if w := post(f.handler, "/api/v1/folders/"+folder.ID+"/scan", "admin", ""); w.Code >= 300 {
		t.Fatalf("scan: %d %s", w.Code, w.Body)
	}
	f.scanner.Wait()
	after := photos("parent")
	for _, name := range []string{"a.jpg", "a (2).jpg"} {
		if p := after[name]; p.TakenAt != "2001-02-03T04:05:06Z" || !p.Edited {
			t.Fatalf("%s: %+v", name, p)
		}
	}
	if after["a.jpg"].AddedAt != a.AddedAt {
		t.Fatalf("added_at changed: %s %s", a.AddedAt, after["a.jpg"].AddedAt)
	}
}

func TestRecycleRules(t *testing.T) {
	f := newAttach(t)
	f.server.deps.Trash = &binTrash{}
	rec := post(f.handler, "/api/v1/folders", "admin", `{"name":"Photos","path":"`+filepath.ToSlash(filepath.Join(f.root, "photo"))+`"}`)
	if rec.Code != http.StatusCreated {
		t.Fatalf("attach: %d %s", rec.Code, rec.Body)
	}
	var folder folderJSON
	if err := json.Unmarshal(rec.Body.Bytes(), &folder); err != nil {
		t.Fatal(err)
	}
	f.grants["parent"][access.FolderID(folder.ID)] = access.Rights{Read: true, Upload: true, Delete: true}
	f.scanner.Wait()

	req := httptest.NewRequest(http.MethodPut, "/api/v1/folders/"+folder.ID+"/files?name=old.jpg", strings.NewReader("one"))
	req.Header.Set("X-Test-User", "parent")
	up := httptest.NewRecorder()
	f.handler.ServeHTTP(up, req)
	var photo uploadedJSON
	_ = json.Unmarshal(up.Body.Bytes(), &photo)
	post(f.handler, "/api/v1/photos/delete", "parent", `{"photo_ids":["`+photo.PhotoID+`"]}`)
	binned := filepath.Join(f.root, "photo", "#recycle", "old.jpg")
	there := func() bool { _, err := os.Stat(binned); return err == nil }
	if !there() {
		t.Fatalf("not in the recycle bin: %d %s", up.Code, up.Body)
	}

	put := func(user, body string) int {
		req := httptest.NewRequest(http.MethodPut, "/api/v1/recycle/rules", strings.NewReader(body))
		req.Header.Set("X-Test-User", user)
		w := httptest.NewRecorder()
		f.handler.ServeHTTP(w, req)
		return w.Code
	}
	empty := func() {
		if err := f.server.emptyByRules(context.Background()); err != nil {
			t.Fatal(err)
		}
	}
	now := f.server.now
	later := func() time.Time { return now().AddDate(0, 0, 31) }
	f.server.now = later

	if got := get(f.handler, "/api/v1/recycle/rules", "parent").Body.String(); !strings.Contains(got, `"older_than_days":0`) || !strings.Contains(got, `"max_photos":0`) {
		t.Fatalf("a rule is on from the start: %s", got)
	}
	if empty(); !there() {
		t.Fatal("removed although no rule is on")
	}
	if code := put("parent", `{"older_than_days":1,"max_gigabytes":0,"max_photos":0}`); code != http.StatusBadRequest {
		t.Fatalf("a choice that is not there: %d", code)
	}
	if code := put("guest", `{"older_than_days":30,"max_gigabytes":0,"max_photos":0}`); code != http.StatusOK {
		t.Fatalf("save: %d", code)
	}
	if empty(); !there() {
		t.Fatal("the rule of another user removed the file")
	}
	if code := put("parent", `{"older_than_days":30,"max_gigabytes":0,"max_photos":0}`); code != http.StatusOK {
		t.Fatalf("save: %d", code)
	}
	f.server.now = now
	if empty(); !there() {
		t.Fatal("removed before it was old enough")
	}
	f.server.now = later
	if empty(); there() {
		t.Fatal("an old file was not removed")
	}
}

// The setup of the first login is kept per user, so that the web page does not ask again after the app.
func TestSetupDone(t *testing.T) {
	f := newAttach(t)
	call := func(method, path, user string) (int, userJSON) {
		req := httptest.NewRequest(method, path, nil)
		req.Header.Set("X-Test-User", user)
		w := httptest.NewRecorder()
		f.handler.ServeHTTP(w, req)
		var me userJSON
		_ = json.Unmarshal(w.Body.Bytes(), &me)
		return w.Code, me
	}
	if _, me := call(http.MethodGet, "/api/v1/me", "parent"); me.SetupDone {
		t.Fatal("done before it was done")
	}
	if code, _ := call(http.MethodPut, "/api/v1/me/setup", "parent"); code != http.StatusNoContent {
		t.Fatalf("setup: %d", code)
	}
	if _, me := call(http.MethodGet, "/api/v1/me", "parent"); !me.SetupDone {
		t.Fatal("not kept")
	}
	if _, me := call(http.MethodGet, "/api/v1/me", "admin"); me.SetupDone {
		t.Fatal("another user's setup counted")
	}
}
