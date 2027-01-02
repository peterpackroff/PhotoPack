package httpapi

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
)

func TestWebPageIsServed(t *testing.T) {
	h := newPlain()
	for path, want := range map[string]string{
		"/web": "text/html", "/web/app.js": "text/javascript", "/web/app.css": "text/css",
		"/web/icons.js": "text/javascript", "/web/i18n.js": "text/javascript", "/web/logo.png": "image/png", "/web/world.bin": "application/octet-stream",
	} {
		res := get(h, path, "")
		if res.Code != http.StatusOK || !strings.HasPrefix(res.Header().Get("Content-Type"), want) {
			t.Errorf("%s: %d %s", path, res.Code, res.Header().Get("Content-Type"))
		}
	}
	if res := get(h, "/", ""); res.Code != http.StatusFound || res.Header().Get("Location") != "web" {
		t.Errorf("/: %d %q", res.Code, res.Header().Get("Location"))
	}
}

// A browser gets to the library only after the passkey; an app, which sends no Sec-Fetch-Site, as before.
// The web page shows the same Help as the app.
func TestHelpIsTheAppsHelp(t *testing.T) {
	web, err := webApp.ReadFile("webapp/help.json")
	if err != nil {
		t.Fatal(err)
	}
	app, err := os.ReadFile("../../../app/shared/src/commonMain/composeResources/files/help.json")
	if err != nil {
		t.Fatal(err)
	}
	var texts map[string][]any
	if err := json.Unmarshal(web, &texts); err != nil {
		t.Fatal(err)
	}
	if strings.ReplaceAll(string(web), "\r\n", "\n") != strings.ReplaceAll(string(app), "\r\n", "\n") {
		t.Fatal("webapp/help.json differs from the app's files/help.json")
	}
}

func TestBrowserNeedsThePasskey(t *testing.T) {
	h := newLibrary(t)
	var cookies []*http.Cookie
	call := func(method, path, body string, browser bool) *httptest.ResponseRecorder {
		req := httptest.NewRequest(method, path, strings.NewReader(body))
		req.Header.Set("X-Test-User", "parent")
		if browser {
			req.Header.Set("Sec-Fetch-Site", "same-origin")
		}
		for _, c := range cookies {
			req.AddCookie(c)
		}
		res := httptest.NewRecorder()
		h.ServeHTTP(res, req)
		return res
	}
	if res := call("GET", "/api/v1/folders", "", false); res.Code != http.StatusOK {
		t.Fatalf("app: %d", res.Code)
	}
	if res := call("GET", "/api/v1/folders", "", true); res.Code != http.StatusUnauthorized {
		t.Fatalf("browser without passkey: %d", res.Code)
	}

	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	der, err := x509.MarshalPKIXPublicKey(&key.PublicKey)
	if err != nil {
		t.Fatal(err)
	}
	enc := base64.RawURLEncoding.EncodeToString
	ceremony := func(kind string, flags byte) (map[string]any, []byte) {
		res := call("POST", "/api/v1/web/passkey/challenge", "", true)
		var c struct {
			Challenge string `json:"challenge"`
		}
		if err := json.Unmarshal(res.Body.Bytes(), &c); err != nil {
			t.Fatal(err)
		}
		client, _ := json.Marshal(map[string]string{"type": kind, "challenge": c.Challenge, "origin": "http://example.com"})
		rp := sha256.Sum256([]byte("example.com"))
		auth := append(rp[:], flags, 0, 0, 0, 0)
		clientSum := sha256.Sum256(client)
		signed := sha256.Sum256(append(append([]byte{}, auth...), clientSum[:]...))
		sig, err := ecdsa.SignASN1(rand.Reader, key, signed[:])
		if err != nil {
			t.Fatal(err)
		}
		return map[string]any{"id": "key1", "client_data": enc(client), "auth_data": enc(auth)}, sig
	}
	send := func(path string, m map[string]any) *httptest.ResponseRecorder {
		body, _ := json.Marshal(m)
		return call("POST", path, string(body), true)
	}

	m, _ := ceremony("webauthn.create", 0x01) // the person was not recognised
	m["public_key"], m["algorithm"] = enc(der), -7
	if res := send("/api/v1/web/passkey/register", m); res.Code != http.StatusForbidden {
		t.Fatalf("register without user verification: %d", res.Code)
	}
	m, _ = ceremony("webauthn.create", 0x05)
	m["public_key"], m["algorithm"] = enc(der), -7
	if res := send("/api/v1/web/passkey/register", m); res.Code != http.StatusNoContent {
		t.Fatalf("register: %d %s", res.Code, res.Body)
	}

	// The password alone adds no second passkey.
	m, _ = ceremony("webauthn.create", 0x05)
	m["public_key"], m["algorithm"] = enc(der), -7
	if res := send("/api/v1/web/passkey/register", m); res.Code != http.StatusForbidden {
		t.Fatalf("second register without the passkey: %d", res.Code)
	}

	m, sig := ceremony("webauthn.get", 0x05)
	m["signature"] = enc(sig)
	res := send("/api/v1/web/passkey/verify", m)
	if res.Code != http.StatusNoContent {
		t.Fatalf("verify: %d %s", res.Code, res.Body)
	}
	cookies = res.Result().Cookies()
	if res := call("GET", "/api/v1/folders", "", true); res.Code != http.StatusOK {
		t.Fatalf("browser with passkey: %d", res.Code)
	}
	// The browser is remembered: a new login in it needs no passkey, and another browser still does.
	cookies = []*http.Cookie{{Name: deviceCookie, Value: "this-browser"}}
	m, sig = ceremony("webauthn.get", 0x05)
	m["signature"] = enc(sig)
	if res := send("/api/v1/web/passkey/verify", m); res.Code != http.StatusNoContent {
		t.Fatalf("verify in a known browser: %d %s", res.Code, res.Body)
	}
	if res := call("GET", "/api/v1/folders", "", true); res.Code != http.StatusOK {
		t.Fatalf("remembered browser: %d", res.Code)
	}
	cookies = []*http.Cookie{{Name: deviceCookie, Value: "another-browser"}}
	if res := call("GET", "/api/v1/folders", "", true); res.Code != http.StatusUnauthorized {
		t.Fatalf("another browser: %d", res.Code)
	}
}

func TestRecycleRoot(t *testing.T) {
	for in, want := range map[string]string{
		"/volume1/photo":            "/volume1/photo/#recycle",
		"/volume1/photo/family/old": "/volume1/photo/#recycle/family/old",
		"/srv/pictures":             "/srv/pictures/#recycle",
		// The recycle bin of a user in PhotoPack's own share.
		"/volume1/PhotoPack/anna":      "/volume1/PhotoPack/anna/#recycle",
		"/volume1/PhotoPack/anna/Mine": "/volume1/PhotoPack/anna/#recycle/Mine",
	} {
		if got := recycleRoot("/volume1/PhotoPack", in); got != want {
			t.Errorf("recycleRoot(%q) = %q, want %q", in, got, want)
		}
	}
}
