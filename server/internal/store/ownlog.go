package store

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"strings"
	"time"
)

// What a user has changed and can take back: the changes of tags (tag_runs) and the renamings of files (rename_runs, of
// the rename package, in the same database). Each user decides whether the own changes are kept, and how many of them.
const ownLogSchema = `
CREATE TABLE IF NOT EXISTS log_settings(
  user_name TEXT PRIMARY KEY,
  kept INTEGER NOT NULL,
  size INTEGER NOT NULL
);
`

// DefaultLogSize is how many changes are kept until the user chooses.
const DefaultLogSize = 100

// LogSettings is what a user has chosen for the own log. Size is how many changes are kept, 0 for all of them.
type LogSettings struct {
	On   bool `json:"on"`
	Size int  `json:"size"`
}

// OwnChange is one change in the log of a user. Names is a renaming of the files of a folder, otherwise it is a change of
// tags: From became To ("" when they were taken away).
type OwnChange struct {
	ID        string
	Names     bool
	CreatedAt time.Time
	State     string
	From      []string
	To        string
	FolderID  string
	Changed   int
	Failed    int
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
	query := `SELECT r.id, 0 AS names, r.created_at AS at, r.rowid AS nr, r.state, r.tags_from, r.tag_to, '' AS folder,
		(SELECT COUNT(*) FROM tag_run_items i WHERE i.run_id = r.id AND i.state IN ('done', 'undone')),
		(SELECT COUNT(*) FROM tag_run_items i WHERE i.run_id = r.id AND i.error <> '')
		FROM tag_runs r WHERE r.user_name = ?`
	args := []any{user}
	if renaming {
		query += ` UNION ALL SELECT id, 1, created_at, rowid, state, '[]', '', folder_id, renamed, failed FROM rename_runs WHERE user_name = ?`
		args = append(args, user)
	}
	if limit <= 0 {
		limit = -1
	}
	rows, err := s.db.QueryContext(ctx, query+` ORDER BY at DESC, names, nr DESC LIMIT ?`, append(args, limit)...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []OwnChange
	for rows.Next() {
		var c OwnChange
		var at, nr int64
		var from string
		if err := rows.Scan(&c.ID, &c.Names, &at, &nr, &c.State, &from, &c.To, &c.FolderID, &c.Changed, &c.Failed); err != nil {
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
		if c.Names {
			runs, items = "rename_runs", "rename_items"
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
	table := "tag_runs"
	if names {
		table = "rename_runs"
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
		return s.deleteChanges(ctx, []OwnChange{{ID: id, Names: names}})
	}
	return s.trimLog(ctx, user, set.Size)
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
