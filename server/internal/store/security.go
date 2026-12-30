package store

import (
	"context"
	"database/sql"
	"errors"
	"time"
)

// The devices that users log in from, which of them they trust, and their latest log-ins. An update must never drop these
// tables: a device that is no longer trusted locks its user out.
const securitySchema = `
CREATE TABLE IF NOT EXISTS device(
  user_id TEXT NOT NULL,
  id TEXT NOT NULL,
  name TEXT NOT NULL,
  at INTEGER NOT NULL,
  address TEXT NOT NULL,
  trusted INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY(user_id, id)
);
CREATE TABLE IF NOT EXISTS login(
  user_id TEXT NOT NULL,
  session TEXT NOT NULL,
  device TEXT NOT NULL,
  at INTEGER NOT NULL,
  address TEXT NOT NULL,
  PRIMARY KEY(user_id, session)
);
CREATE TABLE IF NOT EXISTS trusted_only(
  user_id TEXT PRIMARY KEY
);
`

// ErrLastTrusted is returned when the only trusted device would no longer be one, while only trusted ones show photos.
var ErrLastTrusted = errors.New("the last trusted device")

// keepLogins is how many of the latest log-ins of a user are kept.
const keepLogins = 50

// Device is a phone or a browser that a user has logged in from.
type Device struct {
	ID      string // a hash of what the device calls itself
	Name    string
	At      time.Time // of the latest log-in
	Address string
	Trusted bool
}

// Login is one log-in.
type Login struct {
	Device  string // its name
	At      time.Time
	Address string
}

// AddLogin keeps a log-in, and the device when it has an id. It says whether the log-in was new: the server may have been
// started again since. The session is a hash.
func (s *Store) AddLogin(ctx context.Context, userID, session string, d Device) (bool, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return false, err
	}
	defer func() { _ = tx.Rollback() }()
	res, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO login(user_id, session, device, at, address) VALUES(?,?,?,?,?)`,
		userID, session, d.Name, d.At.Unix(), d.Address)
	if err != nil {
		return false, err
	}
	added, err := res.RowsAffected()
	if err != nil {
		return false, err
	}
	if d.ID != "" {
		update := `name=excluded.name`
		if added > 0 {
			update += `, at=excluded.at, address=excluded.address`
		}
		if _, err := tx.ExecContext(ctx, `INSERT INTO device(user_id, id, name, at, address) VALUES(?,?,?,?,?)
ON CONFLICT(user_id, id) DO UPDATE SET `+update, userID, d.ID, d.Name, d.At.Unix(), d.Address); err != nil {
			return false, err
		}
	}
	if added > 0 {
		if _, err := tx.ExecContext(ctx, `DELETE FROM login WHERE user_id = ?1 AND rowid NOT IN
(SELECT rowid FROM login WHERE user_id = ?1 ORDER BY at DESC, rowid DESC LIMIT ?2)`, userID, keepLogins); err != nil {
			return false, err
		}
	}
	return added > 0, tx.Commit()
}

// Devices lists the devices of a user, the latest used first.
func (s *Store) Devices(ctx context.Context, userID string) ([]Device, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, name, at, address, trusted FROM device WHERE user_id = ? ORDER BY at DESC, id`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Device
	for rows.Next() {
		var d Device
		var at int64
		if err := rows.Scan(&d.ID, &d.Name, &at, &d.Address, &d.Trusted); err != nil {
			return nil, err
		}
		d.At = time.Unix(at, 0)
		out = append(out, d)
	}
	return out, rows.Err()
}

// Logins lists the latest log-ins of a user.
func (s *Store) Logins(ctx context.Context, userID string, limit int) ([]Login, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT device, at, address FROM login WHERE user_id = ? ORDER BY at DESC, rowid DESC LIMIT ?`, userID, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Login
	for rows.Next() {
		var l Login
		var at int64
		if err := rows.Scan(&l.Device, &at, &l.Address); err != nil {
			return nil, err
		}
		l.At = time.Unix(at, 0)
		out = append(out, l)
	}
	return out, rows.Err()
}

// TrustedOnly says whether the user sees photos on trusted devices only.
func (s *Store) TrustedOnly(ctx context.Context, userID string) (bool, error) {
	var n int
	err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM trusted_only WHERE user_id = ?`, userID).Scan(&n)
	return n > 0, err
}

// SetTrustedOnly turns it on, and trusts the device it is turned on from, or off.
func (s *Store) SetTrustedOnly(ctx context.Context, userID string, on bool, deviceID string) error {
	if !on {
		_, err := s.db.ExecContext(ctx, `DELETE FROM trusted_only WHERE user_id = ?`, userID)
		return err
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()
	if err := changed(tx.ExecContext(ctx, `UPDATE device SET trusted = 1 WHERE user_id = ? AND id = ?`, userID, deviceID)); err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO trusted_only(user_id) VALUES(?)`, userID); err != nil {
		return err
	}
	return tx.Commit()
}

func changed(res sql.Result, err error) error {
	if err != nil {
		return err
	}
	if n, err := res.RowsAffected(); err != nil {
		return err
	} else if n == 0 {
		return ErrNotFound
	}
	return nil
}

// Trusted says whether a device of the user is trusted.
func (s *Store) Trusted(ctx context.Context, userID, deviceID string) (bool, error) {
	var n int
	err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM device WHERE user_id = ? AND id = ? AND trusted = 1`, userID, deviceID).Scan(&n)
	return n > 0, err
}

// SetTrusted trusts a device, or no longer.
func (s *Store) SetTrusted(ctx context.Context, userID, deviceID string, on bool) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()
	if err := changed(tx.ExecContext(ctx, `UPDATE device SET trusted = ? WHERE user_id = ? AND id = ?`, on, userID, deviceID)); err != nil {
		return err
	}
	var locked int
	if err := tx.QueryRowContext(ctx, `SELECT EXISTS(SELECT 1 FROM trusted_only WHERE user_id = ?1)
AND NOT EXISTS(SELECT 1 FROM device WHERE user_id = ?1 AND trusted = 1)`, userID).Scan(&locked); err != nil {
		return err
	}
	if locked != 0 {
		return ErrLastTrusted
	}
	return tx.Commit()
}
