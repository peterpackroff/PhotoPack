package store

import (
	"context"
	"database/sql"
)

// The folders that users want to be told about, and the phones and browsers that are told. Made by the users: nothing
// here can be made again from the folders, so an update must never drop these tables.
const notifySchema = `
CREATE TABLE IF NOT EXISTS notify_folder(
  user_id TEXT NOT NULL,
  folder_id TEXT NOT NULL REFERENCES folders(id) ON DELETE CASCADE,
  path TEXT NOT NULL,
  PRIMARY KEY(user_id, folder_id, path)
);
CREATE TABLE IF NOT EXISTS notify_hidden(
  user_id TEXT NOT NULL,
  folder_id TEXT NOT NULL REFERENCES folders(id) ON DELETE CASCADE,
  dir TEXT NOT NULL,
  PRIMARY KEY(user_id, folder_id, dir)
);
CREATE TABLE IF NOT EXISTS notify_device(
  token TEXT PRIMARY KEY,
  user_id TEXT NOT NULL,
  kind TEXT NOT NULL,
  p256dh TEXT NOT NULL DEFAULT '',
  auth TEXT NOT NULL DEFAULT '',
  sandbox INTEGER NOT NULL DEFAULT 0,
  lang TEXT NOT NULL DEFAULT ''
);
`

// NotifyFolder is a folder (path "" is the attached folder itself) that a user wants to be told about, with what is in
// the folders below it.
type NotifyFolder struct {
	UserID   string `json:"-"`
	FolderID string `json:"folder_id"`
	Path     string `json:"path"`
}

// NotifyDevice is a phone or a browser of a user.
type NotifyDevice struct {
	Token, UserID, Kind, P256dh, Auth, Lang string
	Sandbox                                 bool
}

// NotifyFolders lists the choices of a user, or of everybody when userID is "".
func (s *Store) NotifyFolders(ctx context.Context, userID string) ([]NotifyFolder, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT user_id, folder_id, path FROM notify_folder WHERE ? IN ('', user_id) ORDER BY user_id, folder_id, path`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []NotifyFolder{}
	for rows.Next() {
		var f NotifyFolder
		if err := rows.Scan(&f.UserID, &f.FolderID, &f.Path); err != nil {
			return nil, err
		}
		out = append(out, f)
	}
	return out, rows.Err()
}

// SetNotifyFolders replaces the choices of a user, and the sub-folders (by folder id) that the user may not read.
func (s *Store) SetNotifyFolders(ctx context.Context, userID string, choices []NotifyFolder, hidden map[string][]string) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()
	for _, table := range []string{"notify_folder", "notify_hidden"} {
		if _, err := tx.ExecContext(ctx, `DELETE FROM `+table+` WHERE user_id = ?`, userID); err != nil {
			return err
		}
	}
	for _, f := range choices {
		if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO notify_folder(user_id, folder_id, path) VALUES(?,?,?)`, userID, f.FolderID, f.Path); err != nil {
			return err
		}
	}
	for folder, dirs := range hidden {
		for _, dir := range dirs {
			if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO notify_hidden(user_id, folder_id, dir) VALUES(?,?,?)`, userID, folder, dir); err != nil {
				return err
			}
		}
	}
	return tx.Commit()
}

// NotifyHidden says whether the user may not read the sub-folder dir of the folder.
func (s *Store) NotifyHidden(ctx context.Context, userID, folderID, dir string) (bool, error) {
	var n int
	err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM notify_hidden WHERE user_id = ? AND folder_id = ? AND dir = ?`, userID, folderID, dir).Scan(&n)
	return n > 0, err
}

// SaveNotifyDevice adds a device, or gives it to the user who is now logged in on it.
func (s *Store) SaveNotifyDevice(ctx context.Context, d NotifyDevice) error {
	_, err := s.db.ExecContext(ctx, `INSERT INTO notify_device(token, user_id, kind, p256dh, auth, sandbox, lang) VALUES(?,?,?,?,?,?,?)
ON CONFLICT(token) DO UPDATE SET user_id=excluded.user_id, kind=excluded.kind, p256dh=excluded.p256dh, auth=excluded.auth, sandbox=excluded.sandbox, lang=excluded.lang`,
		d.Token, d.UserID, d.Kind, d.P256dh, d.Auth, d.Sandbox, d.Lang)
	return err
}

// DeleteNotifyDevice removes a device; userID "" removes it whoever it belongs to.
func (s *Store) DeleteNotifyDevice(ctx context.Context, userID, token string) error {
	_, err := s.db.ExecContext(ctx, `DELETE FROM notify_device WHERE token = ? AND ? IN ('', user_id)`, token, userID)
	return err
}

// NotifyDevices lists the devices of a user.
func (s *Store) NotifyDevices(ctx context.Context, userID string) ([]NotifyDevice, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT token, user_id, kind, p256dh, auth, sandbox, lang FROM notify_device WHERE user_id = ?`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []NotifyDevice
	for rows.Next() {
		var d NotifyDevice
		if err := rows.Scan(&d.Token, &d.UserID, &d.Kind, &d.P256dh, &d.Auth, &d.Sandbox, &d.Lang); err != nil {
			return nil, err
		}
		out = append(out, d)
	}
	return out, rows.Err()
}

// UploadedBy says whether the user uploaded the photo.
func (s *Store) UploadedBy(ctx context.Context, photoID, userID string) (bool, error) {
	var one int
	err := s.db.QueryRowContext(ctx, `SELECT 1 FROM photo_uploader WHERE photo_id = ? AND user_id = ?`, photoID, userID).Scan(&one)
	if err == sql.ErrNoRows {
		return false, nil
	}
	return err == nil, err
}
