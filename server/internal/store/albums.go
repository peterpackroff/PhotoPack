package store

import (
	"context"
	"path"

	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
)

// AlbumStats is what the index holds of one folder that is an album: how many items lie in it or in a folder below it,
// the newest four of them, which the app shows as its cover, and when the oldest and the newest of them were taken (Unix seconds).
type AlbumStats struct {
	Count  int
	Covers []string
	Oldest int64
	Newest int64
}

// AlbumStatsOf counts the items of an attached folder by folder; an item counts in the folder it lies in and in every
// folder above it. Items lying directly in a folder of skip (one the user may not see) count nowhere.
func (s *Store) AlbumStatsOf(ctx context.Context, folderID string, skip map[string]bool) (map[string]AlbumStats, error) {
	hidden, args := visibility.Clause(ctx, "id")
	rows, err := s.db.QueryContext(ctx, `SELECT id, rel_path, taken_at FROM photos WHERE folder_id = ?`+hidden+` ORDER BY taken_at DESC, id DESC`, append([]any{folderID}, args...)...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]AlbumStats{}
	for rows.Next() {
		var id, rel string
		var taken int64
		if err := rows.Scan(&id, &rel, &taken); err != nil {
			return nil, err
		}
		if skip[path.Dir(rel)] {
			continue
		}
		for dir := path.Dir(rel); dir != "."; dir = path.Dir(dir) {
			a := out[dir]
			if a.Count == 0 {
				a.Newest = taken
			}
			a.Count++
			if len(a.Covers) < 4 {
				a.Covers = append(a.Covers, id)
			}
			a.Oldest = taken // newest first, so the last one is the oldest
			out[dir] = a
		}
	}
	return out, rows.Err()
}

// The tables that name a photo of the index by its id. share_photos belongs to package shares, which may not be in use.
var photoIDTables = append([]string{"photo_geo", "geotag_override", "geotag_batch_item", "geotag_file_backup", "share_photos"}, stateTables...)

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
	// The history of shared photos keeps naming the photo, whether it is the original or the copy.
	if oldID != p.ID {
		var n int
		if err := tx.QueryRowContext(ctx, `SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'team_share_log'`).Scan(&n); err != nil {
			return err
		}
		if n > 0 {
			if _, err := tx.ExecContext(ctx, `UPDATE team_share_log SET source_id = ? WHERE source_id = ?`, p.ID, oldID); err != nil {
				return err
			}
			if _, err := tx.ExecContext(ctx, `UPDATE team_share_log SET copy_id = ?, folder_id = ?, rel_path = ? WHERE copy_id = ?`, p.ID, p.FolderID, p.RelPath, oldID); err != nil {
				return err
			}
		}
	}
	return tx.Commit()
}
