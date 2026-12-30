package store

import (
	"context"
	"encoding/json"
	"time"
)

// The log that an administrator reads: one line for everything that somebody has changed. It is never cleared.
const activitySchema = `
CREATE TABLE IF NOT EXISTS activity(
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  at INTEGER NOT NULL,
  user_name TEXT NOT NULL,
  event TEXT NOT NULL,
  args TEXT NOT NULL,
  count INTEGER NOT NULL DEFAULT 0,
  undo TEXT NOT NULL DEFAULT ''
);
CREATE INDEX IF NOT EXISTS activity_undo ON activity(undo) WHERE undo <> '';
`

// joinActivity is how long the same thing done again by the same user counts on in the same line, such as an upload of
// many photos, which comes as one request for each.
const joinActivity = 10 * time.Minute

// Activity is one line of the log. Event is an English sentence with {0}, {1} for the Args; Count is how many photos it was
// about, 0 when it was not about a number of them.
type Activity struct {
	ID    int64
	At    time.Time
	User  string
	Event string
	Args  []string
	Count int
	Undo  string // the address below /api/v1/ that undoes it, empty when it cannot be undone or has been
}

// AddActivity writes a line, or adds the count to the newest line when that says the same.
func (s *Store) AddActivity(ctx context.Context, a Activity) error {
	if a.Args == nil {
		a.Args = []string{}
	}
	args, err := json.Marshal(a.Args)
	if err != nil {
		return err
	}
	if a.Count > 0 && a.Undo == "" {
		res, err := s.db.ExecContext(ctx, `UPDATE activity SET count = count + ?, at = ?
			WHERE id = (SELECT MAX(id) FROM activity WHERE user_name = ?) AND event = ? AND args = ? AND undo = '' AND count > 0 AND at >= ?`,
			a.Count, a.At.Unix(), a.User, a.Event, string(args), a.At.Add(-joinActivity).Unix())
		if err != nil {
			return err
		}
		if n, err := res.RowsAffected(); err != nil || n > 0 {
			return err
		}
	}
	_, err = s.db.ExecContext(ctx, `INSERT INTO activity(at, user_name, event, args, count, undo) VALUES(?, ?, ?, ?, ?, ?)`,
		a.At.Unix(), a.User, a.Event, string(args), a.Count, a.Undo)
	return err
}

// EndUndo notes that something has been undone, so that it is not offered again.
func (s *Store) EndUndo(ctx context.Context, undo string) error {
	_, err := s.db.ExecContext(ctx, `UPDATE activity SET undo = '' WHERE undo = ?`, undo)
	return err
}

// Activities returns the lines, newest first: those older than the line before when that is not 0.
func (s *Store) Activities(ctx context.Context, before int64, limit int) ([]Activity, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, at, user_name, event, args, count, undo FROM activity WHERE ? = 0 OR id < ? ORDER BY id DESC LIMIT ?`, before, before, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Activity
	for rows.Next() {
		var a Activity
		var at int64
		var args string
		if err := rows.Scan(&a.ID, &at, &a.User, &a.Event, &args, &a.Count, &a.Undo); err != nil {
			return nil, err
		}
		a.At = time.Unix(at, 0).UTC()
		if err := json.Unmarshal([]byte(args), &a.Args); err != nil {
			return nil, err
		}
		out = append(out, a)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	rows.Close()
	return out, s.undoLeft(ctx, out)
}
