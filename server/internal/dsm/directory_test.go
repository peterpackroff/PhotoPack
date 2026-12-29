package dsm

import "testing"

// The numbers are those of a real DSM.
func TestOnlyGroupsMadeForPeopleAreSharedWith(t *testing.T) {
	for _, c := range []struct {
		name, gid string
		want      bool
	}{
		{"Vandmøllevej", "65536", true},
		{"users", "100", false},
		{"administrators", "101", false},
		{"http", "1023", false},
		{"docker", "65541", false},
		{"PhotoPack", "217063", false},
	} {
		if got := peopleGroup(c.name, c.gid); got != c.want {
			t.Errorf("%s (%s): %v", c.name, c.gid, got)
		}
	}
}
