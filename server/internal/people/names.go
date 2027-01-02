package people

import (
	"errors"
	"github.com/Vandmollevej/PhotoPack/server/internal/facecv"
	"context"
	"database/sql"
	"fmt"
	"log"
	"os"
	"path/filepath"
	"slices"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
)

// Names are kept in the database on their own: a name stays when no face has it.

// rememberPlaces notes the photos that the person of a name is on.
func rememberPlaces(ctx context.Context, x execer, personID string) error {
	_, err := x.ExecContext(ctx, `
INSERT OR IGNORE INTO name_places(person_id, folder_id, photo_id)
SELECT person_id, folder_id, photo_id FROM faces WHERE person_id = ?`, personID)
	return err
}

// Names lists the names that the user can see: those on a face in a folder that the user may read, and those that have no
// face now but were on a photo that the user may read.
func (s *Service) Names(ctx context.Context, readable []string) ([]Person, error) {
	if len(readable) == 0 {
		return nil, nil
	}
	in, inArgs := inList(readable)
	faceHidden, faceArgs := visibility.Clause(ctx, "f.photo_id")
	placeHidden, placeArgs := visibility.Clause(ctx, "n.photo_id")
	seen := `f.person_id = p.id AND f.folder_id IN ` + in + ` AND f.state != '` + StateIgnored + `'` + isFace("f.") + faceHidden
	var args []any
	for range 2 { // the cover, and whether there is a face
		args = append(append(args, inArgs...), faceArgs...)
	}
	args = append(append(args, inArgs...), placeArgs...)
	rows, err := s.db.db.QueryContext(ctx, `
SELECT p.id, p.name, p.scope,
  (SELECT f.id FROM faces f WHERE `+seen+` ORDER BY `+newestFirst("f.")+` LIMIT 1)
FROM people p
WHERE p.name IS NOT NULL AND p.ignored = 0 AND (
  EXISTS (SELECT 1 FROM faces f WHERE `+seen+`)
  OR EXISTS (SELECT 1 FROM name_places n WHERE n.person_id = p.id AND n.folder_id IN `+in+placeHidden+`))
ORDER BY lower(p.name), p.created_at, p.id`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Person
	for rows.Next() {
		var p Person
		var cover sql.NullString
		if err := rows.Scan(&p.ID, &p.Name, &p.Scope, &cover); err != nil {
			return nil, err
		}
		p.CoverFace = cover.String
		out = append(out, p)
	}
	return out, rows.Err()
}

// findNamed is the person of a scope with a name that the user can see ("" when there is none). Capital letters do not
// count, also not in letters such as Ø. A person that was ignored is only found when ignored is true.
func (s *Service) findNamed(ctx context.Context, readable []string, scope, name, not string, ignored bool) (string, error) {
	names, err := s.Names(ctx, readable)
	if err != nil {
		return "", err
	}
	if ignored {
		hidden, err := s.ignoredNames(ctx, readable)
		if err != nil {
			return "", err
		}
		names = append(names, hidden...)
	}
	for _, p := range names {
		if p.ID != not && p.Scope == scope && strings.EqualFold(p.Name, name) {
			return p.ID, nil
		}
	}
	return "", nil
}

func (s *Service) ignoredNames(ctx context.Context, readable []string) ([]Person, error) {
	in, args := inList(readable)
	rows, err := s.db.db.QueryContext(ctx, `
SELECT p.id, p.name, p.scope FROM people p WHERE p.name IS NOT NULL AND p.ignored = 1
  AND EXISTS (SELECT 1 FROM faces f WHERE f.person_id = p.id AND f.folder_id IN `+in+`)`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Person
	for rows.Next() {
		var p Person
		if err := rows.Scan(&p.ID, &p.Name, &p.Scope); err != nil {
			return nil, err
		}
		out = append(out, p)
	}
	return out, rows.Err()
}

// linksReset is the setting that says that the links of before have been taken away (the owner's decision of
// 2026-12-29: a yes to some faces had named many more that were never shown).
const linksReset = "links_reset_2026_12"

// ResetLinksOnce takes every face out of every named person, one time: what was linked before was in great part linked by
// the program. The names stay. A copy of the database is made first, in backups/slet-mig-faces.sqlite beside it. The
// faces are then grouped again, without names, to be asked about in Face training.
func (s *Service) ResetLinksOnce(ctx context.Context) error {
	done, err := s.db.Setting(ctx, linksReset)
	if err != nil || done != "" {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	const named = `(SELECT id FROM people WHERE name IS NOT NULL)`
	var linked int
	if err := s.db.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM faces WHERE person_id IN `+named).Scan(&linked); err != nil {
		return err
	}
	if linked > 0 {
		dir := filepath.Join(filepath.Dir(s.db.path), "backups")
		if err := os.MkdirAll(dir, 0o750); err != nil {
			return err
		}
		copyTo := filepath.Join(dir, "slet-mig-faces.sqlite")
		if err := os.Remove(copyTo); err != nil && !os.IsNotExist(err) {
			return err
		}
		if _, err := s.db.db.ExecContext(ctx, `VACUUM INTO ?`, copyTo); err != nil {
			return fmt.Errorf("copy before the links are taken away: %w", err)
		}
		tx, err := s.db.db.BeginTx(ctx, nil)
		if err != nil {
			return err
		}
		defer tx.Rollback()
		for _, q := range []string{
			`INSERT OR IGNORE INTO name_places(person_id, folder_id, photo_id) SELECT person_id, folder_id, photo_id FROM faces WHERE person_id IN ` + named,
			`DELETE FROM faces WHERE state = '` + StateManual + `'`,
			`UPDATE faces SET state = '` + StateAuto + `' WHERE state != '` + StateIgnored + `' AND person_id IN ` + named,
			`UPDATE faces SET person_id = NULL WHERE person_id IN ` + named,
			`UPDATE people SET ignored = 0, skipped_at = 0 WHERE name IS NOT NULL`,
			`DELETE FROM rejections`,
			`DELETE FROM decisions WHERE kind IN ('name', 'yes', 'no', 'reject', 'merge', 'tag', 'untag', 'unassign')`,
		} {
			if _, err := tx.ExecContext(ctx, q); err != nil {
				return err
			}
		}
		if err := tx.Commit(); err != nil {
			return err
		}
	}
	if err := s.regroupLocked(ctx); err != nil {
		return err
	}
	log.Printf("faces: %d links to names were taken away", linked)
	return s.db.SetSetting(ctx, linksReset, "done")
}

// regroupLocked puts every face that is in no group into one without a name. It must be called with s.mu held.
func (s *Service) regroupLocked(ctx context.Context) error {
	s.ix.built = false
	if err := s.ensureIndex(ctx); err != nil {
		return err
	}
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	rows, err := tx.QueryContext(ctx, `SELECT `+faceColumns+` FROM faces WHERE person_id IS NULL AND state = ?`+isFace("")+` ORDER BY taken_at, id`, StateAuto)
	if err != nil {
		return err
	}
	var faces []Face
	for rows.Next() {
		f, err := scanFace(rows)
		if err != nil {
			rows.Close()
			return err
		}
		faces = append(faces, f)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return err
	}
	now := s.now().Unix()
	for i := range faces {
		f := &faces[i]
		id, err := s.ix.placeNew(ctx, tx, f, now)
		if err == nil {
			_, err = tx.ExecContext(ctx, `UPDATE faces SET person_id = ? WHERE id = ?`, id, f.ID)
		}
		if err != nil {
			s.ix.built = false
			return err
		}
		s.dirty[id] = true
	}
	if err := tx.Commit(); err != nil {
		s.ix.built = false
		return err
	}
	return nil
}

// JoinNames gives every person that the user can see with one of the names of from the name to. Persons of the same scope
// become one, with every face and every photo that the name has been on.
func (s *Service) JoinNames(ctx context.Context, readable []string, user string, from []string, to string) error {
	ctx = context.WithoutCancel(ctx) // as in Name
	clean, err := cleanName(to)
	if err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	names, err := s.Names(ctx, readable)
	if err != nil {
		return err
	}
	among := func(name string) bool {
		return strings.EqualFold(name, clean) || slices.ContainsFunc(from, func(f string) bool { return strings.EqualFold(f, name) })
	}
	// Who has the name already is the one that the others go into.
	slices.SortStableFunc(names, func(a, b Person) int {
		rank := func(p Person) int {
			if strings.EqualFold(p.Name, clean) {
				return 0
			}
			return 1
		}
		return rank(a) - rank(b)
	})
	into := map[string]string{}
	var changed []string
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	for _, p := range names {
		if !among(p.Name) {
			continue
		}
		changed = append(changed, p.ID)
		target, ok := into[p.Scope]
		if !ok {
			into[p.Scope] = p.ID
			if _, err := tx.ExecContext(ctx, `UPDATE people SET name = ? WHERE id = ?`, clean, p.ID); err != nil {
				return err
			}
			if _, err := tx.ExecContext(ctx, `UPDATE group_members SET name = ? WHERE person_id = ?`, clean, p.ID); err != nil {
				return err
			}
			continue
		}
		if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO name_places(person_id, folder_id, photo_id) SELECT ?, folder_id, photo_id FROM name_places WHERE person_id = ?`, target, p.ID); err != nil {
			return err
		}
		if _, err := tx.ExecContext(ctx, `DELETE FROM name_places WHERE person_id = ?`, p.ID); err != nil {
			return err
		}
		if err := mergeTx(ctx, tx, p.ID, target); err != nil {
			return err
		}
		if err := rememberPlaces(ctx, tx, target); err != nil {
			return err
		}
		if err := s.db.log(ctx, tx, user, "merge", "", target, p.ID); err != nil {
			return err
		}
	}
	if err := tx.Commit(); err != nil {
		s.ix.built = false
		return err
	}
	s.refreshLocked(ctx, changed...)
	return nil
}

// The page "Hvem er det?": all people, those that the program links to nobody, and those that it takes to be the same
// but is not sure enough to put together (the owner, 2027-01-02).

// Links are the people of list that look like the same one, each set with the named person (if any) or the biggest
// group first. Two named people are never linked, and neither are two that a user has said are not the same.
func (s *Service) Links(ctx context.Context, list []Person) ([][]string, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := s.ensureIndex(ctx); err != nil {
		return nil, err
	}
	used := map[string]bool{}
	var out [][]string
	// The list comes with the named first and then the biggest, so each set grows around the best known one.
	for _, a := range list {
		seed := s.ix.profiles[a.ID]
		if used[a.ID] || seed == nil || seed.confirmed+seed.auto == 0 {
			continue
		}
		set := []string{a.ID}
		for _, b := range list {
			p := s.ix.profiles[b.ID]
			if b.ID == a.ID || used[b.ID] || b.Name != "" || p == nil || p.scope != seed.scope || p.confirmed+p.auto == 0 {
				continue
			}
			sc := facecv.Similarity(&seed.mean, &p.mean)
			if a.Name != "" {
				sc = seed.score(&p.mean)
			}
			if sc < suggestThreshold {
				continue
			}
			no, err := s.pairRejected(ctx, a.ID, b.ID)
			if err != nil {
				return nil, err
			}
			if !no {
				set = append(set, b.ID)
			}
		}
		if len(set) > 1 {
			for _, id := range set {
				used[id] = true
			}
			out = append(out, set)
		}
	}
	return out, nil
}

// Unlink says that a person is none of the others: it leaves the link, and is not linked or joined with them again.
func (s *Service) Unlink(ctx context.Context, readable []string, user, personID string, others []string) error {
	ctx = context.WithoutCancel(ctx)
	if _, err := s.visiblePerson(ctx, readable, personID); err != nil {
		return err
	}
	for _, id := range others {
		if _, err := s.visiblePerson(ctx, readable, id); err != nil {
			return err
		}
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	for _, other := range others {
		if other == personID {
			continue
		}
		if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO rejections(face_id, person_id) SELECT id, ? FROM faces WHERE person_id = ?`, other, personID); err != nil {
			return err
		}
	}
	if err := s.db.log(ctx, tx, user, "reject", "", personID, "link"); err != nil {
		return err
	}
	return tx.Commit()
}

// NameLinked gives linked people one name: they become one person, with all their photos.
func (s *Service) NameLinked(ctx context.Context, readable []string, user string, ids []string, name string) (string, error) {
	ctx = context.WithoutCancel(ctx)
	clean, err := cleanName(name)
	if err != nil {
		return "", err
	}
	var linked []Person
	for _, id := range ids {
		p, err := s.visiblePerson(ctx, readable, id)
		if err != nil {
			return "", err
		}
		if len(linked) > 0 && p.Scope != linked[0].Scope {
			return "", ErrOtherScope
		}
		if !slices.ContainsFunc(linked, func(q Person) bool { return q.ID == p.ID }) {
			linked = append(linked, p)
		}
	}
	if len(linked) == 0 {
		return "", ErrNotFound
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	target := linked[0].ID
	if i := slices.IndexFunc(linked, func(p Person) bool { return p.Name != "" }); i >= 0 {
		target = linked[i].ID
	}
	other, err := s.findNamed(ctx, readable, linked[0].Scope, clean, target, false)
	if err != nil {
		return "", err
	}
	if other != "" {
		target = other
	}
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return "", err
	}
	defer tx.Rollback()
	changed := []string{target}
	for _, p := range linked {
		if p.ID == target {
			continue
		}
		if err := mergeTx(ctx, tx, p.ID, target); err != nil {
			return "", err
		}
		changed = append(changed, p.ID)
	}
	if _, err := tx.ExecContext(ctx, `UPDATE faces SET state = ? WHERE person_id = ? AND state = ?`, StateConfirmed, target, StateAuto); err != nil {
		return "", err
	}
	for _, q := range []string{`UPDATE people SET name = ? WHERE id = ?`, `UPDATE group_members SET name = ? WHERE person_id = ?`} {
		if _, err := tx.ExecContext(ctx, q, clean, target); err != nil {
			return "", err
		}
	}
	if err := rememberPlaces(ctx, tx, target); err != nil {
		return "", err
	}
	if err := s.db.log(ctx, tx, user, "name", "", target, ""); err != nil {
		return "", err
	}
	if err := tx.Commit(); err != nil {
		s.ix.built = false
		return "", err
	}
	s.refreshLocked(ctx, changed...)
	return target, nil
}

// recheckDone is the setting that says that the faces that the program placed have been looked at with the stricter
// limit of 2027-01-02.
const recheckDone = "recheck_2027_01"

// RecheckOnce takes a face out of its group without a name, one time, when it is no longer alike enough to the others,
// and groups it again. What users have said and named people stay as they are.
func (s *Service) RecheckOnce(ctx context.Context) error {
	done, err := s.db.Setting(ctx, recheckDone)
	if err != nil || done != "" {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	rows, err := s.db.db.QueryContext(ctx, `SELECT f.id, f.person_id, f.emb FROM faces f JOIN people p ON p.id = f.person_id
WHERE p.name IS NULL AND p.ignored = 0 AND f.state = ?`+isFace("f.")+` ORDER BY f.person_id`, StateAuto)
	if err != nil {
		return err
	}
	type member struct {
		id  string
		emb vec
	}
	groups := map[string][]member{}
	for rows.Next() {
		var id, person string
		var raw []byte
		if err := rows.Scan(&id, &person, &raw); err != nil {
			rows.Close()
			return err
		}
		e, err := decodeEmb(raw)
		if err != nil {
			rows.Close()
			return err
		}
		groups[person] = append(groups[person], member{id, e})
	}
	rows.Close()
	if err := rows.Err(); err != nil && !errors.Is(err, sql.ErrNoRows) {
		return err
	}
	var out []string
	for _, g := range groups {
		// The face that fits worst leaves first, until all that stay are alike enough to the rest.
		for len(g) > 1 {
			var sum [facecv.EmbeddingSize]float64
			for _, m := range g {
				for i, v := range m.emb {
					sum[i] += float64(v)
				}
			}
			worst, low := -1, float32(joinThreshold)
			for i, m := range g {
				rest := profile{auto: len(g) - 1, sumAuto: sum}
				for j, v := range m.emb {
					rest.sumAuto[j] -= float64(v)
				}
				rest.recompute()
				if x := facecv.Similarity(&m.emb, &rest.mean); x < low {
					worst, low = i, x
				}
			}
			if worst < 0 {
				break
			}
			out = append(out, g[worst].id)
			g = slices.Delete(g, worst, worst+1)
		}
	}
	for _, id := range out {
		if _, err := s.db.db.ExecContext(ctx, `UPDATE faces SET person_id = NULL WHERE id = ?`, id); err != nil {
			return err
		}
	}
	if err := s.regroupLocked(ctx); err != nil {
		return err
	}
	return s.db.SetSetting(ctx, recheckDone, "done")
}
