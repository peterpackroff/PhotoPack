package store

import (
	"database/sql"
	"errors"
	"io/fs"
	"os"
	"path/filepath"
	"strings"
)

// Backup copies the database at path into the folder "backups" next to it, once for each build of the program. It is
// called before the database is opened by a new build. A database that is not there yet needs no copy. No copy is ever
// written over or removed.
func Backup(path, build string) error {
	if _, err := os.Stat(path); errors.Is(err, fs.ErrNotExist) {
		return nil
	} else if err != nil {
		return err
	}
	dir := filepath.Join(filepath.Dir(path), "backups")
	if err := os.MkdirAll(dir, 0o750); err != nil {
		return err
	}
	to := filepath.Join(dir, strings.TrimSuffix(filepath.Base(path), ".sqlite")+"-before-"+filepath.Base(build)+".sqlite")
	if _, err := os.Stat(to); !errors.Is(err, fs.ErrNotExist) {
		return err // nil when the copy is there already
	}
	db, err := sql.Open("sqlite", "file:"+path+"?_pragma=busy_timeout(10000)")
	if err != nil {
		return err
	}
	defer db.Close()
	// A half-made copy must not pass for a whole one.
	part := to + ".part"
	_ = os.Remove(part)
	if _, err := db.Exec(`VACUUM INTO ?`, part); err != nil {
		return err
	}
	return os.Rename(part, to)
}
