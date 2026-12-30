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

// Accounts lists the accounts that may log in, as Control Panel shows them. DSM only answers this to an administrator.
func (p *FileStation) Accounts(ctx context.Context, u access.User) ([]Account, error) {
	failed := errors.New("DSM did not list the users")
	form := url.Values{"api": {"SYNO.Core.User"}, "version": {"1"}, "method": {"list"}, "additional": {`["email","expired"]`}}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, p.base+"/webapi/entry.cgi", strings.NewReader(form.Encode()))
	if err != nil || u.Session.SID == "" {
		return nil, failed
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
		return nil, failed
	}
	defer resp.Body.Close()
	var a struct {
		Success bool `json:"success"`
		Data    struct {
			Users []struct {
				Name    string `json:"name"`
				Email   string `json:"email"`
				Expired string `json:"expired"`
			} `json:"users"`
		} `json:"data"`
	}
	if json.NewDecoder(io.LimitReader(resp.Body, 4<<20)).Decode(&a) != nil || !a.Success {
		return nil, failed
	}
	out := []Account{}
	for _, user := range a.Data.Users {
		if user.Name != "" && user.Expired != "now" {
			out = append(out, Account{user.Name, user.Email})
		}
	}
	return out, nil
}
