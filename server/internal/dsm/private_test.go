package dsm

import "testing"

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
