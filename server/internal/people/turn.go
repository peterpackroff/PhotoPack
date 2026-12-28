package people

import (
	"context"
	"database/sql"
	"errors"
	"strings"
)

// Turns says how many degrees clockwise each of these photos must be turned to stand upright; photos that stand as they
// are, and photos that have not been looked at, are left out.
func (s *Service) Turns(ctx context.Context, photoIDs []string) (map[string]int, error) {
	out := map[string]int{}
	for start := 0; start < len(photoIDs); start += 500 {
		part := photoIDs[start:min(start+500, len(photoIDs))]
		args := make([]any, len(part))
		for i, id := range part {
			args[i] = id
		}
		rows, err := s.db.db.QueryContext(ctx, `SELECT photo_id, turn FROM analyzed WHERE turn > 0 AND photo_id IN (?`+
			strings.Repeat(",?", len(part)-1)+`)`, args...)
		if err != nil {
			return nil, err
		}
		for rows.Next() {
			var id string
			var turn int
			if err := rows.Scan(&id, &turn); err != nil {
				rows.Close()
				return nil, err
			}
			out[id] = turn
		}
		rows.Close()
		if err := rows.Err(); err != nil {
			return nil, err
		}
	}
	return out, nil
}

// setTurn notes which way a photo must be turned.
func (s *Service) setTurn(ctx context.Context, photoID string, turn int) error {
	_, err := s.db.db.ExecContext(ctx, `UPDATE analyzed SET turn = ? WHERE photo_id = ?`, turn, photoID)
	return err
}

// turnBefore is how a photo was turned when its faces were stored; 0 when it was not.
func turnBefore(ctx context.Context, tx *sql.Tx, photoID string) (int, error) {
	var turn int
	err := tx.QueryRowContext(ctx, `SELECT turn FROM analyzed WHERE photo_id = ?`, photoID).Scan(&turn)
	if errors.Is(err, sql.ErrNoRows) {
		return 0, nil
	}
	return max(turn, 0), err
}

// turnBox moves a box, in fractions of the picture, as the picture is turned degrees clockwise.
func turnBox(x, y, w, h float64, degrees int) (float64, float64, float64, float64) {
	for d := ((degrees % 360) + 360) % 360; d > 0; d -= 90 {
		x, y, w, h = 1-y-h, x, h, w
	}
	return x, y, w, h
}
