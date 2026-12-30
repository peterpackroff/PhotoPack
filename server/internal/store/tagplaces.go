package store

import (
	"context"
	"strings"
)

// TagPlace is where a tag of the category Places is: a circle on the earth. Radius is in metres, and Address is what was
// searched for, if anything was.
type TagPlace struct {
	Latitude  float64 `json:"latitude"`
	Longitude float64 `json:"longitude"`
	Radius    float64 `json:"radius"`
	Address   string  `json:"address,omitempty"`
}

// TagPlaces returns the place of every tag that has one, by the tag in lower case.
func (s *Store) TagPlaces(ctx context.Context) (map[string]TagPlace, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT tag, lat, lon, radius, address FROM tag_place`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]TagPlace{}
	for rows.Next() {
		var tag string
		var p TagPlace
		if err := rows.Scan(&tag, &p.Latitude, &p.Longitude, &p.Radius, &p.Address); err != nil {
			return nil, err
		}
		out[tag] = p
	}
	return out, rows.Err()
}

// SetTagPlace says where a tag is; nil takes the place away.
func (s *Store) SetTagPlace(ctx context.Context, tag string, p *TagPlace) error {
	if p == nil {
		_, err := s.db.ExecContext(ctx, `DELETE FROM tag_place WHERE tag = ?`, strings.ToLower(tag))
		return err
	}
	_, err := s.db.ExecContext(ctx, `INSERT OR REPLACE INTO tag_place(tag, lat, lon, radius, address) VALUES(?, ?, ?, ?, ?)`,
		strings.ToLower(tag), p.Latitude, p.Longitude, p.Radius, p.Address)
	return err
}

// TagsMade returns the names of the tags that were made without a photo.
func (s *Store) TagsMade(ctx context.Context) ([]string, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT name FROM tag_made ORDER BY tag`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []string
	for rows.Next() {
		var name string
		if err := rows.Scan(&name); err != nil {
			return nil, err
		}
		out = append(out, name)
	}
	return out, rows.Err()
}

// SetTagMade keeps a tag that no photo has yet, or forgets it.
func (s *Store) SetTagMade(ctx context.Context, name string, made bool) error {
	if !made {
		_, err := s.db.ExecContext(ctx, `DELETE FROM tag_made WHERE tag = ?`, strings.ToLower(name))
		return err
	}
	_, err := s.db.ExecContext(ctx, `INSERT OR REPLACE INTO tag_made(tag, name) VALUES(?, ?)`, strings.ToLower(name), name)
	return err
}

// WithoutPosition returns those of the photos that have no place at all: no position and no country, neither from their file
// nor from a person.
func (s *Store) WithoutPosition(ctx context.Context, ids []string) ([]string, error) {
	var out []string
	for _, id := range ids {
		var n int
		if err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM photo_place WHERE photo_id = ? AND (lat IS NOT NULL OR country IS NOT NULL)`, id).Scan(&n); err != nil {
			return nil, err
		}
		if n == 0 {
			out = append(out, id)
		}
	}
	return out, nil
}
