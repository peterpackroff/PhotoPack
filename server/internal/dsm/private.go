package dsm

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"log"
	"net/http"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"strings"
	"time"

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
	// A folder in the home from before stays the user's folder.
	if dir := p.ExistingFolder(u); dir != "" {
		return dir, nil
	}
	if p.opt.OwnShare != "" {
		return p.ownFolder(u)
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
	out := []Place{}
	if p.opt.OwnShare != "" {
		if parent == OwnPlace {
			return out, nil // the folders of the others are no places
		}
		if parent == "" {
			out = append(out, Place{Path: OwnPlace, Name: PrivateName})
		}
	}
	form := url.Values{"api": {"SYNO.FileStation.List"}, "version": {"2"}, "method": {"list_share"}, "additional": {`["real_path"]`}}
	if parent != "" {
		form.Set("method", "list")
		form.Set("folder_path", parent)
		form.Set("filetype", "dir")
	}
	var data struct {
		Shares []listed `json:"shares"`
		Files  []listed `json:"files"`
	}
	if err := p.call(ctx, u.Session, form, &data); err != nil {
		return nil, err
	}
	// A shared folder that PhotoPack has not been given is no place: nothing could be kept there.
	for _, f := range data.Shares {
		if f.Additional.RealPath == "" || !readable(f.Additional.RealPath) {
			continue
		}
		data.Files = append(data.Files, f)
	}
	for _, f := range data.Files {
		// Hidden folders, DSM's own and the folder itself are no places to make it in.
		if strings.HasPrefix(f.Name, ".") || strings.HasPrefix(f.Name, "@") || strings.HasPrefix(f.Name, "#") || f.Name == PrivateName || f.Path == "/homes" {
			continue
		}
		out = append(out, f.Place)
	}
	return out, nil
}

type listed struct {
	Place
	Additional struct {
		RealPath string `json:"real_path"`
	} `json:"additional"`
}

func readable(dir string) bool {
	_, err := os.ReadDir(dir)
	return err == nil
}

// CanChoose says whether there is any place to choose besides PhotoPack's own share.
func (p *FileStation) CanChoose(ctx context.Context, u access.User) bool {
	places, err := p.Places(ctx, u, "")
	if err != nil {
		return false
	}
	for _, place := range places {
		if place.Path != OwnPlace {
			return true
		}
	}
	return false
}

// MakeFolder makes the PhotoPack folder in parent, as the user, and returns its real path. created says that it was not
// there before.
func (p *FileStation) MakeFolder(ctx context.Context, u access.User, parent string) (dir string, created bool, err error) {
	if parent == OwnPlace {
		if p.opt.OwnShare == "" {
			parent = "/home"
		} else {
			dir, err = p.ownFolder(u)
			if err == nil && dir == "" {
				err = errors.New("this user can have no folder")
			}
			return dir, false, err
		}
	}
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

// OwnPlace is the path that stands for the user's folder in PhotoPack's own share.
const OwnPlace = "/" + PrivateName

// ownerOf says whose folder in PhotoPack's own share the path lies in. own is false for every path outside the share;
// the share itself is nobody's.
func (p *FileStation) ownerOf(realPath string) (owner string, own bool) {
	if p.opt.OwnShare == "" {
		return "", false
	}
	clean := path.Clean(filepath.ToSlash(realPath))
	if clean == p.opt.OwnShare {
		return "", true
	}
	rest, in := strings.CutPrefix(clean, p.opt.OwnShare+"/")
	if !in {
		return "", false
	}
	owner, _, _ = strings.Cut(rest, "/")
	return owner, true
}

func sameUser(owner, user string) bool {
	return owner != "" && !strings.HasPrefix(owner, "#") && !strings.HasPrefix(owner, "@") && strings.EqualFold(owner, user)
}

func plainName(name string) bool {
	return name != "" && name != "." && name != ".." && !strings.ContainsAny(name, `/\`) && !strings.HasPrefix(name, "#") && !strings.HasPrefix(name, "@")
}

// ownFolder is the user's folder in PhotoPack's own share, made when it is not there. "" when there is no share.
func (p *FileStation) ownFolder(u access.User) (string, error) {
	if p.opt.OwnShare == "" || !plainName(u.Name) {
		return "", nil
	}
	// Who had a folder before it got a name of its own keeps the photos where they are.
	home := path.Join(p.opt.OwnShare, u.Name)
	dir := path.Join(home, PersonalName)
	switch err := os.Mkdir(home, 0o700); {
	case errors.Is(err, fs.ErrExist):
		if info, err := os.Lstat(dir); err != nil || !info.IsDir() {
			return home, nil
		}
		return dir, nil
	case err != nil:
		return "", err
	}
	if err := os.Mkdir(dir, 0o700); err != nil {
		return "", err
	}
	return dir, nil
}

// binName is the folder that holds what a user has deleted, in the user's own folder.
const binName = "#recycle"

// Share is PhotoPack's own shared folder, "" when there is none.
func (p *FileStation) Share() string { return p.opt.OwnShare }

// OwnBin is where what is deleted below root lies when root is in PhotoPack's own share: every user has a recycle bin in
// the user's own folder (the owner, 2026-12-30), <share>/<user>/#recycle, which keeps the folders. "" for a root elsewhere.
func OwnBin(share, root string) string {
	if share == "" {
		return ""
	}
	rel, in := strings.CutPrefix(path.Clean(filepath.ToSlash(root)), share+"/")
	if !in {
		return ""
	}
	owner, rest, _ := strings.Cut(rel, "/")
	return path.Join(share, owner, binName, rest)
}

// recycleOwn moves files of PhotoPack's own share into the recycle bin of the user whose folder they lie in.
func (p *FileStation) recycleOwn(realPaths []string) error {
	for _, real := range realPaths {
		to := OwnBin(p.opt.OwnShare, real)
		if to == "" {
			return access.ErrForbidden
		}
		if err := os.MkdirAll(path.Dir(to), 0o700); err != nil {
			return err
		}
		// A file of the same name that was deleted before is kept under another name.
		if _, err := os.Lstat(to); err == nil {
			ext := path.Ext(to)
			if err := os.Rename(to, fmt.Sprintf("%s_%d%s", strings.TrimSuffix(to, ext), time.Now().UnixNano(), ext)); err != nil {
				return err
			}
		}
		if err := os.Rename(real, to); err != nil {
			return err
		}
	}
	return nil
}

// MoveBins moves what was deleted before every user had a recycle bin of their own out of the one at the root of the
// share. Only renames are used, and a file whose place is taken stays where it is.
func (p *FileStation) MoveBins() {
	if p.opt.OwnShare == "" {
		return
	}
	old := path.Join(p.opt.OwnShare, binName)
	entries, _ := os.ReadDir(old)
	for _, e := range entries {
		home := path.Join(p.opt.OwnShare, e.Name())
		if info, err := os.Lstat(home); err != nil || !info.IsDir() || !e.IsDir() || !plainName(e.Name()) {
			continue
		}
		if err := moveInto(path.Join(old, e.Name()), path.Join(home, binName)); err != nil {
			log.Printf("recycle bin: a user's files could not be moved to the user's own: %v", err)
		}
	}
}

func moveInto(from, to string) error {
	there, err := os.Lstat(to)
	if errors.Is(err, fs.ErrNotExist) {
		return os.Rename(from, to)
	} else if err != nil {
		return err
	}
	here, err := os.Lstat(from)
	if err != nil {
		return err
	}
	if !here.IsDir() || !there.IsDir() {
		return nil
	}
	entries, err := os.ReadDir(from)
	if err != nil {
		return err
	}
	for _, e := range entries {
		if err := moveInto(path.Join(from, e.Name()), path.Join(to, e.Name())); err != nil {
			return err
		}
	}
	_ = os.Remove(from) // only when it is empty
	return nil
}
