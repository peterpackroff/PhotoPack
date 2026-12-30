package httpapi

// Invitations to test the apps: an administrator sends a user of this NAS a mail with the test links. Only an account
// that DSM has can be invited, and the address is the one that DSM has for it.

import (
	"context"
	"net/http"
	"slices"
	"strings"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/dsm"
	"github.com/Vandmollevej/PhotoPack/server/internal/notify"
)

// The test versions of the apps. An empty link is left out of the mail.
const (
	androidTestLink = "https://play.google.com/apps/internaltest/4700718009504279504"
	iosTestLink     = ""
)

// Accounts lists the user accounts of the NAS.
type Accounts interface {
	Accounts(ctx context.Context, u access.User) ([]dsm.Account, error)
}

type inviteUserJSON struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	Email   string `json:"email"`
	Invited bool   `json:"invited"`
}

func (s *Server) accounts(ctx context.Context, u access.User) []dsm.Account {
	if s.deps.Accounts == nil {
		return nil
	}
	list, err := s.deps.Accounts.Accounts(ctx, u)
	if err != nil {
		return nil
	}
	return list
}

func (s *Server) inviteList(w http.ResponseWriter, r *http.Request, u access.User) {
	fail := func() { writeError(w, http.StatusInternalServerError, "could not list the users") }
	on, err := s.deps.Store.Meta(r.Context(), "invite_off")
	if err != nil {
		fail()
		return
	}
	out := struct {
		On    bool             `json:"on"`
		Users []inviteUserJSON `json:"users"`
	}{On: on != "1", Users: []inviteUserJSON{}}
	for _, a := range s.accounts(r.Context(), u) {
		id := strings.ToLower(a.Name)
		at, err := s.deps.Store.Meta(r.Context(), "invited:"+id)
		if err != nil {
			fail()
			return
		}
		out.Users = append(out.Users, inviteUserJSON{id, a.Name, a.Email, at != ""})
	}
	writeJSON(w, http.StatusOK, out)
}

func (s *Server) setInvite(w http.ResponseWriter, r *http.Request, _ access.User) {
	var req struct {
		On bool `json:"on"`
	}
	if !decodeShareJSON(w, r, &req) {
		return
	}
	off := "1"
	if req.On {
		off = "0"
	}
	if err := s.deps.Store.SetMeta(r.Context(), "invite_off", off); err != nil {
		writeError(w, http.StatusInternalServerError, "could not save")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func inviteText(name, appLink string) string {
	text := "Hi " + name + ",\n\nYou are invited to test the PhotoPack app.\n"
	if androidTestLink != "" {
		text += "\nAndroid: " + androidTestLink + "\nOpen the link on your phone, signed in to Google with this mail address.\n"
	}
	if appLink != "" {
		text += "\nAndroid without Google Play: " + appLink + "\nThe link is yours alone. Log in with your user on the server, and allow your phone to install the app.\n"
	}
	if iosTestLink != "" {
		text += "\niPhone: " + iosTestLink + "\n"
	}
	return text
}

func (s *Server) invite(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		ID string `json:"id"`
	}
	if !decodeShareJSON(w, r, &req) {
		return
	}
	off, err := s.deps.Store.Meta(r.Context(), "invite_off")
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not send the invitation")
		return
	}
	if off == "1" {
		writeError(w, http.StatusConflict, "invitations are turned off")
		return
	}
	list := s.accounts(r.Context(), u)
	i := slices.IndexFunc(list, func(a dsm.Account) bool { return strings.ToLower(a.Name) == req.ID })
	if i < 0 {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	if !validAddress(list[i].Email) {
		writeError(w, http.StatusConflict, "the user has no mail address")
		return
	}
	setup, err := s.deps.Store.MailSetupOf(r.Context())
	if err != nil || setup.Host == "" || setup.Sender == "" {
		writeError(w, http.StatusConflict, "set up the mail server in PhotoPack first")
		return
	}
	appLink := ""
	if s.hasAndroidApp() {
		key, err := s.newAppKey(r, req.ID)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not send the invitation")
			return
		}
		base, err := s.deps.Store.Meta(r.Context(), publicURLKey)
		if err != nil || base == "" {
			base = derivedBase(r)
		}
		appLink = base + "/app?key=" + key
	}
	if err := notify.SendMail(r.Context(), setup, list[i].Email, "Test PhotoPack", inviteText(list[i].Name, appLink)); err != nil {
		writeError(w, http.StatusBadGateway, "the mail could not be sent")
		return
	}
	if err := s.deps.Store.SetMeta(r.Context(), "invited:"+req.ID, time.Now().UTC().Format(time.RFC3339)); err != nil {
		writeError(w, http.StatusInternalServerError, "could not save")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}
