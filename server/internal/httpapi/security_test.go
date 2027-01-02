package httpapi

import (
	"bytes"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/notify"
)

// sessionAuth takes the user and the login from the headers of a test.
type sessionAuth struct{}

func (sessionAuth) Authenticate(r *http.Request) (access.User, error) {
	name := r.Header.Get("X-Test-User")
	if name == "" {
		return access.User{}, errors.New("no user")
	}
	return access.User{ID: name, Name: name, Admin: name == "admin",
		Session: access.Session{SID: r.Header.Get("X-Test-SID"), Address: r.Header.Get("X-Test-Address")}}, nil
}

func TestTrustedDevices(t *testing.T) {
	fx := newAttach(t)
	fx.server.deps.Auth = sessionAuth{}
	call := func(method, path, body, user, sid string, more ...string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(method, "/api/v1/"+path, bytes.NewBufferString(body))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("X-Test-User", user)
		req.Header.Set("X-Test-SID", sid)
		for i := 0; i+1 < len(more); i += 2 {
			req.Header.Set(more[i], more[i+1])
		}
		w := httptest.NewRecorder()
		fx.handler.ServeHTTP(w, req)
		return w
	}
	read := func(w *httptest.ResponseRecorder) (out securityJSON) {
		t.Helper()
		if w.Code != http.StatusOK {
			t.Fatalf("%d %s", w.Code, w.Body)
		}
		if err := json.Unmarshal(w.Body.Bytes(), &out); err != nil {
			t.Fatal(err)
		}
		return out
	}
	phone := []string{"X-PhotoPack-Device", "one", "X-PhotoPack-Device-Name", "Pixel%208", "X-Test-Address", "192.168.1.5"}
	const chrome = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

	got := read(call("GET", "security", "", "parent", "s1", phone...))
	if got.TrustedOnly || len(got.Devices) != 1 || len(got.Logins) != 1 || got.Devices[0].Name != "Pixel 8" || !got.Devices[0].Current || !got.Devices[0].Home || got.Devices[0].Trusted {
		t.Fatalf("first: %+v", got)
	}
	got = read(call("PUT", "security", `{"trusted_only":true}`, "parent", "s1", phone...))
	if !got.TrustedOnly || !got.Devices[0].Trusted {
		t.Fatalf("on: %+v", got)
	}
	id := got.Devices[0].ID
	if w := call("PUT", "security/devices/"+id, `{"trusted":false}`, "parent", "s1", phone...); w.Code != http.StatusConflict {
		t.Fatalf("the last one: %d", w.Code)
	}
	// A player of videos sends no header, but the same login.
	if w := call("GET", "photos", "", "parent", "s1"); w.Code != http.StatusOK {
		t.Fatalf("same login: %d", w.Code)
	}

	web := call("GET", "photos", "", "parent", "s2", "User-Agent", chrome, "X-Test-Address", "8.8.8.8")
	if web.Code != http.StatusForbidden || !strings.Contains(web.Body.String(), notTrusted) {
		t.Fatalf("a new browser: %d %s", web.Code, web.Body)
	}
	cookie := strings.Split(web.Header().Get("Set-Cookie"), ";")[0]
	if !strings.HasPrefix(cookie, deviceCookie+"=") {
		t.Fatalf("no cookie: %q", cookie)
	}
	browser := []string{"User-Agent", chrome, "Cookie", cookie}
	for _, path := range []string{"security", "folders", "storage", "recycle", "notifications", "people"} {
		if w := call("GET", path, "", "parent", "s2", browser...); w.Code != http.StatusForbidden {
			t.Errorf("%s on a device that is not trusted: %d", path, w.Code)
		}
	}
	if w := call("PUT", "security", `{"trusted_only":false}`, "parent", "s2", browser...); w.Code != http.StatusForbidden {
		t.Fatalf("it let itself in: %d", w.Code)
	}
	if w := call("GET", "me", "", "parent", "s2", browser...); w.Code != http.StatusOK {
		t.Fatalf("me: %d", w.Code)
	}
	// Another user is not touched, and does not find the devices of the first.
	if w := call("GET", "photos", "", "guest", "s3", browser...); w.Code != http.StatusOK {
		t.Fatalf("another user: %d", w.Code)
	}
	if w := call("PUT", "security/devices/"+id, `{"trusted":true}`, "guest", "s3", browser...); w.Code != http.StatusNotFound {
		t.Fatalf("the device of another: %d", w.Code)
	}

	got = read(call("GET", "security", "", "parent", "s1", phone...))
	if len(got.Devices) != 2 || len(got.Logins) != 2 {
		t.Fatalf("two: %+v", got)
	}
	for _, d := range got.Devices {
		if !d.Current {
			if d.Name != "Chrome, Windows" || d.Trusted || d.Home {
				t.Fatalf("the browser: %+v", d)
			}
			read(call("PUT", "security/devices/"+d.ID, `{"trusted":true}`, "parent", "s1", phone...))
		}
	}
	if w := call("GET", "photos", "", "parent", "s4", browser...); w.Code != http.StatusOK {
		t.Fatalf("trusted, with a new login: %d", w.Code)
	}
	// The server is started again: a login that is known is not a new one.
	fx.server.logins.Clear()
	if got = read(call("GET", "security", "", "parent", "s1", phone...)); len(got.Logins) != 3 {
		t.Fatalf("logins: %+v", got.Logins)
	}
	// Another program has no id, so it is never trusted.
	if w := call("GET", "photos", "", "parent", "s5", "User-Agent", "curl/8"); w.Code != http.StatusForbidden {
		t.Fatalf("a program: %d", w.Code)
	}

	// The administrator lets the user in again, and cannot turn it on.
	if w := call("GET", "admin/permissions", "", "admin", "a1", "User-Agent", chrome); !strings.Contains(w.Body.String(), `"trusted_only":true`) && w.Code == http.StatusOK {
		t.Logf("the user has not been seen: %s", w.Body)
	}
	if w := call("PUT", "admin/permissions", `{"id":"parent","trusted_only":true}`, "admin", "a1", "User-Agent", chrome); w.Code != http.StatusBadRequest {
		t.Fatalf("turned on by the administrator: %d", w.Code)
	}
	if w := call("PUT", "admin/permissions", `{"id":"parent","trusted_only":false}`, "admin", "a1", "User-Agent", chrome); w.Code != http.StatusNoContent {
		t.Fatalf("turned off by the administrator: %d %s", w.Code, w.Body)
	}
	if w := call("GET", "photos", "", "parent", "s5", "User-Agent", "curl/8"); w.Code != http.StatusOK {
		t.Fatalf("let in again: %d", w.Code)
	}
}

func TestMessageChoices(t *testing.T) {
	fx := newAttach(t)
	read := func() (out notificationsJSON) {
		t.Helper()
		w := getWith(fx.handler, "/api/v1/notifications", "parent", nil)
		if err := json.Unmarshal(w.Body.Bytes(), &out); err != nil {
			t.Fatal(err)
		}
		return out
	}
	set := func(path, body string, want int) {
		t.Helper()
		if w := put(fx.handler, "/api/v1/"+path, "parent", body); w.Code != want {
			t.Fatalf("%s: %d %s", body, w.Code, w.Body)
		}
	}
	n := read()
	if !n.Push["shared"] || !n.Push["folders"] || n.Push["unshared"] || !n.Push["storage"] || !n.Push["bin"] || n.MailOn["shared"] || !n.MailOn["login"] {
		t.Fatalf("at first: %+v", n)
	}
	// The choices of the apps of before still count.
	set("view", `{"hidden":[],"notify":false}`, http.StatusOK)
	set("view", `{"hidden":[]}`, http.StatusOK)
	set("storage", `{"warn":false}`, http.StatusOK)
	set("notifications/settings", `{"unshared":true,"email_on":true,"email":"p@example.com"}`, http.StatusNoContent)
	n = read()
	if n.Push["shared"] || n.Push["storage"] || !n.Push["unshared"] || !n.Unshared || !n.EmailOn || !n.MailOn["shared"] || !n.MailOn["unshared"] || n.MailOn["bin"] {
		t.Fatalf("before: %+v", n)
	}
	set("notifications/settings", `{"push":{"shared":true,"unshared":false,"storage":true},"mail_on":{"bin":true,"login":false,"shared":false}}`, http.StatusNoContent)
	n = read()
	if !n.Push["shared"] || !n.Push["storage"] || n.Push["unshared"] || !n.MailOn["unshared"] || !n.MailOn["bin"] || !n.MailOn["login"] || n.MailOn["shared"] {
		t.Fatalf("after: %+v", n)
	}
	set("notifications/settings", `{"push":{"login":true}}`, http.StatusBadRequest)
	set("notifications/settings", `{"mail_on":{"x":true}}`, http.StatusBadRequest)
}

func TestRoomMessages(t *testing.T) {
	fx := newAttach(t)
	ctx, st := t.Context(), fx.server.deps.Store
	set := func(key, v string) {
		t.Helper()
		if err := st.SetMeta(ctx, key, v); err != nil {
			t.Fatal(err)
		}
	}
	set("quota:parent", "1000")
	used := func(n int64) { fx.server.binSizes.Store("parent", binSize{fx.server.now(), n}) }
	expect := func(want ...notify.Room) {
		t.Helper()
		var got []notify.Room
		if err := fx.server.roomMessages(ctx, "parent", func(_ string, r notify.Room) { got = append(got, r) }); err != nil {
			t.Fatal(err)
		}
		if len(got) != len(want) || len(got) == 1 && got[0] != want[0] {
			t.Fatalf("told %v, want %v", got, want)
		}
	}
	used(100)
	expect()
	used(850)
	expect(notify.StorageAlmostFull)
	expect()
	used(1000)
	expect(notify.StorageFull)
	used(900)
	expect()
	used(10)
	expect()
	used(850)
	expect(notify.StorageAlmostFull)

	set("quota:parent", "0")
	rules, _ := st.RecycleRulesOf(ctx, "parent")
	rules.Gigabytes = 1
	if err := st.SaveRecycleRules(ctx, "parent", rules); err != nil {
		t.Fatal(err)
	}
	used(950 << 20)
	expect(notify.BinAlmostFull)
	expect()
	used(100)
	expect()
	used(1 << 30)
	expect(notify.BinAlmostFull)
}
