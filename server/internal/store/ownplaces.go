package store

import (
	"context"
	"crypto/rand"
	"database/sql"
	"encoding/hex"
	"errors"
	"math"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
)

// ownPlaceSchema holds the places that people made themselves (a circle on the map with a name and an icon), the addresses
// that were used to make them, and what each user may do.
const ownPlaceSchema = `
CREATE TABLE IF NOT EXISTS own_place(
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  icon TEXT NOT NULL,
  lat REAL NOT NULL,
  lon REAL NOT NULL,
  radius REAL NOT NULL,
  user_id TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  picture TEXT NOT NULL DEFAULT ''
);
CREATE TABLE IF NOT EXISTS recent_address(
  address TEXT PRIMARY KEY,
  country TEXT NOT NULL,
  lat REAL NOT NULL,
  lon REAL NOT NULL,
  used_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS user_permission(
  user_id TEXT PRIMARY KEY,
  places INTEGER NOT NULL,
  shared_edit INTEGER NOT NULL,
  tags INTEGER NOT NULL,
  manage_tags INTEGER NOT NULL DEFAULT 0,
  use_app INTEGER NOT NULL DEFAULT 1,
  name_people INTEGER NOT NULL DEFAULT 1
);
CREATE TABLE IF NOT EXISTS seen_user(user_id TEXT PRIMARY KEY, name TEXT NOT NULL);
`

// OwnPlace is a circle on the earth with a name and the name of an icon. Radius is in metres.
type OwnPlace struct {
	ID, Name, Icon      string
	Latitude, Longitude float64
	Radius              float64
	// Picture is a small square JPEG shown instead of the icon, in base64; empty when the place has none.
	Picture string
}

const metresPerDegree = 111_320.0

// within is the condition that photo_place lies in the circle.
func (p OwnPlace) within() (string, []any) {
	cos := math.Max(math.Cos(p.Latitude*math.Pi/180), 0.05)
	dLat := p.Radius / metresPerDegree
	dLon := dLat / cos
	return `photo_place.lat BETWEEN ? AND ? AND photo_place.lon BETWEEN ? AND ?
 AND (photo_place.lat - ?)*(photo_place.lat - ?) + (photo_place.lon - ?)*(photo_place.lon - ?)*? <= ?`,
		[]any{p.Latitude - dLat, p.Latitude + dLat, p.Longitude - dLon, p.Longitude + dLon,
			p.Latitude, p.Latitude, p.Longitude, p.Longitude, cos * cos, dLat * dLat}
}

// OwnPlaces lists the places that people made, by name.
func (s *Store) OwnPlaces(ctx context.Context) ([]OwnPlace, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, name, icon, lat, lon, radius, picture FROM own_place ORDER BY name COLLATE NOCASE, id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []OwnPlace
	for rows.Next() {
		var p OwnPlace
		if err := rows.Scan(&p.ID, &p.Name, &p.Icon, &p.Latitude, &p.Longitude, &p.Radius, &p.Picture); err != nil {
			return nil, err
		}
		out = append(out, p)
	}
	return out, rows.Err()
}

// OwnPlaceByID returns one place, or false when there is none with that id.
func (s *Store) OwnPlaceByID(ctx context.Context, id string) (OwnPlace, bool, error) {
	p := OwnPlace{ID: id}
	err := s.db.QueryRowContext(ctx, `SELECT name, icon, lat, lon, radius, picture FROM own_place WHERE id = ?`, id).
		Scan(&p.Name, &p.Icon, &p.Latitude, &p.Longitude, &p.Radius, &p.Picture)
	if errors.Is(err, sql.ErrNoRows) {
		return OwnPlace{}, false, nil
	}
	return p, err == nil, err
}

// AddOwnPlace saves a new place and returns it with its id.
func (s *Store) AddOwnPlace(ctx context.Context, userID string, p OwnPlace) (OwnPlace, error) {
	raw := make([]byte, 16)
	if _, err := rand.Read(raw); err != nil {
		return OwnPlace{}, err
	}
	p.ID = hex.EncodeToString(raw)
	_, err := s.db.ExecContext(ctx, `INSERT INTO own_place(id, name, icon, lat, lon, radius, picture, user_id, created_at) VALUES(?,?,?,?,?,?,?,?,?)`,
		p.ID, p.Name, p.Icon, p.Latitude, p.Longitude, p.Radius, p.Picture, userID, time.Now().Unix())
	return p, err
}

// CountOwnPlace counts the photos of the given folders that were taken in the place, and says when the oldest and the
// newest were taken.
func (s *Store) CountOwnPlace(ctx context.Context, folderIDs []string, p OwnPlace) (int, time.Time, time.Time, error) {
	if len(folderIDs) == 0 {
		return 0, time.Time{}, time.Time{}, nil
	}
	args := make([]any, 0, len(folderIDs)+10)
	for _, id := range folderIDs {
		args = append(args, id)
	}
	where, more := p.within()
	args = append(args, more...)
	hidden, hiddenArgs := visibility.Clause(ctx, "photos.id")
	args = append(args, hiddenArgs...)
	var n int
	var first, last sql.NullInt64
	err := s.db.QueryRowContext(ctx, `SELECT COUNT(*), MIN(photos.taken_at), MAX(photos.taken_at)
FROM photos JOIN photo_place ON photo_place.photo_id = photos.id
WHERE photos.folder_id IN (`+placeholders(len(folderIDs))+`) AND `+where+hidden, args...).Scan(&n, &first, &last)
	if err != nil || n == 0 {
		return 0, time.Time{}, time.Time{}, err
	}
	return n, time.Unix(first.Int64, 0).UTC(), time.Unix(last.Int64, 0).UTC(), nil
}

// Address is an address that was used to make a place.
type Address struct {
	Address, Country    string
	Latitude, Longitude float64
}

// UseAddress notes that an address was used now.
func (s *Store) UseAddress(ctx context.Context, a Address) error {
	_, err := s.db.ExecContext(ctx, `INSERT INTO recent_address(address, country, lat, lon, used_at) VALUES(?,?,?,?,?)
ON CONFLICT(address) DO UPDATE SET country = excluded.country, lat = excluded.lat, lon = excluded.lon, used_at = excluded.used_at`,
		a.Address, a.Country, a.Latitude, a.Longitude, time.Now().UnixNano())
	return err
}

// RecentAddresses returns the addresses used last, by anyone, newest first.
func (s *Store) RecentAddresses(ctx context.Context) ([]Address, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT address, country, lat, lon FROM recent_address ORDER BY used_at DESC LIMIT 20`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Address
	for rows.Next() {
		var a Address
		if err := rows.Scan(&a.Address, &a.Country, &a.Latitude, &a.Longitude); err != nil {
			return nil, err
		}
		out = append(out, a)
	}
	return out, rows.Err()
}

// migratePermission adds the later rights to a table that an earlier version made.
func migratePermission(db *sql.DB) error {
	for _, c := range [][2]string{{"manage_tags", "0"}, {"use_app", "1"}, {"name_people", "1"}} {
		var n int
		if err := db.QueryRow(`SELECT COUNT(*) FROM pragma_table_info('user_permission') WHERE name = ?`, c[0]).Scan(&n); err != nil {
			return err
		}
		if n > 0 {
			continue
		}
		if _, err := db.Exec(`ALTER TABLE user_permission ADD COLUMN ` + c[0] + ` INTEGER NOT NULL DEFAULT ` + c[1]); err != nil {
			return err
		}
	}
	return nil
}

// migrateOwnPlacePicture adds the picture to places that an earlier version made; they keep their icon.
func migrateOwnPlacePicture(db *sql.DB) error {
	var n int
	if err := db.QueryRow(`SELECT COUNT(*) FROM pragma_table_info('own_place') WHERE name = 'picture'`).Scan(&n); err != nil {
		return err
	}
	if n > 0 {
		return nil
	}
	_, err := db.Exec(`ALTER TABLE own_place ADD COLUMN picture TEXT NOT NULL DEFAULT ''`)
	return err
}

// Permission is what a user may do besides what DSM says about the folders.
type Permission struct {
	UseApp       bool `json:"use_app"` // log in to PhotoPack at all
	CreatePlaces bool `json:"create_places"`
	EditShared   bool `json:"edit_shared"`
	CreateTags   bool `json:"create_tags"`
	ManageTags   bool `json:"manage_tags"` // merge, rename and delete tags
	NamePeople   bool `json:"name_people"`
}

// DefaultPermission is what a user may do before an administrator has said anything: what could be done before stays, and
// making places is given to nobody.
var DefaultPermission = Permission{UseApp: true, EditShared: true, CreateTags: true, NamePeople: true}

// PermissionOf returns what the user may do.
func (s *Store) PermissionOf(ctx context.Context, userID string) (Permission, error) {
	var p Permission
	err := s.db.QueryRowContext(ctx, `SELECT places, shared_edit, tags, manage_tags, use_app, name_people FROM user_permission WHERE user_id = ?`, userID).
		Scan(&p.CreatePlaces, &p.EditShared, &p.CreateTags, &p.ManageTags, &p.UseApp, &p.NamePeople)
	if errors.Is(err, sql.ErrNoRows) {
		return DefaultPermission, nil
	}
	return p, err
}

// SetPermission saves what a user may do.
func (s *Store) SetPermission(ctx context.Context, userID string, p Permission) error {
	_, err := s.db.ExecContext(ctx, `INSERT INTO user_permission(user_id, places, shared_edit, tags, manage_tags, use_app, name_people) VALUES(?,?,?,?,?,?,?)
ON CONFLICT(user_id) DO UPDATE SET places = excluded.places, shared_edit = excluded.shared_edit, tags = excluded.tags, manage_tags = excluded.manage_tags,
  use_app = excluded.use_app, name_people = excluded.name_people`,
		userID, p.CreatePlaces, p.EditShared, p.CreateTags, p.ManageTags, p.UseApp, p.NamePeople)
	return err
}

// SeeUser notes that a user has used PhotoPack, so that an administrator can choose what the user may do.
func (s *Store) SeeUser(ctx context.Context, userID, name string) error {
	_, err := s.db.ExecContext(ctx, `INSERT INTO seen_user(user_id, name) VALUES(?, ?)
ON CONFLICT(user_id) DO UPDATE SET name = excluded.name WHERE name <> excluded.name`, userID, name)
	return err
}

// SeenUser is a user who has used PhotoPack.
type SeenUser struct{ ID, Name string }

// SeenUsers lists the users who have used PhotoPack, by name.
func (s *Store) SeenUsers(ctx context.Context) ([]SeenUser, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT user_id, name FROM seen_user ORDER BY name COLLATE NOCASE`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []SeenUser
	for rows.Next() {
		var u SeenUser
		if err := rows.Scan(&u.ID, &u.Name); err != nil {
			return nil, err
		}
		out = append(out, u)
	}
	return out, rows.Err()
}
