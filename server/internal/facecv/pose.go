package facecv

import "math"

// What the five landmarks say about a find of the detector. The zero value is for faces stored before this was looked at.
const (
	PoseUnknown = 0
	PoseNone    = 1 // no face: two eyes, a nose and a mouth are not all there where a face has them
	PoseSide    = 2 // a face in profile or turned well away
	PoseFront   = 3 // a face seen from the front
)

// faceScore and frontScore are how sure the detector must be. Backs of heads are found, but with less certainty.
const (
	faceScore  = 0.8
	frontScore = 0.85
)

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
	if score < frontScore || eyes < 0.28*float64(w) || nose < 0.2 || nose > 0.8 || mouth < 0.15 || mouth > 0.85 {
		return PoseSide
	}
	return PoseFront
}
