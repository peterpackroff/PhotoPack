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

var privatePath = regexp.MustCompile(`^/volume[0-9]+/homes/([^/]+)/((?:[^/]+/)*?` + PrivateName + `(?:/.*)?)$`)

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
	return "/home/" + m[2], true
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
	if err := p.createIn(ctx, u.Session, "/home"); err != nil {
		return "", err
	}
	return dir, nil
}

func (p *FileStation) createIn(ctx context.Context, s access.Session, parent string) error {
	folder, _ := json.Marshal([]string{parent})
	name, _ := json.Marshal([]string{PrivateName})
	return p.call(ctx, s, url.Values{
		"api":         {"SYNO.FileStation.CreateFolder"},
		"version":     {"2"},
		"method":      {"create"},
		"folder_path": {string(folder)},
		"name":        {string(name)},
	}, nil)
}

// call asks DSM as the user and reads the "data" of a successful answer into into, when it is not nil.
func (p *FileStation) call(ctx context.Context, s access.Session, form url.Values, into any) error {
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, p.base+"/webapi/entry.cgi", strings.NewReader(form.Encode()))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	req.Header.Set("Accept", "application/json")
	req.Header.Set("Cookie", cookieName+"="+s.SID)
	if s.Token != "" {
		req.Header.Set("X-SYNO-TOKEN", s.Token)
	}
	if s.Address != "" {
		req.Header.Set("X-Real-IP", s.Address)
		req.Header.Set("X-Forwarded-For", s.Address)
	}
	resp, err := p.opt.Client.Do(req)
	if err != nil {
		return fmt.Errorf("DSM could not be asked: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("DSM answered with HTTP %d", resp.StatusCode)
	}
	var a struct {
		Success bool            `json:"success"`
		Data    json.RawMessage `json:"data"`
		Error   struct {
			Code int `json:"code"`
		} `json:"error"`
	}
	if err := json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&a); err != nil {
		return errors.New("DSM answered with something that is not JSON")
	}
	if !a.Success {
		return fmt.Errorf("DSM answered with error %d", a.Error.Code)
	}
	if into == nil {
		return nil
	}
	return json.Unmarshal(a.Data, into)
}

// Place is a folder that the user can make the PhotoPack folder in.
type Place struct {
	Path string `json:"path"`
	Name string `json:"name"`
}

// ExistingFolder is the PhotoPack folder in the user's own home, "" when it has not been made.
func (p *FileStation) ExistingFolder(u access.User) string {
	if u.Name == "" || u.Name == "." || u.Name == ".." || strings.ContainsAny(u.Name, `/\`) {
		return ""
	}
	dir := path.Join(homesRoot, u.Name, PrivateName)
	if _, err := os.Stat(dir); err != nil {
		return ""
	}
	return dir
}

// Places lists the folders inside parent that the user sees in File Station, the shared folders when parent is "".
// It fails for a user who may not use File Station.
func (p *FileStation) Places(ctx context.Context, u access.User, parent string) ([]Place, error) {
	form := url.Values{"api": {"SYNO.FileStation.List"}, "version": {"2"}, "method": {"list_share"}}
	if parent != "" {
		form.Set("method", "list")
		form.Set("folder_path", parent)
		form.Set("filetype", "dir")
	}
	var data struct {
		Shares []Place `json:"shares"`
		Files  []Place `json:"files"`
	}
	if err := p.call(ctx, u.Session, form, &data); err != nil {
		return nil, err
	}
	out := []Place{}
	for _, f := range append(data.Shares, data.Files...) {
		// Hidden folders, DSM's own and the folder itself are no places to make it in.
		if strings.HasPrefix(f.Name, ".") || strings.HasPrefix(f.Name, "@") || strings.HasPrefix(f.Name, "#") || f.Name == PrivateName || f.Path == "/homes" {
			continue
		}
		out = append(out, f)
	}
	return out, nil
}

// MakeFolder makes the PhotoPack folder in parent, as the user, and returns its real path. created says that it was not
// there before.
func (p *FileStation) MakeFolder(ctx context.Context, u access.User, parent string) (dir string, created bool, err error) {
	virtual := path.Join(parent, PrivateName)
	if found, err := p.getinfo(ctx, u.Session, []string{virtual}); err == nil && len(found.Data.Files) == 1 && found.Data.Files[0].Code == 0 && found.Data.Files[0].Additional.RealPath != "" {
		return found.Data.Files[0].Additional.RealPath, false, nil
	}
	if err := p.createIn(ctx, u.Session, parent); err != nil {
		return "", false, err
	}
	found, err := p.getinfo(ctx, u.Session, []string{virtual})
	if err != nil {
		return "", true, err
	}
	if len(found.Data.Files) != 1 || found.Data.Files[0].Additional.RealPath == "" {
		return "", true, errors.New("DSM does not say where the new folder is")
	}
	return found.Data.Files[0].Additional.RealPath, true, nil
}

// RemoveFolder takes away the empty folder that MakeFolder has just made, when PhotoPack turns out not to reach it.
func (p *FileStation) RemoveFolder(ctx context.Context, u access.User, parent string) error {
	folder, _ := json.Marshal([]string{path.Join(parent, PrivateName)})
	return p.call(ctx, u.Session, url.Values{
		"api":       {"SYNO.FileStation.Delete"},
		"version":   {"2"},
		"method":    {"delete"},
		"path":      {string(folder)},
		"recursive": {"false"},
	}, nil)
}
