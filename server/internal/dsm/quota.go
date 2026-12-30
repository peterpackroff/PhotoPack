package dsm

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/url"
	"path"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

// Quota is how many bytes the account name may use in the shared folder of the package, as the administrator has set it
// in DSM (Control Panel, User, Quota); 0 is no limit. DSM may answer this only to an administrator.
func (p *FileStation) Quota(ctx context.Context, u access.User, name string) (int64, error) {
	failed := errors.New("DSM did not say the quota")
	if u.Session.SID == "" || p.opt.OwnShare == "" {
		return 0, failed
	}
	quoted, err := json.Marshal(name)
	if err != nil {
		return 0, failed
	}
	form := url.Values{"api": {"SYNO.Core.Quota"}, "version": {"1"}, "method": {"get"}, "name": {string(quoted)}, "support_share_quota": {"true"}}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, p.base+"/webapi/entry.cgi", strings.NewReader(form.Encode()))
	if err != nil {
		return 0, failed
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
		return 0, failed
	}
	defer resp.Body.Close()
	// The numbers are in MB. A volume that cannot limit a shared folder has one number for all of it.
	var a struct {
		Success bool `json:"success"`
		Data    struct {
			Volumes []struct {
				Volume string  `json:"volume"`
				Quota  float64 `json:"quota"`
				Shares []struct {
					Name       string  `json:"name"`
					Quota      float64 `json:"quota"`
					GroupLimit float64 `json:"group_limit"`
				} `json:"shares"`
			} `json:"user_quota"`
		} `json:"data"`
	}
	if json.NewDecoder(io.LimitReader(resp.Body, 4<<20)).Decode(&a) != nil || !a.Success {
		return 0, failed
	}
	for _, v := range a.Data.Volumes {
		if v.Volume == "" || !strings.HasPrefix(p.opt.OwnShare, v.Volume+"/") {
			continue
		}
		for _, share := range v.Shares {
			if share.Name != path.Base(p.opt.OwnShare) {
				continue
			}
			// The user's own limit goes before the one of the user's groups.
			if share.Quota > 0 {
				return int64(share.Quota * (1 << 20)), nil
			}
			return int64(share.GroupLimit * (1 << 20)), nil
		}
		return int64(v.Quota * (1 << 20)), nil
	}
	return 0, failed
}

// Limited says whether the quota of the package's shared folder counts for a folder.
func (p *FileStation) Limited(root string) bool {
	return p.opt.OwnShare != "" && (root == p.opt.OwnShare || strings.HasPrefix(root, p.opt.OwnShare+"/"))
}
