package store

import (
	"context"
	"database/sql"
	"errors"

	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
)

// What a user calls a folder that others see too: only the user sees that name, and nothing on the disk changes.
const folderNameSchema = `CREATE TABLE IF NOT EXISTS folder_name(
  user_id TEXT NOT NULL,
  folder_id TEXT NOT NULL,
  name TEXT NOT NULL,
  PRIMARY KEY(user_id, folder_id)
);`

// FolderNames are the names that the user has given to folders, by folder.
func (s *Store) FolderNames(ctx context.Context, userID string) (map[string]string, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT folder_id, name FROM folder_name WHERE user_id = ?`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]string{}
	for rows.Next() {
		var id, name string
		if err := rows.Scan(&id, &name); err != nil {
			return nil, err
		}
		out[id] = name
	}
	return out, rows.Err()
}

// SetFolderName keeps the user's own name of a folder; "" goes back to the name that everybody sees.
func (s *Store) SetFolderName(ctx context.Context, userID, folderID, name string) error {
	if name == "" {
		_, err := s.db.ExecContext(ctx, `DELETE FROM folder_name WHERE user_id = ? AND folder_id = ?`, userID, folderID)
		return err
	}
	_, err := s.db.ExecContext(ctx, `INSERT OR REPLACE INTO folder_name(user_id, folder_id, name) VALUES(?, ?, ?)`, userID, folderID, name)
	return err
}

// MoveFolder notes that an attached folder has been given another name and place on the disk. It is still the same
// folder, so everything that is known of its photos stays.
func (s *Store) MoveFolder(ctx context.Context, id, root, name string) error {
	identity := pathsafe.Identity(root)
	if _, err := s.db.ExecContext(ctx, `UPDATE folders SET root_path = ?, name = ?, root_id = CASE WHEN ? <> 0 THEN ? ELSE root_id END WHERE id = ?`,
		root, name, int64(identity), int64(identity), id); err != nil {
		return err
	}
	if identity != 0 {
		pathsafe.Pin(root, identity)
	}
	return nil
}

// FolderIdentity is what the folder was known by on the disk when it was attached, 0 when that is not known.
func (s *Store) FolderIdentity(ctx context.Context, id string) (uint64, error) {
	var identity int64
	err := s.db.QueryRowContext(ctx, `SELECT root_id FROM folders WHERE id = ?`, id).Scan(&identity)
	if errors.Is(err, sql.ErrNoRows) {
		return 0, ErrNotFound
	}
	return uint64(identity), err
}
