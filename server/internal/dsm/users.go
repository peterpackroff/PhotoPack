package dsm

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/url"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

// Account is one of DSM's own user accounts, with the mail address that DSM has for it.
type Account struct{ Name, Email string }

// askAdmin calls DSM as the administrator who is logged in, and reads the data of the answer into out.
func (p *FileStation) askAdmin(ctx context.Context, u access.User, form url.Values, out any) error {
	failed := errors.New("DSM did not answer")
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, p.base+"/webapi/entry.cgi", strings.NewReader(form.Encode()))
	if err != nil || u.Session.SID == "" {
		return failed
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	req.Header.Set("Cookie", cookieName+"="+u.Session.SID)
	if u.Session.Token != "" {
		req.Header.Set("X-SYNO-TOKEN", u.Session.Token)
	}
	if u.Session.Address != "" {
		req.Header.Set("X-Real-IP", u.Session.Address)
		req.Header.Set("X-Forwarded-For", u.Session.Address)
	}
	resp, err := p.opt.Client.Do(req)
	if err != nil {
		return failed
	}
	defer resp.Body.Close()
	var a struct {
		Success bool            `json:"success"`
		Data    json.RawMessage `json:"data"`
	}
	if json.NewDecoder(io.LimitReader(resp.Body, 4<<20)).Decode(&a) != nil || !a.Success || json.Unmarshal(a.Data, out) != nil {
		return failed
	}
	return nil
}

// Accounts lists the accounts that may log in, as Control Panel shows them. DSM only answers this to an administrator.
func (p *FileStation) Accounts(ctx context.Context, u access.User) ([]Account, error) {
	var data struct {
		Users []struct {
			Name    string `json:"name"`
			Email   string `json:"email"`
			Expired string `json:"expired"`
		} `json:"users"`
	}
	form := url.Values{"api": {"SYNO.Core.User"}, "version": {"1"}, "method": {"list"}, "additional": {`["email","expired"]`}}
	if err := p.askAdmin(ctx, u, form, &data); err != nil {
		return nil, err
	}
	out := []Account{}
	for _, user := range data.Users {
		if user.Name != "" && user.Expired != "now" {
			out = append(out, Account{user.Name, user.Email})
		}
	}
	return out, nil
}

// MayLogIn reports whether the account has the privilege to log in to DSM, which every login to PhotoPack needs. It counts
// the account's own rule and those of its groups. DSM spells the field "privilelge"; the right spelling is read too.
func (p *FileStation) MayLogIn(ctx context.Context, u access.User, name string) (bool, error) {
	quoted, err := json.Marshal(name)
	if err != nil {
		return false, err
	}
	var data struct {
		Applications []struct {
			ID         string `json:"app_id"`
			Privilelge string `json:"privilelge"`
			Privilege  string `json:"privilege"`
		} `json:"applications"`
	}
	form := url.Values{"api": {"SYNO.Core.AppPriv.App"}, "version": {"2"}, "method": {"preview"}, "username": {string(quoted)}, "include_user": {"true"}}
	if err := p.askAdmin(ctx, u, form, &data); err != nil {
		return false, err
	}
	for _, app := range data.Applications {
		if app.ID == "SYNO.Desktop" {
			got := app.Privilelge + app.Privilege
			return got != "" && got != "deny", nil
		}
	}
	return false, nil
}
