package facecv

import (
	"image"
	"image/color"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/onnx"
)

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

func TestClearLeavesOutDarkAndBlurred(t *testing.T) {
	picture := func(shade func(x, y int) uint8) *upright {
		img := image.NewGray(image.Rect(0, 0, 100, 100))
		for y := 0; y < 100; y++ {
			for x := 0; x < 100; x++ {
				img.SetGray(x, y, color.Gray{Y: shade(x, y)})
			}
		}
		return newUpright(img, 1)
	}
	checks := func(light, dark uint8) func(x, y int) uint8 {
		return func(x, y int) uint8 {
			if (x/6+y/6)%2 == 0 {
				return light
			}
			return dark
		}
	}
	for _, c := range []struct {
		name  string
		shade func(x, y int) uint8
		want  bool
	}{
		{"light and sharp", checks(200, 100), true},
		{"dark", checks(60, 10), false},
		{"without detail", func(x, y int) uint8 { return uint8(100 + x/2) }, false},
	} {
		if got := clear(picture(c.shade), 0, 0, 100, 100); got != c.want {
			t.Errorf("%s: clear %v, want %v", c.name, got, c.want)
		}
	}
}

func TestTheEyeModelRunsInThisProgram(t *testing.T) {
	m, err := loadEyes()
	if err != nil {
		t.Fatal(err)
	}
	out, err := m.Run(map[string]*onnx.Tensor{m.InputNames()[0]: onnx.NewTensor(1, 3, eyeSide, eyeSide)})
	if err != nil {
		t.Fatal(err)
	}
	v := out[m.OutputNames()[0]].Data
	if len(v) != 2 || v[0]+v[1] < 0.99 || v[0]+v[1] > 1.01 {
		t.Errorf("the answer is %v, want two shares that add up to 1", v)
	}
}
