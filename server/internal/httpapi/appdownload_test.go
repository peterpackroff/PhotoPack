package httpapi

import (
	"context"
	"net/http"
	"testing"
)

func TestTheAppIsOnlyForWhoHasTheKey(t *testing.T) {
	fx := newAttach(t)
	fx.server.cfg.DataDir = t.TempDir()
	if rec := put(fx.handler, "/api/v1/admin/app/android", "parent", "PKapp"); rec.Code != http.StatusForbidden {
		t.Fatalf("upload, not an administrator: %d", rec.Code)
	}
	if rec := put(fx.handler, "/api/v1/admin/app/android", "admin", "text"); rec.Code != http.StatusBadRequest {
		t.Fatalf("upload of something else: %d", rec.Code)
	}
	if rec := put(fx.handler, "/api/v1/admin/app/android", "admin", "PKapp"); rec.Code != http.StatusNoContent {
		t.Fatalf("upload: %d", rec.Code)
	}
	if err := fx.server.deps.Store.SetMeta(context.Background(), "appkey:parent", "secret"); err != nil {
		t.Fatal(err)
	}
	for _, c := range []struct {
		user, key string
		status    int
	}{{"", "secret", http.StatusUnauthorized}, {"parent", "wrong", http.StatusNotFound}, {"admin", "secret", http.StatusNotFound}, {"parent", "secret", http.StatusOK}} {
		if rec := getWith(fx.handler, "/api/v1/app/android?key="+c.key, c.user, nil); rec.Code != c.status {
			t.Fatalf("%q with %q: %d", c.user, c.key, rec.Code)
		}
	}
}
