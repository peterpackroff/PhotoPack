package people

import "context"

// What the names need to be written into the photo files (package metasync).

// NamedPhotos returns the photos that have a face or a mark of a person with a name.
func (s *Service) NamedPhotos(ctx context.Context) ([]string, error) {
	rows, err := s.db.db.QueryContext(ctx, `
SELECT DISTINCT f.photo_id FROM faces f JOIN people p ON p.id = f.person_id WHERE p.name IS NOT NULL AND f.state != ?`+isFace("f."), StateIgnored)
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

// NameExists says whether anybody still has this name.
func (s *Service) NameExists(ctx context.Context, name string) (bool, error) {
	var ok bool
	err := s.db.db.QueryRowContext(ctx, `SELECT COUNT(*) > 0 FROM people WHERE name = ?`, name).Scan(&ok)
	return ok, err
}

// Rewritten notes that PhotoPack wrote into the file of a photo: the picture is the same, so it is not read again.
func (s *Service) Rewritten(ctx context.Context, photoID string, oldSize, newSize int64) error {
	_, err := s.db.db.ExecContext(ctx, `UPDATE analyzed SET size = ? WHERE photo_id = ? AND size = ?`, newSize, photoID, oldSize)
	return err
}
