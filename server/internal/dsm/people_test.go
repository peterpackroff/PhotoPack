package dsm

import (
	"slices"
	"testing"
)

func TestPeopleIn(t *testing.T) {
	got := peopleIn("root:x:0:0::/root:/bin/ash\nadmin:x:1024:100::/:/bin/sh\nguest:x:1025:100::/:/bin/sh\nPeter:x:1026:100::/:/bin/sh\nanna:x:1031:100::/:/bin/sh\nPhotoPack:x:214593:214593::/:/bin/false\nbroken\n")
	if !slices.Equal(got, []string{"Peter", "anna"}) {
		t.Fatal(got)
	}
}
