package rename

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"io/fs"
	"log"
	"os"
	"path"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/indexer"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
)

// Exclusive runs a function while the folders are not being read (the scanner does this).
type Exclusive interface {
	Exclusive(ctx context.Context, f func()) error
}

const schema = `
CREATE TABLE IF NOT EXISTS rename_runs(
  id TEXT PRIMARY KEY,
  folder_id TEXT NOT NULL,
  user_name TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  template TEXT NOT NULL,
  state TEXT NOT NULL,
  total INTEGER NOT NULL DEFAULT 0,
  renamed INTEGER NOT NULL DEFAULT 0,
  failed INTEGER NOT NULL DEFAULT 0,
  note TEXT NOT NULL DEFAULT ''
);
CREATE TABLE IF NOT EXISTS rename_items(
  run_id TEXT NOT NULL REFERENCES rename_runs(id) ON DELETE CASCADE,
  seq INTEGER NOT NULL,
  photo_id TEXT NOT NULL,
  old_path TEXT NOT NULL,
  new_path TEXT NOT NULL,
  old_video TEXT NOT NULL DEFAULT '',
  new_video TEXT NOT NULL DEFAULT '',
  size INTEGER NOT NULL,
  mtime INTEGER NOT NULL,
  state TEXT NOT NULL,
  error TEXT NOT NULL DEFAULT '',
  PRIMARY KEY(run_id, seq)
);
CREATE TABLE IF NOT EXISTS rename_rules(
  folder_id TEXT PRIMARY KEY,
  options TEXT NOT NULL,
  user_name TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS rename_pending(
  folder_id TEXT NOT NULL,
  photo_id TEXT NOT NULL,
  size INTEGER NOT NULL,
  mtime INTEGER NOT NULL,
  PRIMARY KEY(folder_id, photo_id)
);
CREATE TABLE IF NOT EXISTS rename_grants(
  kind TEXT NOT NULL,
  name TEXT NOT NULL,
  PRIMARY KEY(kind, name)
);
`

// The states of a run.
const (
	Running = "running"
	Done    = "done"
	Stopped = "stopped" // it could not go on; what was renamed is in the log
	Undoing = "undoing"
	Undone  = "undone"
)

var (
	// ErrBusy is returned while another run or undo is under way.
	ErrBusy = errors.New("another renaming is running")
	// ErrNotRead is returned for a folder that has not been read to the end yet, so that its dates are not known.
	ErrNotRead = errors.New("the folder is still being read")
)

// Run is one renaming in the log.
type Run struct {
	ID        string `json:"id"`
	FolderID  string `json:"folder_id"`
	User      string `json:"user"`
	CreatedAt string `json:"created_at"`
	Template  string `json:"template"`
	State     string `json:"state"`
	Total     int    `json:"total"`
	Renamed   int    `json:"renamed"`
	Failed    int    `json:"failed"`
	Note      string `json:"note,omitempty"`
}

// Rule renames the new files of a folder as they come.
type Rule struct {
	FolderID string  `json:"folder_id"`
	Options  Options `json:"options"`
	User     string  `json:"user"`
}

// Grant names who may rename, next to the administrators.
type Grant struct {
	Users  []string `json:"users"`
	Groups []string `json:"groups"`
}

// Service renames files and keeps the log.
type Service struct {
	ctx   context.Context
	db    *sql.DB
	store *store.Store
	lock  Exclusive // may be nil
	now   func() time.Time

	mu   sync.Mutex
	busy bool
	wg   sync.WaitGroup
}

// New creates the tables and returns the service. Cancelling ctx stops the runs.
func New(ctx context.Context, st *store.Store, lock Exclusive) (*Service, error) {
	s := &Service{ctx: ctx, db: st.DB(), store: st, lock: lock, now: time.Now}
	if _, err := s.db.Exec(schema); err != nil {
		return nil, fmt.Errorf("create rename tables: %w", err)
	}
	// A run that was cut off by a restart is over. What it did is in the log and can be taken back.
	if _, err := s.db.Exec(`UPDATE rename_runs SET state = ?, note = 'PhotoPack was restarted' WHERE state IN (?, ?)`, Stopped, Running, Undoing); err != nil {
		return nil, err
	}
	return s, nil
}

// Wait returns when nothing is being renamed.
func (s *Service) Wait() { s.wg.Wait() }

func (s *Service) photos(ctx context.Context, folderID string) ([]store.Photo, error) {
	v, err := s.store.Meta(ctx, "index_version:"+folderID)
	if err != nil {
		return nil, err
	}
	if v != strconv.Itoa(indexer.Version) {
		return nil, ErrNotRead
	}
	byPath, err := s.store.FolderPhotos(ctx, folderID)
	if err != nil {
		return nil, err
	}
	out := make([]store.Photo, 0, len(byPath))
	for _, p := range byPath {
		out = append(out, p)
	}
	return out, nil
}

// Preview says what a run would do. It changes nothing.
func (s *Service) Preview(ctx context.Context, f store.Folder, o Options) (changes []Change, skipped []Skip, unchanged int, err error) {
	photos, err := s.photos(ctx, f.ID)
	if err != nil {
		return nil, nil, 0, err
	}
	// Files in a sub-folder that the user may not read are neither shown nor renamed.
	if hidden := visibility.From(ctx)[f.ID]; len(hidden) > 0 {
		photos = slices.DeleteFunc(photos, func(p store.Photo) bool { return slices.Contains(hidden, path.Dir(p.RelPath)) })
	}
	return makePlan(f.RootPath, f.Name, photos, o)
}

func (s *Service) claim() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.busy {
		return false
	}
	s.busy = true
	return true
}

func (s *Service) release() {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.busy = false
}

// exclusively runs work in the background, while no folder is being read.
func (s *Service) exclusively(runID string, work func()) {
	s.wg.Add(1)
	go func() {
		defer s.wg.Done()
		defer s.release()
		if s.lock == nil {
			work()
			return
		}
		if err := s.lock.Exclusive(s.ctx, work); err != nil {
			s.finish(runID, Stopped, "PhotoPack was stopped")
		}
	}()
}

func (s *Service) newRun(ctx context.Context, folderID, user string, o Options) (string, error) {
	id := store.NewID()
	_, err := s.db.ExecContext(ctx, `INSERT INTO rename_runs(id, folder_id, user_name, created_at, template, state) VALUES(?, ?, ?, ?, ?, ?)`,
		id, folderID, user, s.now().Unix(), o.Template, Running)
	return id, err
}

func (s *Service) finish(runID, state, note string) {
	if _, err := s.db.Exec(`UPDATE rename_runs SET state = ?, note = ? WHERE id = ?`, state, note, runID); err != nil {
		log.Printf("rename: the log could not be written: %v", err)
	}
	// The user decides how much of the log is kept.
	if err := s.store.ChangeEnded(context.Background(), runID, true); err != nil {
		log.Printf("rename: the log could not be trimmed: %v", err)
	}
}

// Start renames the files of a folder in the background and returns the id of the run.
func (s *Service) Start(ctx context.Context, f store.Folder, user string, o Options) (string, error) {
	if _, err := newMaker(o); err != nil {
		return "", err
	}
	if _, err := s.photos(ctx, f.ID); err != nil {
		return "", err
	}
	if !s.claim() {
		return "", ErrBusy
	}
	runID, err := s.newRun(ctx, f.ID, user, o)
	if err != nil {
		s.release()
		return "", err
	}
	hidden := visibility.From(ctx)
	s.exclusively(runID, func() {
		changes, _, _, err := s.Preview(visibility.With(s.ctx, hidden), f, o) // made again: the folder may have changed since it was shown
		if err != nil {
			s.finish(runID, Stopped, err.Error())
			return
		}
		s.apply(runID, f, changes)
	})
	return runID, nil
}

// move renames a file inside the folder, and never over another file.
func move(root *os.Root, from, to string) error {
	from, to = filepath.FromSlash(from), filepath.FromSlash(to)
	src, err := root.Lstat(from)
	if err != nil {
		return err
	}
	if !src.Mode().IsRegular() {
		return errors.New("not a file")
	}
	if dst, err := root.Lstat(to); err == nil {
		if !os.SameFile(src, dst) { // the same file under other capitals is fine
			return fs.ErrExist
		}
	} else if !errors.Is(err, fs.ErrNotExist) {
		return err
	}
	return root.Rename(from, to)
}

// MovePair renames a picture and its video, if it has one, and never over another file.
func MovePair(root *os.Root, from, to, videoFrom, videoTo string) error {
	return movePair(root, from, to, videoFrom, videoTo)
}

// movePair renames a picture and, for a Live Photo, its video. Both move or neither does.
func movePair(root *os.Root, from, to, videoFrom, videoTo string) error {
	if err := move(root, from, to); err != nil {
		return err
	}
	if videoFrom == "" {
		return nil
	}
	if err := move(root, videoFrom, videoTo); err != nil {
		if back := move(root, to, from); back != nil {
			return errors.Join(err, back)
		}
		return err
	}
	return nil
}

func sentence(err error) string {
	switch {
	case errors.Is(err, fs.ErrPermission):
		return "PhotoPack has no write access to this folder"
	case errors.Is(err, fs.ErrExist):
		return "a file with the new name is already there"
	case errors.Is(err, fs.ErrNotExist):
		return "the file is not there any more"
	}
	return "the file could not be renamed"
}

// apply renames the items of a run, one at a time, and writes each into the log before and after.
func (s *Service) apply(runID string, f store.Folder, changes []Change) {
	root, err := pathsafe.OpenRoot(f.RootPath)
	if err != nil {
		s.finish(runID, Stopped, "the folder could not be opened")
		return
	}
	defer root.Close()
	if _, err := s.db.Exec(`UPDATE rename_runs SET total = ? WHERE id = ?`, len(changes), runID); err != nil {
		s.finish(runID, Stopped, "the log could not be written")
		return
	}
	for i, c := range changes {
		if s.ctx.Err() != nil {
			s.finish(runID, Stopped, "PhotoPack was stopped")
			return
		}
		// The log first: a name that is not written down is not changed.
		if _, err := s.db.Exec(`INSERT INTO rename_items(run_id, seq, photo_id, old_path, new_path, old_video, new_video, size, mtime, state) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, 'planned')`,
			runID, i, c.PhotoID, c.Old, c.New, c.OldVideo, c.NewVideo, c.size, c.mtime); err != nil {
			s.finish(runID, Stopped, "the log could not be written")
			return
		}
		moveErr := movePair(root, c.Old, c.New, c.OldVideo, c.NewVideo)
		state, why, column := "done", "", "renamed"
		if moveErr != nil {
			state, why, column = "failed", sentence(moveErr), "failed"
		} else if err := s.store.RenamePhoto(context.Background(), c.PhotoID, c.New, c.NewVideo); err != nil {
			log.Printf("rename: the index could not be told: %v", err) // the next reading of the folder finds the file
		}
		_, _ = s.db.Exec(`UPDATE rename_items SET state = ?, error = ? WHERE run_id = ? AND seq = ?`, state, why, runID, i)
		_, _ = s.db.Exec(`UPDATE rename_runs SET `+column+` = `+column+` + 1 WHERE id = ?`, runID)
		if errors.Is(moveErr, fs.ErrPermission) {
			s.finish(runID, Stopped, why)
			return
		}
	}
	s.finish(runID, Done, "")
}

// Undo gives the files of a run their old names back, in the background.
func (s *Service) Undo(ctx context.Context, f store.Folder, runID string) error {
	if !s.claim() {
		return ErrBusy
	}
	if _, err := s.db.ExecContext(ctx, `UPDATE rename_runs SET state = ?, note = '' WHERE id = ?`, Undoing, runID); err != nil {
		s.release()
		return err
	}
	s.exclusively(runID, func() { s.undo(runID, f) })
	return nil
}

func (s *Service) undo(runID string, f store.Folder) {
	root, err := pathsafe.OpenRoot(f.RootPath)
	if err != nil {
		s.finish(runID, Stopped, "the folder could not be opened")
		return
	}
	defer root.Close()
	type item struct {
		seq                            int
		id, old, new, oldVid, newVideo string
		size, mtime                    int64
	}
	rows, err := s.db.Query(`SELECT seq, photo_id, old_path, new_path, old_video, new_video, size, mtime FROM rename_items WHERE run_id = ? AND state IN ('done', 'planned') ORDER BY seq DESC`, runID)
	if err != nil {
		s.finish(runID, Stopped, "the log could not be read")
		return
	}
	var items []item
	for rows.Next() {
		var i item
		if err := rows.Scan(&i.seq, &i.id, &i.old, &i.new, &i.oldVid, &i.newVideo, &i.size, &i.mtime); err == nil {
			items = append(items, i)
		}
	}
	rows.Close()
	left := 0
	for _, i := range items {
		if s.ctx.Err() != nil {
			s.finish(runID, Stopped, "PhotoPack was stopped")
			return
		}
		// Only the file that was renamed is renamed back, not another that has taken its new name since.
		info, err := root.Lstat(filepath.FromSlash(i.new))
		if err == nil && (info.Size() != i.size || info.ModTime().Unix() != i.mtime) {
			err = fs.ErrNotExist
		}
		if err == nil {
			err = movePair(root, i.new, i.old, i.newVideo, i.oldVid)
		}
		if err != nil {
			left++
			_, _ = s.db.Exec(`UPDATE rename_items SET error = ? WHERE run_id = ? AND seq = ?`, sentence(err), runID, i.seq)
			continue
		}
		_ = s.store.RenamePhoto(context.Background(), i.id, i.old, i.oldVid)
		_, _ = s.db.Exec(`UPDATE rename_items SET state = 'undone' WHERE run_id = ? AND seq = ?`, runID, i.seq)
	}
	if left > 0 {
		s.finish(runID, Stopped, strconv.Itoa(left)+" files could not get their old names back")
		return
	}
	s.finish(runID, Undone, "")
}

const runColumns = `id, folder_id, user_name, created_at, template, state, total, renamed, failed, note`

func scanRun(sc interface{ Scan(...any) error }) (Run, error) {
	var r Run
	var at int64
	err := sc.Scan(&r.ID, &r.FolderID, &r.User, &at, &r.Template, &r.State, &r.Total, &r.Renamed, &r.Failed, &r.Note)
	r.CreatedAt = time.Unix(at, 0).UTC().Format(time.RFC3339)
	return r, err
}

// Run returns one run of the log.
func (s *Service) Run(ctx context.Context, id string) (Run, error) {
	r, err := scanRun(s.db.QueryRowContext(ctx, `SELECT `+runColumns+` FROM rename_runs WHERE id = ?`, id))
	if errors.Is(err, sql.ErrNoRows) {
		return Run{}, store.ErrNotFound
	}
	return r, err
}

// Runs returns the log, newest first.
func (s *Service) Runs(ctx context.Context) ([]Run, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT `+runColumns+` FROM rename_runs ORDER BY created_at DESC, rowid DESC LIMIT 100`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Run
	for rows.Next() {
		r, err := scanRun(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

// Items returns what a run did to each file.
func (s *Service) Items(ctx context.Context, runID string) ([]Item, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT old_path, new_path, state, error FROM rename_items WHERE run_id = ? ORDER BY seq`, runID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Item
	for rows.Next() {
		var i Item
		if err := rows.Scan(&i.Old, &i.New, &i.State, &i.Error); err != nil {
			return nil, err
		}
		out = append(out, i)
	}
	return out, rows.Err()
}

// Item is one line of the log of a run.
type Item struct {
	Old, New, State, Error string
}

// SetRule renames the new files of a folder from now on.
func (s *Service) SetRule(ctx context.Context, folderID, user string, o Options) error {
	if _, err := newMaker(o); err != nil {
		return err
	}
	data, err := json.Marshal(o)
	if err != nil {
		return err
	}
	_, err = s.db.ExecContext(ctx, `INSERT INTO rename_rules(folder_id, options, user_name) VALUES(?, ?, ?)
		ON CONFLICT(folder_id) DO UPDATE SET options = excluded.options, user_name = excluded.user_name`, folderID, string(data), user)
	return err
}

// DeleteRule stops renaming the new files of a folder.
func (s *Service) DeleteRule(ctx context.Context, folderID string) error {
	if _, err := s.db.ExecContext(ctx, `DELETE FROM rename_pending WHERE folder_id = ?`, folderID); err != nil {
		return err
	}
	_, err := s.db.ExecContext(ctx, `DELETE FROM rename_rules WHERE folder_id = ?`, folderID)
	return err
}

// Rules returns the rules.
func (s *Service) Rules(ctx context.Context) ([]Rule, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT folder_id, options, user_name FROM rename_rules ORDER BY folder_id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Rule
	for rows.Next() {
		var r Rule
		var data string
		if err := rows.Scan(&r.FolderID, &data, &r.User); err != nil {
			return nil, err
		}
		if json.Unmarshal([]byte(data), &r.Options) == nil {
			out = append(out, r)
		}
	}
	return out, rows.Err()
}

// AfterScan is told, after each reading of a folder, which files are new. With a rule, a new file is renamed at the
// reading after the one that found it, when it has not changed in between: a file that is still being copied to the NAS
// is left alone. It runs while no folder is being read.
func (s *Service) AfterScan(folderID string, added []store.Photo) {
	rules, err := s.Rules(s.ctx)
	if err != nil {
		log.Printf("rename: the rules could not be read: %v", err)
		return
	}
	i := slices.IndexFunc(rules, func(r Rule) bool { return r.FolderID == folderID })
	if i < 0 || !s.claim() {
		return // without a free service the waiting files stay waiting, and the new ones are added below another time
	}
	defer s.release()
	if err := s.applyRule(rules[i], added); err != nil {
		log.Printf("rename: new files could not be renamed: %v", err)
	}
}

func (s *Service) applyRule(rule Rule, added []store.Photo) error {
	photos, err := s.photos(s.ctx, rule.FolderID)
	if err != nil {
		return err
	}
	waiting := map[string][2]int64{}
	rows, err := s.db.Query(`SELECT photo_id, size, mtime FROM rename_pending WHERE folder_id = ?`, rule.FolderID)
	if err != nil {
		return err
	}
	for rows.Next() {
		var id string
		var v [2]int64
		if err := rows.Scan(&id, &v[0], &v[1]); err != nil {
			rows.Close()
			return err
		}
		waiting[id] = v
	}
	rows.Close()
	new := map[string]bool{}
	for _, p := range added {
		new[p.ID] = true
	}
	var ready []store.Photo
	if _, err := s.db.Exec(`DELETE FROM rename_pending WHERE folder_id = ?`, rule.FolderID); err != nil {
		return err
	}
	for _, p := range photos {
		was, waits := waiting[p.ID]
		now := [2]int64{p.Size, p.ModTime.Unix()}
		switch {
		case waits && was == now:
			if !(p.Dated && dated(p)) { // a file that already has its date in its name is not dated again
				ready = append(ready, p)
			}
		case waits || new[p.ID]:
			if _, err := s.db.Exec(`INSERT OR REPLACE INTO rename_pending(folder_id, photo_id, size, mtime) VALUES(?, ?, ?, ?)`, rule.FolderID, p.ID, now[0], now[1]); err != nil {
				return err
			}
		}
	}
	if len(ready) == 0 {
		return nil
	}
	f, err := s.store.Folder(s.ctx, rule.FolderID)
	if err != nil {
		return err
	}
	changes, _, _, err := makePlan(f.RootPath, f.Name, ready, rule.Options)
	if err != nil || len(changes) == 0 {
		return err
	}
	runID, err := s.newRun(s.ctx, f.ID, rule.User, rule.Options)
	if err != nil {
		return err
	}
	s.apply(runID, f, changes)
	return nil
}

// Grant returns who may rename next to the administrators.
func (s *Service) Grant(ctx context.Context) (Grant, error) {
	g := Grant{Users: []string{}, Groups: []string{}}
	rows, err := s.db.QueryContext(ctx, `SELECT kind, name FROM rename_grants ORDER BY kind, name`)
	if err != nil {
		return g, err
	}
	defer rows.Close()
	for rows.Next() {
		var kind, name string
		if err := rows.Scan(&kind, &name); err != nil {
			return g, err
		}
		if kind == "group" {
			g.Groups = append(g.Groups, name)
		} else {
			g.Users = append(g.Users, name)
		}
	}
	return g, rows.Err()
}

// SetGrant replaces who may rename next to the administrators.
func (s *Service) SetGrant(ctx context.Context, g Grant) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.ExecContext(ctx, `DELETE FROM rename_grants`); err != nil {
		return err
	}
	for kind, names := range map[string][]string{"user": g.Users, "group": g.Groups} {
		for _, name := range names {
			name = strings.ToLower(strings.TrimSpace(name))
			if name == "" {
				continue
			}
			if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO rename_grants(kind, name) VALUES(?, ?)`, kind, name); err != nil {
				return err
			}
		}
	}
	return tx.Commit()
}

// Granted says whether the user is named, by name or by group.
func (g Grant) Granted(userID string, groups []string) bool {
	if slices.Contains(g.Users, strings.ToLower(userID)) {
		return true
	}
	return slices.ContainsFunc(groups, func(x string) bool { return slices.Contains(g.Groups, strings.ToLower(x)) })
}
