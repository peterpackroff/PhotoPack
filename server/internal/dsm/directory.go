package dsm

import (
	"os/user"
	"strconv"
	"strings"
)

// DSM numbers the groups that are made for people from 65536. Its own groups (users, administrators, http) lie below,
// and the groups of installed packages far above (from 100000).
const (
	firstPeopleGroup  = 65536
	firstPackageGroup = 100000
)

// peopleGroup reports whether the group is one that people share with. "docker" is numbered as such a group, but is
// only there to run Docker.
func peopleGroup(name, gid string) bool {
	n, err := strconv.Atoi(gid)
	return err == nil && n >= firstPeopleGroup && n < firstPackageGroup && !strings.EqualFold(name, "docker")
}

// Directory looks up users and groups in the NAS's own lists (see OSGroups for its limit).
type Directory struct{}

// GroupsOf returns the groups of a user; it fails for a user that the NAS does not know.
func (Directory) GroupsOf(name string) ([]string, error) { return OSGroups(name) }

// Shareable reports whether photos may be shared with the group.
func (Directory) Shareable(name string) bool {
	g, err := user.LookupGroup(name)
	return err == nil && peopleGroup(g.Name, g.Gid)
}

// GroupExists reports whether the NAS has a group of this name.
func (Directory) GroupExists(name string) bool {
	_, err := user.LookupGroup(name)
	return err == nil
}
