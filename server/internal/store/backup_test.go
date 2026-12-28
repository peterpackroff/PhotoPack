package store

import (
	"database/sql"
	"path/filepath"
	"testing"
)

func TestADatabaseIsCopiedOncePerBuild(t *testing.T) {
	path := filepath.Join(t.TempDir(), "faces.sqlite")
	if err := Backup(path, "1"); err != nil {
		t.Fatalf("no database yet: %v", err)
	}
	db, err := sql.Open("sqlite", path)
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	for _, q := range []string{"CREATE TABLE people(name TEXT)", "INSERT INTO people VALUES('Anna')"} {
		if _, err := db.Exec(q); err != nil {
			t.Fatal(err)
		}
	}
	if err := Backup(path, "1"); err != nil {
		t.Fatal(err)
	}
	if _, err := db.Exec("DELETE FROM people"); err != nil {
		t.Fatal(err)
	}
	if err := Backup(path, "1"); err != nil {
		t.Fatal(err)
	}
	copied, err := sql.Open("sqlite", filepath.Join(filepath.Dir(path), "backups", "faces-before-1.sqlite"))
	if err != nil {
		t.Fatal(err)
	}
	defer copied.Close()
	var name string
	if err := copied.QueryRow("SELECT name FROM people").Scan(&name); err != nil || name != "Anna" {
		t.Fatalf("the first copy stays: %q %v", name, err)
	}
}
