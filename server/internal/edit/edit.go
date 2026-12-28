// Package edit changes a picture the way the edit screen of the app shows it: turned, mirrored, straightened, cut and
// with other light and colours. The order is the order of the app's preview.
package edit

import (
	"errors"
	"image"
	"image/draw"
	"math"

	xdraw "golang.org/x/image/draw"
	"golang.org/x/image/math/f64"
)

// MaxAngle is the most that a picture can be straightened, in degrees, to either side.
const MaxAngle = 45.0

// Spec says what to do. The zero value changes nothing.
type Spec struct {
	Rotate int     // degrees clockwise: 0, 90, 180 or 270
	Flip   bool    // mirrored left to right, after the turning
	Angle  float64 // straightening, degrees clockwise; the picture is made just big enough to still fill its frame
	Crop   *Crop   // nil keeps all
	Color  []float64
}

// Crop is the part that is kept, in fractions of the picture as turned and straightened.
type Crop struct{ X, Y, W, H float64 }

// ErrBadSpec is returned for a change that cannot be made.
var ErrBadSpec = errors.New("the change is not possible")

// Check says whether the change makes sense and changes anything.
func (s Spec) Check() error {
	if s.Rotate != 0 && s.Rotate != 90 && s.Rotate != 180 && s.Rotate != 270 {
		return ErrBadSpec
	}
	if !(math.Abs(s.Angle) <= MaxAngle) {
		return ErrBadSpec
	}
	if c := s.Crop; c != nil && !(c.X >= 0 && c.Y >= 0 && c.W > 0 && c.H > 0 && c.X+c.W <= 1.001 && c.Y+c.H <= 1.001) {
		return ErrBadSpec
	}
	if len(s.Color) != 0 && len(s.Color) != 20 {
		return ErrBadSpec
	}
	for _, v := range s.Color {
		if !(math.Abs(v) <= 1000) {
			return ErrBadSpec
		}
	}
	if s.Rotate == 0 && !s.Flip && s.Angle == 0 && s.Crop == nil && len(s.Color) == 0 {
		return ErrBadSpec
	}
	return nil
}

// Apply changes an upright picture.
func Apply(src image.Image, s Spec, orient func(*image.RGBA, int) *image.RGBA) *image.RGBA {
	b := src.Bounds()
	img := image.NewRGBA(image.Rect(0, 0, b.Dx(), b.Dy()))
	draw.Draw(img, img.Bounds(), src, b.Min, draw.Src)
	// The EXIF orientations 6, 3 and 8 are 90, 180 and 270 degrees clockwise; 2 is the mirror.
	switch s.Rotate {
	case 90:
		img = orient(img, 6)
	case 180:
		img = orient(img, 3)
	case 270:
		img = orient(img, 8)
	}
	if s.Flip {
		img = orient(img, 2)
	}
	if s.Angle != 0 {
		img = straighten(img, s.Angle)
	}
	if c := s.Crop; c != nil {
		w, h := float64(img.Bounds().Dx()), float64(img.Bounds().Dy())
		x0, y0 := int(math.Round(c.X*w)), int(math.Round(c.Y*h))
		x1, y1 := int(math.Round((c.X+c.W)*w)), int(math.Round((c.Y+c.H)*h))
		r := image.Rect(x0, y0, max(x1, x0+1), max(y1, y0+1)).Intersect(img.Bounds())
		if !r.Empty() {
			cut := image.NewRGBA(image.Rect(0, 0, r.Dx(), r.Dy()))
			draw.Draw(cut, cut.Bounds(), img, r.Min, draw.Src)
			img = cut
		}
	}
	if len(s.Color) == 20 {
		recolor(img, s.Color)
	}
	return img
}

func straighten(src *image.RGBA, degrees float64) *image.RGBA {
	w, h := float64(src.Bounds().Dx()), float64(src.Bounds().Dy())
	rad := degrees * math.Pi / 180
	sin, cos := math.Sincos(rad)
	zoom := cos + math.Abs(sin)*math.Max(w/h, h/w)
	a, b := zoom*cos, zoom*sin
	cx, cy := w/2, h/2
	dst := image.NewRGBA(src.Bounds())
	xdraw.CatmullRom.Transform(dst, f64.Aff3{a, -b, cx - a*cx + b*cy, b, a, cy - b*cx - a*cy}, src, src.Bounds(), draw.Src, nil)
	return dst
}

// recolor applies a 4 by 5 colour matrix, row by row, with the fifth column in steps of 0 to 255, as the app does.
func recolor(img *image.RGBA, m []float64) {
	to := func(v float64) uint8 { return uint8(math.Max(0, math.Min(255, math.Round(v)))) }
	p := img.Pix
	for i := 0; i+3 < len(p); i += 4 {
		r, g, b, a := float64(p[i]), float64(p[i+1]), float64(p[i+2]), float64(p[i+3])
		p[i] = to(m[0]*r + m[1]*g + m[2]*b + m[3]*a + m[4])
		p[i+1] = to(m[5]*r + m[6]*g + m[7]*b + m[8]*a + m[9])
		p[i+2] = to(m[10]*r + m[11]*g + m[12]*b + m[13]*a + m[14])
	}
}
