package dsm

import (
	"context"
	"errors"
	"io/fs"
	"os"
	"path/filepath"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

func TestRenameOwn(t *testing.T) {
	share := filepath.ToSlash(t.TempDir())
	p := &FileStation{opt: FileStationOptions{OwnShare: share}}
	anna := access.User{Name: "Anna"}
	put := func(name string) {
		t.Helper()
		if err := os.MkdirAll(filepath.Dir(share+name), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(share+name, []byte("x"), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	there := func(name string) {
		t.Helper()
		if _, err := os.Stat(share + name); err != nil {
			t.Fatal(err)
		}
	}
	// A folder from before: the photos lie right in the folder with the user's name.
	put("/anna/2026/a.jpg")
	put("/#recycle/anna/2026/b.jpg")
	if dir, err := p.ownFolder(access.User{Name: "anna"}); err != nil || dir != share+"/anna" {
		t.Fatalf("a folder from before stays: %q %v", dir, err)
	}
	before := pathsafe.Identity(share + "/anna")
	root, own, err := p.RenameOwn(anna, share+"/anna", "Mine")
	if err != nil || !own || root != share+"/anna/Mine" || pathsafe.Identity(root) != before {
		t.Fatalf("%q %v %v", root, own, err)
	}
	there("/anna/Mine/2026/a.jpg")
	there("/#recycle/anna/Mine/2026/b.jpg")
	if owner, in := p.ownerOf(root); !in || !sameUser(owner, "anna") || sameUser(owner, "bo") {
		t.Fatal("the folder is still only anna's")
	}
	root, _, err = p.RenameOwn(anna, root, "Ours")
	if err != nil {
		t.Fatal(err)
	}
	there("/anna/Ours/2026/a.jpg")
	there("/#recycle/anna/Ours/2026/b.jpg")

	put("/anna/Taken/c.jpg")
	if _, _, err := p.RenameOwn(anna, root, "Taken"); !errors.Is(err, fs.ErrExist) {
		t.Fatalf("a name in use: %v", err)
	}
	for _, bad := range []string{"", "..", "a/b", `a\b`, "#recycle", "@eaDir", ".x", "x.", "a:b"} {
		if _, _, err := p.RenameOwn(anna, root, bad); !errors.Is(err, ErrFolderName) {
			t.Errorf("%q: %v", bad, err)
		}
	}
	if _, own, _ := p.RenameOwn(access.User{Name: "bo"}, root, "Bo"); own {
		t.Fatal("a folder of another user")
	}
	if _, own, _ := p.RenameOwn(anna, "/volume1/photo", "Photo"); own {
		t.Fatal("a folder outside the share")
	}
	there("/anna/Ours/2026/a.jpg")
}

func TestFollowOwn(t *testing.T) {
	share := filepath.ToSlash(t.TempDir())
	p := &FileStation{opt: FileStationOptions{OwnShare: share}}
	st, err := store.Open(filepath.Join(t.TempDir(), "index.sqlite"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	ctx := context.Background()
	root, err := p.ownFolder(access.User{Name: "anna"})
	if err != nil || root != share+"/anna/"+PersonalName {
		t.Fatalf("%q %v", root, err)
	}
	if err := st.AddFolder(ctx, store.Folder{ID: "f", Name: PersonalName, RootPath: root}); err != nil {
		t.Fatal(err)
	}
	expect := func(root string) {
		t.Helper()
		p.FollowOwn(ctx, st)
		f, err := st.Folder(ctx, "f")
		if err != nil || f.RootPath != root {
			t.Fatalf("%+v %v, want %s", f, err, root)
		}
		if _, err := os.Stat(root); err != nil {
			t.Fatal(err)
		}
	}
	expect(root)
	// Another name on the disk.
	if err := os.Rename(root, share+"/anna/Other"); err != nil {
		t.Fatal(err)
	}
	expect(share + "/anna/Other")
	// Stopped in the middle of the first renaming.
	if err := os.Rename(share+"/anna/Other", share+"/"+moving+"anna"); err != nil {
		t.Fatal(err)
	}
	expect(share + "/anna")
}
