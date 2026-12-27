package people

import "context"

// MovePhoto keeps the faces of a photo that has been moved to another album. Within the same attached folder the faces and
// their names follow the photo. A photo that went to another folder is read for faces again, because what a face may be
// compared with is decided by folder.
func (s *Service) MovePhoto(ctx context.Context, oldID, newID string, sameFolder bool) error {
	if oldID == newID {
		return nil
	}
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	statements := []string{`UPDATE OR REPLACE faces SET photo_id = ? WHERE photo_id = ?`, `UPDATE OR REPLACE analyzed SET photo_id = ? WHERE photo_id = ?`}
	for _, q := range statements {
		if !sameFolder {
			break
		}
		if _, err := tx.ExecContext(ctx, q, newID, oldID); err != nil {
			return err
		}
	}
	if !sameFolder {
		for _, q := range []string{
			`DELETE FROM rejections WHERE face_id IN (SELECT id FROM faces WHERE photo_id = ?)`,
			`DELETE FROM faces WHERE photo_id = ?`,
			`DELETE FROM analyzed WHERE photo_id = ?`,
		} {
			if _, err := tx.ExecContext(ctx, q, oldID); err != nil {
				return err
			}
		}
	}
	return tx.Commit()
}
