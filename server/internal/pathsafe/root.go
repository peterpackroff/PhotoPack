package pathsafe

import (
	"errors"
	"os"
	"path/filepath"
	"sync"
)

// ErrMoved is returned when an attached folder is not the folder that was attached: it, or a folder above it, has been
// replaced by a link or by another folder.
var ErrMoved = errors.New("the attached folder has been replaced: attach it again")

var (
	pinMu sync.Mutex
	pins  = map[string]uint64{} // the identity that each attached folder must have, by path
)

// Pin says which identity (see Identity) the folder at dir must have from now on. 0 forgets it.
func Pin(dir string, id uint64) {
	pinMu.Lock()
	defer pinMu.Unlock()
	if id == 0 {
		delete(pins, filepath.Clean(dir))
		return
	}
	pins[filepath.Clean(dir)] = id
}

// Identity is what tells the folder at dir apart from another folder put in its place (the inode number), or 0 when it
// cannot be told.
func Identity(dir string) uint64 {
	info, err := os.Lstat(dir)
	if err != nil || !info.IsDir() {
		return 0
	}
	return inode(info)
}

// OpenRoot opens an attached folder. The path must be a real one, without links in it, and must still be the folder that
// was pinned. Everything that is read or changed in an attached folder goes through the root that this returns.
func OpenRoot(dir string) (*os.Root, error) {
	clean := filepath.Clean(dir)
	real, err := filepath.EvalSymlinks(clean)
	if err != nil {
		return nil, err
	}
	if real != clean {
		return nil, ErrMoved
	}
	root, err := os.OpenRoot(clean)
	if err != nil {
		return nil, err
	}
	info, err := root.Stat(".")
	if err != nil {
		root.Close()
		return nil, err
	}
	pinMu.Lock()
	want := pins[clean]
	pinMu.Unlock()
	if want != 0 && inode(info) != want {
		root.Close()
		return nil, ErrMoved
	}
	return root, nil
}
