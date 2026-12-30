package store

import (
	"context"
	"database/sql"
	"errors"
	"path"
	"strings"
	"time"
)

// Shared albums (requirements R74 and R75): an attached folder that belongs to a DSM group. Every photo that is put into one
// is noted in team_share_log, which is never cleared: it is the history that says whose each copy is and where it came from.
const teamSchema = `
CREATE TABLE IF NOT EXISTS team_album(
  group_name TEXT PRIMARY KEY COLLATE NOCASE,
  folder_id TEXT NOT NULL UNIQUE,
  name TEXT NOT NULL,
  can_edit INTEGER NOT NULL DEFAULT 0,
  can_mkdir INTEGER NOT NULL DEFAULT 0,
  can_read INTEGER NOT NULL DEFAULT 1,
  can_upload INTEGER NOT NULL DEFAULT 1,
  can_link INTEGER NOT NULL DEFAULT 1
);
CREATE TABLE IF NOT EXISTS team_rule(
  group_name TEXT NOT NULL COLLATE NOCASE,
  user_id TEXT NOT NULL,
  guest INTEGER NOT NULL,
  can_read INTEGER NOT NULL,
  can_upload INTEGER NOT NULL,
  can_edit INTEGER NOT NULL,
  can_mkdir INTEGER NOT NULL,
  can_link INTEGER NOT NULL,
  admin INTEGER NOT NULL,
  PRIMARY KEY(group_name, user_id, guest)
);
CREATE TABLE IF NOT EXISTS team_share_log(
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  owner_id TEXT NOT NULL,
  owner_name TEXT NOT NULL,
  source_id TEXT NOT NULL,
  copy_id TEXT NOT NULL,
  folder_id TEXT NOT NULL,
  rel_path TEXT NOT NULL,
  size INTEGER NOT NULL,
  sha256 TEXT NOT NULL,
  shared_at INTEGER NOT NULL,
  revoked_at INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS team_log_source ON team_share_log(source_id);
CREATE INDEX IF NOT EXISTS team_log_copy ON team_share_log(copy_id);
CREATE TABLE IF NOT EXISTS team_auto(user_id TEXT PRIMARY KEY, enabled INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS team_auto_dest(user_id TEXT NOT NULL, group_name TEXT NOT NULL COLLATE NOCASE, path TEXT NOT NULL, PRIMARY KEY(user_id, group_name));
`

// TeamRights is what somebody may do in a shared album, or in a folder of their own.
type TeamRights struct {
	CanRead   bool `json:"can_read"`
	CanUpload bool `json:"can_upload"`
	CanEdit   bool `json:"can_edit"`  // rename the album, and change tags, names and places of its photos
	CanMkdir  bool `json:"can_mkdir"` // make folders in it
	CanLink   bool `json:"can_link"`  // make links that anyone can open
}

// AllTeamRights is every right.
var AllTeamRights = TeamRights{CanRead: true, CanUpload: true, CanEdit: true, CanMkdir: true, CanLink: true}

// TeamAlbum is the shared album of a DSM group. The rights are those of a member who has none of their own.
type TeamAlbum struct {
	Group    string
	FolderID string
	Name     string // what the apps call it; the shared folder keeps its own name
	TeamRights
}

// TeamRule is what an administrator has chosen for one person in a shared album: a member of the group, or a guest, whom
// a member has invited to see it.
type TeamRule struct {
	Group, UserID string
	Guest         bool
	TeamRights
	Admin bool // may do everything in this album, also delete what others have put there
}

// TeamShare is one line of the history of shared photos.
type TeamShare struct {
	ID                 int64
	OwnerID, OwnerName string // empty for a file that was put there outside PhotoPack
	SourceID, CopyID   string // SourceID is empty for a photo that was sent straight into the album
	FolderID, RelPath  string
	Size               int64
	SHA256             string
	SharedAt           time.Time
	RevokedAt          time.Time // zero while it is shared
}

// TeamAlbums lists the shared albums by group.
func (s *Store) TeamAlbums(ctx context.Context) ([]TeamAlbum, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT group_name, folder_id, name, can_read, can_upload, can_edit, can_mkdir, can_link FROM team_album ORDER BY name COLLATE NOCASE`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []TeamAlbum
	for rows.Next() {
		var a TeamAlbum
		if err := rows.Scan(&a.Group, &a.FolderID, &a.Name, &a.CanRead, &a.CanUpload, &a.CanEdit, &a.CanMkdir, &a.CanLink); err != nil {
			return nil, err
		}
		out = append(out, a)
	}
	return out, rows.Err()
}

// SaveTeamAlbum makes or changes the shared album of a group.
func (s *Store) SaveTeamAlbum(ctx context.Context, a TeamAlbum) error {
	_, err := s.db.ExecContext(ctx, `INSERT INTO team_album(group_name, folder_id, name, can_read, can_upload, can_edit, can_mkdir, can_link) VALUES(?, ?, ?, ?, ?, ?, ?, ?)
		ON CONFLICT(group_name) DO UPDATE SET folder_id = excluded.folder_id, name = excluded.name, can_read = excluded.can_read,
			can_upload = excluded.can_upload, can_edit = excluded.can_edit, can_mkdir = excluded.can_mkdir, can_link = excluded.can_link`,
		a.Group, a.FolderID, a.Name, a.CanRead, a.CanUpload, a.CanEdit, a.CanMkdir, a.CanLink)
	return err
}

// TeamRules lists what has been chosen for single people, in all the shared albums.
func (s *Store) TeamRules(ctx context.Context) ([]TeamRule, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT group_name, user_id, guest, can_read, can_upload, can_edit, can_mkdir, can_link, admin FROM team_rule ORDER BY group_name, user_id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []TeamRule
	for rows.Next() {
		var r TeamRule
		if err := rows.Scan(&r.Group, &r.UserID, &r.Guest, &r.CanRead, &r.CanUpload, &r.CanEdit, &r.CanMkdir, &r.CanLink, &r.Admin); err != nil {
			return nil, err
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

// SaveTeamRule saves what one person may do in a shared album.
func (s *Store) SaveTeamRule(ctx context.Context, r TeamRule) error {
	_, err := s.db.ExecContext(ctx, `INSERT OR REPLACE INTO team_rule(group_name, user_id, guest, can_read, can_upload, can_edit, can_mkdir, can_link, admin)
		VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)`, r.Group, r.UserID, r.Guest, r.CanRead, r.CanUpload, r.CanEdit, r.CanMkdir, r.CanLink, r.Admin)
	return err
}

// migrateTeam adds the later rights to albums that an earlier version made; what could be done in them stays.
func migrateTeam(db *sql.DB) error {
	for _, column := range []string{"can_read", "can_upload", "can_link"} {
		var n int
		if err := db.QueryRow(`SELECT COUNT(*) FROM pragma_table_info('team_album') WHERE name = ?`, column).Scan(&n); err != nil {
			return err
		}
		if n > 0 {
			continue
		}
		if _, err := db.Exec(`ALTER TABLE team_album ADD COLUMN ` + column + ` INTEGER NOT NULL DEFAULT 1`); err != nil {
			return err
		}
	}
	return nil
}

// DeleteTeamAlbum makes the folder of a group an ordinary folder again. No file and no line of the history is removed.
func (s *Store) DeleteTeamAlbum(ctx context.Context, group string) error {
	_, err := s.db.ExecContext(ctx, `DELETE FROM team_album WHERE group_name = ?`, group)
	return err
}

// AddTeamShare adds a line to the history.
func (s *Store) AddTeamShare(ctx context.Context, t TeamShare) error {
	_, err := s.db.ExecContext(ctx, `INSERT INTO team_share_log(owner_id, owner_name, source_id, copy_id, folder_id, rel_path, size, sha256, shared_at)
		VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)`, t.OwnerID, t.OwnerName, t.SourceID, t.CopyID, t.FolderID, t.RelPath, t.Size, t.SHA256, t.SharedAt.Unix())
	return err
}

func (s *Store) teamShares(ctx context.Context, where string, args ...any) ([]TeamShare, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, owner_id, owner_name, source_id, copy_id, folder_id, rel_path, size, sha256, shared_at, revoked_at
		FROM team_share_log WHERE `+where+` ORDER BY id`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []TeamShare
	for rows.Next() {
		var t TeamShare
		var shared, revoked int64
		if err := rows.Scan(&t.ID, &t.OwnerID, &t.OwnerName, &t.SourceID, &t.CopyID, &t.FolderID, &t.RelPath, &t.Size, &t.SHA256, &shared, &revoked); err != nil {
			return nil, err
		}
		t.SharedAt = time.Unix(shared, 0).UTC()
		if revoked != 0 {
			t.RevokedAt = time.Unix(revoked, 0).UTC()
		}
		out = append(out, t)
	}
	return out, rows.Err()
}

// TeamSharesOf returns the lines of photos that are still shared and name one of the ids, as the original or as the copy.
func (s *Store) TeamSharesOf(ctx context.Context, ids []string) ([]TeamShare, error) {
	if len(ids) == 0 {
		return nil, nil
	}
	marks := strings.TrimSuffix(strings.Repeat("?,", len(ids)), ",")
	args := make([]any, 0, 2*len(ids))
	for range 2 {
		for _, id := range ids {
			args = append(args, id)
		}
	}
	return s.teamShares(ctx, `revoked_at = 0 AND (source_id IN (`+marks+`) OR copy_id IN (`+marks+`))`, args...)
}

// TeamSharesIn returns the lines of a folder that are still shared.
func (s *Store) TeamSharesIn(ctx context.Context, folderID string) ([]TeamShare, error) {
	return s.teamShares(ctx, `revoked_at = 0 AND folder_id = ?`, folderID)
}

// SharedSources says which photos of a user are shared to a shared album now (for the reminder about photos that are not).
func (s *Store) SharedSources(ctx context.Context, userID string) (map[string]bool, error) {
	lines, err := s.teamShares(ctx, `revoked_at = 0 AND owner_id = ? AND source_id <> ''`, userID)
	if err != nil {
		return nil, err
	}
	out := make(map[string]bool, len(lines))
	for _, l := range lines {
		out[l.SourceID] = true
	}
	return out, nil
}

// MoveTeamShare notes where a copy is now: it has been renamed or moved.
func (s *Store) MoveTeamShare(ctx context.Context, line int64, copyID, relPath string) error {
	_, err := s.db.ExecContext(ctx, `UPDATE team_share_log SET copy_id = ?, rel_path = ? WHERE id = ?`, copyID, relPath, line)
	return err
}

// EndTeamShare notes that a photo is not shared any more. The line stays.
func (s *Store) EndTeamShare(ctx context.Context, line int64, at time.Time) error {
	_, err := s.db.ExecContext(ctx, `UPDATE team_share_log SET revoked_at = ? WHERE id = ?`, at.Unix(), line)
	return err
}

// PhotosOfFolder returns every photo of a folder, without what is hidden from a user.
func (s *Store) PhotosOfFolder(ctx context.Context, folderID string) ([]Photo, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id FROM photos WHERE folder_id = ? ORDER BY rel_path`, folderID)
	if err != nil {
		return nil, err
	}
	var ids []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			rows.Close()
			return nil, err
		}
		ids = append(ids, id)
	}
	rows.Close()
	out := make([]Photo, 0, len(ids))
	for _, id := range ids {
		p, err := s.PhotoByID(ctx, id)
		if errors.Is(err, ErrNotFound) {
			continue
		}
		if err != nil {
			return nil, err
		}
		out = append(out, p)
	}
	return out, nil
}

// TeamAuto is whether a user has new photos shared by themself, and to which folder of which group ("." is the album itself).
type TeamAuto struct {
	Enabled      bool
	Destinations map[string]string // group -> folder below the shared album
}

// TeamAutoOf returns the choice of a user; nothing is shared before the user has said so.
func (s *Store) TeamAutoOf(ctx context.Context, userID string) (TeamAuto, error) {
	a := TeamAuto{Destinations: map[string]string{}}
	err := s.db.QueryRowContext(ctx, `SELECT enabled FROM team_auto WHERE user_id = ?`, userID).Scan(&a.Enabled)
	if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return a, err
	}
	rows, err := s.db.QueryContext(ctx, `SELECT group_name, path FROM team_auto_dest WHERE user_id = ?`, userID)
	if err != nil {
		return a, err
	}
	defer rows.Close()
	for rows.Next() {
		var group, dir string
		if err := rows.Scan(&group, &dir); err != nil {
			return a, err
		}
		a.Destinations[group] = path.Clean(dir)
	}
	return a, rows.Err()
}

// SetTeamAuto saves the choice of a user: one folder for each group.
func (s *Store) SetTeamAuto(ctx context.Context, userID string, a TeamAuto) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.ExecContext(ctx, `INSERT INTO team_auto(user_id, enabled) VALUES(?, ?) ON CONFLICT(user_id) DO UPDATE SET enabled = excluded.enabled`, userID, a.Enabled); err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `DELETE FROM team_auto_dest WHERE user_id = ?`, userID); err != nil {
		return err
	}
	for group, dir := range a.Destinations {
		if _, err := tx.ExecContext(ctx, `INSERT INTO team_auto_dest(user_id, group_name, path) VALUES(?, ?, ?)`, userID, group, dir); err != nil {
			return err
		}
	}
	return tx.Commit()
}
