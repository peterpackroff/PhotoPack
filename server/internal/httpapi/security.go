package httpapi

// The devices that a user has logged in from, the latest log-ins, and the choice to see photos on trusted devices only.

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"log"
	"net/http"
	"net/url"
	"strings"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/ipplace"
	"github.com/Vandmollevej/PhotoPack/server/internal/notify"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

const (
	deviceCookie = "ppdev"
	notTrusted   = "this device is not trusted"
	shownLogins  = 10
)

func (s *Server) securityRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /api/v1/security", s.withUser(s.getSecurity))
	mux.HandleFunc("PUT /api/v1/security", s.withUser(s.putSecurity))
	mux.HandleFunc("PUT /api/v1/security/devices/{id}", s.withUser(s.putDevice))
}

// openToAll says whether a request is answered on a device that is not trusted: what it takes to be logged in there and to
// log out again, and the window of the administrator, who can let a user in who has lost the only trusted device.
func openToAll(r *http.Request) bool {
	switch r.Pattern {
	case "GET /api/v1/me", "DELETE /api/v1/notifications/device",
		"GET /api/v1/web/passkey", "POST /api/v1/web/passkey/challenge", "POST /api/v1/web/passkey/verify":
		return true
	}
	_, path, _ := strings.Cut(r.Pattern, " ")
	return strings.HasPrefix(path, "/api/v1/admin/")
}

func hashed(s string) string {
	sum := sha256.Sum256([]byte(s))
	return hex.EncodeToString(sum[:16])
}

func loginKey(u access.User) string { return u.ID + "\x00" + u.Session.SID }

// deviceID is the id of the device that a request comes from, or "". An app names its phone in a header; a browser has a
// cookie; what comes without either, such as a player of videos, is the device that the same login has been used on.
func (s *Server) deviceID(r *http.Request, u access.User) string {
	raw := r.Header.Get("X-PhotoPack-Device")
	if raw == "" {
		if c, err := r.Cookie(deviceCookie); err == nil {
			raw = c.Value
		}
	}
	if raw == "" && u.Session.SID != "" {
		if v, ok := s.logins.Load(loginKey(u)); ok {
			raw = v.(string)
		}
	}
	if raw == "" {
		return ""
	}
	return hashed(raw)
}

// noteDevice keeps the log-in, mails the owner of the account when it comes from a device that has not been seen before,
// and returns the id of the device. A log-in is looked at once, whatever it asks for afterwards.
func (s *Server) noteDevice(w http.ResponseWriter, r *http.Request, u access.User) string {
	if u.Session.SID == "" {
		return s.deviceID(r, u)
	}
	raw, name, kind := r.Header.Get("X-PhotoPack-Device"), "PhotoPack", "the PhotoPack app"
	if raw != "" {
		if given, err := url.PathUnescape(r.Header.Get("X-PhotoPack-Device-Name")); err == nil && clip(given) != "" {
			name = clip(given)
			kind += " on " + name
		}
	} else if c, err := r.Cookie(deviceCookie); err == nil {
		raw = c.Value
	}
	browser := r.Header.Get("X-PhotoPack-Device") == "" && (r.Header.Get("Sec-Fetch-Site") != "" || strings.HasPrefix(r.UserAgent(), "Mozilla/"))
	made := raw == "" && browser
	if made {
		raw = rand.Text()
	}
	known, seen := s.logins.LoadOrStore(loginKey(u), raw)
	if made {
		// Several requests of a new browser come at the same time, and all of them must get the same cookie.
		raw = known.(string)
		if raw != "" {
			http.SetCookie(w, &http.Cookie{Name: deviceCookie, Value: raw, Path: "/", MaxAge: 400 * 24 * 60 * 60,
				HttpOnly: true, SameSite: http.SameSiteStrictMode, Secure: scheme(r) == "https"})
		}
	}
	if seen {
		return s.deviceID(r, u)
	}
	if browser {
		name, kind = browserName(r.UserAgent()), "a web browser: "+clip(r.UserAgent())
	} else if raw == "" {
		name, kind = clip(r.UserAgent()), "another program: "+clip(r.UserAgent())
	}
	when := s.now()
	d := store.Device{Name: name, At: when, Address: u.Session.Address}
	if raw != "" {
		d.ID = hashed(raw)
	}
	// Another program has no id of its own, so it is known by its name, and can never be trusted.
	key := "device:" + u.ID + ":" + d.ID
	if raw == "" {
		key += hashed(kind)
	}
	added, err := s.deps.Store.AddLogin(r.Context(), u.ID, hashed(u.Session.SID), d)
	if err != nil {
		s.logins.Delete(loginKey(u)) // tried again with the next request
		log.Printf("a log-in could not be kept: %v", err)
		return d.ID
	}
	if added {
		s.note(r.Context(), u.Name, store.Activity{Event: "Logged in"})
	}
	if known, err := s.deps.Store.Meta(r.Context(), key); err != nil || known != "" {
		return d.ID
	}
	if err := s.deps.Store.SetMeta(r.Context(), key, when.UTC().Format(time.RFC3339)); err != nil {
		return d.ID
	}
	if n, err := s.deps.Store.NotifySettingsOf(r.Context(), u.ID); err == nil {
		if c, err := s.deps.Store.NotifyChoicesOf(r.Context(), n); err == nil && !c.Mail[store.NotifyLogin] {
			return d.ID
		}
	}
	s.mailOwner(r, u, "PhotoPack: login from a new device",
		"Your account "+u.Name+" was used to log in to PhotoPack from a new device.\n\n"+
			"Time: "+when.Format("2 January 2006 15:04 MST")+"\nDevice: "+kind+"\n\n"+
			"If it was not you, change your password.")
	return d.ID
}

// browserName makes a short name of what a browser says about itself, such as "Chrome, Windows".
func browserName(agent string) string {
	first := func(names [][2]string) string {
		for _, n := range names {
			if strings.Contains(agent, n[0]) {
				return n[1]
			}
		}
		return ""
	}
	browser := first([][2]string{{"Edg", "Edge"}, {"OPR/", "Opera"}, {"SamsungBrowser", "Samsung Internet"}, {"Firefox/", "Firefox"}, {"FxiOS", "Firefox"},
		{"CriOS", "Chrome"}, {"Chrome/", "Chrome"}, {"Safari/", "Safari"}})
	system := first([][2]string{{"iPhone", "iPhone"}, {"iPad", "iPad"}, {"Android", "Android"}, {"Windows", "Windows"}, {"Macintosh", "Mac"}, {"CrOS", "ChromeOS"}, {"Linux", "Linux"}})
	switch {
	case browser == "" && system == "":
		return "Browser"
	case browser == "":
		return system
	case system == "":
		return browser
	}
	return browser + ", " + system
}

type deviceJSON struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	At      string `json:"at"`
	Place   string `json:"place"` // a town; "" when it is not known
	Home    bool   `json:"home"`  // on the same network as the server
	Trusted bool   `json:"trusted"`
	Current bool   `json:"current"`
}

type loginJSON struct {
	At     string `json:"at"`
	Device string `json:"device"`
	Place  string `json:"place"`
	Home   bool   `json:"home"`
}

type securityJSON struct {
	TrustedOnly bool         `json:"trusted_only"`
	Devices     []deviceJSON `json:"devices"`
	Logins      []loginJSON  `json:"logins"`
}

func (s *Server) getSecurity(w http.ResponseWriter, r *http.Request, u access.User) {
	ctx, st := r.Context(), s.deps.Store
	only, err := st.TrustedOnly(ctx, u.ID)
	var devices []store.Device
	var logins []store.Login
	if err == nil {
		devices, err = st.Devices(ctx, u.ID)
	}
	if err == nil {
		logins, err = st.Logins(ctx, u.ID, shownLogins)
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the devices")
		return
	}
	current := s.deviceID(r, u)
	out := securityJSON{TrustedOnly: only, Devices: []deviceJSON{}, Logins: []loginJSON{}}
	for _, d := range devices {
		out.Devices = append(out.Devices, deviceJSON{ID: d.ID, Name: d.Name, At: d.At.UTC().Format(time.RFC3339),
			Place: s.deps.Places.Find(d.Address), Home: ipplace.Home(d.Address), Trusted: d.Trusted, Current: d.ID == current})
	}
	for _, l := range logins {
		out.Logins = append(out.Logins, loginJSON{At: l.At.UTC().Format(time.RFC3339), Device: l.Device,
			Place: s.deps.Places.Find(l.Address), Home: ipplace.Home(l.Address)})
	}
	writeJSON(w, http.StatusOK, out)
}

func (s *Server) putSecurity(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		TrustedOnly *bool `json:"trusted_only"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	if req.TrustedOnly == nil {
		writeError(w, http.StatusBadRequest, "trusted_only is missing")
		return
	}
	s.savedSecurity(w, r, u, s.deps.Store.SetTrustedOnly(r.Context(), u.ID, *req.TrustedOnly, s.deviceID(r, u)))
}

func (s *Server) putDevice(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		Trusted *bool `json:"trusted"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	if req.Trusted == nil {
		writeError(w, http.StatusBadRequest, "trusted is missing")
		return
	}
	s.savedSecurity(w, r, u, s.deps.Store.SetTrusted(r.Context(), u.ID, r.PathValue("id"), *req.Trusted))
}

func (s *Server) savedSecurity(w http.ResponseWriter, r *http.Request, u access.User, err error) {
	switch {
	case errors.Is(err, store.ErrLastTrusted):
		writeError(w, http.StatusConflict, "the last trusted device")
	case errors.Is(err, store.ErrNotFound):
		writeError(w, http.StatusNotFound, "the device is not known")
	case err != nil:
		writeError(w, http.StatusInternalServerError, "could not save the devices")
	default:
		s.getSecurity(w, r, u)
	}
}

// The recycle bin is almost full at 90 % of the size that the user has chosen, and is so again when it has been below 80 %.
const (
	binFull  = 90
	binEmpty = 80
)

// tellRoom looks, in the background, at whether the user is to be told that the storage or the recycle bin is almost full.
func (s *Server) tellRoom(ctx context.Context, userID string) {
	if s.deps.Notifications == nil || s.deps.Notifications.Notifier == nil {
		return
	}
	// Many photos are sent or deleted after each other: they are looked at together, a little later.
	if _, busy := s.telling.LoadOrStore(userID, true); busy {
		return
	}
	ctx = context.WithoutCancel(ctx)
	time.AfterFunc(time.Minute, func() {
		s.telling.Delete(userID)
		if err := s.roomMessages(ctx, userID, s.deps.Notifications.Notifier.Room); err != nil {
			log.Printf("storage: the room of a user could not be read: %v", err)
		}
	})
}

// tellAllRooms looks at everybody who has a limit or a size of the recycle bin.
func (s *Server) tellAllRooms(ctx context.Context) {
	if s.deps.Notifications == nil || s.deps.Notifications.Notifier == nil {
		return
	}
	limits, err := s.deps.Store.MetaPrefix(ctx, "quota:")
	if err != nil {
		return
	}
	rules, err := s.deps.Store.AllRecycleRules(ctx)
	if err != nil {
		return
	}
	for id, limit := range limits {
		if limit != "0" {
			s.tellRoom(ctx, id)
		}
	}
	for id := range rules {
		s.tellRoom(ctx, id)
	}
}

// roomMessages tells what is new since the last time: each thing once, until there has been room again.
func (s *Server) roomMessages(ctx context.Context, userID string, tell func(string, notify.Room)) error {
	limit, err := s.metaNumber(ctx, "quota:"+userID, 0)
	if err != nil {
		return err
	}
	at, err := s.metaNumber(ctx, "storage_warn_at:"+userID, defaultStorageWarn)
	if err != nil {
		return err
	}
	used, bin, err := s.storageUsed(ctx, userID)
	if err != nil {
		return err
	}
	level := notify.Room("")
	switch {
	case limit > 0 && used >= limit:
		level = notify.StorageFull
	case limit > 0 && float64(used)*100 >= float64(limit)*float64(at):
		level = notify.StorageAlmostFull
	}
	told, err := s.deps.Store.Meta(ctx, "room_told:"+userID)
	if err != nil {
		return err
	}
	if string(level) != told {
		if err := s.deps.Store.SetMeta(ctx, "room_told:"+userID, string(level)); err != nil {
			return err
		}
		if level != "" && told != string(notify.StorageFull) {
			tell(userID, level)
		}
	}
	rules, err := s.deps.Store.RecycleRulesOf(ctx, userID)
	if err != nil {
		return err
	}
	size := float64(int64(rules.Gigabytes) << 30)
	told, err = s.deps.Store.Meta(ctx, "bin_told:"+userID)
	if err != nil {
		return err
	}
	switch {
	case told == "" && size > 0 && float64(bin)*100 >= size*binFull:
		if err := s.deps.Store.SetMeta(ctx, "bin_told:"+userID, "1"); err != nil {
			return err
		}
		tell(userID, notify.BinAlmostFull)
	case told != "" && float64(bin)*100 < size*binEmpty || told != "" && size == 0:
		return s.deps.Store.SetMeta(ctx, "bin_told:"+userID, "")
	}
	return nil
}
