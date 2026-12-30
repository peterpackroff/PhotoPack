package facecv

import (
	_ "embed"
	"fmt"
	"image"
	"image/draw"
	"math"

	xdraw "golang.org/x/image/draw"

	"github.com/Vandmollevej/PhotoPack/server/internal/onnx"
)

// open-closed-eye-0001 of the OpenVINO Open Model Zoo (Apache 2.0, 46 KB), small enough to be part of the program.
//
//go:embed open_closed_eye.onnx
var eyeModel []byte

const (
	eyeSide = 32 // the side of the picture of one eye that the model looks at
	// minOpen is how open the two eyes must be on average (0 to 1). Closed eyes and eyes looking down (a bent head) fall
	// below it. Measured on the owner's own photos (2026-12-30) with a square as wide as the distance between the eyes.
	minOpen = 0.7
)

func loadEyes() (*onnx.Model, error) {
	m, err := onnx.Load(eyeModel)
	if err != nil {
		return nil, fmt.Errorf("eye model: %w", err)
	}
	return m, nil
}

// eyesOpen tells whether the eyes at the first two landmarks of a face are open.
func (e *Engine) eyesOpen(up *upright, pts [5][2]float32) (bool, error) {
	side := int(math.Hypot(float64(pts[1][0]-pts[0][0]), float64(pts[1][1]-pts[0][1])))
	if side < 1 {
		return false, nil
	}
	var open float32
	for _, at := range pts[:2] {
		box := image.NewRGBA(image.Rect(0, 0, side, side))
		draw.Draw(box, box.Bounds(), up, image.Pt(int(at[0])-side/2, int(at[1])-side/2), draw.Src)
		small := image.NewRGBA(image.Rect(0, 0, eyeSide, eyeSide))
		xdraw.BiLinear.Scale(small, small.Bounds(), box, box.Bounds(), xdraw.Src, nil)
		in := onnx.NewTensor(1, 3, eyeSide, eyeSide)
		const plane = eyeSide * eyeSide
		for y := 0; y < eyeSide; y++ {
			for x := 0; x < eyeSide; x++ {
				c, i := small.RGBAAt(x, y), y*eyeSide+x
				in.Data[i], in.Data[plane+i], in.Data[2*plane+i] = (float32(c.B)-127)/255, (float32(c.G)-127)/255, (float32(c.R)-127)/255
			}
		}
		out, err := e.eyes.Run(map[string]*onnx.Tensor{e.eyes.InputNames()[0]: in})
		if err != nil {
			return false, fmt.Errorf("looking at the eyes: %w", err)
		}
		v := out[e.eyes.OutputNames()[0]]
		if v == nil || len(v.Data) != 2 {
			return false, fmt.Errorf("looking at the eyes: the model gave an answer of the wrong size")
		}
		open += v.Data[1]
	}
	return open/2 >= minOpen, nil
}

// usable tells whether a face may be used by the program itself: seen from the front, light, sharp and with open eyes.
func (e *Engine) usable(up *upright, f Face, pts [5][2]float32) (bool, error) {
	if f.Pose != PoseFront || !clear(up, f.X, f.Y, f.W, f.H) {
		return false, nil
	}
	return e.eyesOpen(up, pts)
}
