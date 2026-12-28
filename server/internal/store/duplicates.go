package store

import (
	"context"
	"database/sql"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
)

// What finding duplicates keeps: the hashes of files that have been read for it (made again when a file changes), and
// the pairs that a user has said are not duplicates.
const duplicateSchema = `
CREATE TABLE IF NOT EXISTS photo_fingerprint(
  photo_id TEXT PRIMARY KEY,
  size INTEGER NOT NULL,
  mtime INTEGER NOT NULL,
  sha TEXT,
  phash INTEGER,
  phash_tried INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS duplicate_ignore(
  user_id TEXT NOT NULL,
  a TEXT NOT NULL,
  b TEXT NOT NULL,
  PRIMARY KEY(user_id, a, b)
);
`

// Fingerprint is what has been read from the files of a photo. Size and MTime tell which version of the file it was.
type Fingerprint struct {
	Size, MTime int64
	// SHA is nil when the content has not been read yet, and "" when it could not be.
	SHA *string
	// PHashTried says that the picture has been looked at; PHash is nil when there is no hash of it.
	PHashTried bool
	PHash      *uint64
}

// AllPhotos returns every item of the folders that the caller of ctx may see.
func (s *Store) AllPhotos(ctx context.Context, folderIDs []string) ([]Photo, error) {
	if len(folderIDs) == 0 {
		return nil, nil
	}
	args := make([]any, 0, len(folderIDs))
	for _, id := range folderIDs {
		args = append(args, id)
	}
	hidden, hiddenArgs := visibility.Clause(ctx, "photos.id")
	rows, err := s.db.QueryContext(ctx, `SELECT `+photoColumns+` FROM photos WHERE folder_id IN (`+
		placeholders(len(folderIDs))+`)`+hidden+` ORDER BY taken_at DESC, id DESC`, append(args, hiddenArgs...)...)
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

// Fingerprints returns what has been read of the named photos, by photo id.
func (s *Store) Fingerprints(ctx context.Context, ids []string) (map[string]Fingerprint, error) {
	out := make(map[string]Fingerprint, len(ids))
	for start := 0; start < len(ids); start += sqlBatch {
		part := ids[start:min(start+sqlBatch, len(ids))]
		args := make([]any, 0, len(part))
		for _, id := range part {
			args = append(args, id)
		}
		rows, err := s.db.QueryContext(ctx, `SELECT photo_id, size, mtime, sha, phash, phash_tried FROM photo_fingerprint WHERE photo_id IN (`+
			placeholders(len(part))+`)`, args...)
		if err != nil {
			return nil, err
		}
		for rows.Next() {
			var id string
			var f Fingerprint
			var sha sql.NullString
			var phash sql.NullInt64
			if err := rows.Scan(&id, &f.Size, &f.MTime, &sha, &phash, &f.PHashTried); err != nil {
				rows.Close()
				return nil, err
			}
			if sha.Valid {
				f.SHA = &sha.String
			}
			if phash.Valid {
				h := uint64(phash.Int64)
				f.PHash = &h
			}
			out[id] = f
		}
		err = rows.Err()
		rows.Close()
		if err != nil {
			return nil, err
		}
	}
	return out, nil
}

// SaveFingerprint stores what has been read of a photo.
func (s *Store) SaveFingerprint(ctx context.Context, id string, f Fingerprint) error {
	var sha, phash any
	if f.SHA != nil {
		sha = *f.SHA
	}
	if f.PHash != nil {
		phash = int64(*f.PHash)
	}
	_, err := s.db.ExecContext(ctx, `INSERT OR REPLACE INTO photo_fingerprint(photo_id, size, mtime, sha, phash, phash_tried)
VALUES(?, ?, ?, ?, ?, ?)`, id, f.Size, f.MTime, sha, phash, f.PHashTried)
	return err
}

// IgnoredDuplicates returns the pairs that the user has said are not duplicates.
func (s *Store) IgnoredDuplicates(ctx context.Context, userID string) ([][2]string, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT a, b FROM duplicate_ignore WHERE user_id = ?`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out [][2]string
	for rows.Next() {
		var p [2]string
		if err := rows.Scan(&p[0], &p[1]); err != nil {
			return nil, err
		}
		out = append(out, p)
	}
	return out, rows.Err()
}

// IgnoreDuplicates notes, or with ignore false forgets, that none of the named photos is a duplicate of another of them.
func (s *Store) IgnoreDuplicates(ctx context.Context, userID string, ids []string, ignore bool) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	query := `DELETE FROM duplicate_ignore WHERE user_id = ? AND a = ? AND b = ?`
	if ignore {
		query = `INSERT OR IGNORE INTO duplicate_ignore(user_id, a, b) VALUES(?, ?, ?)`
	}
	for i, a := range ids {
		for _, b := range ids[i+1:] {
			x, y := a, b
			if strings.Compare(y, x) < 0 {
				x, y = y, x
			}
			if _, err := tx.ExecContext(ctx, query, userID, x, y); err != nil {
				return err
			}
		}
	}
	return tx.Commit()
}

// KeepFavorites makes the photo that is kept a favorite of everyone who had the one that goes as a favorite.
func (s *Store) KeepFavorites(ctx context.Context, fromID, toID string) error {
	_, err := s.db.ExecContext(ctx, `INSERT OR IGNORE INTO photo_favorite(photo_id, user_id)
SELECT ?, user_id FROM photo_favorite WHERE photo_id = ?`, toID, fromID)
	return err
}
