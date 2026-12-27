package store

import (
	"context"
	"path"

	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
)

// AlbumStats is what the index holds of one folder that is an album: how many items lie directly in it, and the newest
// four of them, which the app shows as its cover.
type AlbumStats struct {
	Count  int
	Covers []string
}

// AlbumStatsOf counts the items of an attached folder by the folder they lie in ("." for the attached folder itself).
func (s *Store) AlbumStatsOf(ctx context.Context, folderID string) (map[string]AlbumStats, error) {
	hidden, args := visibility.Clause(ctx, "id")
	rows, err := s.db.QueryContext(ctx, `SELECT id, rel_path FROM photos WHERE folder_id = ?`+hidden+` ORDER BY taken_at DESC, id DESC`, append([]any{folderID}, args...)...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]AlbumStats{}
	for rows.Next() {
		var id, rel string
		if err := rows.Scan(&id, &rel); err != nil {
			return nil, err
		}
		dir := path.Dir(rel)
		a := out[dir]
		a.Count++
		if len(a.Covers) < 4 {
			a.Covers = append(a.Covers, id)
		}
		out[dir] = a
	}
	return out, rows.Err()
}

// The tables that name a photo of the index by its id. share_photos belongs to package shares, which may not be in use.
var photoIDTables = []string{"photo_geo", "geotag_override", "geotag_batch_item", "geotag_file_backup", "share_photos"}

// MovePhoto notes that a photo has been moved: it gets the id of its new place (ids are made of the folder and the path, so
// that the next reading of the folder finds it again), and everything that named it keeps naming it: its place, the
// changes of places and the shares.
func (s *Store) MovePhoto(ctx context.Context, oldID string, p Photo) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	// The rows that point at the photo change one after the other, and agree again only at the end.
	if _, err := tx.ExecContext(ctx, `PRAGMA defer_foreign_keys = ON`); err != nil {
		return err
	}
	// A reading of the folder may have seen the file at its new place already, and a file that was there before may have
	// left a row behind.
	if oldID != p.ID {
		if _, err := tx.ExecContext(ctx, `DELETE FROM photos WHERE id = ?`, p.ID); err != nil {
			return err
		}
	}
	var video any
	if p.VideoPath != "" {
		video = p.VideoPath
	}
	if _, err := tx.ExecContext(ctx, `UPDATE photos SET id = ?, folder_id = ?, rel_path = ?, video_path = ? WHERE id = ?`,
		p.ID, p.FolderID, p.RelPath, video, oldID); err != nil {
		return err
	}
	for _, table := range photoIDTables {
		var n int
		if err := tx.QueryRowContext(ctx, `SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = ?`, table).Scan(&n); err != nil {
			return err
		}
		if n == 0 || oldID == p.ID {
			continue
		}
		if _, err := tx.ExecContext(ctx, `UPDATE OR REPLACE `+table+` SET photo_id = ? WHERE photo_id = ?`, p.ID, oldID); err != nil {
			return err
		}
	}
	return tx.Commit()
}
