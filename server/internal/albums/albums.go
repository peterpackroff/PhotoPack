// Package albums makes the folders of an attached folder into albums, and moves photos into them (requirements R8, R42
// and R68: an album is a folder). Next to package filewrite it is the only part of PhotoPack that changes anything in an
// attached folder: it makes a folder and moves files. It never writes over a file and never removes a photo: a file leaves
// its old place only when it is at the new one. Every way to a file goes through os.Root, so that no link can take it out
// of the attached folder.
package albums

import (
	"errors"
	"fmt"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"io"
	"io/fs"
	"os"
	"path"
	"path/filepath"
	"strings"
	"syscall"
	"time"
	"unicode"
)

var (
	// ErrName is returned for a name that a folder cannot have.
	ErrName = errors.New("that cannot be the name of an album")
	// ErrExists is returned when there is already something with the name of a new album.
	ErrExists = errors.New("there is already an album with that name")
	// ErrNoAccess is returned when PhotoPack may not write in the folder (DSM decides that).
	ErrNoAccess = errors.New("PhotoPack has no write access to this folder")
	// ErrNotFound is returned when the file or the album is not there.
	ErrNotFound = errors.New("not found")
)

// skipped is true for the folders that are never albums: hidden ones and those of Synology (@eaDir, #recycle).
func skipped(name string) bool {
	return strings.HasPrefix(name, ".") || strings.HasPrefix(name, "@") || strings.HasPrefix(name, "#")
}

// ValidName reports whether a new album can have the name. The signs that File Station refuses are refused here too.
func ValidName(name string) bool {
	if name == "" || name != strings.TrimSpace(name) || len([]rune(name)) > 100 || skipped(name) || strings.ContainsAny(name, `/\:*?"<>|`) {
		return false
	}
	for _, r := range name {
		if unicode.IsControl(r) {
			return false
		}
	}
	return true
}

// ValidPath reports whether rel can be a folder below an attached folder, however deep: each part is a name that
// ValidName accepts.
func ValidPath(rel string) bool {
	for _, part := range strings.Split(rel, "/") {
		if !ValidName(part) {
			return false
		}
	}
	return true
}

// Mkdir makes the folder rel below root. The folder it lies in must be there already.
func Mkdir(root, rel string) error {
	if !ValidPath(rel) {
		return ErrName
	}
	r, err := pathsafe.OpenRoot(root)
	if err != nil {
		return mapError(err)
	}
	defer r.Close()
	if err := r.Mkdir(rel, 0o777); err != nil {
		return mapError(err)
	}
	return nil
}

// Dir is a folder below an attached folder.
type Dir struct {
	Path  string // relative and slash-separated
	Empty bool   // it holds neither a file nor a folder that counts
	// Created is when the folder was made, zero where the system cannot tell; Modified is when it last changed.
	Created, Modified time.Time
}

// Dirs lists every folder below root, however deep. A sub-folder that cannot be read is listed, but not looked into.
func Dirs(root string) ([]Dir, error) {
	r, err := pathsafe.OpenRoot(root)
	if err != nil {
		return nil, mapError(err)
	}
	defer r.Close()
	var out []Dir
	var walk func(rel string) (bool, error)
	walk = func(rel string) (bool, error) {
		entries, err := fs.ReadDir(r.FS(), rel)
		if err != nil {
			return false, err
		}
		empty := true
		for _, e := range entries {
			name := e.Name()
			if skipped(name) {
				continue
			}
			empty = false
			if !e.IsDir() {
				continue
			}
			child := path.Join(rel, name)
			at := len(out)
			d := Dir{Path: child, Created: created(filepath.Join(root, filepath.FromSlash(child)))}
			if info, err := e.Info(); err == nil {
				d.Modified = info.ModTime()
			}
			out = append(out, d)
			if childEmpty, err := walk(child); err == nil {
				out[at].Empty = childEmpty
			}
		}
		return empty, nil
	}
	if _, err := walk("."); err != nil {
		return nil, mapError(err)
	}
	return out, nil
}

// Create makes a new album directly in root.
func Create(root, name string) error {
	if !ValidName(name) {
		return ErrName
	}
	r, err := pathsafe.OpenRoot(root)
	if err != nil {
		return mapError(err)
	}
	defer r.Close()
	if err := r.Mkdir(name, 0o777); err != nil {
		return mapError(err)
	}
	return nil
}

// IsAlbum reports whether rel is a folder below root that can be an album.
func IsAlbum(root, rel string) bool {
	if !fs.ValidPath(rel) || rel == "." {
		return false
	}
	for _, part := range strings.Split(rel, "/") {
		if skipped(part) {
			return false
		}
	}
	r, err := pathsafe.OpenRoot(root)
	if err != nil {
		return false
	}
	defer r.Close()
	info, err := r.Lstat(rel)
	return err == nil && info.IsDir()
}

// IsEmpty reports whether the album holds nothing but what systems leave behind by themselves.
func IsEmpty(root, rel string) bool {
	if !IsAlbum(root, rel) {
		return false
	}
	r, err := pathsafe.OpenRoot(root)
	if err != nil {
		return false
	}
	defer r.Close()
	entries, err := fs.ReadDir(r.FS(), rel)
	if err != nil {
		return false
	}
	for _, e := range entries {
		switch e.Name() {
		case "@eaDir", ".DS_Store", "Thumbs.db", "desktop.ini":
		default:
			return false
		}
	}
	return true
}

// Move is one photo to move: its file and, for a Live Photo, its video, from the attached folder SourceRoot into the folder
// Dir below TargetRoot.
type Move struct {
	SourceRoot, File, Video string // Video may be empty
	TargetRoot, Dir         string
	ToRoot                  bool // Dir may be the attached folder itself, "."
}

// Moved is where the files are now, relative to TargetRoot.
type Moved struct {
	File, Video string
}

// Run moves the files. When a file with the name is there already, the new one gets a number after its name. When the
// video of a Live Photo cannot be moved, the picture is moved back.
func Run(m Move) (Moved, error) {
	if !(m.ToRoot && m.Dir == ".") && !IsAlbum(m.TargetRoot, m.Dir) {
		return Moved{}, ErrNotFound
	}
	if !fs.ValidPath(m.File) || (m.Video != "" && !fs.ValidPath(m.Video)) {
		return Moved{}, ErrNotFound
	}
	if m.SourceRoot == m.TargetRoot && path.Dir(m.File) == m.Dir {
		return Moved{File: m.File, Video: m.Video}, nil // it is there already
	}
	source, err := pathsafe.OpenRoot(m.SourceRoot)
	if err != nil {
		return Moved{}, mapError(err)
	}
	defer source.Close()
	target := source
	if m.TargetRoot != m.SourceRoot {
		if target, err = pathsafe.OpenRoot(m.TargetRoot); err != nil {
			return Moved{}, mapError(err)
		}
		defer target.Close()
	}
	to, err := freeNames(target, m)
	if err != nil {
		return Moved{}, err
	}
	if err := moveFile(source, m.File, target, to.File); err != nil {
		return Moved{}, err
	}
	if m.Video != "" {
		if err := moveFile(source, m.Video, target, to.Video); err != nil {
			_ = moveFile(target, to.File, source, m.File)
			return Moved{}, err
		}
	}
	return to, nil
}

// Copy makes a copy of a photo, and of the video of a Live Photo (video may be empty), next to it under free names. When
// one of the two cannot be copied, neither is left.
func Copy(root, file, video string) (Moved, error) {
	if !fs.ValidPath(file) || (video != "" && !fs.ValidPath(video)) {
		return Moved{}, ErrNotFound
	}
	r, err := pathsafe.OpenRoot(root)
	if err != nil {
		return Moved{}, mapError(err)
	}
	defer r.Close()
	to, err := freeNames(r, Move{File: file, Video: video, Dir: path.Dir(file)})
	if err != nil {
		return Moved{}, err
	}
	one := func(from, to string) error {
		info, err := r.Lstat(from)
		if err != nil {
			return mapError(err)
		}
		if !info.Mode().IsRegular() {
			return ErrNotFound
		}
		return copyFile(r, from, info, r, to)
	}
	if err := one(file, to.File); err != nil {
		return Moved{}, err
	}
	if video != "" {
		if err := one(video, to.Video); err != nil {
			_ = r.Remove(to.File)
			return Moved{}, err
		}
	}
	return to, nil
}

// CopyTo copies a photo, and the video of a Live Photo (Video may be empty), into another folder under free names. The
// original is not touched, and nothing is written over.
func CopyTo(m Move) (Moved, error) {
	if !(m.ToRoot && m.Dir == ".") && !IsAlbum(m.TargetRoot, m.Dir) {
		return Moved{}, ErrNotFound
	}
	if !fs.ValidPath(m.File) || (m.Video != "" && !fs.ValidPath(m.Video)) {
		return Moved{}, ErrNotFound
	}
	source, err := pathsafe.OpenRoot(m.SourceRoot)
	if err != nil {
		return Moved{}, mapError(err)
	}
	defer source.Close()
	target, err := pathsafe.OpenRoot(m.TargetRoot)
	if err != nil {
		return Moved{}, mapError(err)
	}
	defer target.Close()
	to, err := freeNames(target, m)
	if err != nil {
		return Moved{}, err
	}
	one := func(from, to string) error {
		info, err := source.Lstat(from)
		if err != nil {
			return mapError(err)
		}
		if !info.Mode().IsRegular() {
			return ErrNotFound
		}
		return copyFile(source, from, info, target, to)
	}
	if err := one(m.File, to.File); err != nil {
		return Moved{}, err
	}
	if m.Video != "" {
		if err := one(m.Video, to.Video); err != nil {
			_ = target.Remove(to.File)
			return Moved{}, err
		}
	}
	return to, nil
}

// Rename gives the file of a photo, and the video of a Live Photo (video may be empty), the name stem in the folder they
// are in. The endings stay. It never writes over a file; when the video cannot be renamed, the picture gets its name back.
func Rename(root, file, video, stem string) (Moved, error) {
	if !ValidName(stem) {
		return Moved{}, ErrName
	}
	if !fs.ValidPath(file) || (video != "" && !fs.ValidPath(video)) {
		return Moved{}, ErrNotFound
	}
	to := Moved{File: path.Join(path.Dir(file), stem+path.Ext(file))}
	if video != "" {
		to.Video = path.Join(path.Dir(video), stem+path.Ext(video))
	}
	r, err := pathsafe.OpenRoot(root)
	if err != nil {
		return Moved{}, mapError(err)
	}
	defer r.Close()
	// Both new names must be free before either file is touched.
	for _, pair := range [][2]string{{file, to.File}, {video, to.Video}} {
		if pair[0] == "" {
			continue
		}
		from, err := r.Lstat(pair[0])
		if err != nil {
			return Moved{}, mapError(err)
		}
		if !from.Mode().IsRegular() {
			return Moved{}, ErrNotFound
		}
		there, err := r.Lstat(pair[1])
		switch {
		case err == nil && !os.SameFile(from, there): // the same file under other capitals is fine
			return Moved{}, ErrExists
		case err != nil && !errors.Is(err, fs.ErrNotExist):
			return Moved{}, mapError(err)
		}
	}
	if err := r.Rename(file, to.File); err != nil {
		return Moved{}, mapError(err)
	}
	if video != "" {
		if err := r.Rename(video, to.Video); err != nil {
			_ = r.Rename(to.File, file)
			return Moved{}, mapError(err)
		}
	}
	return to, nil
}

// freeNames finds names in the album that no file has, the same for the picture and its video.
func freeNames(target *os.Root, m Move) (Moved, error) {
	ext := path.Ext(m.File)
	stem := strings.TrimSuffix(path.Base(m.File), ext)
	for n := 1; n <= 1000; n++ {
		s := stem
		if n > 1 {
			s = fmt.Sprintf("%s (%d)", stem, n)
		}
		to := Moved{File: path.Join(m.Dir, s+ext)}
		if m.Video != "" {
			to.Video = path.Join(m.Dir, s+path.Ext(m.Video))
		}
		taken := false
		for _, name := range []string{to.File, to.Video} {
			if name == "" {
				continue
			}
			_, err := target.Lstat(name)
			switch {
			case err == nil:
				taken = true
			case !errors.Is(err, fs.ErrNotExist):
				return Moved{}, mapError(err)
			}
		}
		if !taken {
			return to, nil
		}
	}
	return Moved{}, ErrExists
}

// moveFile renames the file, and copies it when the two places are on different volumes (or different shared folders, which
// on a Synology are volumes of their own). The caller has seen that the new name is free.
func moveFile(source *os.Root, from string, target *os.Root, to string) error {
	info, err := source.Lstat(from)
	if err != nil {
		return mapError(err)
	}
	if !info.Mode().IsRegular() {
		return ErrNotFound
	}
	if source == target {
		err := source.Rename(from, to)
		if !errors.Is(err, syscall.EXDEV) {
			return mapError(err)
		}
	}
	if err := copyFile(source, from, info, target, to); err != nil {
		return err
	}
	if err := source.Remove(from); err != nil {
		_ = target.Remove(to) // the old file is still where it was
		return mapError(err)
	}
	return nil
}

// copyFile writes a whole copy of from, with its permissions and modification time, into the new file to. It never writes
// over a file.
func copyFile(source *os.Root, from string, info fs.FileInfo, target *os.Root, to string) error {
	in, err := source.Open(from)
	if err != nil {
		return mapError(err)
	}
	defer in.Close()
	out, err := target.OpenFile(to, os.O_WRONLY|os.O_CREATE|os.O_EXCL, info.Mode().Perm())
	if err != nil {
		return mapError(err)
	}
	n, err := io.Copy(out, in)
	if err == nil {
		err = out.Sync()
	}
	if closeErr := out.Close(); err == nil {
		err = closeErr
	}
	if err == nil && n != info.Size() {
		err = errors.New("the copy is not whole")
	}
	if err == nil {
		err = target.Chtimes(to, info.ModTime(), info.ModTime())
	}
	if err != nil {
		_ = target.Remove(to)
		return mapError(err)
	}
	return nil
}

func mapError(err error) error {
	switch {
	case err == nil:
		return nil
	case errors.Is(err, fs.ErrPermission), errors.Is(err, syscall.EROFS):
		return ErrNoAccess
	case errors.Is(err, fs.ErrExist):
		return ErrExists
	case errors.Is(err, fs.ErrNotExist):
		return ErrNotFound
	}
	return err
}
