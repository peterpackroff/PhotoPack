package store

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"strings"
	"time"
)

// What a user has changed and can take back: the changes of tags (tag_runs), the renamings of files (rename_runs, of the
// rename package, in the same database), the changes of places (geotag_batch) and what was put in the recycle bin
// (delete_runs; the files are the rows of recycled with its id). Each user decides whether the own changes are kept, and
// how many of them.
const ownLogSchema = `
CREATE TABLE IF NOT EXISTS log_settings(
  user_name TEXT PRIMARY KEY,
  kept INTEGER NOT NULL,
  size INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS delete_runs(
  id TEXT PRIMARY KEY,
  user_name TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  state TEXT NOT NULL,
  photos INTEGER NOT NULL
);
`

// DefaultLogSize is how many changes are kept until the user chooses.
const DefaultLogSize = 100

// LogSettings is what a user has chosen for the own log. Size is how many changes are kept, 0 for all of them.
type LogSettings struct {
	On   bool `json:"on"`
	Size int  `json:"size"`
}

// The kinds of changes in the log of a user.
const (
	ChangeTags    = "tags"    // From became To ("" when they were taken away)
	ChangeNames   = "names"   // the files of FolderID were renamed
	ChangePlaces  = "places"  // Action is PlaceSet, PlaceClear or PlaceReset; To is the place in Country
	ChangeDeleted = "deleted" // photos were put in the recycle bin
)

// OwnChange is one change in the log of a user.
type OwnChange struct {
	ID        string
	Kind      string
	CreatedAt time.Time
	State     string
	From      []string
	To        string
	FolderID  string
	Action    string
	Country   string
	Changed   int
	Failed    int
	InBin     int // for ChangeDeleted: how many of them can still be restored
}

// The states in which a change is over are the same words for both kinds.
const overStates = `('` + TagRunDone + `', '` + TagRunUndone + `', '` + TagRunStopped + `')`

// LogSettings returns what the user has chosen.
func (s *Store) LogSettings(ctx context.Context, user string) (LogSettings, error) {
	set := LogSettings{On: true, Size: DefaultLogSize}
	err := s.db.QueryRowContext(ctx, `SELECT kept, size FROM log_settings WHERE user_name = ?`, user).Scan(&set.On, &set.Size)
	if errors.Is(err, sql.ErrNoRows) {
		err = nil
	}
	return set, err
}

// SetLogSettings keeps what the user has chosen, and deletes the oldest changes when there are more than that. What is in
// the log when it is switched off stays until it is cleared.
func (s *Store) SetLogSettings(ctx context.Context, user string, set LogSettings) error {
	if _, err := s.db.ExecContext(ctx, `INSERT INTO log_settings(user_name, kept, size) VALUES(?, ?, ?)
		ON CONFLICT(user_name) DO UPDATE SET kept = excluded.kept, size = excluded.size`, user, set.On, set.Size); err != nil {
		return err
	}
	return s.trimLog(ctx, user, set.Size)
}

// hasRenaming says whether the tables of the rename package are there.
func (s *Store) hasRenaming(ctx context.Context) (bool, error) {
	var n int
	err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'rename_runs'`).Scan(&n)
	return n > 0, err
}

// OwnLog lists the changes of a user, the newest first; limit 0 is all of them.
func (s *Store) OwnLog(ctx context.Context, user string, limit int) ([]OwnChange, error) {
	renaming, err := s.hasRenaming(ctx)
	if err != nil {
		return nil, err
	}
	query := `SELECT r.id, 'tags' AS kind, r.created_at AS at, r.rowid AS nr, r.state, r.tags_from, r.tag_to, '' AS folder, '', '',
		(SELECT COUNT(*) FROM tag_run_items i WHERE i.run_id = r.id AND i.state IN ('done', 'undone')),
		(SELECT COUNT(*) FROM tag_run_items i WHERE i.run_id = r.id AND i.error <> ''), 0
		FROM tag_runs r WHERE r.user_name = ?
		UNION ALL SELECT b.id, 'places', b.at, b.rowid, CASE b.undone WHEN 0 THEN 'done' ELSE 'undone' END, '[]', COALESCE(b.place, ''), '',
		b.action, COALESCE(b.country, ''), (SELECT COUNT(*) FROM geotag_batch_item i WHERE i.batch_id = b.id), 0, 0
		FROM geotag_batch b WHERE b.user_name = ?
		UNION ALL SELECT d.id, 'deleted', d.created_at, d.rowid, d.state, '[]', '', '', '', '', d.photos, 0,
		(SELECT COUNT(*) FROM recycled b WHERE b.run_id = d.id)
		FROM delete_runs d WHERE d.user_name = ?`
	args := []any{user, user, user}
	if renaming {
		query += ` UNION ALL SELECT id, 'names', created_at, rowid, state, '[]', '', folder_id, '', '', renamed, failed, 0 FROM rename_runs WHERE user_name = ?`
		args = append(args, user)
	}
	if limit <= 0 {
		limit = -1
	}
	rows, err := s.db.QueryContext(ctx, query+` ORDER BY at DESC, kind, nr DESC LIMIT ?`, append(args, limit)...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []OwnChange
	for rows.Next() {
		var c OwnChange
		var at, nr int64
		var from string
		if err := rows.Scan(&c.ID, &c.Kind, &at, &nr, &c.State, &from, &c.To, &c.FolderID, &c.Action, &c.Country, &c.Changed, &c.Failed, &c.InBin); err != nil {
			return nil, err
		}
		c.CreatedAt = time.Unix(at, 0).UTC()
		if err := json.Unmarshal([]byte(from), &c.From); err != nil {
			return nil, err
		}
		out = append(out, c)
	}
	return out, rows.Err()
}

// ClearLog deletes every change of the user from the log, but one that is going on. They cannot be taken back any more.
func (s *Store) ClearLog(ctx context.Context, user string) error {
	all, err := s.OwnLog(ctx, user, 0)
	if err != nil {
		return err
	}
	return s.deleteChanges(ctx, all)
}

func (s *Store) trimLog(ctx context.Context, user string, size int) error {
	if size <= 0 {
		return nil
	}
	all, err := s.OwnLog(ctx, user, 0)
	if err != nil || len(all) <= size {
		return err
	}
	return s.deleteChanges(ctx, all[size:])
}

func (s *Store) deleteChanges(ctx context.Context, list []OwnChange) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	for _, c := range list {
		runs, items := "tag_runs", "tag_run_items"
		switch c.Kind {
		case ChangeNames:
			runs, items = "rename_runs", "rename_items"
		case ChangePlaces:
			// What the photos had before stays: it is what the place of a photo is reset to, and what "Undo" right after a
			// change needs.
			if _, err := tx.ExecContext(ctx, `UPDATE geotag_batch SET user_name = '' WHERE id = ?`, c.ID); err != nil {
				return err
			}
			continue
		case ChangeDeleted:
			// The photos stay in the recycle bin.
			if _, err := tx.ExecContext(ctx, `DELETE FROM delete_runs WHERE id = ?`, c.ID); err != nil {
				return err
			}
			continue
		}
		res, err := tx.ExecContext(ctx, `DELETE FROM `+runs+` WHERE id = ? AND state IN `+overStates, c.ID)
		if err != nil {
			return err
		}
		if n, err := res.RowsAffected(); err != nil {
			return err
		} else if n == 0 {
			continue
		}
		if _, err := tx.ExecContext(ctx, `DELETE FROM `+items+` WHERE run_id = ?`, c.ID); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// ChangeEnded is told when a change is over: the log then keeps no more than the user has chosen, and not the change
// itself when the user keeps no log.
func (s *Store) ChangeEnded(ctx context.Context, id string, names bool) error {
	table, kind := "tag_runs", ChangeTags
	if names {
		table, kind = "rename_runs", ChangeNames
	}
	var user, state string
	err := s.db.QueryRowContext(ctx, `SELECT user_name, state FROM `+table+` WHERE id = ?`, id).Scan(&user, &state)
	if errors.Is(err, sql.ErrNoRows) {
		return nil
	}
	if err != nil {
		return err
	}
	set, err := s.LogSettings(ctx, user)
	if err != nil {
		return err
	}
	if !set.On {
		return s.deleteChanges(ctx, []OwnChange{{ID: id, Kind: kind}})
	}
	return s.trimLog(ctx, user, set.Size)
}

// ClaimPlaces puts the changes of places from before the log had them in the log of the user who made them.
func (s *Store) ClaimPlaces(ctx context.Context, userID, user string) error {
	_, err := s.db.ExecContext(ctx, `UPDATE geotag_batch SET user_name = ? WHERE user_id = ? AND user_name IS NULL`, user, userID)
	return err
}

// migrateOwnLog adds whose log a change of places is in (nobody's when empty, not known when null), and which deletion a
// file in the recycle bin came from.
func migrateOwnLog(db *sql.DB) error {
	for _, add := range [][3]string{{"geotag_batch", "user_name", "TEXT"}, {"recycled", "run_id", "TEXT NOT NULL DEFAULT ''"}} {
		var n int
		if err := db.QueryRow(`SELECT COUNT(*) FROM pragma_table_info(?) WHERE name = ?`, add[0], add[1]).Scan(&n); err != nil {
			return err
		}
		if n > 0 {
			continue
		}
		if _, err := db.Exec(`ALTER TABLE ` + add[0] + ` ADD COLUMN ` + add[1] + ` ` + add[2]); err != nil {
			return err
		}
	}
	_, err := db.Exec(`CREATE INDEX IF NOT EXISTS recycled_run ON recycled(run_id) WHERE run_id <> ''`)
	return err
}

// AddDeletion puts what was put in the recycle bin as run in the log of the user, when the user keeps one.
func (s *Store) AddDeletion(ctx context.Context, run, user string, at time.Time) error {
	set, err := s.LogSettings(ctx, user)
	if err != nil || !set.On {
		return err
	}
	if _, err := s.db.ExecContext(ctx, `INSERT INTO delete_runs(id, user_name, created_at, state, photos)
		SELECT ?, ?, ?, ?, COUNT(*) FROM recycled WHERE run_id = ? HAVING COUNT(*) > 0`, run, user, at.Unix(), TagRunDone, run); err != nil {
		return err
	}
	return s.trimLog(ctx, user, set.Size)
}

// DeletionUndone notes that everything that was deleted as run is back, when nothing of it is left in the recycle bin.
func (s *Store) DeletionUndone(ctx context.Context, run string) error {
	_, err := s.db.ExecContext(ctx, `UPDATE delete_runs SET state = ? WHERE id = ? AND NOT EXISTS (SELECT 1 FROM recycled WHERE run_id = ?)`,
		TagRunUndone, run, run)
	return err
}

// undoLeft leaves out the way to undo of the lines whose change is not in the log of its user any more.
func (s *Store) undoLeft(ctx context.Context, list []Activity) error {
	renaming, err := s.hasRenaming(ctx)
	if err != nil {
		return err
	}
	for i, a := range list {
		id, table := "", ""
		if rest, ok := strings.CutPrefix(a.Undo, "admin/tags/runs/"); ok {
			id, table = rest, "tag_runs"
		} else if rest, ok := strings.CutPrefix(a.Undo, "rename/runs/"); ok && renaming {
			id, table = rest, "rename_runs"
		} else {
			continue
		}
		var n int
		if err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM `+table+` WHERE id = ?`, strings.TrimSuffix(id, "/undo")).Scan(&n); err != nil {
			return err
		}
		if n == 0 {
			list[i].Undo = ""
		}
	}
	return nil
}
