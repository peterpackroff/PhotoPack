package facecv

import "testing"

func TestTurned(t *testing.T) {
	for _, c := range []struct{ orientation, degrees, want int }{
		{1, 0, 1}, {1, 90, 6}, {1, 180, 3}, {1, 270, 8}, {6, 270, 1}, {8, 180, 6}, {2, 90, 7}, {5, 90, 2}, {0, 90, 6},
	} {
		if got := Turned(c.orientation, c.degrees); got != c.want {
			t.Errorf("Turned(%d, %d) = %d, want %d", c.orientation, c.degrees, got, c.want)
		}
	}
}

func TestStanding(t *testing.T) {
	up := [5][2]float32{{10, 10}, {30, 10}, {20, 20}, {12, 30}, {28, 30}}
	if !standing(up) {
		t.Error("an upright face is not seen as standing")
	}
	side := [5][2]float32{{30, 10}, {30, 30}, {20, 20}, {10, 12}, {10, 28}}
	if standing(side) {
		t.Error("a face on its side is seen as standing")
	}
}
