package store

import (
	"context"
	"database/sql"
	"errors"
)

// How and how often users are told, what waits for the next message, and the mail server. Made by the users and the
// administrator: an update must never drop these tables.
const messageSchema = `
CREATE TABLE IF NOT EXISTS notify_user(
  user_id TEXT PRIMARY KEY,
  folder_days INTEGER NOT NULL DEFAULT 0,
  unshared INTEGER NOT NULL DEFAULT 0,
  unshared_over INTEGER NOT NULL DEFAULT 75,
  unshared_days INTEGER NOT NULL DEFAULT 3,
  email_on INTEGER NOT NULL DEFAULT 0,
  email TEXT NOT NULL DEFAULT '',
  lang TEXT NOT NULL DEFAULT '',
  folder_sent INTEGER NOT NULL DEFAULT 0,
  unshared_since INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS notify_choice(
  user_id TEXT NOT NULL,
  kind TEXT NOT NULL,
  way TEXT NOT NULL,
  is_on INTEGER NOT NULL,
  PRIMARY KEY(user_id, kind, way)
);
CREATE TABLE IF NOT EXISTS notify_queue(
  user_id TEXT NOT NULL,
  folder_id TEXT NOT NULL,
  path TEXT NOT NULL,
  photo_id TEXT NOT NULL,
  PRIMARY KEY(user_id, folder_id, path, photo_id)
);
CREATE TABLE IF NOT EXISTS mail_setup(
  id INTEGER PRIMARY KEY CHECK (id = 1),
  host TEXT NOT NULL,
  port INTEGER NOT NULL,
  security TEXT NOT NULL,
  username TEXT NOT NULL,
  password TEXT NOT NULL,
  sender TEXT NOT NULL,
  ok INTEGER NOT NULL DEFAULT 0
);
`

// NotifySettings is how a user is told. Days of 0 means at once.
type NotifySettings struct {
	UserID       string
	FolderDays   int // of the chosen folders, one choice for all of them
	Unshared     bool
	UnsharedOver int // told when there are more new photos than this that are not shared
	UnsharedDays int
	Email        bool
	Address      string
	Lang         string
	// When the last message about folders was sent, and from when unshared photos are counted (Unix seconds).
	FolderSent    int64
	UnsharedSince int64
}

// NotifySettingsOf returns the settings of a user, or those of a user who has chosen nothing.
func (s *Store) NotifySettingsOf(ctx context.Context, userID string) (NotifySettings, error) {
	n := NotifySettings{UserID: userID, UnsharedOver: 75, UnsharedDays: 3}
	err := s.db.QueryRowContext(ctx, `SELECT folder_days, unshared, unshared_over, unshared_days, email_on, email, lang, folder_sent, unshared_since FROM notify_user WHERE user_id = ?`, userID).
		Scan(&n.FolderDays, &n.Unshared, &n.UnsharedOver, &n.UnsharedDays, &n.Email, &n.Address, &n.Lang, &n.FolderSent, &n.UnsharedSince)
	if errors.Is(err, sql.ErrNoRows) {
		err = nil
	}
	return n, err
}

// SaveNotifySettings keeps the settings of a user.
func (s *Store) SaveNotifySettings(ctx context.Context, n NotifySettings) error {
	_, err := s.db.ExecContext(ctx, `INSERT INTO notify_user(user_id, folder_days, unshared, unshared_over, unshared_days, email_on, email, lang, folder_sent, unshared_since)
VALUES(?,?,?,?,?,?,?,?,?,?) ON CONFLICT(user_id) DO UPDATE SET folder_days=excluded.folder_days, unshared=excluded.unshared, unshared_over=excluded.unshared_over,
unshared_days=excluded.unshared_days, email_on=excluded.email_on, email=excluded.email, lang=excluded.lang, folder_sent=excluded.folder_sent, unshared_since=excluded.unshared_since`,
		n.UserID, n.FolderDays, n.Unshared, n.UnsharedOver, n.UnsharedDays, n.Email, n.Address, n.Lang, n.FolderSent, n.UnsharedSince)
	return err
}

// The kinds of messages that a user chooses between, for the phone and by mail each for itself.
const (
	NotifyShared   = "shared"   // something has been shared with the user
	NotifyFolders  = "folders"  // new photos in the chosen folders
	NotifyUnshared = "unshared" // new photos of the user that are not shared
	NotifyStorage  = "storage"  // the storage is almost full
	NotifyBin      = "bin"      // the recycle bin is almost full
	NotifyLogin    = "login"    // a log-in from a new device; only by mail, and always sent
)

// NotifyChoices is what a user is told: by the kind of message.
type NotifyChoices struct{ Push, Mail map[string]bool }

// Two of the choices for the phone lie where they lay before the choices stood together. The first is "0" when it is off, the
// second is "1" when it is off.
const (
	sharedChoice     = "view_notify:"
	storageOffChoice = "storage_warn_off:"
)

// NotifyChoicesOf returns the choices of a user. What has not been chosen follows the settings of before.
func (s *Store) NotifyChoicesOf(ctx context.Context, n NotifySettings) (NotifyChoices, error) {
	c := NotifyChoices{
		Push: map[string]bool{NotifyShared: true, NotifyFolders: true, NotifyUnshared: n.Unshared, NotifyStorage: true, NotifyBin: true},
		Mail: map[string]bool{NotifyShared: n.Email, NotifyFolders: n.Email, NotifyUnshared: n.Email && n.Unshared,
			NotifyStorage: false, NotifyBin: false, NotifyLogin: true},
	}
	shared, err := s.Meta(ctx, sharedChoice+n.UserID)
	if err != nil {
		return c, err
	}
	storageOff, err := s.Meta(ctx, storageOffChoice+n.UserID)
	if err != nil {
		return c, err
	}
	c.Push[NotifyShared], c.Push[NotifyStorage] = shared != "0", storageOff != "1"
	rows, err := s.db.QueryContext(ctx, `SELECT kind, way, is_on FROM notify_choice WHERE user_id = ?`, n.UserID)
	if err != nil {
		return c, err
	}
	defer rows.Close()
	for rows.Next() {
		var kind, way string
		var on bool
		if err := rows.Scan(&kind, &way, &on); err != nil {
			return c, err
		}
		if way == "mail" {
			c.Mail[kind] = on
		} else {
			c.Push[kind] = on
		}
	}
	c.Mail[NotifyLogin] = true // it cannot be turned off
	return c, rows.Err()
}

// SaveNotifyChoices keeps what is given, and leaves the rest.
func (s *Store) SaveNotifyChoices(ctx context.Context, userID string, c NotifyChoices) error {
	for way, choices := range map[string]map[string]bool{"push": c.Push, "mail": c.Mail} {
		for kind, on := range choices {
			if old := map[string]string{NotifyShared: sharedChoice, NotifyStorage: storageOffChoice}[kind]; way == "push" && old != "" {
				value := "0"
				if on == (kind == NotifyShared) {
					value = "1"
				}
				if err := s.SetMeta(ctx, old+userID, value); err != nil {
					return err
				}
				continue
			}
			if _, err := s.db.ExecContext(ctx, `INSERT OR REPLACE INTO notify_choice(user_id, kind, way, is_on) VALUES(?,?,?,?)`, userID, kind, way, on); err != nil {
				return err
			}
		}
	}
	return nil
}

func (s *Store) userIDs(ctx context.Context, query string) ([]string, error) {
	rows, err := s.db.QueryContext(ctx, query)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			return nil, err
		}
		out = append(out, id)
	}
	return out, rows.Err()
}

// UnsharedUsers lists the users who want to be told about photos that are not shared.
func (s *Store) UnsharedUsers(ctx context.Context) ([]string, error) {
	return s.userIDs(ctx, `SELECT user_id FROM notify_user WHERE unshared = 1`)
}

// NoticeWaiting is a new item that a user is to be told about with the next message.
type NoticeWaiting struct{ FolderID, Path, PhotoID string }

// QueueNotice keeps an item for the next message.
func (s *Store) QueueNotice(ctx context.Context, userID string, w NoticeWaiting) error {
	_, err := s.db.ExecContext(ctx, `INSERT OR IGNORE INTO notify_queue(user_id, folder_id, path, photo_id) VALUES(?,?,?,?)`, userID, w.FolderID, w.Path, w.PhotoID)
	return err
}

// QueuedUsers lists the users with something that waits.
func (s *Store) QueuedUsers(ctx context.Context) ([]string, error) {
	return s.userIDs(ctx, `SELECT DISTINCT user_id FROM notify_queue`)
}

// TakeNotices returns what waits for a user and removes it.
func (s *Store) TakeNotices(ctx context.Context, userID string) ([]NoticeWaiting, error) {
	rows, err := s.db.QueryContext(ctx, `DELETE FROM notify_queue WHERE user_id = ? RETURNING folder_id, path, photo_id`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []NoticeWaiting
	for rows.Next() {
		var w NoticeWaiting
		if err := rows.Scan(&w.FolderID, &w.Path, &w.PhotoID); err != nil {
			return nil, err
		}
		out = append(out, w)
	}
	return out, rows.Err()
}

// UnsharedSince counts the photos that a user has uploaded since then, that do not lie in a shared album and have not
// been shared to one.
func (s *Store) UnsharedSince(ctx context.Context, userID string, since int64) (int, error) {
	shared, err := s.SharedSources(ctx, userID)
	if err != nil {
		return 0, err
	}
	ids, err := s.db.QueryContext(ctx, `SELECT u.photo_id FROM photo_uploader u
JOIN photos p ON p.id = u.photo_id JOIN photo_added a ON a.photo_id = u.photo_id
WHERE u.user_id = ? AND a.added_at > ? AND p.folder_id NOT IN (SELECT folder_id FROM team_album)`, userID, since)
	if err != nil {
		return 0, err
	}
	defer ids.Close()
	n := 0
	for ids.Next() {
		var id string
		if err := ids.Scan(&id); err != nil {
			return 0, err
		}
		if !shared[id] {
			n++
		}
	}
	return n, ids.Err()
}

// MailSetup is the mail server that the administrator has set up. The password never leaves the server.
type MailSetup struct {
	Host     string
	Port     int
	Security string // "starttls", "tls" or "none"
	User     string
	Password string
	Sender   string
	OK       bool // the last message through it could be handed over
}

// String keeps the password out of logs.
func (MailSetup) String() string { return "mail setup (hidden)" }

// GoString keeps the password out of %#v.
func (MailSetup) GoString() string { return "mail setup (hidden)" }

// MailSetupOf returns the mail server, or an empty one.
func (s *Store) MailSetupOf(ctx context.Context) (MailSetup, error) {
	m := MailSetup{Port: 587, Security: "starttls"}
	err := s.db.QueryRowContext(ctx, `SELECT host, port, security, username, password, sender, ok FROM mail_setup WHERE id = 1`).
		Scan(&m.Host, &m.Port, &m.Security, &m.User, &m.Password, &m.Sender, &m.OK)
	if errors.Is(err, sql.ErrNoRows) {
		err = nil
	}
	return m, err
}

// SaveMailSetup keeps the mail server. An empty password leaves the one that is kept.
func (s *Store) SaveMailSetup(ctx context.Context, m MailSetup) error {
	_, err := s.db.ExecContext(ctx, `INSERT INTO mail_setup(id, host, port, security, username, password, sender, ok) VALUES(1,?,?,?,?,?,?,?)
ON CONFLICT(id) DO UPDATE SET host=excluded.host, port=excluded.port, security=excluded.security, username=excluded.username,
password=CASE WHEN excluded.password = '' THEN mail_setup.password ELSE excluded.password END, sender=excluded.sender, ok=excluded.ok`,
		m.Host, m.Port, m.Security, m.User, m.Password, m.Sender, m.OK)
	return err
}

// SetMailOK notes whether the mail server could be used.
func (s *Store) SetMailOK(ctx context.Context, ok bool) error {
	_, err := s.db.ExecContext(ctx, `UPDATE mail_setup SET ok = ? WHERE id = 1`, ok)
	return err
}
