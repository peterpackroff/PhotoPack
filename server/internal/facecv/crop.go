package facecv

import (
	"bytes"
	"image"
	"image/color"
	"image/jpeg"
	"math"
)

// cropMargin is how much room is left around the box of a face, as a share of its longer side, so that hair, ears and
// chin are in the picture of the face.
const cropMargin = 0.3

// Outside an oval around the face the picture is blurred, so that it is plain which face is meant. The oval reaches
// ovalRoom times the half sides of the box, and goes over to the blur within ovalFade of that.
const (
	ovalRoom = 1.15
	ovalFade = 0.2
)

// CropJPEG cuts a square picture of a face out of the picture and returns it as a JPEG of size x size pixels. The
// square is the face box with room around it, moved inside the picture if it would stick out. All but the face is
// blurred, except when the box is the whole picture (a person put on a photo without a box).
func CropJPEG(img image.Image, orientation int, f Face, size int) ([]byte, error) {
	up := newUpright(img, orientation)
	if size < 16 {
		size = 16
	}
	side := float64(max(f.W, f.H)) * (1 + 2*cropMargin)
	side = math.Min(side, float64(min(up.w, up.h)))
	side = math.Max(side, 8)
	cx, cy := float64(f.X+f.W/2), float64(f.Y+f.H/2)
	x0 := math.Min(math.Max(cx-side/2, 0), float64(up.w)-side)
	y0 := math.Min(math.Max(cy-side/2, 0), float64(up.h)-side)

	out := image.NewRGBA(image.Rect(0, 0, size, size))
	step := side / float64(size)
	for v := 0; v < size; v++ {
		for u := 0; u < size; u++ {
			// The average of the part of the picture that this pixel covers (a pixel of the face is a block of the picture).
			sx0, sy0 := x0+float64(u)*step, y0+float64(v)*step
			var r, g, b, n float32
			if step <= 1.5 {
				r, g, b = bilinear(up, sx0+step/2-0.5, sy0+step/2-0.5)
				n = 1
			} else {
				bx0, by0 := int(sx0), int(sy0)
				bx1, by1 := int(math.Ceil(sx0+step)), int(math.Ceil(sy0+step))
				for y := by0; y < by1; y++ {
					for x := bx0; x < bx1; x++ {
						pr, pg, pb := up.rgb8(x, y)
						r, g, b, n = r+pr, g+pg, b+pb, n+1
					}
				}
			}
			out.SetRGBA(u, v, color.RGBA{R: uint8(r/n + 0.5), G: uint8(g/n + 0.5), B: uint8(b/n + 0.5), A: 255})
		}
	}
	if float64(max(f.W, f.H)) < 0.9*side {
		blurAround(out,
			(float64(f.X)+float64(f.W)/2-x0)/step, (float64(f.Y)+float64(f.H)/2-y0)/step,
			float64(f.W)/2/step*ovalRoom, float64(f.H)/2/step*ovalRoom)
	}

	var buf bytes.Buffer
	if err := jpeg.Encode(&buf, out, &jpeg.Options{Quality: 82}); err != nil {
		return nil, err
	}
	return buf.Bytes(), nil
}

// blurAround blurs what lies outside the oval with its middle in cx, cy and the half sides rx, ry.
func blurAround(img *image.RGBA, cx, cy, rx, ry float64) {
	size := img.Rect.Dx()
	blurred := image.NewRGBA(img.Rect)
	copy(blurred.Pix, img.Pix)
	tmp := image.NewRGBA(img.Rect)
	radius := max(size/24, 1)
	for range 3 { // three box blurs look like a soft (Gaussian) one
		boxBlur(tmp, blurred, radius, 4, img.Stride)
		boxBlur(blurred, tmp, radius, img.Stride, 4)
	}
	rx, ry = math.Max(rx, 1), math.Max(ry, 1)
	for v := 0; v < size; v++ {
		for u := 0; u < size; u++ {
			d := math.Hypot((float64(u)+0.5-cx)/rx, (float64(v)+0.5-cy)/ry)
			t := math.Min(math.Max((d-1)/ovalFade, 0), 1)
			if t == 0 {
				continue
			}
			i := img.PixOffset(u, v)
			for c := i; c < i+3; c++ {
				img.Pix[c] = uint8(float64(img.Pix[c])*(1-t) + float64(blurred.Pix[c])*t + 0.5)
			}
		}
	}
}

// boxBlur sets every pixel of the square picture dst to the average of the pixels of src that lie within radius of it
// along one direction: along is the step in Pix between neighbours in it, across the step between the lines.
func boxBlur(dst, src *image.RGBA, radius, along, across int) {
	size := src.Rect.Dx()
	for line := 0; line < size; line++ {
		for p := 0; p < size; p++ {
			var sum [4]int
			for k := -radius; k <= radius; k++ {
				i := line*across + min(max(p+k, 0), size-1)*along
				for c := range sum {
					sum[c] += int(src.Pix[i+c])
				}
			}
			i := line*across + p*along
			for c := range sum {
				dst.Pix[i+c] = uint8((sum[c] + radius) / (2*radius + 1))
			}
		}
	}
}
