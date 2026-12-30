package dsm

import (
	"context"
	"os"
	"path/filepath"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

func TestAPrivateFolderIsOnlyItsOwners(t *testing.T) {
	for _, c := range []struct {
		user, real, want string
		ok               bool
	}{
		{"anna", "/volume1/homes/anna/PhotoPack", "/home/PhotoPack", true},
		{"Anna", "/volume1/homes/anna/PhotoPack/2026/a.jpg", "/home/PhotoPack/2026/a.jpg", true},
		{"admin", "/volume1/homes/anna/PhotoPack", "", false},
		{"", "/volume1/homes/anna/PhotoPack", "", false},
		{"admin", "/volume1/homes/anna/Pictures", "/homes/anna/Pictures", true},
		{"anna", "/volume1/photo", "/photo", true},
	} {
		got, ok := virtualPathFor(c.user, c.real)
		if got != c.want || ok != c.ok {
			t.Errorf("virtualPathFor(%q, %q) = %q, %v", c.user, c.real, got, ok)
		}
	}
}

func TestOwnShare(t *testing.T) {
	share := filepath.ToSlash(t.TempDir())
	p := &FileStation{opt: FileStationOptions{OwnShare: share}}
	dir, err := p.ownFolder(access.User{Name: "anna"})
	if err != nil || dir != share+"/anna/"+PersonalName {
		t.Fatalf("ownFolder: %q %v", dir, err)
	}
	if owner, own := p.ownerOf(dir + "/a.jpg"); !own || !sameUser(owner, "Anna") || sameUser(owner, "bo") {
		t.Fatalf("ownerOf: %q %v", owner, own)
	}
	if owner, own := p.ownerOf(share); !own || sameUser(owner, "anna") {
		t.Fatal("the share itself is nobody's")
	}
	if _, own := p.ownerOf(share + "x/anna"); own {
		t.Fatal("a folder beside the share is not in it")
	}
	if err := os.WriteFile(dir+"/a.jpg", []byte("x"), 0o600); err != nil {
		t.Fatal(err)
	}
	if err := p.Trash(context.Background(), access.User{Name: "bo"}, []string{dir + "/a.jpg"}); err != access.ErrForbidden {
		t.Fatalf("another user's file: %v", err)
	}
	if err := p.Trash(context.Background(), access.User{Name: "anna"}, []string{dir + "/a.jpg"}); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(share + "/#recycle/anna/" + PersonalName + "/a.jpg"); err != nil {
		t.Fatal(err)
	}
}
