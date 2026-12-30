package dsm

import (
	"context"
	"errors"
	"io/fs"
	"log"
	"os"
	"path"
	"path/filepath"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// PersonalName is what the user's own folder is called until the user gives it another name.
const PersonalName = "Personal PhotoPack"

// moving marks a folder of PhotoPack's own share while it is on its way. It is nobody's, see sameUser.
const moving = "#moving-"

// ErrFolderName is given for a name that a folder on the disk cannot have.
var ErrFolderName = errors.New("a folder cannot have this name")

func diskName(name string) bool {
	return plainName(name) && len(name) <= 200 && !strings.HasPrefix(name, ".") && !strings.ContainsAny(name, `:*?"<>|`) &&
		strings.TrimRight(name, ". ") == name && strings.TrimSpace(name) == name
}

// RenameOwn gives the user's folder in PhotoPack's own share another name on the disk and returns its new path. own is
// false, and nothing is done, for a folder that is not the user's there. The first folder below the share says whose the
// photos are, so it keeps the name of the user: the folder with the chosen name lies in it.
func (p *FileStation) RenameOwn(u access.User, root, name string) (moved string, own bool, err error) {
	owner, in := p.ownerOf(root)
	if !in || !sameUser(owner, u.Name) {
		return "", false, nil
	}
	rel := strings.TrimPrefix(path.Clean(filepath.ToSlash(root)), p.opt.OwnShare+"/")
	if strings.Count(rel, "/") > 1 {
		return "", false, nil
	}
	if !diskName(name) {
		return "", true, ErrFolderName
	}
	if err := renameUnder(p.opt.OwnShare, owner, rel, name); err != nil {
		return "", true, err
	}
	// What has been deleted follows, so that it can still be put back.
	if err := p.binFollows(owner, rel, name); err != nil && !errors.Is(err, fs.ErrNotExist) {
		log.Printf("private folder: the recycle bin did not follow a new name: %v", err)
	}
	return path.Join(p.opt.OwnShare, owner, name), true, nil
}

// binFollows gives the folder in the user's recycle bin the new name as well.
func (p *FileStation) binFollows(owner, rel, name string) error {
	home := path.Join(p.opt.OwnShare, owner)
	bin := path.Join(home, binName)
	if rel != owner {
		return os.Rename(path.Join(bin, path.Base(rel)), path.Join(bin, name))
	}
	// The whole folder of the user has moved one step down, with the recycle bin in it.
	inside := path.Join(home, name, binName)
	if _, err := os.Lstat(inside); err != nil {
		return err
	}
	if err := os.MkdirAll(bin, 0o700); err != nil {
		return err
	}
	return os.Rename(inside, path.Join(bin, name))
}

// renameUnder makes base/rel into base/owner/name. rel is "owner" or "owner/old". Only renames are used: the folder stays
// the same one on the disk, and no file is copied.
func renameUnder(base, owner, rel, name string) error {
	from, to := path.Join(base, rel), path.Join(base, owner, name)
	if from == to {
		return nil
	}
	if rel != owner {
		there, err := os.Lstat(to)
		if err == nil {
			// Only capital letters may differ on a disk that does not tell them apart.
			if here, err := os.Lstat(from); err != nil || !os.SameFile(here, there) {
				return fs.ErrExist
			}
		} else if !errors.Is(err, fs.ErrNotExist) {
			return err
		}
		return os.Rename(from, to)
	}
	aside := path.Join(base, moving+owner)
	if _, err := os.Lstat(aside); err == nil {
		return fs.ErrExist
	}
	if err := os.Rename(from, aside); err != nil {
		return err
	}
	err := os.Mkdir(from, 0o700)
	if err == nil {
		if err = os.Rename(aside, to); err == nil {
			return nil
		}
		_ = os.Remove(from) // it is empty
	}
	if back := os.Rename(aside, from); back != nil {
		log.Printf("private folder: a folder could not be put back and lies in %s: %v", aside, back)
	}
	return err
}

// FollowOwn finds the folders of PhotoPack's own share that have got another name behind the back of the index: by hand,
// or because the server stopped in the middle of RenameOwn. A folder is known by what it is on the disk, not by its name.
func (p *FileStation) FollowOwn(ctx context.Context, st *store.Store) {
	if p.opt.OwnShare == "" {
		return
	}
	all, err := st.Folders(ctx)
	if err != nil {
		return
	}
	for _, f := range all {
		owner, in := p.ownerOf(f.RootPath)
		if !in || owner == "" {
			continue
		}
		want, err := st.FolderIdentity(ctx, f.ID)
		if err != nil || want == 0 || pathsafe.Identity(f.RootPath) == want {
			continue
		}
		home, aside := path.Join(p.opt.OwnShare, owner), path.Join(p.opt.OwnShare, moving+owner)
		if pathsafe.Identity(aside) == want {
			_ = os.Remove(home) // only when it is empty
			if err := os.Rename(aside, home); err != nil {
				log.Printf("private folder: a folder that was being renamed could not be put back: %v", err)
				continue
			}
			if home != f.RootPath {
				_ = st.MoveFolder(ctx, f.ID, home, f.Name)
			}
			continue
		}
		entries, _ := os.ReadDir(home)
		for _, e := range entries {
			if to := path.Join(home, e.Name()); e.IsDir() && plainName(e.Name()) && pathsafe.Identity(to) == want {
				if err := st.MoveFolder(ctx, f.ID, to, e.Name()); err != nil {
					log.Printf("private folder: a new name could not be noted: %v", err)
				}
				break
			}
		}
	}
}
