package facecv

import (
	"image"
	"image/draw"
	"math"

	xdraw "golang.org/x/image/draw"
)

// What the five landmarks say about a find of the detector. The zero value is for faces stored before this was looked at.
const (
	PoseUnknown = 0
	PoseNone    = 1 // no face: two eyes, a nose and a mouth are not all there where a face has them
	PoseSide    = 2 // a face that cannot be used: in profile, turned away, bent, eyes closed, too dark or too blurred
	PoseFront   = 3 // a clear face seen from the front, the only kind the program uses by itself
)

// faceScore and frontScore are how sure the detector must be. Backs of heads are found, but with less certainty.
const (
	faceScore  = 0.8
	frontScore = 0.85
)

// What a face must be to be used, measured on the owner's own photos (2026-12-30): the eyes wide enough apart in the box,
// the nose and the mouth near the middle between them, and a picture of the face that is neither dark nor blurred.
const (
	minEyes   = 0.35 // the distance between the eyes, as a share of the width of the box
	minNose   = 0.3  // the nose along the line of the eyes (0 one eye, 1 the other)
	maxNose   = 0.7
	minMouth  = 0.2 // the middle of the mouth along the same line
	maxMouth  = 0.8
	minLight  = 50 // the mean grey of the face, 0 to 255
	minDetail = 60 // the variance of the Laplacian of the face at sharpSide pixels
	sharpSide = 64
)

// clear tells whether the face in the box x, y, w, h of the upright picture is light and sharp enough to be told apart.
func clear(up *upright, x, y, w, h float32) bool {
	box := image.NewRGBA(image.Rect(0, 0, max(1, int(w)), max(1, int(h))))
	draw.Draw(box, box.Bounds(), up, image.Pt(int(x), int(y)), draw.Src)
	g := image.NewGray(image.Rect(0, 0, sharpSide, sharpSide))
	xdraw.BiLinear.Scale(g, g.Bounds(), box, box.Bounds(), xdraw.Src, nil)
	var light, sum, squares float64
	for y := 1; y < sharpSide-1; y++ {
		for x := 1; x < sharpSide-1; x++ {
			i := y*g.Stride + x
			c := float64(g.Pix[i])
			l := 4*c - float64(g.Pix[i-1]) - float64(g.Pix[i+1]) - float64(g.Pix[i-g.Stride]) - float64(g.Pix[i+g.Stride])
			light += c
			sum += l
			squares += l * l
		}
	}
	n := float64((sharpSide - 2) * (sharpSide - 2))
	return light/n >= minLight && squares/n-(sum/n)*(sum/n) >= minDetail
}

// pose judges a find from its landmarks (right eye, left eye, nose tip, right and left mouth corner, as the picture shows
// them) and its box w x h. It measures along the line of the eyes, so a head that leans is judged like an upright one.
func pose(pts [5][2]float32, w, h, score float32) int {
	ex, ey := float64(pts[1][0]-pts[0][0]), float64(pts[1][1]-pts[0][1])
	eyes := math.Hypot(ex, ey)
	if score < faceScore || w <= 0 || h <= 0 || eyes < 0.08*float64(w) {
		return PoseNone
	}
	ux, uy := ex/eyes, ey/eyes
	// place says where a point lies: along the eyes (0 the right eye, 1 the left) and how far below them.
	place := func(x, y float32) (along, below float64) {
		dx, dy := float64(x-pts[0][0]), float64(y-pts[0][1])
		return (dx*ux + dy*uy) / eyes, dy*ux - dx*uy
	}
	nose, noseDown := place(pts[2][0], pts[2][1])
	mouth, mouthDown := place((pts[3][0]+pts[4][0])/2, (pts[3][1]+pts[4][1])/2)
	if mouthDown < 0.2*float64(h) || noseDown <= 0 || noseDown >= mouthDown {
		return PoseNone
	}
	if score < frontScore || eyes < minEyes*float64(w) || nose < minNose || nose > maxNose || mouth < minMouth || mouth > maxMouth {
		return PoseSide
	}
	return PoseFront
}
