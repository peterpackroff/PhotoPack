package dsm

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"net/http"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

// PrivateName is the folder PhotoPack gives every user in the user's own home.
const PrivateName = "PhotoPack"

// homesRoot is where DSM links to the homes of the users.
const homesRoot = "/var/services/homes"

var privatePath = regexp.MustCompile(`^/volume[0-9]+/homes/([^/]+)/` + PrivateName + `(/.*)?$`)

// virtualPathFor is the File Station path of a real path, as this user asks for it. A user's private PhotoPack folder is
// known to its owner as /home/PhotoPack; for everybody else, administrators too, it does not exist.
func virtualPathFor(user, realPath string) (string, bool) {
	m := privatePath.FindStringSubmatch(path.Clean(filepath.ToSlash(realPath)))
	if m == nil {
		return fileStationPath(realPath)
	}
	if user == "" || !strings.EqualFold(m[1], user) {
		return "", false
	}
	return "/home/" + PrivateName + m[2], true
}

// PrivateFolder returns the user's private PhotoPack folder, and makes it, as the user, when it is not there yet. It
// returns "" when there is none to be had: the user has no home, or PhotoPack may not read the homes.
func (p *FileStation) PrivateFolder(ctx context.Context, u access.User) (string, error) {
	if u.Session.SID == "" || u.Name == "" || u.Name == "." || u.Name == ".." || strings.ContainsAny(u.Name, `/\`) {
		return "", nil
	}
	home := path.Join(homesRoot, u.Name)
	if _, err := os.ReadDir(home); err != nil {
		return "", nil
	}
	dir := path.Join(home, PrivateName)
	switch _, err := os.Stat(dir); {
	case err == nil:
		return dir, nil
	case !errors.Is(err, fs.ErrNotExist):
		return "", err
	}
	folder, _ := json.Marshal([]string{"/home"})
	name, _ := json.Marshal([]string{PrivateName})
	form := url.Values{
		"api":         {"SYNO.FileStation.CreateFolder"},
		"version":     {"2"},
		"method":      {"create"},
		"folder_path": {string(folder)},
		"name":        {string(name)},
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, p.base+"/webapi/entry.cgi", strings.NewReader(form.Encode()))
	if err != nil {
		return "", err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	req.Header.Set("Accept", "application/json")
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
		return "", fmt.Errorf("DSM could not be asked: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("DSM answered with HTTP %d", resp.StatusCode)
	}
	var a struct {
		Success bool `json:"success"`
		Error   struct {
			Code int `json:"code"`
		} `json:"error"`
	}
	if err := json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&a); err != nil {
		return "", errors.New("DSM answered with something that is not JSON")
	}
	if !a.Success {
		return "", fmt.Errorf("DSM answered with error %d", a.Error.Code)
	}
	return dir, nil
}
