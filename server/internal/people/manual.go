package people

import (
	"context"
	"database/sql"
	"errors"
	"strings"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
)

// StateManual is a person that a user put on a photo by hand, where no face was found. It is stored as a face, so that
// it is in every list of people, but it holds no description of a face: it is never compared with anything, and reading
// the photo again keeps it. Its box is all zeroes when the person was put on the photo as a whole.
const StateManual = "manual"

// Box is a part of the upright picture, in fractions of it.
type Box struct{ X, Y, W, H float64 }

// Tag is one person in a photo.
type Tag struct {
	FaceID   string
	PersonID string
	Name     string
	Box      Box
	Manual   bool
}

// TagRequest says who to put on a photo, and where: on a face that was found (FaceID), on a part of the picture that the
// user marked (Box), or on the photo as a whole (neither).
type TagRequest struct {
	PhotoID  string
	FolderID string
	TakenAt  time.Time
	Name     string
	FaceID   string
	Box      *Box
}

// PhotoPeople lists who is in a photo: the faces that were found, named or not, and those put on by hand. The caller has
// checked that the user may read the photo.
func (s *Service) PhotoPeople(ctx context.Context, photoID string) ([]Tag, error) {
	rows, err := s.db.db.QueryContext(ctx, `
SELECT f.id, COALESCE(p.id, ''), COALESCE(p.name, ''), f.x, f.y, f.w, f.h, f.state
FROM faces f LEFT JOIN people p ON p.id = f.person_id
WHERE f.photo_id = ? AND f.state != ? ORDER BY f.x, f.id`, photoID, StateIgnored)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Tag
	for rows.Next() {
		var t Tag
		var state string
		if err := rows.Scan(&t.FaceID, &t.PersonID, &t.Name, &t.Box.X, &t.Box.Y, &t.Box.W, &t.Box.H, &state); err != nil {
			return nil, err
		}
		t.Manual = state == StateManual
		out = append(out, t)
	}
	return out, rows.Err()
}

// TagPerson puts the person with a name on a photo. A person with that name that the user can see is used (capital
// letters do not count); else a new one is made.
func (s *Service) TagPerson(ctx context.Context, readable []string, user string, r TagRequest) (Tag, error) {
	name, err := cleanName(r.Name)
	if err != nil {
		return Tag{}, err
	}
	var face Face
	if r.FaceID != "" {
		face, err = s.VisibleFace(ctx, readable, r.FaceID)
		if err != nil {
			return Tag{}, err
		}
		if face.PhotoID != r.PhotoID {
			return Tag{}, ErrNotFound
		}
	}
	modes, err := s.db.FolderModes(ctx)
	if err != nil {
		return Tag{}, err
	}
	mode, ok := modes[r.FolderID]
	if !ok {
		mode = ModeGlobal
	}
	scope := scopeFor(r.FolderID, mode)
	if r.FaceID != "" {
		scope = face.Scope
	}

	s.mu.Lock()
	defer s.mu.Unlock()
	if err := s.ensureIndex(ctx); err != nil {
		return Tag{}, err
	}
	in, args := inList(readable)
	hidden, hiddenArgs := visibility.Clause(ctx, "f.photo_id")
	args = append(append([]any{scope, strings.ToLower(name)}, args...), hiddenArgs...)
	var person string
	err = s.db.db.QueryRowContext(ctx, `
SELECT p.id FROM people p WHERE p.scope = ? AND LOWER(p.name) = ?
  AND EXISTS (SELECT 1 FROM faces f WHERE f.person_id = p.id AND f.folder_id IN `+in+` AND f.state != '`+StateIgnored+`'`+hidden+`)
ORDER BY p.created_at, p.id LIMIT 1`, args...).Scan(&person)
	if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return Tag{}, err
	}

	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return Tag{}, err
	}
	defer tx.Rollback()
	if person == "" {
		person = newID()
		if _, err := tx.ExecContext(ctx, `INSERT INTO people(id, scope, name, created_at) VALUES(?, ?, ?, ?)`, person, scope, name, s.now().Unix()); err != nil {
			return Tag{}, err
		}
	}
	tag := Tag{PersonID: person, Name: name}
	if r.FaceID != "" {
		// The face was taken for somebody else who has a name: it is not to go back there.
		if face.PersonID != "" && face.PersonID != person {
			if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO rejections(face_id, person_id)
SELECT ?, id FROM people WHERE id = ? AND name IS NOT NULL`, face.ID, face.PersonID); err != nil {
				return Tag{}, err
			}
		}
		if _, err := tx.ExecContext(ctx, `UPDATE faces SET person_id = ?, state = CASE WHEN state = ? THEN state ELSE ? END WHERE id = ?`,
			person, StateManual, StateConfirmed, face.ID); err != nil {
			return Tag{}, err
		}
		tag.FaceID, tag.Box, tag.Manual = face.ID, Box{face.X, face.Y, face.W, face.H}, face.State == StateManual
	} else {
		f := Face{ID: newID(), PhotoID: r.PhotoID, FolderID: r.FolderID, Scope: scope, TakenAt: r.TakenAt, PersonID: person, State: StateManual}
		if r.Box != nil {
			f.X, f.Y, f.W, f.H = clamp(r.Box.X), clamp(r.Box.Y), clamp(r.Box.W), clamp(r.Box.H)
		}
		if err := insertFace(ctx, tx, f); err != nil {
			return Tag{}, err
		}
		tag.FaceID, tag.Box, tag.Manual = f.ID, Box{f.X, f.Y, f.W, f.H}, true
	}
	if err := deleteEmptyPeople(ctx, tx); err != nil {
		return Tag{}, err
	}
	if err := s.db.log(ctx, tx, user, "tag", tag.FaceID, person, ""); err != nil {
		return Tag{}, err
	}
	if err := tx.Commit(); err != nil {
		return Tag{}, err
	}
	s.ix.built = false
	if r.FaceID != "" {
		if err := s.learnLocked(ctx, scope); err != nil {
			return tag, err
		}
	}
	return tag, nil
}

// removeManual takes a person that was put on by hand off the photo.
func (s *Service) removeManual(ctx context.Context, user string, f Face) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.ExecContext(ctx, `DELETE FROM faces WHERE id = ?`, f.ID); err != nil {
		return err
	}
	if err := deleteEmptyPeople(ctx, tx); err != nil {
		return err
	}
	if err := s.db.log(ctx, tx, user, "untag", f.ID, f.PersonID, ""); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	s.ix.built = false
	s.removeCrops(f.ID)
	return nil
}

// Edited is told that the picture in the file of a photo was changed: it stands upright now, and what was marked by hand
// no longer lies where it did, so it is kept for the photo as a whole. The faces are found again when the file is read.
func (s *Service) Edited(ctx context.Context, photoID string) error {
	if _, err := s.db.db.ExecContext(ctx, `UPDATE faces SET x = 0, y = 0, w = 0, h = 0 WHERE photo_id = ? AND state = ?`, photoID, StateManual); err != nil {
		return err
	}
	return s.setTurn(ctx, photoID, 0)
}
