package facecv

import (
	"fmt"
	"image"
	"math"

	"github.com/Vandmollevej/PhotoPack/server/internal/onnx"
)

// sureOfFace is how sure the detector must be of a face before it may decide which way a picture is turned.
const sureOfFace = 0.8

// Turned is the EXIF orientation of a picture that has orientation and is then turned degrees clockwise (0, 90, 180, 270).
func Turned(orientation, degrees int) int {
	for _, cycle := range [2][4]int{{1, 6, 3, 8}, {2, 7, 4, 5}} {
		for i, o := range cycle {
			if o == orientation {
				return cycle[(i+degrees/90)%4]
			}
		}
	}
	return Turned(1, degrees)
}

// Turn says how many degrees clockwise a picture, seen as its orientation says, must be turned for the faces in it to be
// upright. It is 0 when a face already is, and when there is no face to tell by.
func (e *Engine) Turn(img image.Image, orientation int) (int, error) {
	b := img.Bounds()
	if b.Dx() < 1 || b.Dy() < 1 {
		return 0, nil
	}
	if int64(b.Dx())*int64(b.Dy()) > maxPixels {
		return 0, ErrTooLarge
	}
	best, turn := float32(0), 0
	for _, degrees := range []int{0, 90, 180, 270} {
		up := newUpright(img, Turned(orientation, degrees))
		input, dw, _ := detectorInput(up, e.opt.DetectSide)
		out, err := e.yunet.Run(map[string]*onnx.Tensor{e.yIn: input})
		if err != nil {
			return 0, fmt.Errorf("finding faces: %w", err)
		}
		raw := suppress(decodeDetections(out, input.Shape[3], input.Shape[2], sureOfFace), e.opt.Overlap, 0)
		minSide := float32(e.opt.MinFace) * float32(dw) / float32(up.w)
		var sum float32
		for _, f := range raw {
			if min(f.w, f.h) >= minSide && standing(f.pts) {
				sum += f.score
			}
		}
		if degrees == 0 && sum > 0 {
			return 0, nil // the usual picture: one look is enough
		}
		if sum > best {
			best, turn = sum, degrees
		}
	}
	return turn, nil
}

// standing says whether the mouth lies below the eyes, more than to a side of them.
func standing(pts [5][2]float32) bool {
	dx := float64((pts[3][0]+pts[4][0])/2 - (pts[0][0]+pts[1][0])/2)
	dy := float64((pts[3][1]+pts[4][1])/2 - (pts[0][1]+pts[1][1])/2)
	return dy > math.Abs(dx)
}
