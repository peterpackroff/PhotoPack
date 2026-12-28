package store

import "context"

// Passkey is a key with which a user proves, in a browser, to be more than the holder of the password: Face ID,
// Touch ID, Windows Hello or a security key. Only the public half is kept.
type Passkey struct {
	ID        string // the credential id, base64url
	UserID    string
	PublicKey []byte // SubjectPublicKeyInfo, DER
	Algorithm int    // the COSE number: -7 (ES256) or -257 (RS256)
}

const passkeySchema = `
CREATE TABLE IF NOT EXISTS web_passkey(
  id TEXT NOT NULL, user_id TEXT NOT NULL, public_key BLOB NOT NULL, algorithm INTEGER NOT NULL,
  PRIMARY KEY(user_id, id));
`

// Passkeys returns the passkeys of a user.
func (s *Store) Passkeys(ctx context.Context, userID string) ([]Passkey, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, public_key, algorithm FROM web_passkey WHERE user_id = ?`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Passkey
	for rows.Next() {
		p := Passkey{UserID: userID}
		if err := rows.Scan(&p.ID, &p.PublicKey, &p.Algorithm); err != nil {
			return nil, err
		}
		out = append(out, p)
	}
	return out, rows.Err()
}

// AddPasskey keeps a passkey of a user.
func (s *Store) AddPasskey(ctx context.Context, p Passkey) error {
	_, err := s.db.ExecContext(ctx, `INSERT OR REPLACE INTO web_passkey(id, user_id, public_key, algorithm) VALUES (?, ?, ?, ?)`,
		p.ID, p.UserID, p.PublicKey, p.Algorithm)
	return err
}

// RemovePasskeys forgets every passkey of a user.
func (s *Store) RemovePasskeys(ctx context.Context, userID string) error {
	_, err := s.db.ExecContext(ctx, `DELETE FROM web_passkey WHERE user_id = ?`, userID)
	return err
}
