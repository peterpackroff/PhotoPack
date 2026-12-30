package httpapi

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"log"
	"net/http"
	"net/mail"
	"slices"
	"strings"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/notify"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// Mailbox gives the mail address of a user's account, or "".
type Mailbox interface {
	Email(ctx context.Context, u access.User) string
}

var (
	notifyDays = []int{0, 1, 2, 3, 5, 7, 14, 30} // 0 is at once
	notifyOver = []int{10, 25, 50, 75, 100, 500}
)

func (s *Server) accountEmail(ctx context.Context, u access.User) string {
	if s.deps.Mailbox == nil {
		return ""
	}
	ctx, cancel := context.WithTimeout(ctx, 5*time.Second)
	defer cancel()
	return s.deps.Mailbox.Email(ctx, u)
}

const deviceCookie = "ppdev"

// noteDevice mails the owner of the account when a login comes from a device that has not been seen before. An app
// names its phone in a header; a browser gets a cookie. A login is looked at once, whatever it asks for afterwards.
func (s *Server) noteDevice(w http.ResponseWriter, r *http.Request, u access.User) {
	if s.deps.Store == nil || u.Session.SID == "" {
		return
	}
	if _, seen := s.logins.LoadOrStore(u.ID+"\x00"+u.Session.SID, true); seen {
		return
	}
	s.note(r.Context(), u.Name, store.Activity{Event: "Logged in"})
	device, kind := r.Header.Get("X-PhotoPack-Device"), "the PhotoPack app"
	switch {
	case device != "":
	case r.Header.Get("Sec-Fetch-Site") != "":
		kind = "a web browser: " + clip(r.UserAgent())
		if c, err := r.Cookie(deviceCookie); err == nil && c.Value != "" {
			device = c.Value
			break
		}
		device = rand.Text()
		http.SetCookie(w, &http.Cookie{Name: deviceCookie, Value: device, Path: "/", MaxAge: 400 * 24 * 60 * 60,
			HttpOnly: true, SameSite: http.SameSiteStrictMode, Secure: scheme(r) == "https"})
	default:
		kind = "another program: " + clip(r.UserAgent())
		device = kind
	}
	sum := sha256.Sum256([]byte(device))
	key := "device:" + u.ID + ":" + hex.EncodeToString(sum[:16])
	if known, err := s.deps.Store.Meta(r.Context(), key); err != nil || known != "" {
		return
	}
	when := s.now()
	if err := s.deps.Store.SetMeta(r.Context(), key, when.UTC().Format(time.RFC3339)); err != nil {
		return
	}
	s.mailOwner(r, u, "PhotoPack: login from a new device",
		"Your account "+u.Name+" was used to log in to PhotoPack from a new device.\n\n"+
			"Time: "+when.Format("2 January 2006 15:04 MST")+"\nDevice: "+kind+"\n\n"+
			"If it was not you, change your password.")
}

// mailOwner mails the owner of the account about the account, when a mail server is set up.
func (s *Server) mailOwner(r *http.Request, u access.User, subject, body string) {
	setup, err := s.deps.Store.MailSetupOf(r.Context())
	if err != nil || setup.Host == "" || setup.Sender == "" {
		return
	}
	// The mail must not hold the login up, and goes on when the request is over.
	ctx := context.WithoutCancel(r.Context())
	go func() {
		to := s.accountEmail(ctx, u)
		if !validAddress(to) {
			return
		}
		if err := notify.SendMail(ctx, setup, to, subject, body); err != nil {
			log.Printf("the mail about an account could not be sent: %v", err)
		}
	}()
}

// clip keeps what a client says about itself short and on one line.
func clip(s string) string {
	s = strings.Join(strings.Fields(s), " ")
	if len(s) > 200 {
		s = strings.ToValidUTF8(s[:200], "")
	}
	return s
}

func validAddress(a string) bool {
	parsed, err := mail.ParseAddress(a)
	return err == nil && parsed.Address == a && len(a) <= 254
}

// putNotificationSettings changes what is given, and leaves the rest.
func (s *Server) putNotificationSettings(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		FolderDays   *int    `json:"folder_days"`
		Unshared     *bool   `json:"unshared"`
		UnsharedOver *int    `json:"unshared_over"`
		UnsharedDays *int    `json:"unshared_days"`
		EmailOn      *bool   `json:"email_on"`
		Email        *string `json:"email"`
		Lang         string  `json:"lang"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	n, err := s.deps.Store.NotifySettingsOf(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the notifications")
		return
	}
	now := time.Now().Unix()
	if req.FolderDays != nil {
		if !slices.Contains(notifyDays, *req.FolderDays) {
			writeError(w, http.StatusBadRequest, "not one of the choices")
			return
		}
		if n.FolderDays != *req.FolderDays {
			n.FolderDays, n.FolderSent = *req.FolderDays, now
		}
	}
	if req.UnsharedDays != nil {
		if !slices.Contains(notifyDays, *req.UnsharedDays) {
			writeError(w, http.StatusBadRequest, "not one of the choices")
			return
		}
		n.UnsharedDays = *req.UnsharedDays
	}
	if req.UnsharedOver != nil {
		if !slices.Contains(notifyOver, *req.UnsharedOver) {
			writeError(w, http.StatusBadRequest, "not one of the choices")
			return
		}
		n.UnsharedOver = *req.UnsharedOver
	}
	if req.Unshared != nil {
		// The count starts when the message is switched on.
		if *req.Unshared && !n.Unshared {
			n.UnsharedSince = now
		}
		n.Unshared = *req.Unshared
	}
	if req.Email != nil {
		address := strings.TrimSpace(*req.Email)
		if address != "" && !validAddress(address) {
			writeError(w, http.StatusBadRequest, "not a mail address")
			return
		}
		n.Address = address
	}
	if req.EmailOn != nil {
		n.Email = *req.EmailOn
		if n.Email && n.Address == "" {
			n.Address = s.accountEmail(r.Context(), u)
		}
	}
	if req.Lang != "" && len(req.Lang) <= 10 {
		n.Lang = req.Lang
	}
	if err := s.deps.Store.SaveNotifySettings(r.Context(), n); err != nil {
		writeError(w, http.StatusInternalServerError, "could not save the notifications")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// The password is never part of an answer: only whether there is one.
type mailSetupJSON struct {
	Host        string `json:"host"`
	Port        int    `json:"port"`
	Security    string `json:"security"`
	User        string `json:"user"`
	HasPassword bool   `json:"has_password"`
	Sender      string `json:"sender"`
	OK          bool   `json:"ok"`
}

func mailAnswer(m store.MailSetup) mailSetupJSON {
	return mailSetupJSON{Host: m.Host, Port: m.Port, Security: m.Security, User: m.User, HasPassword: m.Password != "", Sender: m.Sender, OK: m.OK}
}

func (s *Server) mailAdmin(w http.ResponseWriter, r *http.Request, u access.User) (store.MailSetup, bool) {
	if !u.Admin {
		writeError(w, http.StatusForbidden, "only an administrator sets up the mail server")
		return store.MailSetup{}, false
	}
	m, err := s.deps.Store.MailSetupOf(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the mail server")
		return m, false
	}
	return m, true
}

func (s *Server) getMailSetup(w http.ResponseWriter, r *http.Request, u access.User) {
	if m, ok := s.mailAdmin(w, r, u); ok {
		writeJSON(w, http.StatusOK, mailAnswer(m))
	}
}

// putMailSetup changes what is given. An empty password leaves the one that is kept. After a change the mail server has to
// be tried again before users are offered mail.
func (s *Server) putMailSetup(w http.ResponseWriter, r *http.Request, u access.User) {
	old, ok := s.mailAdmin(w, r, u)
	if !ok {
		return
	}
	var req struct {
		Host     *string `json:"host"`
		Port     *int    `json:"port"`
		Security *string `json:"security"`
		User     *string `json:"user"`
		Password *string `json:"password"`
		Sender   *string `json:"sender"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	m := old
	text := func(to *string, from *string) bool {
		if from == nil {
			return true
		}
		*to = strings.TrimSpace(*from)
		return len(*to) <= 254 && !strings.ContainsAny(*to, "\r\n\x00")
	}
	valid := text(&m.Host, req.Host) && text(&m.User, req.User) && text(&m.Sender, req.Sender) && text(&m.Security, req.Security)
	if req.Port != nil {
		m.Port = *req.Port
	}
	if req.Password != nil && *req.Password != "" {
		m.Password = *req.Password
		valid = valid && len(m.Password) <= 500
	}
	if !valid || m.Port < 1 || m.Port > 65535 || !slices.Contains([]string{"starttls", "tls", "none"}, m.Security) ||
		m.Sender != "" && !validAddress(m.Sender) {
		writeError(w, http.StatusBadRequest, "not a mail server")
		return
	}
	if m != old {
		m.OK = false
		if err := s.deps.Store.SaveMailSetup(r.Context(), m); err != nil {
			writeError(w, http.StatusInternalServerError, "could not save the mail server")
			return
		}
	}
	writeJSON(w, http.StatusOK, mailAnswer(m))
}

// testMail sends a message to the administrator, or to the sender when DSM gives no address.
func (s *Server) testMail(w http.ResponseWriter, r *http.Request, u access.User) {
	m, ok := s.mailAdmin(w, r, u)
	if !ok {
		return
	}
	if m.Host == "" || m.Sender == "" {
		writeError(w, http.StatusBadRequest, "the server and the sender are needed")
		return
	}
	to := s.accountEmail(r.Context(), u)
	if !validAddress(to) {
		to = m.Sender
	}
	err := notify.SendMail(r.Context(), m, to, "PhotoPack", "PhotoPack")
	if saveErr := s.deps.Store.SetMailOK(r.Context(), err == nil); saveErr != nil {
		writeError(w, http.StatusInternalServerError, "could not save the mail server")
		return
	}
	out := map[string]any{"ok": err == nil, "to": to}
	if err != nil {
		log.Printf("mail: the test could not be sent: %v", err)
		out["error"] = err.Error()
	}
	writeJSON(w, http.StatusOK, out)
}
