package store

import (
	"context"
	"path/filepath"
	"testing"
)

func TestOwnPlacesAndPermissions(t *testing.T) {
	ctx := context.Background()
	s, err := Open(filepath.Join(t.TempDir(), "index.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	p, err := s.AddOwnPlace(ctx, "u1", OwnPlace{Name: "Home", Icon: "home", Latitude: 55.5, Longitude: 9.5, Radius: 150})
	if err != nil {
		t.Fatal(err)
	}
	got, ok, err := s.OwnPlaceByID(ctx, p.ID)
	if err != nil || !ok || got != p {
		t.Fatalf("got %+v %v %v", got, ok, err)
	}
	if n, _, _, err := s.CountOwnPlace(ctx, []string{"none"}, p); err != nil || n != 0 {
		t.Fatalf("count %d %v", n, err)
	}
	perm, err := s.PermissionOf(ctx, "u1")
	if err != nil || perm != DefaultPermission {
		t.Fatalf("default %+v %v", perm, err)
	}
	if err := s.SetPermission(ctx, "u1", Permission{CreatePlaces: true}); err != nil {
		t.Fatal(err)
	}
	if perm, _ = s.PermissionOf(ctx, "u1"); perm != (Permission{CreatePlaces: true}) {
		t.Fatalf("set %+v", perm)
	}
}
