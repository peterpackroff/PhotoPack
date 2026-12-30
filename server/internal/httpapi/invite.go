package httpapi

// Invitations to test the apps: an administrator sends a user of this NAS a mail with the test links. Only an account
// that DSM has can be invited, and the address is the one that DSM has for it.

import (
	"context"
	"net/http"
	"slices"
	"strings"
	"sync"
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

// Accounts lists the user accounts of the NAS, and says who of them may log in.
type Accounts interface {
	Accounts(ctx context.Context, u access.User) ([]dsm.Account, error)
	MayLogIn(ctx context.Context, u access.User, name string) (bool, error)
}

type inviteUserJSON struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	Email   string `json:"email"`
	Invited bool   `json:"invited"`
	// Allowed: the user may log in, and so can test. Nobody else can be sent a mail.
	Allowed bool `json:"allowed"`
	// Sent has the time of the last mail of each kind.
	Sent map[string]string `json:"sent"`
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
		Mails []string         `json:"mails"`
		Users []inviteUserJSON `json:"users"`
	}{On: on != "1", Mails: s.inviteMails(), Users: []inviteUserJSON{}}
	list := s.accounts(r.Context(), u)
	allowed := s.mayLogIn(r.Context(), u, list)
	for i, a := range list {
		id := strings.ToLower(a.Name)
		at, err := s.deps.Store.Meta(r.Context(), "invited:"+id)
		if err != nil {
			fail()
			return
		}
		sent := map[string]string{}
		for _, kind := range inviteKinds {
			when, err := s.deps.Store.Meta(r.Context(), "invited:"+id+":"+kind)
			if err != nil {
				fail()
				return
			}
			if when != "" {
				sent[kind] = when
			}
		}
		out.Users = append(out.Users, inviteUserJSON{id, a.Name, a.Email, at != "", allowed[i], sent})
	}
	writeJSON(w, http.StatusOK, out)
}

// mayLogIn asks DSM about every account, a few at a time. An account that DSM does not answer for counts as no.
func (s *Server) mayLogIn(ctx context.Context, u access.User, list []dsm.Account) []bool {
	out := make([]bool, len(list))
	slots := make(chan struct{}, 4)
	var wg sync.WaitGroup
	for i, a := range list {
		wg.Go(func() {
			slots <- struct{}{}
			defer func() { <-slots }()
			ok, err := s.deps.Accounts.MayLogIn(ctx, u, a.Name)
			out[i] = ok && err == nil
		})
	}
	wg.Wait()
	return out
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

// inviteMails lists the mails that have something to link to.
func (s *Server) inviteMails() []string {
	have := map[string]bool{"google": androidTestLink != "", "apple": iosTestLink != "", "android": s.hasAndroidApp(), "web": true, "all": true}
	out := []string{}
	for _, kind := range inviteKinds {
		if have[kind] {
			out = append(out, kind)
		}
	}
	return out
}

// appKey is the secret of the user's link to the app. The one of an earlier mail goes on working.
func (s *Server) appKey(r *http.Request, id string) (string, error) {
	if key, err := s.deps.Store.Meta(r.Context(), "appkey:"+id); err != nil || key != "" {
		return key, err
	}
	return s.newAppKey(r, id)
}

// inviteLinks are the addresses in a mail; the user's own link to the app is made when the mail has it.
func (s *Server) inviteLinks(r *http.Request, id, kind string) (inviteLinks, error) {
	base, err := s.deps.Store.Meta(r.Context(), publicURLKey)
	if err != nil || base == "" {
		base = derivedBase(r)
	}
	links := inviteLinks{Google: androidTestLink, Apple: iosTestLink, Web: base + "/web"}
	if (kind == "android" || kind == "all") && s.hasAndroidApp() {
		key, err := s.appKey(r, id)
		if err != nil {
			return links, err
		}
		links.Android = base + "/app?key=" + key
	}
	return links, nil
}

func (s *Server) invite(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		ID   string `json:"id"`
		Mail string `json:"mail"` // one of inviteKinds; without it, the mail with everything
	}
	if !decodeShareJSON(w, r, &req) {
		return
	}
	if req.Mail == "" {
		req.Mail = "all"
	}
	if !slices.Contains(inviteKinds, req.Mail) {
		writeError(w, http.StatusBadRequest, "not one of the choices")
		return
	}
	failed := func() { writeError(w, http.StatusInternalServerError, "could not send the invitation") }
	off, err := s.deps.Store.Meta(r.Context(), "invite_off")
	if err != nil {
		failed()
		return
	}
	if off == "1" {
		writeError(w, http.StatusConflict, "invitations are turned off")
		return
	}
	if !slices.Contains(s.inviteMails(), req.Mail) {
		writeError(w, http.StatusConflict, "there is no link for this mail yet")
		return
	}
	list := s.accounts(r.Context(), u)
	i := slices.IndexFunc(list, func(a dsm.Account) bool { return strings.ToLower(a.Name) == req.ID })
	if i < 0 {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	if ok, err := s.deps.Accounts.MayLogIn(r.Context(), u, list[i].Name); err != nil {
		failed()
		return
	} else if !ok {
		writeError(w, http.StatusConflict, "the user may not use PhotoPack")
		return
	}
	if may, err := s.deps.Store.PermissionOf(r.Context(), req.ID); err != nil {
		failed()
		return
	} else if !may.UseApp && !s.isAdmin(list[i].Name) {
		writeError(w, http.StatusConflict, "the user may not use PhotoPack")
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
	links, err := s.inviteLinks(r, req.ID, req.Mail)
	if err != nil {
		failed()
		return
	}
	texts, err := s.mailTexts(r.Context())
	if err != nil {
		failed()
		return
	}
	subject, body, err := inviteBody(req.Mail, list[i].Name, texts, links, false)
	if err != nil {
		failed()
		return
	}
	if err := notify.SendBody(r.Context(), setup, list[i].Email, subject, body); err != nil {
		writeError(w, http.StatusBadGateway, "the mail could not be sent")
		return
	}
	now := time.Now().UTC().Format(time.RFC3339)
	for _, key := range []string{"invited:" + req.ID, "invited:" + req.ID + ":" + req.Mail} {
		if err := s.deps.Store.SetMeta(r.Context(), key, now); err != nil {
			writeError(w, http.StatusInternalServerError, "could not save")
			return
		}
	}
	w.WriteHeader(http.StatusNoContent)
}
