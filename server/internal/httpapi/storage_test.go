package httpapi

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

type fakeQuotas struct {
	limit  int64
	denied bool
}

func (q *fakeQuotas) Quota(context.Context, access.User, string) (int64, error) {
	if q.denied {
		return 0, errors.New("denied")
	}
	return q.limit, nil
}
func (*fakeQuotas) Limited(string) bool { return true }

func TestStorage(t *testing.T) {
	f := newAttach(t)
	quotas := &fakeQuotas{limit: 100}
	f.server.deps.Quotas = quotas
	f.server.deps.Trash = &binTrash{}
	rec := post(f.handler, "/api/v1/folders", "admin", `{"name":"Photos","path":"`+filepath.ToSlash(filepath.Join(f.root, "photo"))+`"}`)
	var folder folderJSON
	if err := json.Unmarshal(rec.Body.Bytes(), &folder); err != nil {
		t.Fatal(err)
	}
	f.grants["parent"][access.FolderID(folder.ID)] = access.Rights{Read: true, Upload: true, Delete: true}
	f.scanner.Wait()

	do := func(method, path, body string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(method, "/api/v1/"+path, strings.NewReader(body))
		req.Header.Set("X-Test-User", "parent")
		req.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		f.handler.ServeHTTP(w, req)
		return w
	}
	send := func(name string, size int) (int, string) {
		w := do(http.MethodPut, "folders/"+folder.ID+"/files?name="+name, strings.Repeat(name[:1], size))
		var out uploadedJSON
		_ = json.Unmarshal(w.Body.Bytes(), &out)
		return w.Code, out.PhotoID
	}
	expect := func(what string, used int64, notice string) {
		t.Helper()
		var got storageJSON
		w := do(http.MethodGet, "storage", "")
		if err := json.Unmarshal(w.Body.Bytes(), &got); err != nil {
			t.Fatal(err)
		}
		if got.Limit != 100 || got.Used != used || got.Notice != notice {
			t.Fatalf("%s: %+v, want %d used and %q", what, got, used, notice)
		}
	}
	expect("empty", 0, "")
	if code, _ := send("x.jpg", 70); code != http.StatusCreated {
		t.Fatalf("there was room: %d", code)
	}
	expect("70", 70, "")
	_, second := send("y.jpg", 15)
	expect("85", 85, "warning")
	// The last known limit counts when DSM does not answer the user.
	quotas.denied = true
	f.server.quotaAsked = map[string]time.Time{}
	if code, _ := send("z.jpg", 20); code != http.StatusInsufficientStorage {
		t.Fatalf("over the limit: %d", code)
	}
	expect("refused", 85, "full")
	if w := do(http.MethodPut, "storage", `{"told":"full"}`); w.Code != http.StatusOK {
		t.Fatalf("told: %d", w.Code)
	}
	expect("told", 85, "")
	if w := do(http.MethodPost, "photos/delete", `{"photo_ids":["`+second+`"]}`); w.Code != http.StatusOK {
		t.Fatalf("delete: %d", w.Code)
	}
	// What lies in the recycle bin takes room until it is gone for good.
	expect("in the recycle bin", 85, "")
	if w := do(http.MethodPost, "recycle/purge", `{"all":true}`); w.Code != http.StatusOK || !strings.Contains(w.Body.String(), `"purged":1`) {
		t.Fatalf("purge: %d %s", w.Code, w.Body)
	}
	expect("room again", 70, "")
	if w := do(http.MethodPut, "storage", `{"warn_at":70}`); !strings.Contains(w.Body.String(), `"notice":"warning"`) {
		t.Fatalf("warned at 70: %s", w.Body)
	}
	if w := do(http.MethodPut, "storage", `{"warn":false}`); !strings.Contains(w.Body.String(), `"notice":""`) {
		t.Fatalf("no warning wanted: %s", w.Body)
	}
	if w := do(http.MethodPut, "storage", `{"warn_at":0}`); w.Code != http.StatusBadRequest {
		t.Fatalf("0 %%: %d", w.Code)
	}
}
