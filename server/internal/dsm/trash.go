package dsm

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

// deleteTimeout is how long File Station gets to move files to the recycle bin, which is a rename on the same volume.
const deleteTimeout = 60 * time.Second

// Trash deletes the files (real paths, such as /volume1/photo/a.jpg) with File Station, as the user. File Station then
// moves them to the recycle bin of the shared folder, as it does for every deletion of the user's own (requirement R19).
// Nothing is deleted when a shared folder of one of the files has no recycle bin.
func (p *FileStation) Trash(ctx context.Context, u access.User, realPaths []string) error {
	if len(realPaths) == 0 {
		return nil
	}
	// PhotoPack moves what lies in its own share itself: the users have no rights there that File Station knows of.
	var own, theirs []string
	for _, real := range realPaths {
		if owner, in := p.ownerOf(real); !in {
			theirs = append(theirs, real)
		} else if sameUser(owner, u.Name) {
			own = append(own, real)
		} else {
			return access.ErrForbidden
		}
	}
	if len(theirs) == 0 {
		return p.recycleOwn(own)
	}
	if len(own) > 0 {
		if err := p.Trash(ctx, u, theirs); err != nil {
			return err
		}
		return p.recycleOwn(own)
	}
	return p.delete(ctx, u, realPaths, false)
}

// delete asks File Station to delete the paths as the user.
func (p *FileStation) delete(ctx context.Context, u access.User, realPaths []string, recursive bool) error {
	stat := p.opt.Stat
	if stat == nil {
		stat = os.Lstat
	}
	virtual := make([]string, len(realPaths))
	for i, real := range realPaths {
		v, ok := virtualPathFor(u.Name, real)
		if !ok {
			return access.ErrForbidden
		}
		virtual[i] = v
		share := recycleBinOf(real)
		if info, err := stat(share); err != nil || !info.IsDir() {
			return access.ErrNoRecycleBin
		}
	}
	paths, _ := json.Marshal(virtual)
	form := url.Values{
		"api":       {"SYNO.FileStation.Delete"},
		"version":   {"2"},
		"method":    {"delete"},
		"path":      {string(paths)},
		"recursive": {strconv.FormatBool(recursive)},
	}
	ctx, cancel := context.WithTimeout(ctx, deleteTimeout)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, p.base+"/webapi/entry.cgi", strings.NewReader(form.Encode()))
	if err != nil {
		return err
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
	// The client of the rights has a short time limit of its own; this one only has the limit of the context.
	client := *p.opt.Client
	client.Timeout = 0
	resp, err := client.Do(req)
	if err != nil {
		return fmt.Errorf("DSM could not be asked: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("DSM answered with HTTP %d", resp.StatusCode)
	}
	var a struct {
		Success bool `json:"success"`
		Error   struct {
			Code int `json:"code"`
		} `json:"error"`
	}
	if err := json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&a); err != nil {
		return errors.New("DSM answered with something that is not JSON")
	}
	if !a.Success {
		if sessionErrors[a.Error.Code] {
			return access.ErrForbidden
		}
		return fmt.Errorf("DSM answered with error %d", a.Error.Code)
	}
	return nil
}

// TrashFolder deletes an empty folder (a real path) so that it goes to the recycle bin. The caller has seen that it
// holds nothing of the user's.
func (p *FileStation) TrashFolder(ctx context.Context, u access.User, realPath string) error {
	owner, own := p.ownerOf(realPath)
	if !own {
		// Recursive, as DSM counts its own @eaDir as something in the folder.
		return p.delete(ctx, u, []string{realPath}, true)
	}
	if !sameUser(owner, u.Name) {
		return access.ErrForbidden
	}
	// A folder that is in the bin already holds what was deleted from it: it stays as it is there.
	if info, err := os.Lstat(OwnBin(p.opt.OwnShare, realPath)); err == nil && info.IsDir() {
		return os.RemoveAll(realPath)
	}
	return p.recycleOwn([]string{realPath})
}

// recycleBinOf is where the recycle bin of the shared folder of a file is: /volume1/photo/#recycle.
func recycleBinOf(realPath string) string {
	parts := strings.SplitN(strings.TrimPrefix(path.Clean(filepath.ToSlash(realPath)), "/"), "/", 3)
	if len(parts) < 2 {
		return ""
	}
	return "/" + parts[0] + "/" + parts[1] + "/#recycle"
}
