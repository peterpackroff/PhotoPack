package facecv

import "testing"

func TestPose(t *testing.T) {
	front := [5][2]float32{{30, 40}, {70, 40}, {50, 62}, {36, 80}, {64, 80}}
	leaning := [5][2]float32{{60, 30}, {60, 70}, {38, 50}, {20, 36}, {20, 64}}
	profile := [5][2]float32{{62, 40}, {80, 40}, {92, 62}, {68, 80}, {84, 80}}
	heap := [5][2]float32{{48, 50}, {52, 50}, {50, 52}, {49, 54}, {51, 54}}
	for _, c := range []struct {
		name  string
		pts   [5][2]float32
		score float32
		want  int
	}{
		{"front", front, 0.93, PoseFront},
		{"leaning", leaning, 0.93, PoseFront},
		{"profile", profile, 0.9, PoseSide},
		{"unsure", front, 0.75, PoseNone},
		{"all in one spot", heap, 0.9, PoseNone},
	} {
		if got := pose(c.pts, 100, 100, c.score); got != c.want {
			t.Errorf("%s: pose %d, want %d", c.name, got, c.want)
		}
	}
}
