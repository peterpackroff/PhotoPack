package albums

import (
	"errors"
	"os"
	"path/filepath"
	"testing"
)

func put(t *testing.T, root, rel, content string) {
	t.Helper()
	p := filepath.Join(root, filepath.FromSlash(rel))
	if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(p, []byte(content), 0o644); err != nil {
		t.Fatal(err)
	}
}

func content(t *testing.T, root, rel string) string {
	t.Helper()
	b, err := os.ReadFile(filepath.Join(root, filepath.FromSlash(rel)))
	if err != nil {
		return ""
	}
	return string(b)
}

func TestCreateAndList(t *testing.T) {
	root := t.TempDir()
	put(t, root, "2024/Ferie/a.jpg", "a")
	put(t, root, "@eaDir/x.jpg", "x")
	if err := Create(root, "Ny"); err != nil {
		t.Fatal(err)
	}
	if err := Create(root, "Ny"); !errors.Is(err, ErrExists) {
		t.Fatalf("the same name twice: %v", err)
	}
	for _, bad := range []string{"", ".x", "@x", "#x", "a/b", `a\b`, "..", " a"} {
		if err := Create(root, bad); !errors.Is(err, ErrName) {
			t.Errorf("%q: %v", bad, err)
		}
	}
	dirs, err := Dirs(root)
	if err != nil {
		t.Fatal(err)
	}
	got := map[string]bool{}
	for _, d := range dirs {
		got[d.Path] = d.Empty
	}
	if len(got) != 3 || got["2024"] || got["2024/Ferie"] || !got["Ny"] {
		t.Fatalf("%v", got)
	}
}

func TestMoveNeverWritesOverAFile(t *testing.T) {
	root := t.TempDir()
	put(t, root, "a.heic", "new")
	put(t, root, "a.mov", "video")
	put(t, root, "Ferie/a.heic", "old")
	got, err := Run(Move{SourceRoot: root, File: "a.heic", Video: "a.mov", TargetRoot: root, Dir: "Ferie"})
	if err != nil {
		t.Fatal(err)
	}
	if got.File != "Ferie/a (2).heic" || got.Video != "Ferie/a (2).mov" {
		t.Fatalf("%+v", got)
	}
	if content(t, root, "Ferie/a.heic") != "old" || content(t, root, got.File) != "new" || content(t, root, got.Video) != "video" || content(t, root, "a.heic") != "" {
		t.Fatal("the files are not where they should be")
	}
}

func TestMoveBetweenTwoAttachedFolders(t *testing.T) {
	from, to := t.TempDir(), t.TempDir()
	put(t, from, "a.jpg", "a")
	put(t, to, "Ferie/b.jpg", "b")
	got, err := Run(Move{SourceRoot: from, File: "a.jpg", TargetRoot: to, Dir: "Ferie"})
	if err != nil || got.File != "Ferie/a.jpg" {
		t.Fatalf("%+v %v", got, err)
	}
	if content(t, to, got.File) != "a" || content(t, from, "a.jpg") != "" {
		t.Fatal("not moved")
	}
}

func TestMoveStaysInsideTheFolder(t *testing.T) {
	root := t.TempDir()
	put(t, root, "a.jpg", "a")
	for _, dir := range []string{".", "..", "../x", "nothing", "@eaDir"} {
		if _, err := Run(Move{SourceRoot: root, File: "a.jpg", TargetRoot: root, Dir: dir}); !errors.Is(err, ErrNotFound) {
			t.Errorf("%q: %v", dir, err)
		}
	}
}

func TestRenameKeepsTheEndingAndNeverWritesOver(t *testing.T) {
	root := t.TempDir()
	for _, n := range []string{"a.jpg", "a.mov", "b.jpg"} {
		if err := os.WriteFile(filepath.Join(root, n), []byte(n), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	if _, err := Rename(root, "a.jpg", "a.mov", "b"); !errors.Is(err, ErrExists) {
		t.Fatal("a file was written over", err)
	}
	if _, err := Rename(root, "a.jpg", "a.mov", "../c"); !errors.Is(err, ErrName) {
		t.Fatal("a path was taken as a name", err)
	}
	got, err := Rename(root, "a.jpg", "a.mov", "c")
	if err != nil || got.File != "c.jpg" || got.Video != "c.mov" {
		t.Fatal(got, err)
	}
	for _, n := range []string{"c.jpg", "c.mov", "b.jpg"} {
		if _, err := os.Stat(filepath.Join(root, n)); err != nil {
			t.Fatal(err)
		}
	}
}
