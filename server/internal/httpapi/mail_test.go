package httpapi

import (
	"bytes"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func put(h http.Handler, target, user, body string) *httptest.ResponseRecorder {
	req := httptest.NewRequest(http.MethodPut, target, bytes.NewBufferString(body))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("X-Test-User", user)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	return rec
}

func TestTheMailPasswordStaysOnTheServer(t *testing.T) {
	fx := newAttach(t)
	if rec := put(fx.handler, "/api/v1/admin/mail", "parent", `{"host":"x"}`); rec.Code != http.StatusForbidden {
		t.Fatalf("not an administrator: %d", rec.Code)
	}
	rec := put(fx.handler, "/api/v1/admin/mail", "admin", `{"host":"mail.example","port":587,"security":"starttls","user":"u","password":"hemmelig","sender":"a@example.com"}`)
	if rec.Code != http.StatusOK {
		t.Fatalf("save: %d %s", rec.Code, rec.Body)
	}
	for _, body := range []string{`{"password":""}`, `{"host":"other.example"}`} {
		rec = put(fx.handler, "/api/v1/admin/mail", "admin", body)
		if rec.Code != http.StatusOK || strings.Contains(rec.Body.String(), "hemmelig") {
			t.Fatalf("%s: %d %s", body, rec.Code, rec.Body)
		}
	}
	got := getWith(fx.handler, "/api/v1/admin/mail", "admin", nil)
	if strings.Contains(got.Body.String(), "hemmelig") || !strings.Contains(got.Body.String(), `"has_password":true`) {
		t.Fatalf("read: %s", got.Body)
	}
	if m, err := fx.server.deps.Store.MailSetupOf(t.Context()); err != nil || m.Password != "hemmelig" || m.Host != "other.example" {
		t.Fatalf("kept: %v %v", m.Host, err)
	}
}

func TestNotificationSettings(t *testing.T) {
	fx := newAttach(t)
	if rec := put(fx.handler, "/api/v1/notifications/settings", "parent", `{"folder_days":4}`); rec.Code != http.StatusBadRequest {
		t.Fatalf("not a choice: %d", rec.Code)
	}
	rec := put(fx.handler, "/api/v1/notifications/settings", "parent", `{"folder_days":2,"unshared":true,"unshared_over":100,"email_on":true,"email":"p@example.com"}`)
	if rec.Code != http.StatusNoContent {
		t.Fatalf("save: %d %s", rec.Code, rec.Body)
	}
	got := getWith(fx.handler, "/api/v1/notifications", "parent", nil).Body.String()
	for _, want := range []string{`"folder_days":2`, `"unshared":true`, `"unshared_over":100`, `"unshared_days":3`, `"mail":false`, `"email":"p@example.com"`} {
		if !strings.Contains(got, want) {
			t.Errorf("missing %s in %s", want, got)
		}
	}
}
