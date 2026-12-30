package httpapi

// The Android app without Google Play. The file lies on this NAS only. It is handed out to an invited user who opens the
// personal link of the invitation and logs in with that same user.

import (
	"crypto/rand"
	"crypto/subtle"
	_ "embed"
	"encoding/base64"
	"io"
	"net/http"
	"os"
	"path/filepath"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

//go:embed appdownload.html
var appPageHTML string

//go:embed appdownload.js
var appPageJS string

var appPolicy = func() string {
	return "default-src 'none'; connect-src 'self'; style-src " + cspHash(permissionsPageCSS) + "; script-src " + cspHash(inlineScript(appPageJS)) +
		"; form-action 'none'; frame-ancestors 'none'; base-uri 'none'"
}()

const maxAppSize = 200 << 20

func (s *Server) androidAppFile() string {
	return filepath.Join(s.cfg.DataDir, "app", "PhotoPack.apk")
}

func (s *Server) hasAndroidApp() bool {
	info, err := os.Stat(s.androidAppFile())
	return err == nil && info.Size() > 0
}

// newAppKey makes the secret of a user's link; it replaces an earlier one.
func (s *Server) newAppKey(r *http.Request, id string) (string, error) {
	secret := make([]byte, 32)
	if _, err := rand.Read(secret); err != nil {
		return "", err
	}
	key := base64.RawURLEncoding.EncodeToString(secret)
	return key, s.deps.Store.SetMeta(r.Context(), "appkey:"+id, key)
}

func (s *Server) appPage(w http.ResponseWriter, _ *http.Request) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Content-Security-Policy", appPolicy)
	w.Header().Set("Cache-Control", "no-store")
	_, _ = io.WriteString(w, "<!doctype html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n"+
		"<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n<title>PhotoPack</title>\n<style>"+
		permissionsPageCSS+"</style>\n</head>\n<body>\n"+appPageHTML+"<script>"+inlineScript(appPageJS)+"</script>\n</body>\n</html>\n")
}

func (s *Server) androidApp(w http.ResponseWriter, r *http.Request, u access.User) {
	off, err := s.deps.Store.Meta(r.Context(), "invite_off")
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not get the app")
		return
	}
	key, err := s.deps.Store.Meta(r.Context(), "appkey:"+u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not get the app")
		return
	}
	if off == "1" || key == "" || subtle.ConstantTimeCompare([]byte(key), []byte(r.URL.Query().Get("key"))) != 1 || !s.hasAndroidApp() {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	f, err := os.Open(s.androidAppFile())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not get the app")
		return
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not get the app")
		return
	}
	w.Header().Set("Content-Type", "application/vnd.android.package-archive")
	w.Header().Set("Content-Disposition", `attachment; filename="PhotoPack.apk"`)
	w.Header().Set("Cache-Control", "no-store")
	http.ServeContent(w, r, "PhotoPack.apk", info.ModTime(), f)
}

// putAndroidApp takes a new version of the app from an administrator.
func (s *Server) putAndroidApp(w http.ResponseWriter, r *http.Request, _ access.User) {
	fail := func() { writeError(w, http.StatusInternalServerError, "could not save") }
	dir := filepath.Dir(s.androidAppFile())
	if err := os.MkdirAll(dir, 0o750); err != nil {
		fail()
		return
	}
	tmp, err := os.CreateTemp(dir, "upload-*")
	if err != nil {
		fail()
		return
	}
	defer os.Remove(tmp.Name())
	_, err = io.Copy(tmp, http.MaxBytesReader(w, r.Body, maxAppSize))
	if closed := tmp.Close(); err != nil || closed != nil {
		fail()
		return
	}
	// An .apk is a zip file.
	head := make([]byte, 2)
	f, err := os.Open(tmp.Name())
	if err != nil {
		fail()
		return
	}
	_, err = io.ReadFull(f, head)
	f.Close()
	if err != nil || string(head) != "PK" {
		writeError(w, http.StatusBadRequest, "this is not an app file")
		return
	}
	if err := os.Rename(tmp.Name(), s.androidAppFile()); err != nil {
		fail()
		return
	}
	w.WriteHeader(http.StatusNoContent)
}
