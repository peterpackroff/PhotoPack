package people

import (
	"context"
	"strconv"

	"github.com/Vandmollevej/PhotoPack/server/internal/facecv"
)

// isFace leaves out what cannot be used (no face, or not a clear face from the front), unless a user has said who it is.
// prefix is "" or a table alias and a dot.
func isFace(prefix string) string {
	return ` AND (` + prefix + `pose NOT IN (` + strconv.Itoa(facecv.PoseNone) + `, ` + strconv.Itoa(facecv.PoseSide) + `) OR ` + prefix + `state = '` + StateConfirmed + `')`
}

// fromFront is the part of a query that leaves out profiles; a face that a user has said who is stays.
func fromFront(prefix string) string {
	return `(` + prefix + `pose != ` + strconv.Itoa(facecv.PoseSide) + ` OR ` + prefix + `state = '` + StateConfirmed + `')`
}

// SetPoses notes what the finds of a photo show on the faces stored before that was looked at. A stored face that is
// not found again is no face. found is in pixels of the upright picture of width x height.
func (s *Service) SetPoses(ctx context.Context, photoID string, width, height int, found []facecv.Face) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	rows, err := s.db.db.QueryContext(ctx, `SELECT id, x, y, w, h FROM faces WHERE photo_id = ? AND pose = ? AND state != ?`, photoID, facecv.PoseUnknown, StateManual)
	if err != nil {
		return err
	}
	poses := map[string]int{}
	for rows.Next() {
		var id string
		var x, y, w, h float64
		if err := rows.Scan(&id, &x, &y, &w, &h); err != nil {
			rows.Close()
			return err
		}
		poses[id] = facecv.PoseNone
		best := 0.4
		for _, f := range found {
			if width < 1 || height < 1 {
				break
			}
			o := overlapRatio(x, y, w, h, float64(f.X)/float64(width), float64(f.Y)/float64(height), float64(f.W)/float64(width), float64(f.H)/float64(height))
			if o >= best {
				best, poses[id] = o, f.Pose
			}
		}
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return err
	}
	for id, p := range poses {
		if _, err := s.db.db.ExecContext(ctx, `UPDATE faces SET pose = ? WHERE id = ?`, p, id); err != nil {
			return err
		}
		if p != facecv.PoseFront {
			s.ix.built = false // what cannot be used must not be part of what a person looks like
		}
	}
	return nil
}

// keepPoses marks the faces of a photo that cannot be looked at again as seen from the front, so that they stay as before.
func (s *Service) keepPoses(ctx context.Context, photoID string) error {
	_, err := s.db.db.ExecContext(ctx, `UPDATE faces SET pose = ? WHERE photo_id = ? AND pose = ?`, facecv.PoseFront, photoID, facecv.PoseUnknown)
	return err
}
