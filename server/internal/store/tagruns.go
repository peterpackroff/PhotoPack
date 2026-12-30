package store

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"time"
)

// The log of the changes that an administrator made to tags: what was asked, and what each file had and was to have, so
// that a change can be taken back.
const tagRunSchema = `
CREATE TABLE IF NOT EXISTS tag_runs(
  id TEXT PRIMARY KEY,
  user_name TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  tags_from TEXT NOT NULL,
  tag_to TEXT NOT NULL,
  state TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS tag_run_items(
  run_id TEXT NOT NULL,
  photo_id TEXT NOT NULL,
  name TEXT NOT NULL,
  before TEXT NOT NULL DEFAULT 'null',
  after TEXT NOT NULL DEFAULT 'null',
  state TEXT NOT NULL,
  error TEXT NOT NULL DEFAULT '',
  PRIMARY KEY(run_id, photo_id)
);
`

// The states of a run of tags, and of one photo of it.
const (
	TagRunRunning = "running"
	TagRunDone    = "done"
	TagRunUndoing = "undoing"
	TagRunUndone  = "undone"
	TagRunStopped = "stopped" // PhotoPack was stopped in the middle

	TagItemPending = "pending"
	TagItemWriting = "writing" // what the file had is kept; the file may or may not be written
	TagItemDone    = "done"
	TagItemSame    = "unchanged"
	TagItemFailed  = "failed"
	TagItemUndone  = "undone"
)

// migrateTagRuns makes the log. A run that was going on when PhotoPack was stopped is not going on any more.
func migrateTagRuns(db *sql.DB) error {
	if _, err := db.Exec(tagRunSchema); err != nil {
		return err
	}
	_, err := db.Exec(`UPDATE tag_runs SET state = ? WHERE state IN (?, ?)`, TagRunStopped, TagRunRunning, TagRunUndoing)
	return err
}

// TagRun is one change of tags: the tags of From become To ("" takes them away).
type TagRun struct {
	ID        string    `json:"id"`
	User      string    `json:"user"`
	CreatedAt time.Time `json:"created_at"`
	From      []string  `json:"from"`
	To        string    `json:"to"`
	State     string    `json:"state"`
	Total     int       `json:"total"`
	Changed   int       `json:"changed"`
	Failed    int       `json:"failed"`
}

// TagItem is one photo of a run.
type TagItem struct {
	PhotoID string
	Name    string
	Before  []string
	After   []string
	State   string
	Error   string
}

// AddTagRun keeps a new run with its photos.
func (s *Store) AddTagRun(ctx context.Context, run TagRun, items []TagItem) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	from, err := json.Marshal(run.From)
	if err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `INSERT INTO tag_runs(id, user_name, created_at, tags_from, tag_to, state) VALUES(?, ?, ?, ?, ?, ?)`,
		run.ID, run.User, run.CreatedAt.Unix(), string(from), run.To, run.State); err != nil {
		return err
	}
	for _, it := range items {
		if _, err := tx.ExecContext(ctx, `INSERT INTO tag_run_items(run_id, photo_id, name, state, error) VALUES(?, ?, ?, ?, ?)`,
			run.ID, it.PhotoID, it.Name, it.State, it.Error); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// SaveTagItem keeps what happened to one photo of a run.
func (s *Store) SaveTagItem(ctx context.Context, runID string, it TagItem) error {
	before, err := json.Marshal(it.Before)
	if err != nil {
		return err
	}
	after, err := json.Marshal(it.After)
	if err != nil {
		return err
	}
	_, err = s.db.ExecContext(ctx, `UPDATE tag_run_items SET before = ?, after = ?, state = ?, error = ? WHERE run_id = ? AND photo_id = ?`,
		string(before), string(after), it.State, it.Error, runID, it.PhotoID)
	return err
}

// SetTagRunState says how far a run has come. One that is over is kept only as the user has chosen for the log.
func (s *Store) SetTagRunState(ctx context.Context, id, state string) error {
	if _, err := s.db.ExecContext(ctx, `UPDATE tag_runs SET state = ? WHERE id = ?`, state, id); err != nil {
		return err
	}
	if state == TagRunRunning || state == TagRunUndoing {
		return nil
	}
	return s.ChangeEnded(ctx, id, false)
}

const tagRunColumns = `SELECT r.id, r.user_name, r.created_at, r.tags_from, r.tag_to, r.state, COUNT(i.photo_id),
  COALESCE(SUM(i.state = 'done'), 0), COALESCE(SUM(i.error <> ''), 0)
FROM tag_runs r LEFT JOIN tag_run_items i ON i.run_id = r.id`

func scanTagRun(sc interface{ Scan(...any) error }) (TagRun, error) {
	var r TagRun
	var created int64
	var from string
	if err := sc.Scan(&r.ID, &r.User, &created, &from, &r.To, &r.State, &r.Total, &r.Changed, &r.Failed); err != nil {
		return r, err
	}
	r.CreatedAt = time.Unix(created, 0).UTC()
	return r, json.Unmarshal([]byte(from), &r.From)
}

// TagRuns lists the runs, the newest first.
func (s *Store) TagRuns(ctx context.Context) ([]TagRun, error) {
	rows, err := s.db.QueryContext(ctx, tagRunColumns+` GROUP BY r.id ORDER BY r.created_at DESC, r.rowid DESC LIMIT 100`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []TagRun{}
	for rows.Next() {
		r, err := scanTagRun(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

// TagRunByID returns one run.
func (s *Store) TagRunByID(ctx context.Context, id string) (TagRun, error) {
	r, err := scanTagRun(s.db.QueryRowContext(ctx, tagRunColumns+` WHERE r.id = ? GROUP BY r.id`, id))
	if errors.Is(err, sql.ErrNoRows) {
		return r, ErrNotFound
	}
	return r, err
}

// TagItems returns the photos of a run.
func (s *Store) TagItems(ctx context.Context, runID string) ([]TagItem, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT photo_id, name, before, after, state, error FROM tag_run_items WHERE run_id = ? ORDER BY name, photo_id`, runID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []TagItem
	for rows.Next() {
		var it TagItem
		var before, after string
		if err := rows.Scan(&it.PhotoID, &it.Name, &before, &after, &it.State, &it.Error); err != nil {
			return nil, err
		}
		if err := json.Unmarshal([]byte(before), &it.Before); err != nil {
			return nil, err
		}
		if err := json.Unmarshal([]byte(after), &it.After); err != nil {
			return nil, err
		}
		out = append(out, it)
	}
	return out, rows.Err()
}
