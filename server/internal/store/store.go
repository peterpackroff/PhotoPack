// Package store keeps the photo index in SQLite (pure Go, no CGO).
package store

import (
	"context"
	"crypto/rand"
	"database/sql"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"slices"
	"strconv"
	"strings"
	"time"

	_ "modernc.org/sqlite" // the SQLite driver

	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
)

// ErrNotFound is returned when a row does not exist.
var ErrNotFound = errors.New("not found")

// ErrExists is returned when a folder at the same place is already attached.
var ErrExists = errors.New("already attached")

// Folder is an attached folder. RootPath is where it lives on disk.
type Folder struct {
	ID        string
	Name      string
	RootPath  string
	CreatedAt time.Time
}

// Photo is one indexed item: a photo, a video, or a Live Photo.
type Photo struct {
	ID        string
	FolderID  string
	RelPath   string // the still image, or the video of a video item
	VideoPath string // the video part of a Live Photo
	Media     string // photo, live or video
	TakenAt   time.Time
	Width     int
	Height    int
	Size      int64
	ModTime   time.Time
	// Dated says that TakenAt comes from the file itself. Without it TakenAt is only when the file was last changed.
	Dated bool

	// HasPosition says that the file tells where it was taken (GPS in its EXIF data), and Latitude and Longitude are
	// then in degrees (north and east are positive). The scanner fills them in. They are kept apart from the other
	// columns of the photo: SavePositions stores them, ReplaceFolderPhotos does not.
	HasPosition         bool
	Latitude, Longitude float64

	// Keywords are the tags in the file, one on each line. KeywordsRead says that the file has been read for them.
	Keywords     string
	KeywordsRead bool
}

// ScreenshotPrefix is what a screenshot's name starts with when the user has asked for that.
const ScreenshotPrefix = "Screenshot - "

var screenshotMarks = []string{"screenshot", "screen shot", "skærmbillede"}

// Screenshot says whether the file is a screenshot, going by its name and the folders it lies in.
func (p Photo) Screenshot() bool {
	lower := strings.ToLower(p.RelPath)
	return slices.ContainsFunc(screenshotMarks, func(mark string) bool { return strings.Contains(lower, mark) })
}

// Query selects photos, newest first.
// FolderIDs must list the folders the caller may read; an empty list returns nothing.
type Query struct {
	FolderIDs []string
	Media     string    // photo, live or video; empty means all
	From, To  time.Time // From is included and To is excluded; zero means open
	Cursor    string    // from the previous page
	Limit     int       // 1..500, default 100

	// Only the photos in a country (ISO 3166-1 alpha-2) and, with Place, in a place in that country; or, with NoPlace,
	// only the photos that are in no country. NoPlace and Country are not used together.
	Country, Place string
	NoPlace        bool

	// Only the photos that were taken inside this area.
	Area *Area

	// Only the photos that were taken in this place that a person made.
	OwnPlace *OwnPlace

	// Only the favorites of this user.
	FavoriteOf string

	// Only the photos that were taken on this day of a year, "MM-DD".
	Day string

	// Only the photos that have this tag.
	Tag string

	// With InAlbum, only the items that lie directly in the folder Album below the attached folder.
	InAlbum bool
	Album   string
}

// Store is the photo index.
type Store struct {
	db *sql.DB
}

const schema = `
CREATE TABLE IF NOT EXISTS folders(
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  root_path TEXT NOT NULL,
  created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS photos(
  id TEXT PRIMARY KEY,
  folder_id TEXT NOT NULL REFERENCES folders(id) ON DELETE CASCADE,
  rel_path TEXT NOT NULL,
  video_path TEXT,
  media TEXT NOT NULL,
  taken_at INTEGER NOT NULL,
  width INTEGER NOT NULL DEFAULT 0,
  height INTEGER NOT NULL DEFAULT 0,
  size INTEGER NOT NULL DEFAULT 0,
  mtime INTEGER NOT NULL DEFAULT 0,
  dated INTEGER NOT NULL DEFAULT 0,
  UNIQUE(folder_id, rel_path)
);
CREATE INDEX IF NOT EXISTS photos_taken ON photos(taken_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS photos_folder ON photos(folder_id, taken_at DESC);
CREATE UNIQUE INDEX IF NOT EXISTS folders_root ON folders(root_path);
CREATE INDEX IF NOT EXISTS photos_dir ON photos(folder_id, rtrim(rel_path, replace(rel_path, '/', '')));
CREATE TABLE IF NOT EXISTS meta(
  key TEXT PRIMARY KEY,
  value TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS recycled(
  folder_id TEXT NOT NULL REFERENCES folders(id) ON DELETE CASCADE,
  rel_path TEXT NOT NULL,
  video_path TEXT NOT NULL DEFAULT '',
  user_id TEXT NOT NULL,
  size INTEGER NOT NULL,
  mtime INTEGER NOT NULL,
  deleted_at INTEGER NOT NULL,
  taken_at INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY(folder_id, rel_path)
);
CREATE TABLE IF NOT EXISTS recycle_rules(
  user_id TEXT PRIMARY KEY,
  max_days INTEGER NOT NULL,
  max_gigabytes INTEGER NOT NULL,
  max_photos INTEGER NOT NULL
);
`

// Open opens (and creates) the database file at path. It uses a write-ahead log, so that listing photos does not wait
// for a scan that is saving what it finds, and the other way round. The index can always be made again from the
// folders, so a commit that a power cut takes (synchronous NORMAL) costs nothing but a repeated reading.
func Open(path string) (*Store, error) {
	dsn := "file:" + path + "?_pragma=foreign_keys(1)&_pragma=busy_timeout(5000)&_pragma=journal_mode(WAL)&_pragma=synchronous(NORMAL)"
	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, err
	}
	steps := []func() error{
		func() error { _, err := db.Exec(schema); return err },
		func() error { _, err := db.Exec(geoSchema); return err },
		func() error { return migrateGeo(db) },
		func() error { return migrateDated(db) },
		func() error { return migrateRootID(db) },
		func() error { return migrateTags(db) },
		func() error { return migrateTagRuns(db) },
		func() error { return migrateState(db) },
		func() error { return migrateRecycledTaken(db) },
		func() error { _, err := db.Exec(duplicateSchema); return err },
		func() error { _, err := db.Exec(notifySchema); return err },
		func() error { _, err := db.Exec(passkeySchema); return err },
		func() error { _, err := db.Exec(geoView); return err },
		func() error { _, err := db.Exec(ownPlaceSchema); return err },
		func() error { return migratePermission(db) },
		func() error { return migrateOwnPlacePicture(db) },
		func() error { _, err := db.Exec(folderNameSchema); return err },
		func() error { _, err := db.Exec(teamSchema); return err },
		func() error { return migrateTeam(db) },
		func() error { _, err := db.Exec(activitySchema); return err },
		func() error { _, err := db.Exec(messageSchema); return err },
		func() error { _, err := db.Exec(ownLogSchema); return err },
		func() error { return migrateOwnLog(db) },
		func() error { _, err := db.Exec(securitySchema); return err },
	}
	for _, step := range steps {
		if err := step(); err != nil {
			db.Close()
			return nil, fmt.Errorf("create schema: %w", err)
		}
	}
	return &Store{db: db}, nil
}

// Close closes the database.
func (s *Store) Close() error { return s.db.Close() }

// NewID returns a random identifier.
func NewID() string {
	b := make([]byte, 16)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	return hex.EncodeToString(b)
}

// AddFolder attaches a folder.
func (s *Store) AddFolder(ctx context.Context, f Folder) error {
	if f.CreatedAt.IsZero() {
		f.CreatedAt = time.Now()
	}
	identity := pathsafe.Identity(f.RootPath)
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO folders(id, name, root_path, created_at, root_id) VALUES(?, ?, ?, ?, ?)`,
		f.ID, f.Name, f.RootPath, f.CreatedAt.Unix(), int64(identity))
	if err != nil && strings.Contains(err.Error(), "UNIQUE constraint failed: folders.root_path") {
		// Attaching a folder again is the administrator saying anew that this, what is at the path now, is the folder.
		if _, err := s.db.ExecContext(ctx, `UPDATE folders SET root_id = ? WHERE root_path = ? AND ? <> 0`, int64(identity), f.RootPath, int64(identity)); err != nil {
			return err
		}
		if identity != 0 {
			pathsafe.Pin(f.RootPath, identity)
		}
		return ErrExists
	}
	if err == nil {
		pathsafe.Pin(f.RootPath, identity)
	}
	return err
}

// FolderPhotos returns every indexed photo of a folder, by relative path. A scan uses it to leave alone the
// files that have not changed.
func (s *Store) FolderPhotos(ctx context.Context, folderID string) (map[string]Photo, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT `+photoColumns+` FROM photos WHERE folder_id = ?`, folderID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]Photo{}
	for rows.Next() {
		p, err := scanPhoto(rows)
		if err != nil {
			return nil, err
		}
		out[p.RelPath] = p
	}
	return out, rows.Err()
}

// Meta reads a stored setting. It returns "" when the setting was never written.
func (s *Store) Meta(ctx context.Context, key string) (string, error) {
	var v string
	err := s.db.QueryRowContext(ctx, `SELECT value FROM meta WHERE key = ?`, key).Scan(&v)
	if errors.Is(err, sql.ErrNoRows) {
		return "", nil
	}
	return v, err
}

// MetaPrefix reads the settings whose key starts with prefix, by the rest of the key.
func (s *Store) MetaPrefix(ctx context.Context, prefix string) (map[string]string, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT key, value FROM meta WHERE substr(key, 1, ?) = ?`, len(prefix), prefix)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]string{}
	for rows.Next() {
		var k, v string
		if err := rows.Scan(&k, &v); err != nil {
			return nil, err
		}
		out[k[len(prefix):]] = v
	}
	return out, rows.Err()
}

// SetMeta stores a setting.
func (s *Store) SetMeta(ctx context.Context, key, value string) error {
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value`, key, value)
	return err
}

// Folders lists the attached folders by name.
func (s *Store) Folders(ctx context.Context) ([]Folder, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, name, root_path, created_at, root_id FROM folders ORDER BY name, id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Folder
	for rows.Next() {
		var f Folder
		var created, identity int64
		if err := rows.Scan(&f.ID, &f.Name, &f.RootPath, &created, &identity); err != nil {
			return nil, err
		}
		if identity != 0 {
			pathsafe.Pin(f.RootPath, uint64(identity))
		}
		f.CreatedAt = time.Unix(created, 0).UTC()
		out = append(out, f)
	}
	return out, rows.Err()
}

// Folder returns one attached folder.
func (s *Store) Folder(ctx context.Context, id string) (Folder, error) {
	var f Folder
	var created, identity int64
	err := s.db.QueryRowContext(ctx, `SELECT id, name, root_path, created_at, root_id FROM folders WHERE id = ?`, id).
		Scan(&f.ID, &f.Name, &f.RootPath, &created, &identity)
	if errors.Is(err, sql.ErrNoRows) {
		return Folder{}, ErrNotFound
	}
	if err != nil {
		return Folder{}, err
	}
	if identity != 0 {
		pathsafe.Pin(f.RootPath, uint64(identity))
	}
	f.CreatedAt = time.Unix(created, 0).UTC()
	return f, nil
}

const upsertPhoto = `
INSERT INTO photos(id, folder_id, rel_path, video_path, media, taken_at, width, height, size, mtime, dated, tagged)
VALUES(?, ?, ?, ?, ?,
  COALESCE((SELECT taken_at FROM photo_date WHERE photo_id = ?), ?), ?, ?, ?, ?,
  COALESCE((SELECT 1 FROM photo_date WHERE photo_id = ?), ?), ?)
ON CONFLICT(id) DO UPDATE SET
  rel_path = excluded.rel_path, video_path = excluded.video_path, media = excluded.media,
  taken_at = excluded.taken_at, width = excluded.width, height = excluded.height,
  size = excluded.size, mtime = excluded.mtime, dated = excluded.dated, tagged = excluded.tagged`

// saveInTx adds or updates items. Each goes in the folder that folderID names, or, when that is empty, in the one that
// the item itself says.
func saveInTx(ctx context.Context, tx *sql.Tx, folderID string, items []Photo) error {
	stmt, err := tx.PrepareContext(ctx, upsertPhoto)
	if err != nil {
		return err
	}
	defer stmt.Close()
	added, err := tx.PrepareContext(ctx, `INSERT OR IGNORE INTO photo_added(photo_id, added_at) VALUES(?, ?)`)
	if err != nil {
		return err
	}
	defer added.Close()
	now := time.Now().Unix()
	for _, p := range items {
		var video any
		if p.VideoPath != "" {
			video = p.VideoPath
		}
		fid := folderID
		if fid == "" {
			fid = p.FolderID
		}
		if _, err := stmt.ExecContext(ctx, p.ID, fid, p.RelPath, video, p.Media, p.ID, p.TakenAt.Unix(), p.Width, p.Height, p.Size, p.ModTime.Unix(), p.ID, p.Dated, p.KeywordsRead); err != nil {
			return err
		}
		if _, err := added.ExecContext(ctx, p.ID, now); err != nil {
			return err
		}
		// An item that is saved again without its file having been read keeps the tags it has.
		if p.KeywordsRead && p.Keywords != keptKeywords {
			if err := setTags(ctx, tx, p.ID, strings.Split(p.Keywords, "\n")); err != nil {
				return err
			}
		}
	}
	return nil
}

// removeOtherInTx removes the items of a folder that keep does not say yes to. It returns how many it removed.
func removeOtherInTx(ctx context.Context, tx *sql.Tx, folderID string, keep func(id string) bool) (int, error) {
	rows, err := tx.QueryContext(ctx, `SELECT id FROM photos WHERE folder_id = ?`, folderID)
	if err != nil {
		return 0, err
	}
	var stale []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			rows.Close()
			return 0, err
		}
		if !keep(id) {
			stale = append(stale, id)
		}
	}
	if err := rows.Err(); err != nil {
		rows.Close()
		return 0, err
	}
	rows.Close()
	for _, id := range stale {
		if _, err := tx.ExecContext(ctx, `DELETE FROM photos WHERE id = ?`, id); err != nil {
			return 0, err
		}
	}
	return len(stale), nil
}

// SavePhotos adds new items and updates changed ones, in one transaction, and removes nothing. A scan hands over what
// it finds a few items at a time, so that photos can be listed while a big folder is still being read.
func (s *Store) SavePhotos(ctx context.Context, items []Photo) error {
	if len(items) == 0 {
		return nil
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if err := saveInTx(ctx, tx, "", items); err != nil {
		return err
	}
	return tx.Commit()
}

// RemoveOtherPhotos removes the items of a folder whose ids are not in keep: the files that are no longer there. It
// returns how many it removed. A scan calls it when it has read the whole folder, and not before.
func (s *Store) RemoveOtherPhotos(ctx context.Context, folderID string, keep map[string]struct{}) (int, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	n, err := removeOtherInTx(ctx, tx, folderID, func(id string) bool { _, ok := keep[id]; return ok })
	if err != nil {
		return 0, err
	}
	return n, tx.Commit()
}

// ReplaceFolderPhotos makes the index of a folder match items: new items are added, changed ones updated and
// items that are no longer on disk are removed, all in one transaction.
func (s *Store) ReplaceFolderPhotos(ctx context.Context, folderID string, items []Photo) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if err := saveInTx(ctx, tx, folderID, items); err != nil {
		return err
	}
	keep := make(map[string]bool, len(items))
	for _, p := range items {
		keep[p.ID] = true
	}
	if _, err := removeOtherInTx(ctx, tx, folderID, func(id string) bool { return keep[id] }); err != nil {
		return err
	}
	return tx.Commit()
}

const photoColumns = `id, folder_id, rel_path, video_path, media, taken_at, width, height, size, mtime, dated, tagged`

func scanPhoto(sc interface{ Scan(...any) error }) (Photo, error) {
	var p Photo
	var video sql.NullString
	var taken, mtime int64
	if err := sc.Scan(&p.ID, &p.FolderID, &p.RelPath, &video, &p.Media, &taken, &p.Width, &p.Height, &p.Size, &mtime, &p.Dated, &p.KeywordsRead); err != nil {
		return Photo{}, err
	}
	p.VideoPath = video.String
	p.TakenAt = time.Unix(taken, 0).UTC()
	p.ModTime = time.Unix(mtime, 0).UTC()
	return p, nil
}

// PhotoByID returns one photo.
func (s *Store) PhotoByID(ctx context.Context, id string) (Photo, error) {
	p, err := scanPhoto(s.db.QueryRowContext(ctx, `SELECT `+photoColumns+` FROM photos WHERE id = ?`, id))
	if errors.Is(err, sql.ErrNoRows) {
		return Photo{}, ErrNotFound
	}
	return p, err
}

// ListPhotos returns one page of photos, newest first, and the cursor of the next page ("" at the end).
func (s *Store) ListPhotos(ctx context.Context, q Query) ([]Photo, string, error) {
	if len(q.FolderIDs) == 0 {
		return nil, "", nil
	}
	limit := q.Limit
	if limit <= 0 || limit > 500 {
		limit = 100
	}
	where := []string{"folder_id IN (" + strings.TrimSuffix(strings.Repeat("?,", len(q.FolderIDs)), ",") + ")"}
	args := make([]any, 0, len(q.FolderIDs)+8)
	for _, id := range q.FolderIDs {
		args = append(args, id)
	}
	if q.Media != "" {
		where = append(where, "media = ?")
		args = append(args, q.Media)
	}
	if !q.From.IsZero() {
		where = append(where, "taken_at >= ?")
		args = append(args, q.From.Unix())
	}
	if !q.To.IsZero() {
		where = append(where, "taken_at < ?")
		args = append(args, q.To.Unix())
	}
	if q.InAlbum {
		// The folder a photo lies in, written as the index photos_dir has it.
		where = append(where, "rtrim(rel_path, replace(rel_path, '/', '')) = ?")
		args = append(args, q.Album+"/")
	}
	if q.FavoriteOf != "" {
		where = append(where, "photos.id IN (SELECT photo_id FROM photo_favorite WHERE user_id = ?)")
		args = append(args, q.FavoriteOf)
	}
	if q.Day != "" {
		where = append(where, "strftime('%m-%d', taken_at, 'unixepoch') = ?")
		args = append(args, q.Day)
	}
	if q.Tag != "" {
		where = append(where, "photos.id IN (SELECT photo_id FROM photo_tags WHERE tag = ?)")
		args = append(args, q.Tag)
	}
	from := "photos"
	if q.InAlbum {
		// Without being told, SQLite goes through every photo of the folder, which takes seconds for an empty album.
		from += " INDEXED BY photos_dir"
	}
	if q.Country != "" || q.NoPlace || q.Area != nil || q.OwnPlace != nil {
		from += " LEFT JOIN photo_place ON photo_place.photo_id = photos.id"
		if q.Area != nil {
			where = append(where, "photo_place.lat BETWEEN ? AND ? AND photo_place.lon BETWEEN ? AND ?")
			args = append(args, q.Area.South, q.Area.North, q.Area.West, q.Area.East)
		}
		if q.OwnPlace != nil {
			cond, more := q.OwnPlace.within()
			where = append(where, cond)
			args = append(args, more...)
		}
		if q.NoPlace {
			where = append(where, "photo_place.country IS NULL")
		} else if q.Country != "" {
			where = append(where, "photo_place.country = ?")
			args = append(args, q.Country)
			if q.Place != "" {
				where = append(where, "photo_place.place = ?")
				args = append(args, q.Place)
			}
		}
	}
	if q.Cursor != "" {
		at, id, err := decodeCursor(q.Cursor)
		if err != nil {
			return nil, "", err
		}
		where = append(where, "(taken_at < ? OR (taken_at = ? AND id < ?))")
		args = append(args, at, at, id)
	}
	hidden, hiddenArgs := visibility.Clause(ctx, "photos.id")
	args = append(append(args, hiddenArgs...), limit+1)

	rows, err := s.db.QueryContext(ctx,
		`SELECT `+photoColumns+` FROM `+from+` WHERE `+strings.Join(where, " AND ")+hidden+` ORDER BY taken_at DESC, id DESC LIMIT ?`, args...)
	if err != nil {
		return nil, "", err
	}
	defer rows.Close()
	var out []Photo
	for rows.Next() {
		p, err := scanPhoto(rows)
		if err != nil {
			return nil, "", err
		}
		out = append(out, p)
	}
	if err := rows.Err(); err != nil {
		return nil, "", err
	}
	next := ""
	if len(out) > limit {
		out = out[:limit]
		last := out[len(out)-1]
		next = encodeCursor(last.TakenAt.Unix(), last.ID)
	}
	return out, next, nil
}

func encodeCursor(takenAt int64, id string) string {
	return base64.RawURLEncoding.EncodeToString([]byte(strconv.FormatInt(takenAt, 10) + "|" + id))
}

// ErrBadCursor is returned for a cursor that this server did not hand out.
var ErrBadCursor = errors.New("bad cursor")

func decodeCursor(c string) (int64, string, error) {
	raw, err := base64.RawURLEncoding.DecodeString(c)
	if err != nil {
		return 0, "", ErrBadCursor
	}
	at, id, ok := strings.Cut(string(raw), "|")
	if !ok || id == "" {
		return 0, "", ErrBadCursor
	}
	n, err := strconv.ParseInt(at, 10, 64)
	if err != nil {
		return 0, "", ErrBadCursor
	}
	return n, id, nil
}

// CountPhotos tells how many items of a folder are in the index.
func (s *Store) CountPhotos(ctx context.Context, folderID string) (int, error) {
	var n int
	err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM photos WHERE folder_id = ?`, folderID).Scan(&n)
	return n, err
}

// migrateDated adds the column "dated" to an index from before it. The scanner reads every file again after that.
func migrateDated(db *sql.DB) error {
	var n int
	if err := db.QueryRow(`SELECT COUNT(*) FROM pragma_table_info('photos') WHERE name = 'dated'`).Scan(&n); err != nil {
		return err
	}
	if n > 0 {
		return nil
	}
	_, err := db.Exec(`ALTER TABLE photos ADD COLUMN dated INTEGER NOT NULL DEFAULT 0`)
	return err
}

// migrateRecycledTaken adds the column "taken_at" to a recycle bin table from before it.
func migrateRecycledTaken(db *sql.DB) error {
	var n int
	if err := db.QueryRow(`SELECT COUNT(*) FROM pragma_table_info('recycled') WHERE name = 'taken_at'`).Scan(&n); err != nil {
		return err
	}
	if n > 0 {
		return nil
	}
	_, err := db.Exec(`ALTER TABLE recycled ADD COLUMN taken_at INTEGER NOT NULL DEFAULT 0`)
	return err
}

// RenamePhoto notes that the files of a photo have new names. The photo keeps its id.
func (s *Store) RenamePhoto(ctx context.Context, id, relPath, videoPath string) error {
	var video any
	if videoPath != "" {
		video = videoPath
	}
	_, err := s.db.ExecContext(ctx, `UPDATE photos SET rel_path = ?, video_path = ? WHERE id = ?`, relPath, video, id)
	return err
}

// DeletePhoto takes one item out of the index. The files are not touched.
func (s *Store) DeletePhoto(ctx context.Context, id string) error {
	_, err := s.db.ExecContext(ctx, `DELETE FROM photos WHERE id = ?`, id)
	return err
}

// Dirs returns the sub-folders of an attached folder that the index has items in, slash-separated and relative to it.
func (s *Store) Dirs(ctx context.Context, folderID string) ([]string, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT DISTINCT `+visibility.DirSQL+` FROM photos WHERE folder_id = ?`, folderID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []string
	for rows.Next() {
		var d string
		if err := rows.Scan(&d); err != nil {
			return nil, err
		}
		if d != "" {
			out = append(out, strings.TrimSuffix(d, "/"))
		}
	}
	return out, rows.Err()
}

// PinFolder notes which folder on disk an attached folder is, when that is not known yet (a folder that was attached by
// an earlier version). It says whether it was known already.
func (s *Store) PinFolder(ctx context.Context, f Folder) (bool, error) {
	var have int64
	if err := s.db.QueryRowContext(ctx, `SELECT root_id FROM folders WHERE id = ?`, f.ID).Scan(&have); err != nil {
		return false, err
	}
	if have != 0 {
		return true, nil
	}
	identity := pathsafe.Identity(f.RootPath)
	if _, err := s.db.ExecContext(ctx, `UPDATE folders SET root_id = ? WHERE id = ?`, int64(identity), f.ID); err != nil {
		return false, err
	}
	pathsafe.Pin(f.RootPath, identity)
	return false, nil
}

// migrateRootID adds the column "root_id" to an index from before it.
func migrateRootID(db *sql.DB) error {
	var n int
	if err := db.QueryRow(`SELECT COUNT(*) FROM pragma_table_info('folders') WHERE name = 'root_id'`).Scan(&n); err != nil {
		return err
	}
	if n > 0 {
		return nil
	}
	_, err := db.Exec(`ALTER TABLE folders ADD COLUMN root_id INTEGER NOT NULL DEFAULT 0`)
	return err
}

// What PhotoPack itself knows about a photo. The tables have no foreign key to the photos: a photo that is missing from
// the index for a while (a folder that could not be read) still has all of it when it is back.
const stateSchema = `
CREATE TABLE IF NOT EXISTS photo_favorite(photo_id TEXT NOT NULL, user_id TEXT NOT NULL, PRIMARY KEY(photo_id, user_id));
CREATE TABLE IF NOT EXISTS photo_uploader(photo_id TEXT NOT NULL, user_id TEXT NOT NULL, PRIMARY KEY(photo_id, user_id));
-- The date that a person gave a photo, in place of what its file says (the file is not touched).
CREATE TABLE IF NOT EXISTS photo_date(photo_id TEXT PRIMARY KEY, taken_at INTEGER NOT NULL);
-- The photos whose files PhotoPack has written tags into.
CREATE TABLE IF NOT EXISTS photo_edited(photo_id TEXT PRIMARY KEY);
-- The text that a person wrote for a photo (the file is not touched).
CREATE TABLE IF NOT EXISTS photo_caption(photo_id TEXT PRIMARY KEY, caption TEXT NOT NULL);
-- The PhotoPack folder that a user chose the place of.
CREATE TABLE IF NOT EXISTS user_folder(user_id TEXT PRIMARY KEY, folder_id TEXT NOT NULL);
`

// stateTables are the tables of stateSchema, and photo_added.
var stateTables = []string{"photo_added", "photo_favorite", "photo_uploader", "photo_date", "photo_edited", "photo_caption"}

// migrateState makes the tables of stateSchema and photo_added, which says when a photo was first indexed. The photos of
// an index from before it get the time their file was last changed, or else when they were taken.
func migrateState(db *sql.DB) error {
	if _, err := db.Exec(stateSchema); err != nil {
		return err
	}
	var n int
	if err := db.QueryRow(`SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'photo_added'`).Scan(&n); err != nil {
		return err
	}
	if n > 0 {
		return nil
	}
	tx, err := db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.Exec(`CREATE TABLE photo_added(photo_id TEXT PRIMARY KEY, added_at INTEGER NOT NULL)`); err != nil {
		return err
	}
	if _, err := tx.Exec(`INSERT INTO photo_added(photo_id, added_at) SELECT id, CASE WHEN mtime > 0 THEN mtime ELSE taken_at END FROM photos`); err != nil {
		return err
	}
	return tx.Commit()
}

// Flags is what PhotoPack knows about a photo, as one user sees it.
type Flags struct {
	AddedAt                    time.Time // when it was first indexed
	Favorite, Edited, Uploaded bool      // Favorite and Uploaded are the user's own
}

// FlagsOf returns the flags of the named photos, by photo id.
func (s *Store) FlagsOf(ctx context.Context, userID string, ids []string) (map[string]Flags, error) {
	out := make(map[string]Flags, len(ids))
	for start := 0; start < len(ids); start += sqlBatch {
		part := ids[start:min(start+sqlBatch, len(ids))]
		args := []any{userID, userID}
		for _, id := range part {
			args = append(args, id)
		}
		rows, err := s.db.QueryContext(ctx, `SELECT p.id, COALESCE(a.added_at, NULLIF(p.mtime, 0), p.taken_at),
  EXISTS(SELECT 1 FROM photo_favorite f WHERE f.photo_id = p.id AND f.user_id = ?),
  EXISTS(SELECT 1 FROM geotag_override o WHERE o.photo_id = p.id)
    OR EXISTS(SELECT 1 FROM photo_date d WHERE d.photo_id = p.id)
    OR EXISTS(SELECT 1 FROM photo_edited e WHERE e.photo_id = p.id),
  EXISTS(SELECT 1 FROM photo_uploader u WHERE u.photo_id = p.id AND u.user_id = ?)
FROM photos p LEFT JOIN photo_added a ON a.photo_id = p.id WHERE p.id IN (`+placeholders(len(part))+`)`, args...)
		if err != nil {
			return nil, err
		}
		for rows.Next() {
			var id string
			var added int64
			var f Flags
			if err := rows.Scan(&id, &added, &f.Favorite, &f.Edited, &f.Uploaded); err != nil {
				rows.Close()
				return nil, err
			}
			f.AddedAt = time.Unix(added, 0).UTC()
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

// setMark adds or removes the row of a photo and a user in a table of marks.
func (s *Store) setMark(ctx context.Context, table, photoID, userID string, on bool) error {
	query := `DELETE FROM ` + table + ` WHERE photo_id = ? AND user_id = ?`
	if on {
		query = `INSERT OR IGNORE INTO ` + table + `(photo_id, user_id) VALUES(?, ?)`
	}
	_, err := s.db.ExecContext(ctx, query, photoID, userID)
	return err
}

// SetFavorite marks or unmarks a photo as a favorite of the user.
func (s *Store) SetFavorite(ctx context.Context, photoID, userID string, on bool) error {
	return s.setMark(ctx, "photo_favorite", photoID, userID, on)
}

// SetUploaded notes that the user uploaded the photo.
func (s *Store) SetUploaded(ctx context.Context, photoID, userID string) error {
	return s.setMark(ctx, "photo_uploader", photoID, userID, true)
}

// SetEdited notes that PhotoPack has written into the file of the photo.
func (s *Store) SetEdited(ctx context.Context, photoID string) error {
	_, err := s.db.ExecContext(ctx, `INSERT OR IGNORE INTO photo_edited(photo_id) VALUES(?)`, photoID)
	return err
}

// GivenDate is the date that a person gave a photo. A photo that PhotoPack has written a new picture for has the date of
// the old one stored, which nobody chose, so it has none here.
func (s *Store) GivenDate(ctx context.Context, photoID string) (time.Time, bool) {
	var at int64
	if err := s.db.QueryRowContext(ctx, `SELECT taken_at FROM photo_date WHERE photo_id = ?
AND NOT EXISTS (SELECT 1 FROM photo_edited WHERE photo_id = ?)`, photoID, photoID).Scan(&at); err != nil {
		return time.Time{}, false
	}
	return time.Unix(at, 0).UTC(), true
}

// SetTakenAt gives a photo a date, which it keeps when its file is read again.
func (s *Store) SetTakenAt(ctx context.Context, photoID string, at time.Time) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.ExecContext(ctx, `INSERT INTO photo_date(photo_id, taken_at) VALUES(?, ?)
ON CONFLICT(photo_id) DO UPDATE SET taken_at = excluded.taken_at`, photoID, at.Unix()); err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `UPDATE photos SET taken_at = ?, dated = 1 WHERE id = ?`, at.Unix(), photoID); err != nil {
		return err
	}
	return tx.Commit()
}

// CopyPhotoState gives the copy of a photo, which is in the index, the date and the place of the original.
func (s *Store) CopyPhotoState(ctx context.Context, fromID, toID string) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	for _, q := range []string{
		`INSERT OR REPLACE INTO photo_date(photo_id, taken_at) SELECT ?, taken_at FROM photo_date WHERE photo_id = ?`,
		`INSERT OR REPLACE INTO photo_edited(photo_id) SELECT ? FROM photo_edited WHERE photo_id = ?`,
		`INSERT OR REPLACE INTO photo_caption(photo_id, caption) SELECT ?, caption FROM photo_caption WHERE photo_id = ?`,
		`INSERT OR REPLACE INTO photo_geo(photo_id, lat, lon, country, place, geo_version)
SELECT ?, lat, lon, country, place, geo_version FROM photo_geo WHERE photo_id = ?`,
		`INSERT OR REPLACE INTO geotag_override(photo_id, kind, country, place, lat, lon, batch_id, user_id, set_at)
SELECT ?, kind, country, place, lat, lon, batch_id, user_id, set_at FROM geotag_override WHERE photo_id = ?`,
	} {
		if _, err := tx.ExecContext(ctx, q, toID, fromID); err != nil {
			return err
		}
	}
	if _, err := tx.ExecContext(ctx, `UPDATE photos SET taken_at = COALESCE((SELECT taken_at FROM photo_date WHERE photo_id = ?), taken_at) WHERE id = ?`, toID, toID); err != nil {
		return err
	}
	return tx.Commit()
}

// ForgetPhoto takes a deleted photo out of the index, with what PhotoPack knew about it, so that another file that gets
// its name later does not inherit it.
func (s *Store) ForgetPhoto(ctx context.Context, id string) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	for _, table := range append([]string{"geotag_override"}, stateTables...) {
		if _, err := tx.ExecContext(ctx, `DELETE FROM `+table+` WHERE photo_id = ?`, id); err != nil {
			return err
		}
	}
	if _, err := tx.ExecContext(ctx, `DELETE FROM photo_fingerprint WHERE photo_id = ?`, id); err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `DELETE FROM duplicate_ignore WHERE a = ? OR b = ?`, id, id); err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `DELETE FROM photos WHERE id = ?`, id); err != nil {
		return err
	}
	return tx.Commit()
}

// Recycled is a file that a user deleted through PhotoPack. Size and MTime tell it from another file that later lands at
// the same place in the recycle bin.
type Recycled struct {
	FolderID, RelPath, VideoPath, UserID string
	Size, MTime                          int64
	DeletedAt                            time.Time
	TakenAt                              int64  // when the picture was taken; 0 when not known
	Run                                  string // the deletion it was part of, as in the log of the user
}

// SaveRecycled remembers who deleted a file. A later deletion from the same place takes over.
func (s *Store) SaveRecycled(ctx context.Context, r Recycled) error {
	_, err := s.db.ExecContext(ctx, `INSERT OR REPLACE INTO recycled(folder_id, rel_path, video_path, user_id, size, mtime, deleted_at, taken_at, run_id)
VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)`, r.FolderID, r.RelPath, r.VideoPath, r.UserID, r.Size, r.MTime, r.DeletedAt.Unix(), r.TakenAt, r.Run)
	return err
}

// RecycledBy returns what the user has deleted, newest first.
func (s *Store) RecycledBy(ctx context.Context, userID string) ([]Recycled, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT folder_id, rel_path, video_path, size, mtime, deleted_at, taken_at, run_id FROM recycled
WHERE user_id = ? ORDER BY deleted_at DESC, rel_path`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Recycled
	for rows.Next() {
		r := Recycled{UserID: userID}
		var at int64
		if err := rows.Scan(&r.FolderID, &r.RelPath, &r.VideoPath, &r.Size, &r.MTime, &at, &r.TakenAt, &r.Run); err != nil {
			return nil, err
		}
		r.DeletedAt = time.Unix(at, 0)
		out = append(out, r)
	}
	return out, rows.Err()
}

// RecycleRules are what a user has chosen for the emptying of what that user deleted. 0 is off; a user without a row has
// chosen nothing.
type RecycleRules struct {
	Days      int `json:"older_than_days"`
	Gigabytes int `json:"max_gigabytes"`
	Photos    int `json:"max_photos"`
}

// On says whether any rule is on.
func (r RecycleRules) On() bool { return r.Days > 0 || r.Gigabytes > 0 || r.Photos > 0 }

// RecycleRulesOf returns the rules of the user.
func (s *Store) RecycleRulesOf(ctx context.Context, userID string) (RecycleRules, error) {
	var r RecycleRules
	err := s.db.QueryRowContext(ctx, `SELECT max_days, max_gigabytes, max_photos FROM recycle_rules WHERE user_id = ?`, userID).
		Scan(&r.Days, &r.Gigabytes, &r.Photos)
	if errors.Is(err, sql.ErrNoRows) {
		return RecycleRules{}, nil
	}
	return r, err
}

// SaveRecycleRules keeps the rules of the user; with every rule off nothing is kept.
func (s *Store) SaveRecycleRules(ctx context.Context, userID string, r RecycleRules) error {
	if !r.On() {
		_, err := s.db.ExecContext(ctx, `DELETE FROM recycle_rules WHERE user_id = ?`, userID)
		return err
	}
	_, err := s.db.ExecContext(ctx, `INSERT OR REPLACE INTO recycle_rules(user_id, max_days, max_gigabytes, max_photos) VALUES(?, ?, ?, ?)`,
		userID, r.Days, r.Gigabytes, r.Photos)
	return err
}

// AllRecycleRules returns the rules of every user who has turned one on.
func (s *Store) AllRecycleRules(ctx context.Context) (map[string]RecycleRules, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT user_id, max_days, max_gigabytes, max_photos FROM recycle_rules`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]RecycleRules{}
	for rows.Next() {
		var id string
		var r RecycleRules
		if err := rows.Scan(&id, &r.Days, &r.Gigabytes, &r.Photos); err != nil {
			return nil, err
		}
		out[id] = r
	}
	return out, rows.Err()
}

// ForgetRecycled drops the memory of a deletion, when the file is out of the recycle bin again.
func (s *Store) ForgetRecycled(ctx context.Context, folderID, relPath string) error {
	_, err := s.db.ExecContext(ctx, `DELETE FROM recycled WHERE folder_id = ? AND rel_path = ?`, folderID, relPath)
	return err
}

// UserFolder is the id of the folder that the user chose, "" when the user has not chosen one.
func (s *Store) UserFolder(ctx context.Context, userID string) (string, error) {
	var id string
	err := s.db.QueryRowContext(ctx, `SELECT folder_id FROM user_folder WHERE user_id = ?`, userID).Scan(&id)
	if errors.Is(err, sql.ErrNoRows) {
		return "", nil
	}
	return id, err
}

// SetUserFolder remembers the folder that the user chose.
func (s *Store) SetUserFolder(ctx context.Context, userID, folderID string) error {
	_, err := s.db.ExecContext(ctx, `INSERT OR REPLACE INTO user_folder(user_id, folder_id) VALUES(?, ?)`, userID, folderID)
	return err
}
