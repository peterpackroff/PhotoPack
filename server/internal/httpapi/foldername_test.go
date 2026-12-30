package httpapi

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

// ownDisk has one folder that is the user's own.
type ownDisk struct{ user, root string }

func (ownDisk) PrivateFolder(context.Context, access.User) (string, error) { return "", nil }
func (d *ownDisk) RenameOwn(u access.User, root, name string) (string, bool, error) {
	if u.Name != d.user || filepath.ToSlash(root) != d.root {
		return "", false, nil
	}
	to := filepath.ToSlash(filepath.Join(filepath.Dir(root), name))
	err := os.Rename(root, to)
	if err == nil {
		d.root = to
	}
	return to, true, err
}

func TestFolderNames(t *testing.T) {
	f := newAttach(t)
	attach := func(name, dir string) string {
		var out folderJSON
		_ = json.Unmarshal(post(f.handler, "/api/v1/folders", "admin", attachBody(name, filepath.Join(f.root, dir))).Body.Bytes(), &out)
		return out.ID
	}
	shared, own := attach("Family", "photo"), attach("PhotoPack", "private-family")
	f.scanner.Wait()
	disk := &ownDisk{"parent", filepath.ToSlash(filepath.Join(f.root, "private-family"))}
	f.server.deps.Private = disk
	if err := f.server.deps.Store.SetUserFolder(t.Context(), "parent", own); err != nil {
		t.Fatal(err)
	}
	f.grants["parent"][access.FolderID(shared)] = access.Rights{Read: true}
	f.grants["guest"][access.FolderID(shared)] = access.Rights{Read: true}
	f.grants["parent"][access.FolderID(own)] = access.Rights{Read: true}
	name := func(user, id, name string, status int) {
		t.Helper()
		body, _ := json.Marshal(map[string]string{"name": name})
		req := httptest.NewRequest(http.MethodPut, "/api/v1/folders/"+id+"/name", strings.NewReader(string(body)))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("X-Test-User", user)
		rec := httptest.NewRecorder()
		f.handler.ServeHTTP(rec, req)
		if rec.Code != status {
			t.Fatalf("%d %s", rec.Code, rec.Body)
		}
	}
	expect := func(user, id, want string, mine bool) {
		t.Helper()
		var list []folderJSON
		_ = json.Unmarshal(get(f.handler, "/api/v1/folders", user).Body.Bytes(), &list)
		for _, x := range list {
			if x.ID == id {
				if x.Name != want || x.Own != mine {
					t.Fatalf("%+v, want %q", x, want)
				}
				return
			}
		}
		t.Fatalf("%s does not see %s", user, id)
	}
	expect("parent", own, "Personal PhotoPack", true)
	name("parent", shared, " Grandma ", http.StatusOK)
	expect("parent", shared, "Grandma", false)
	expect("guest", shared, "Family", false)
	name("parent", shared, "  ", http.StatusBadRequest)
	name("guest", own, "Mine", http.StatusNotFound)

	photos, err := f.server.deps.Store.PhotosOfFolder(t.Context(), own)
	if err != nil || len(photos) != 1 {
		t.Fatalf("%v %v", photos, err)
	}
	name("parent", own, "Our photos", http.StatusOK)
	f.scanner.Wait()
	expect("parent", own, "Our photos", true)
	folder, _ := f.server.deps.Store.Folder(t.Context(), own)
	if filepath.Base(folder.RootPath) != "Our photos" {
		t.Fatalf("%+v", folder)
	}
	after, err := f.server.deps.Store.PhotosOfFolder(t.Context(), own)
	if err != nil || len(after) != 1 || after[0].ID != photos[0].ID {
		t.Fatalf("the photos are no longer the same ones: %v %v", after, err)
	}
	if rec := get(f.handler, "/api/v1/photos/"+after[0].ID+"/original", "parent"); rec.Code != http.StatusOK {
		t.Fatalf("%d %s", rec.Code, rec.Body)
	}
}
