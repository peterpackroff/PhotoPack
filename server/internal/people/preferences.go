package people

import (
	"context"
	"database/sql"
	"errors"
)

// DefaultMinPhotos is how many photos a group that nobody has named must hold before it is shown or asked about, until
// the user chooses another number.
const DefaultMinPhotos = 3

// MinPhotos is the number that the user has chosen.
func (s *Service) MinPhotos(ctx context.Context, user string) (int, error) {
	var n int
	err := s.db.db.QueryRowContext(ctx, `SELECT min_photos FROM preferences WHERE user = ?`, user).Scan(&n)
	if errors.Is(err, sql.ErrNoRows) {
		return DefaultMinPhotos, nil
	}
	return n, err
}

// SetMinPhotos remembers the number for the user.
func (s *Service) SetMinPhotos(ctx context.Context, user string, n int) error {
	_, err := s.db.db.ExecContext(ctx, `INSERT INTO preferences(user, min_photos) VALUES(?, ?)
ON CONFLICT(user) DO UPDATE SET min_photos = excluded.min_photos`, user, n)
	return err
}
