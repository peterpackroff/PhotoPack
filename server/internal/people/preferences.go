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

// FrontOnly says whether only faces seen from the front are suggested to the user. It is so until the user says otherwise.
func (s *Service) FrontOnly(ctx context.Context, user string) (bool, error) {
	on := true
	err := s.db.db.QueryRowContext(ctx, `SELECT front_only FROM preferences WHERE user = ?`, user).Scan(&on)
	if errors.Is(err, sql.ErrNoRows) {
		return true, nil
	}
	return on, err
}

// SetFrontOnly remembers the choice for the user.
func (s *Service) SetFrontOnly(ctx context.Context, user string, on bool) error {
	_, err := s.db.db.ExecContext(ctx, `INSERT INTO preferences(user, min_photos, front_only) VALUES(?, ?, ?)
ON CONFLICT(user) DO UPDATE SET front_only = excluded.front_only`, user, DefaultMinPhotos, on)
	return err
}
