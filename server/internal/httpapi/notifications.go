package httpapi

import (
	"context"
	"errors"
	"log"
	"net/http"
	"regexp"
	"slices"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/albums"
	"github.com/Vandmollevej/PhotoPack/server/internal/notify"
	"github.com/Vandmollevej/PhotoPack/server/internal/shares"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// Notifications is what the API needs to tell users of new photos.
type Notifications struct {
	Notifier *notify.Notifier
	WebKey   string         // the key that a browser subscribes with; "" when browsers cannot be told
	Android  *notify.FCMApp // nil when Android phones cannot be told
	IPhone   bool
}

const maxNotifyFolders = 500

var (
	apnsToken = regexp.MustCompile(`^[0-9a-f]{32,200}$`)
	fcmToken  = regexp.MustCompile(`^[0-9A-Za-z_:.\-]{20,500}$`)
)

func (s *Server) notificationRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /api/v1/notifications", s.withUser(s.getNotifications))
	mux.HandleFunc("PUT /api/v1/notifications", s.withUser(s.putNotifications))
	mux.HandleFunc("PUT /api/v1/notifications/device", s.withUser(s.putNotificationDevice))
	mux.HandleFunc("DELETE /api/v1/notifications/device", s.withUser(s.deleteNotificationDevice))
	mux.HandleFunc("PUT /api/v1/notifications/settings", s.withUser(s.putNotificationSettings))
	mux.HandleFunc("GET /api/v1/admin/mail", s.withUser(s.getMailSetup))
	mux.HandleFunc("PUT /api/v1/admin/mail", s.withUser(s.putMailSetup))
	mux.HandleFunc("POST /api/v1/admin/mail/test", s.withUser(s.testMail))
}

type notificationsJSON struct {
	Folders []store.NotifyFolder `json:"folders"`
	WebKey  string               `json:"web_key,omitempty"`
	Android *notify.FCMApp       `json:"android,omitempty"`
	IPhone  bool                 `json:"iphone"`

	FolderDays   int    `json:"folder_days"`
	Unshared     bool   `json:"unshared"`
	UnsharedOver int    `json:"unshared_over"`
	UnsharedDays int    `json:"unshared_days"`
	Mail         bool   `json:"mail"` // whether messages can be sent by mail
	EmailOn      bool   `json:"email_on"`
	Email        string `json:"email"`
	// What the user is told, by the kind of message.
	Push   map[string]bool `json:"push"`
	MailOn map[string]bool `json:"mail_on"`
}

// allowedNotify keeps the choices that the user may still read, and finds the sub-folders below them that DSM denies.
func (s *Server) allowedNotify(ctx context.Context, u access.User, choices []store.NotifyFolder) ([]store.NotifyFolder, map[string][]string, error) {
	out := []store.NotifyFolder{}
	hidden := map[string][]string{}
	for _, c := range choices {
		switch err := access.Authorize(ctx, s.deps.Access, u, access.FolderID(c.FolderID), access.Read); {
		case err == nil:
		case isRefusal(err):
			continue
		default:
			return nil, nil, err
		}
		if _, err := s.deps.Store.Folder(ctx, c.FolderID); err != nil {
			continue
		}
		if _, done := hidden[c.FolderID]; !done {
			dirs, err := s.hiddenDirs(ctx, u, c.FolderID)
			if err != nil {
				return nil, nil, err
			}
			hidden[c.FolderID] = dirs
		}
		if c.Path != "" {
			denied, err := access.Denied(ctx, s.deps.Access, u, access.FolderID(c.FolderID), []string{c.Path}, true)
			if err != nil {
				return nil, nil, err
			}
			if len(denied) > 0 || slices.Contains(hidden[c.FolderID], c.Path) {
				continue
			}
		}
		out = append(out, c)
	}
	return out, hidden, nil
}

// getNotifications gives the choices of the user. The rights are asked of DSM again, so that what has been taken from the
// user since is no longer told.
func (s *Server) getNotifications(w http.ResponseWriter, r *http.Request, u access.User) {
	choices, err := s.deps.Store.NotifyFolders(r.Context(), u.ID)
	if err == nil && len(choices) > 0 {
		var hidden map[string][]string
		if choices, hidden, err = s.allowedNotify(r.Context(), u, choices); err == nil {
			err = s.deps.Store.SetNotifyFolders(r.Context(), u.ID, choices, hidden)
		}
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the notifications")
		return
	}
	settings, err := s.deps.Store.NotifySettingsOf(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the notifications")
		return
	}
	chosen, err := s.deps.Store.NotifyChoicesOf(r.Context(), settings)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the notifications")
		return
	}
	setup, err := s.deps.Store.MailSetupOf(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the notifications")
		return
	}
	out := notificationsJSON{Folders: choices, FolderDays: settings.FolderDays, Unshared: chosen.Push[store.NotifyUnshared], UnsharedOver: settings.UnsharedOver,
		UnsharedDays: settings.UnsharedDays, Mail: setup.OK, EmailOn: chosen.Mail[store.NotifyShared] || chosen.Mail[store.NotifyFolders] || chosen.Mail[store.NotifyUnshared],
		Email: settings.Address, Push: chosen.Push, MailOn: chosen.Mail}
	if out.Mail && out.Email == "" {
		out.Email = s.accountEmail(r.Context(), u)
	}
	if n := s.deps.Notifications; n != nil {
		out.WebKey, out.Android, out.IPhone = n.WebKey, n.Android, n.IPhone
	}
	writeJSON(w, http.StatusOK, out)
}

func (s *Server) putNotifications(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		Folders []store.NotifyFolder `json:"folders"`
	}
	if !decodeBigJSON(w, r, &req) {
		return
	}
	if len(req.Folders) > maxNotifyFolders {
		writeError(w, http.StatusBadRequest, "too many folders")
		return
	}
	for _, f := range req.Folders {
		if f.Path != "" && !albums.ValidPath(f.Path) {
			writeError(w, http.StatusBadRequest, "path must be the name of a folder")
			return
		}
	}
	choices, hidden, err := s.allowedNotify(r.Context(), u, req.Folders)
	if err == nil {
		err = s.deps.Store.SetNotifyFolders(r.Context(), u.ID, choices, hidden)
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not save the notifications")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"folders": choices})
}

type deviceRequest struct {
	Kind    string `json:"kind"`
	Token   string `json:"token"` // of a browser: the address of its subscription
	P256dh  string `json:"p256dh"`
	Auth    string `json:"auth"`
	Sandbox bool   `json:"sandbox"`
	Lang    string `json:"lang"`
}

func (s *Server) putNotificationDevice(w http.ResponseWriter, r *http.Request, u access.User) {
	var d deviceRequest
	if !decodeJSON(w, r, &d) {
		return
	}
	ok := d.Kind == "web" && len(d.Token) <= 1000 && notify.ValidEndpoint(d.Token) && d.P256dh != "" && d.Auth != "" && len(d.P256dh)+len(d.Auth) <= 200 ||
		d.Kind == "apns" && apnsToken.MatchString(d.Token) ||
		d.Kind == "fcm" && fcmToken.MatchString(d.Token)
	if !ok || len(d.Lang) > 10 {
		writeError(w, http.StatusBadRequest, "not a device that can be told")
		return
	}
	if err := s.deps.Store.SetMeta(r.Context(), userNameKey(u.ID), u.Name); err != nil {
		writeError(w, http.StatusInternalServerError, "could not save the device")
		return
	}
	if err := s.deps.Store.SaveNotifyDevice(r.Context(), store.NotifyDevice{Token: d.Token, UserID: u.ID, Kind: d.Kind,
		P256dh: d.P256dh, Auth: d.Auth, Sandbox: d.Sandbox, Lang: d.Lang}); err != nil {
		writeError(w, http.StatusInternalServerError, "could not save the device")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) deleteNotificationDevice(w http.ResponseWriter, r *http.Request, u access.User) {
	var d deviceRequest
	if !decodeJSON(w, r, &d) {
		return
	}
	if err := s.deps.Store.DeleteNotifyDevice(r.Context(), u.ID, d.Token); err != nil {
		writeError(w, http.StatusInternalServerError, "could not remove the device")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// notifyShared tells the users that something has just been shared with, unless they have said no to it.
func (s *Server) notifyShared(ctx context.Context, sh shares.Share) {
	if s.deps.Notifications == nil || (len(sh.Users) == 0 && len(sh.Groups) == 0) {
		return
	}
	names, err := s.deps.Store.MetaPrefix(ctx, userNameKey(""))
	if err != nil {
		log.Printf("notify: the users could not be read: %v", err)
		return
	}
	for id, name := range names {
		if id == sh.OwnerID {
			continue
		}
		with := slices.Contains(sh.Users, strings.ToLower(name))
		if !with && len(sh.Groups) > 0 && s.deps.Directory != nil {
			groups, err := s.deps.Directory.GroupsOf(name)
			with = err == nil && slices.ContainsFunc(groups, func(g string) bool { return slices.Contains(sh.Groups, strings.ToLower(g)) })
		}
		if !with {
			continue
		}
		go s.deps.Notifications.Notifier.Shared(id, sh.OwnerName, sh.Title)
	}
}

// notifyUpload tells the others of a file that a user has just sent.
func (s *Server) notifyUpload(ctx context.Context, folderID, photoID string) {
	if s.deps.Notifications == nil {
		return
	}
	p, err := s.deps.Store.PhotoByID(ctx, photoID)
	if err != nil {
		log.Printf("notify: an uploaded file could not be read: %v", err)
		return
	}
	s.deps.Notifications.Notifier.Added(folderID, []store.Photo{p})
}

func isRefusal(err error) bool {
	return errors.Is(err, access.ErrNotFound) || errors.Is(err, access.ErrForbidden)
}
