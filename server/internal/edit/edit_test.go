package edit

import (
	"image"
	"image/color"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/thumb"
)

func TestTurnCutAndColour(t *testing.T) {
	src := image.NewRGBA(image.Rect(0, 0, 40, 20))
	src.Set(0, 0, color.RGBA{R: 200, A: 255})
	got := Apply(src, Spec{Rotate: 90}, thumb.Orient)
	if b := got.Bounds(); b.Dx() != 20 || b.Dy() != 40 {
		t.Fatalf("size after turning: %v", b)
	}
	if r, _, _, _ := got.At(19, 0).RGBA(); r>>8 != 200 {
		t.Fatalf("the top left corner did not go to the top right: %d", r>>8)
	}
	cut := Apply(src, Spec{Crop: &Crop{X: 0.5, Y: 0, W: 0.5, H: 1}, Color: []float64{1, 0, 0, 0, 10, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0}}, thumb.Orient)
	if b := cut.Bounds(); b.Dx() != 20 || b.Dy() != 20 {
		t.Fatalf("size after cutting: %v", b)
	}
	if b := Apply(src, Spec{Angle: 10}, thumb.Orient).Bounds(); b != src.Bounds() {
		t.Fatalf("size after straightening: %v", b)
	}
	if (Spec{}).Check() == nil || (Spec{Rotate: 45}).Check() == nil || (Spec{Angle: 90}).Check() == nil {
		t.Fatal("a change that cannot be made was taken")
	}
}
