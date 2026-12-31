package people

import (
	"context"
	"slices"

	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
)

// Companion is a named person who is in photos together with another one.
type Companion struct {
	Person
	Photos []string // the photos that both are in
}

// Among returns the persons with a name who are in any of the photos, by name, each with the ones that they are in.
func (s *Service) Among(ctx context.Context, readable, photos []string) ([]Companion, error) {
	names, err := s.Names(ctx, readable)
	if err != nil {
		return nil, err
	}
	in, inArgs := inList(readable)
	hidden, hiddenArgs := visibility.Clause(ctx, "f.photo_id")
	found := map[string][]string{}
	for part := range slices.Chunk(photos, 500) {
		of, ofArgs := inList(part)
		args := append(append(append([]any{}, inArgs...), ofArgs...), hiddenArgs...)
		rows, err := s.db.db.QueryContext(ctx,
			`SELECT DISTINCT f.person_id, f.photo_id FROM faces f WHERE f.folder_id IN `+in+` AND f.photo_id IN `+of+` AND f.person_id IS NOT NULL`+
				` AND f.state != '`+StateIgnored+`'`+isFace("f.")+hidden, args...)
		if err != nil {
			return nil, err
		}
		for rows.Next() {
			var person, photo string
			if err := rows.Scan(&person, &photo); err != nil {
				rows.Close()
				return nil, err
			}
			found[person] = append(found[person], photo)
		}
		rows.Close()
		if err := rows.Err(); err != nil {
			return nil, err
		}
	}
	var out []Companion
	for _, p := range names {
		if len(found[p.ID]) > 0 {
			out = append(out, Companion{p, found[p.ID]})
		}
	}
	return out, nil
}

// Together returns every photo of a person that the user may see, newest first, and the people with a name who are in
// them too, by name.
func (s *Service) Together(ctx context.Context, readable []string, id string) ([]string, []Companion, error) {
	if _, err := s.Person(ctx, readable, id); err != nil {
		return nil, nil, err
	}
	in, inArgs := inList(readable)
	hidden, hiddenArgs := visibility.Clause(ctx, "f.photo_id")
	seen := `f.folder_id IN ` + in + ` AND f.state != '` + StateIgnored + `'` + isFace("f.") + hidden
	args := append(append([]any{id}, inArgs...), hiddenArgs...)
	rows, err := s.db.db.QueryContext(ctx,
		`SELECT f.photo_id FROM faces f WHERE f.person_id = ? AND `+seen+` GROUP BY f.photo_id ORDER BY MAX(f.taken_at) DESC, f.photo_id DESC`, args...)
	if err != nil {
		return nil, nil, err
	}
	defer rows.Close()
	var photos []string
	for rows.Next() {
		var photo string
		if err := rows.Scan(&photo); err != nil {
			return nil, nil, err
		}
		photos = append(photos, photo)
	}
	if err := rows.Err(); err != nil {
		return nil, nil, err
	}

	names, err := s.Names(ctx, readable)
	if err != nil {
		return nil, nil, err
	}
	both, err := s.db.db.QueryContext(ctx,
		`SELECT DISTINCT f.person_id, f.photo_id FROM faces f WHERE f.person_id != ? AND `+seen+
			` AND f.photo_id IN (SELECT o.photo_id FROM faces o WHERE o.person_id = ? AND o.state != '`+StateIgnored+`'`+isFace("o.")+`)`,
		append(args, id)...)
	if err != nil {
		return nil, nil, err
	}
	defer both.Close()
	shared := map[string][]string{}
	for both.Next() {
		var person, photo string
		if err := both.Scan(&person, &photo); err != nil {
			return nil, nil, err
		}
		shared[person] = append(shared[person], photo)
	}
	if err := both.Err(); err != nil {
		return nil, nil, err
	}
	var out []Companion
	for _, p := range names {
		if len(shared[p.ID]) > 0 {
			out = append(out, Companion{p, shared[p.ID]})
		}
	}
	return photos, out, nil
}
