package dsm

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/url"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

// Email returns the mail address of the account of the user, as DSM's own "Personal" page shows it, or "" when DSM does
// not give one. It only fills in a field that the user may change.
func (p *FileStation) Email(ctx context.Context, u access.User) string {
	form := url.Values{"api": {"SYNO.Core.NormalUser"}, "version": {"1"}, "method": {"get"}}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, p.base+"/webapi/entry.cgi", strings.NewReader(form.Encode()))
	if err != nil || u.Session.SID == "" {
		return ""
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
		return ""
	}
	defer resp.Body.Close()
	var a struct {
		Success bool `json:"success"`
		Data    struct {
			Email string `json:"email"`
		} `json:"data"`
	}
	if json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&a) != nil || !a.Success {
		return ""
	}
	return a.Data.Email
}
