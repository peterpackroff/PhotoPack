package store

import (
	"context"
	"database/sql"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
)

// DB is the database of the index, for the packages that keep their own tables next to it (package shares).
func (s *Store) DB() *sql.DB { return s.db }

// PhotosByIDs returns the photos that exist among ids, newest first.
func (s *Store) PhotosByIDs(ctx context.Context, ids []string) ([]Photo, error) {
	if len(ids) == 0 {
		return nil, nil
	}
	args := make([]any, len(ids))
	for i, id := range ids {
		args[i] = id
	}
	hidden, hiddenArgs := visibility.Clause(ctx, "id")
	args = append(args, hiddenArgs...)
	rows, err := s.db.QueryContext(ctx, `SELECT `+photoColumns+` FROM photos WHERE id IN (`+
		strings.TrimSuffix(strings.Repeat("?,", len(ids)), ",")+`)`+hidden+` ORDER BY taken_at DESC, id DESC`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Photo
	for rows.Next() {
		p, err := scanPhoto(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, p)
	}
	return out, rows.Err()
}
