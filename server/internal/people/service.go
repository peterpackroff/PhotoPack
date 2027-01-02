package people

import (
	"context"
	"crypto/rand"
	"database/sql"
	"encoding/json"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode"

	"github.com/Vandmollevej/PhotoPack/server/internal/facecv"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
)

func newID() string {
	b := make([]byte, 16)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	return hex.EncodeToString(b)
}

// Errors that a caller may show to the user.
var (
	// ErrBadName is returned for a name that is empty, too long, or has characters that are no part of a name.
	ErrBadName = errors.New("the name is not valid")
	// ErrOtherScope is returned when two people are asked to be one, but they are not in the same scope (one is in a folder
	// that keeps its people to itself).
	ErrOtherScope = errors.New("these two people are kept apart by the folder settings")
)

// Service holds what is known about the people in the photos. Every method that answers a user takes the folders that the
// user may read, and uses nothing else: a person, a face or a count that rests only on other folders does not exist.
type Service struct {
	db    *DB
	mu    sync.Mutex // guards ix and dirty, and orders every change
	ix    *index
	dirty map[string]bool // people whose profile changed, to be compared with the others
	now   func() time.Time

	following map[string]string              // by user: the person that the user named last in Face training
	shown     map[string]map[string][]string // by user and group: the faces that Face training showed last

	cropDir string // where the small pictures of the faces are kept ("" when they are not)

	captured CaptureDates // says when a photo was taken; nil when nothing does
}

// NewService creates the service on a database.
func NewService(db *DB) *Service {
	return &Service{db: db, ix: newIndex(), dirty: map[string]bool{}, now: time.Now, following: map[string]string{}, shown: map[string]map[string][]string{}}
}

func (s *Service) ensureIndex(ctx context.Context) error {
	if s.ix.built {
		return nil
	}
	return s.ix.build(ctx, s.db)
}

// Recording is what was found in one photo.
type Recording struct {
	PhotoID, FolderID string
	Scope             string
	TakenAt           time.Time
	Size              int64
	ModTime           time.Time
	Width, Height     int // of the upright picture: the boxes are kept as fractions of it
	Faces             []facecv.Face
	Turn              int    // the degrees clockwise that the picture was turned to stand upright
	Error             string // why the photo could not be read; it is then not tried again before it changes
}

func clamp(v float64) float64 { return max(0, min(1, v)) }

// Record stores the faces of a photo and places each in a person: in the one that it is most like if that is like enough,
// else in a new group. A photo that was read before is replaced, and the answers of users about its faces are kept for the
// faces that are in the same place again.
func (s *Service) Record(ctx context.Context, r Recording) (ids []string, err error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := s.ensureIndex(ctx); err != nil {
		return nil, err
	}
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, err
	}
	committed := false
	defer func() {
		if !committed {
			tx.Rollback()
			s.ix.built = false // the profiles may hold faces that were not saved
		}
	}()

	type old struct {
		id, person, state string
		x, y, w, h        float64
	}
	var olds []old
	query := `SELECT id, x, y, w, h, COALESCE(person_id, ''), state FROM faces WHERE photo_id = ? AND state != ?`
	// A picture that could not be read says nothing about its faces: they all stay.
	if r.Error != "" {
		query += ` AND 0`
	}
	rows, err := tx.QueryContext(ctx, query, r.PhotoID, StateManual)
	if err != nil {
		return nil, err
	}
	for rows.Next() {
		var o old
		if err := rows.Scan(&o.id, &o.x, &o.y, &o.w, &o.h, &o.person, &o.state); err != nil {
			rows.Close()
			return nil, err
		}
		olds = append(olds, o)
	}
	rows.Close()
	// The boxes of before are moved to where they lie now, so that what was said about a face stays with it.
	was, err := turnBefore(ctx, tx, r.PhotoID)
	if err != nil {
		return nil, err
	}
	if r.Error != "" {
		r.Turn = was
	}
	for i := range olds {
		o := &olds[i]
		o.x, o.y, o.w, o.h = turnBox(o.x, o.y, o.w, o.h, r.Turn-was)
	}
	rejectedBefore := map[string][]string{}
	for _, o := range olds {
		rj, err := rejectedPeople(ctx, tx, o.id)
		if err != nil {
			return nil, err
		}
		for p := range rj {
			rejectedBefore[o.id] = append(rejectedBefore[o.id], p)
		}
		if _, err := tx.ExecContext(ctx, `DELETE FROM rejections WHERE face_id = ?`, o.id); err != nil {
			return nil, err
		}
	}
	// When only the program is new, not the file, what a user confirmed stays, also where the face is not found again.
	var sameFile bool
	if err := tx.QueryRowContext(ctx, `SELECT COUNT(*) > 0 FROM analyzed WHERE photo_id = ? AND size = ? AND mtime = ?`,
		r.PhotoID, r.Size, r.ModTime.Unix()).Scan(&sameFile); err != nil {
		return nil, err
	}
	confirmed := map[string]Face{}
	for _, o := range olds {
		if sameFile && o.state == StateConfirmed && o.person != "" {
			f, err := scanFace(tx.QueryRowContext(ctx, `SELECT `+faceColumns+` FROM faces WHERE id = ?`, o.id))
			if err != nil {
				return nil, err
			}
			f.X, f.Y, f.W, f.H = o.x, o.y, o.w, o.h
			confirmed[o.id] = f
		}
		if _, err := tx.ExecContext(ctx, `DELETE FROM faces WHERE id = ?`, o.id); err != nil {
			return nil, err
		}
	}

	now := s.now().Unix()
	ids = make([]string, len(r.Faces))
	for i, ff := range r.Faces {
		if r.Width < 1 || r.Height < 1 {
			break
		}
		f := Face{
			ID: newID(), PhotoID: r.PhotoID, FolderID: r.FolderID, Scope: r.Scope, TakenAt: r.TakenAt,
			X: clamp(float64(ff.X) / float64(r.Width)), Y: clamp(float64(ff.Y) / float64(r.Height)),
			W: clamp(float64(ff.W) / float64(r.Width)), H: clamp(float64(ff.H) / float64(r.Height)),
			Score: float64(ff.Score), SizePx: float64(ff.Size()), Emb: ff.Embedding, State: StateAuto, Pose: ff.Pose,
		}
		// A face that was said not to be one stays ignored, also when its photo is read again.
		for i, o := range olds {
			if o.state != StateIgnored || overlapRatio(f.X, f.Y, f.W, f.H, o.x, o.y, o.w, o.h) < 0.4 {
				continue
			}
			f.ID, f.PersonID, f.State = o.id, o.person, StateIgnored
			olds[i].state = "" // taken: two faces cannot be the same one
			break
		}
		// A face that is where a confirmed face was keeps what the user said about it.
		for _, o := range olds {
			if f.State == StateIgnored {
				break
			}
			if o.state != StateConfirmed || o.person == "" || overlapRatio(f.X, f.Y, f.W, f.H, o.x, o.y, o.w, o.h) < 0.4 {
				continue
			}
			var scope string
			err := tx.QueryRowContext(ctx, `SELECT scope FROM people WHERE id = ?`, o.person).Scan(&scope)
			if err == nil && scope == r.Scope {
				f.PersonID, f.State = o.person, StateConfirmed
				delete(confirmed, o.id)
				for _, p := range rejectedBefore[o.id] {
					if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO rejections(face_id, person_id) VALUES(?, ?)`, f.ID, p); err != nil {
						return nil, err
					}
				}
				s.ix.built = false
				break
			}
		}
		if f.PersonID == "" && f.State != StateIgnored {
			f.PersonID, err = s.ix.placeNew(ctx, tx, &f, now)
			if err != nil {
				return nil, err
			}
		}
		if err := insertFace(ctx, tx, f); err != nil {
			return nil, err
		}
		if f.State != StateIgnored {
			s.dirty[f.PersonID] = true
		}
		ids[i] = f.ID
	}
	// The confirmed faces that were not found again are put back as they were.
	for id, f := range confirmed {
		if err := insertFace(ctx, tx, f); err != nil {
			return nil, err
		}
		for _, p := range rejectedBefore[id] {
			if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO rejections(face_id, person_id) VALUES(?, ?)`, id, p); err != nil {
				return nil, err
			}
		}
	}
	if _, err := tx.ExecContext(ctx, `
INSERT INTO analyzed(photo_id, folder_id, size, mtime, model_version, face_count, error, at) VALUES(?, ?, ?, ?, ?, ?, ?, ?)
ON CONFLICT(photo_id) DO UPDATE SET folder_id = excluded.folder_id, size = excluded.size, mtime = excluded.mtime,
  model_version = excluded.model_version, face_count = excluded.face_count, error = excluded.error, at = excluded.at`,
		r.PhotoID, r.FolderID, r.Size, r.ModTime.Unix(), facecv.ModelVersion, len(r.Faces), r.Error, now); err != nil {
		return nil, err
	}
	if len(olds) > 0 {
		if err := deleteEmptyPeople(ctx, tx); err != nil {
			return nil, err
		}
		s.ix.built = false
	}
	if err := tx.Commit(); err != nil {
		return nil, err
	}
	committed = true
	for _, o := range olds {
		if _, kept := confirmed[o.id]; !kept {
			s.removeCrops(o.id)
		}
	}
	return ids, nil
}

func overlapRatio(ax, ay, aw, ah, bx, by, bw, bh float64) float64 {
	x1, y1 := max(ax, bx), max(ay, by)
	x2, y2 := min(ax+aw, bx+bw), min(ay+ah, by+bh)
	if x2 <= x1 || y2 <= y1 {
		return 0
	}
	inter := (x2 - x1) * (y2 - y1)
	return inter / (aw*ah + bw*bh - inter)
}

// A person with a name is never deleted on its own: a user made the name. Without faces the person is not shown.
func deleteEmptyPeople(ctx context.Context, x execer) error {
	_, err := x.ExecContext(ctx, `DELETE FROM people WHERE name IS NULL AND NOT EXISTS (SELECT 1 FROM faces WHERE faces.person_id = people.id)`)
	return err
}

// Forget removes what was found in photos that are no longer in the library.
func (s *Service) Forget(ctx context.Context, photoIDs []string) error {
	if len(photoIDs) == 0 {
		return nil
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	var faceIDs []string
	for _, id := range photoIDs {
		rows, err := tx.QueryContext(ctx, `SELECT id FROM faces WHERE photo_id = ?`, id)
		if err != nil {
			return err
		}
		for rows.Next() {
			var fid string
			if err := rows.Scan(&fid); err != nil {
				rows.Close()
				return err
			}
			faceIDs = append(faceIDs, fid)
		}
		rows.Close()
		for _, q := range []string{
			`DELETE FROM rejections WHERE face_id IN (SELECT id FROM faces WHERE photo_id = ?)`,
			`DELETE FROM faces WHERE photo_id = ?`,
			`DELETE FROM analyzed WHERE photo_id = ?`,
		} {
			if _, err := tx.ExecContext(ctx, q, id); err != nil {
				return err
			}
		}
	}
	if err := deleteEmptyPeople(ctx, tx); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	s.ix.built = false
	s.removeCrops(faceIDs...)
	return nil
}

// Consolidate joins groups of faces that are alike, so one person does not stay in many groups. Two groups without a name
// become one when they are alike enough (mergeThreshold), unless a user has said that they are not the same. A named
// person is left alone: only a user puts faces in one.
// It looks at the groups that changed since the last time only.
func (s *Service) Consolidate(ctx context.Context) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := s.ensureIndex(ctx); err != nil {
		return err
	}
	for len(s.dirty) > 0 {
		if err := ctx.Err(); err != nil {
			return err
		}
		var id string
		for k := range s.dirty {
			id = k
			break
		}
		delete(s.dirty, id)
		g := s.ix.profiles[id]
		if g == nil || g.named || g.ignored || g.confirmed+g.auto == 0 {
			continue
		}
		var bestID string
		var best float32 = mergeThreshold
		for pid, p := range s.ix.byScope[g.scope] {
			if pid == id || p.named || p.ignored || p.confirmed+p.auto == 0 {
				continue
			}
			if sc := facecv.Similarity(&g.mean, &p.mean); sc >= best {
				bestID, best = pid, sc
			}
		}
		if bestID == "" {
			continue
		}
		p := s.ix.profiles[bestID]
		from, into := g, p
		// Of the two groups the bigger is kept.
		if g.confirmed+g.auto > p.confirmed+p.auto {
			from, into = p, g
		}
		rejected, err := s.pairRejected(ctx, from.id, into.id)
		if err != nil {
			return err
		}
		if rejected {
			continue
		}
		if err := s.mergeInto(ctx, from.id, into.id); err != nil {
			return err
		}
		s.dirty[into.id] = true
	}
	return nil
}

// pairRejected tells whether a user has said that a face of one of the two people is not the other.
func (s *Service) pairRejected(ctx context.Context, a, b string) (bool, error) {
	var n int
	err := s.db.db.QueryRowContext(ctx, `
SELECT COUNT(*) FROM rejections r JOIN faces f ON f.id = r.face_id
WHERE (f.person_id = ? AND r.person_id = ?) OR (f.person_id = ? AND r.person_id = ?)`, a, b, b, a).Scan(&n)
	return n > 0, err
}

// mergeInto moves every face of one person to another and removes the first. It must be called with s.mu held.
func (s *Service) mergeInto(ctx context.Context, from, into string) error {
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if err := mergeTx(ctx, tx, from, into); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	if f, t := s.ix.profiles[from], s.ix.profiles[into]; f != nil && t != nil {
		for i := range f.sumConf {
			t.sumConf[i] += f.sumConf[i]
			t.sumAuto[i] += f.sumAuto[i]
		}
		t.confirmed += f.confirmed
		t.auto += f.auto
		t.exemplars = append(t.exemplars, f.exemplars...)
		if len(t.exemplars) > maxExemplars {
			t.exemplars = t.exemplars[len(t.exemplars)-maxExemplars:]
		}
		t.recompute()
		s.ix.remove(from)
	} else {
		s.ix.built = false
	}
	delete(s.dirty, from)
	return nil
}

func mergeTx(ctx context.Context, x execer, from, into string) error {
	// A day that only the one that goes knows is kept.
	if _, err := x.ExecContext(ctx, `
UPDATE people SET born = CASE born WHEN '' THEN COALESCE((SELECT born FROM people WHERE id = ?2), '') ELSE born END,
  died = CASE died WHEN '' THEN COALESCE((SELECT died FROM people WHERE id = ?2), '') ELSE died END
WHERE id = ?1`, into, from); err != nil {
		return err
	}
	// A group that holds the one now holds the other.
	if _, err := x.ExecContext(ctx, `
INSERT OR IGNORE INTO group_members(group_id, person_id, name)
SELECT group_id, ?1, COALESCE((SELECT name FROM people WHERE id = ?1), name) FROM group_members WHERE person_id = ?2`, into, from); err != nil {
		return err
	}
	if _, err := x.ExecContext(ctx, `DELETE FROM group_members WHERE person_id = ?`, from); err != nil {
		return err
	}
	for _, q := range []string{
		`UPDATE faces SET person_id = ? WHERE person_id = ?`,
	} {
		if _, err := x.ExecContext(ctx, q, into, from); err != nil {
			return err
		}
	}
	for _, q := range []string{
		`DELETE FROM rejections WHERE person_id = ?`,
		`DELETE FROM people WHERE id = ?`,
	} {
		if _, err := x.ExecContext(ctx, q, from); err != nil {
			return err
		}
	}
	return nil
}

// ---- What a user may see ------------------------------------------------------------------------------------------

// Person is a person as a user sees it: only the faces and photos in folders the user may read are counted.
type Person struct {
	ID        string
	Name      string // "" when nobody has named the person yet
	Faces     int
	Photos    int
	CoverFace string
	Scope     string
}

// PeopleQuery says which people to list.
type PeopleQuery struct {
	// Filter is "" or "all" (the people with a name, and the groups of at least MinPhotos photos), "named" or "unnamed".
	Filter    string
	MinPhotos int  // default 3
	FrontOnly bool // groups without a name are made of faces seen from the front only
	Limit     int  // default 100, at most 500
	Offset    int
}

func (s *Service) listPeople(ctx context.Context, readable []string, one string, q PeopleQuery) ([]Person, error) {
	if len(readable) == 0 {
		return nil, nil
	}
	where, having, args := peopleSelection(ctx, readable, one, q)
	limit := q.Limit
	if limit <= 0 || limit > 501 { // 500 for the caller, and one more to see whether there is a next page
		limit = 100
	}
	coverIn, coverArgs := inList(readable)
	coverHidden, coverHiddenArgs := visibility.Clause(ctx, "c.photo_id")
	coverArgs = append(coverArgs, coverHiddenArgs...)
	all := append(append([]any{}, coverArgs...), args...)
	all = append(all, limit, max(0, q.Offset))
	query := `
SELECT p.id, COALESCE(p.name, ''), p.scope, COUNT(*), COUNT(DISTINCT f.photo_id),
  (SELECT c.id FROM faces c WHERE c.person_id = p.id AND c.folder_id IN ` + coverIn + ` AND c.state != '` + StateIgnored + `'` + isFace("c.") + coverHidden + `
   ORDER BY ` + newestFirst("c.") + ` LIMIT 1)
FROM people p JOIN faces f ON f.person_id = p.id
WHERE ` + where + `
GROUP BY p.id ` + having + `
ORDER BY (p.name IS NULL), COUNT(DISTINCT f.photo_id) DESC, p.id
LIMIT ? OFFSET ?`
	rows, err := s.db.db.QueryContext(ctx, query, all...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Person
	for rows.Next() {
		var p Person
		var cover sql.NullString
		if err := rows.Scan(&p.ID, &p.Name, &p.Scope, &p.Faces, &p.Photos, &cover); err != nil {
			return nil, err
		}
		p.CoverFace = cover.String
		out = append(out, p)
	}
	return out, rows.Err()
}

// peopleSelection is which faces and which groups a list of people is made of.
func peopleSelection(ctx context.Context, readable []string, one string, q PeopleQuery) (where, having string, args []any) {
	in, args := inList(readable)
	hidden, hiddenArgs := visibility.Clause(ctx, "f.photo_id")
	where = `p.ignored = 0 AND f.folder_id IN ` + in + ` AND f.state != '` + StateIgnored + `'` + isFace("f.") + hidden
	if q.FrontOnly {
		where += ` AND (p.name IS NOT NULL OR ` + fromFront("f.") + `)`
	}
	args = append(args, hiddenArgs...)
	if one != "" {
		return where + ` AND p.id = ?`, "", append(args, one)
	}
	minPhotos := q.MinPhotos
	if minPhotos <= 0 {
		minPhotos = 3
	}
	switch q.Filter {
	case "named":
		having = `HAVING p.name IS NOT NULL`
	case "unnamed":
		having = `HAVING p.name IS NULL AND COUNT(DISTINCT f.photo_id) >= ` + strconv.Itoa(minPhotos)
	default:
		having = `HAVING p.name IS NOT NULL OR COUNT(DISTINCT f.photo_id) >= ` + strconv.Itoa(minPhotos)
	}
	return where, having, args
}

// CountPeople is how many people the list holds, over all its pages.
func (s *Service) CountPeople(ctx context.Context, readable []string, q PeopleQuery) (int, error) {
	if len(readable) == 0 {
		return 0, nil
	}
	where, having, args := peopleSelection(ctx, readable, "", q)
	var n int
	err := s.db.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM (SELECT p.id FROM people p JOIN faces f ON f.person_id = p.id WHERE `+
		where+` GROUP BY p.id `+having+`)`, args...).Scan(&n)
	return n, err
}

// People lists the people that the user can see.
func (s *Service) People(ctx context.Context, readable []string, q PeopleQuery) ([]Person, error) {
	return s.listPeople(ctx, readable, "", q)
}

// Person returns one person, or ErrNotFound when the user can see none of the person's photos.
func (s *Service) Person(ctx context.Context, readable []string, id string) (Person, error) {
	got, err := s.listPeople(ctx, readable, id, PeopleQuery{Limit: 1})
	if err != nil {
		return Person{}, err
	}
	if len(got) == 0 {
		return Person{}, ErrNotFound
	}
	return got[0], nil
}

// PhotoRef is a photo that a person is in.
type PhotoRef struct {
	ID      string
	TakenAt time.Time
}

// PersonPhotos lists the photos of a person that the user may read, newest first, one page at a time. The cursor is the
// one of the page before ("" for the first); the next cursor is "" at the end.
func (s *Service) PersonPhotos(ctx context.Context, readable []string, id, cursor string, limit int) ([]PhotoRef, string, error) {
	if _, err := s.Person(ctx, readable, id); err != nil {
		return nil, "", err
	}
	if limit <= 0 || limit > 500 {
		limit = 100
	}
	in, args := inList(readable)
	args = append([]any{id}, args...)
	where := `person_id = ? AND folder_id IN ` + in + ` AND state != '` + StateIgnored + `'` + isFace("")
	hidden, hiddenArgs := visibility.Clause(ctx, "photo_id")
	where += hidden
	args = append(args, hiddenArgs...)
	having := ""
	if cursor != "" {
		raw, err := base64.RawURLEncoding.DecodeString(cursor)
		if err != nil {
			return nil, "", errors.New("bad cursor")
		}
		at, photo, ok := strings.Cut(string(raw), "|")
		n, perr := strconv.ParseInt(at, 10, 64)
		if !ok || perr != nil || photo == "" {
			return nil, "", errors.New("bad cursor")
		}
		having = `HAVING (MAX(taken_at) < ? OR (MAX(taken_at) = ? AND photo_id < ?))`
		args = append(args, n, n, photo)
	}
	args = append(args, limit+1)
	rows, err := s.db.db.QueryContext(ctx,
		`SELECT photo_id, MAX(taken_at) FROM faces WHERE `+where+` GROUP BY photo_id `+having+` ORDER BY MAX(taken_at) DESC, photo_id DESC LIMIT ?`, args...)
	if err != nil {
		return nil, "", err
	}
	defer rows.Close()
	var out []PhotoRef
	for rows.Next() {
		var p PhotoRef
		var at int64
		if err := rows.Scan(&p.ID, &at); err != nil {
			return nil, "", err
		}
		p.TakenAt = time.Unix(at, 0).UTC()
		out = append(out, p)
	}
	if err := rows.Err(); err != nil {
		return nil, "", err
	}
	next := ""
	if len(out) > limit {
		out = out[:limit]
		last := out[len(out)-1]
		next = base64.RawURLEncoding.EncodeToString([]byte(strconv.FormatInt(last.TakenAt.Unix(), 10) + "|" + last.ID))
	}
	return out, next, nil
}

// FaceRef is one face of a person, as the user sees it.
type FaceRef struct {
	ID        string
	PhotoID   string
	Confirmed bool // a user has said that the face is this person
}

// PersonFaces lists the faces of a person that the user may see, the confirmed and the clearest first, a page at a time
// (limit at most 500). It is for taking a wrong face out of a person.
func (s *Service) PersonFaces(ctx context.Context, readable []string, id string, offset, limit int) ([]FaceRef, error) {
	if _, err := s.Person(ctx, readable, id); err != nil {
		return nil, err
	}
	if limit <= 0 || limit > 501 { // 500 for the caller, and one more to see whether there is a next page
		limit = 100
	}
	in, args := inList(readable)
	args = append([]any{id}, args...)
	hidden, hiddenArgs := visibility.Clause(ctx, "photo_id")
	args = append(append(args, hiddenArgs...), limit, max(0, offset))
	rows, err := s.db.db.QueryContext(ctx, `
SELECT id, photo_id, state FROM faces WHERE person_id = ? AND folder_id IN `+in+` AND state != '`+StateIgnored+`'`+isFace("")+hidden+`
ORDER BY (state = '`+StateConfirmed+`') DESC, score * MIN(size_px, 400.0) DESC, id LIMIT ? OFFSET ?`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []FaceRef
	for rows.Next() {
		var f FaceRef
		var state string
		if err := rows.Scan(&f.ID, &f.PhotoID, &state); err != nil {
			return nil, err
		}
		f.Confirmed = state == StateConfirmed
		out = append(out, f)
	}
	return out, rows.Err()
}

func inReadable(readable []string, folderID string) bool {
	for _, id := range readable {
		if id == folderID {
			return true
		}
	}
	return false
}

// VisibleFace returns a face, or ErrNotFound when it lies in a folder that the user may not read (or the face was ignored).
func (s *Service) VisibleFace(ctx context.Context, readable []string, id string) (Face, error) {
	f, err := s.db.Face(ctx, id)
	if err != nil {
		return Face{}, err
	}
	if !inReadable(readable, f.FolderID) || f.State == StateIgnored || s.hiddenPhoto(ctx, f.PhotoID) {
		return Face{}, ErrNotFound
	}
	return f, nil
}

// hiddenPhoto says whether the photo lies in a sub-folder that the caller may not see. It fails closed.
func (s *Service) hiddenPhoto(ctx context.Context, photoID string) bool {
	hidden, args := visibility.Clause(ctx, "?")
	if hidden == "" {
		return false
	}
	var ok int
	err := s.db.db.QueryRowContext(ctx, `SELECT 1 WHERE 1`+hidden, append([]any{photoID}, args...)...).Scan(&ok)
	return err != nil
}

// ---- Face training -----------------------------------------------------------------------------------------------

// Suggestion is a named person that a group of faces looks like.
type Suggestion struct {
	PersonID   string
	Name       string
	Similarity float32
	CoverFace  string // the face shown beside the name
}

// TrainingItem is a group of faces that nobody has named, to be asked about.
type TrainingItem struct {
	PersonID string
	Faces    []string // the best faces of the group, as the user sees them
	FaceCnt  int
	Photos   int
	Suggest  []Suggestion
}

// sampleFaces is how many faces of a group are shown at a time. A name is given to the shown faces only.
const sampleFaces = 4

// skipFor is how long a group that was skipped is left alone.
const skipFor = 24 * time.Hour

// newestOf is the face that a person is known by, as the user sees it.
func (s *Service) newestOf(ctx context.Context, readable []string, personID string) ([]string, error) {
	in, args := inList(readable)
	args = append([]any{personID}, args...)
	hidden, hiddenArgs := visibility.Clause(ctx, "photo_id")
	args = append(args, hiddenArgs...)
	var id string
	err := s.db.db.QueryRowContext(ctx, `
SELECT id FROM faces WHERE person_id = ? AND folder_id IN `+in+` AND state != '`+StateIgnored+`'`+isFace("")+hidden+`
ORDER BY `+newestFirst("")+` LIMIT 1`, args...).Scan(&id)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	return []string{id}, nil
}

// newestFirst is the order in which the face that a person is known by is chosen: the photo that was taken last, where the
// person is the oldest and the easiest to know (the owner, 2027-01-02). A photo without a date of its own only has the
// day that its file was changed, so it comes after those with one.
func newestFirst(prefix string) string {
	return prefix + `dated DESC, ` + prefix + `taken_at DESC, ` + fromFront(prefix) + ` DESC, (` + prefix + `state = '` + StateConfirmed + `') DESC, ` +
		prefix + `score * MIN(` + prefix + `size_px, 400.0) DESC, ` + prefix + `id`
}

// SyncDates gives the faces of a folder the dates that the index has now: it may have found a better date since a photo
// was read.
func (s *Service) SyncDates(ctx context.Context, folderID string, photos map[string]store.Photo) error {
	if len(photos) == 0 {
		return nil
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	type date struct {
		taken int64
		dated bool
	}
	rows, err := s.db.db.QueryContext(ctx, `SELECT DISTINCT photo_id, taken_at, dated FROM faces WHERE folder_id = ?`, folderID)
	if err != nil {
		return err
	}
	defer rows.Close()
	have := map[string]date{}
	for rows.Next() {
		var id string
		var d date
		if err := rows.Scan(&id, &d.taken, &d.dated); err != nil {
			return err
		}
		have[id] = d
	}
	if err := rows.Err(); err != nil {
		return err
	}
	rows.Close()
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	for _, p := range photos {
		now := date{p.TakenAt.Unix(), p.Dated}
		if old, ok := have[p.ID]; ok && old != now {
			if _, err := tx.ExecContext(ctx, `UPDATE faces SET taken_at = ?, dated = ? WHERE photo_id = ?`, now.taken, now.dated, p.ID); err != nil {
				return err
			}
		}
	}
	return tx.Commit()
}

func (s *Service) sampleOf(ctx context.Context, readable []string, personID string, n int, frontOnly bool) ([]string, error) {
	in, args := inList(readable)
	args = append([]any{personID}, args...)
	hidden, hiddenArgs := visibility.Clause(ctx, "photo_id")
	args = append(append(args, hiddenArgs...), n)
	front := ""
	if frontOnly {
		front = ` AND ` + fromFront("")
	}
	rows, err := s.db.db.QueryContext(ctx, `
SELECT id FROM faces WHERE person_id = ? AND folder_id IN `+in+` AND state != '`+StateIgnored+`'`+isFace("")+front+hidden+`
ORDER BY (state = '`+StateConfirmed+`') DESC, `+fromFront("")+` DESC, score * MIN(size_px, 400.0) DESC, id LIMIT ?`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var ids []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			return nil, err
		}
		ids = append(ids, id)
	}
	return ids, rows.Err()
}

// candidate is a face of a group that may be shown.
type candidate struct {
	id    string
	emb   vec
	photo string
	day   string // the day the photo was taken, "" when that is not surely known
}

// candidatesOf lists the faces of a group that the user may see and that were not skipped in the last day, in the order of sampleOf.
func (s *Service) candidatesOf(ctx context.Context, readable []string, groupID string, frontOnly bool) ([]candidate, error) {
	in, args := inList(readable)
	args = append([]any{groupID}, args...)
	hidden, hiddenArgs := visibility.Clause(ctx, "photo_id")
	args = append(append(args, hiddenArgs...), s.now().Add(-skipFor).Unix())
	front := ""
	if frontOnly {
		front = ` AND ` + fromFront("")
	}
	rows, err := s.db.db.QueryContext(ctx, `
SELECT id, emb, photo_id FROM faces WHERE person_id = ? AND folder_id IN `+in+` AND state NOT IN ('`+StateIgnored+`', '`+StateManual+`')`+isFace("")+front+hidden+` AND skipped_at < ?
ORDER BY (state = '`+StateConfirmed+`') DESC, `+fromFront("")+` DESC, score * MIN(size_px, 400.0) DESC, id`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []candidate
	for rows.Next() {
		var c candidate
		var raw []byte
		if err := rows.Scan(&c.id, &raw, &c.photo); err != nil {
			return nil, err
		}
		if c.emb, err = decodeEmb(raw); err != nil {
			return nil, err
		}
		out = append(out, c)
	}
	return out, rows.Err()
}

// dateCandidates fills in the day of each face, when one of the named people has a day that it must be held against.
func (s *Service) dateCandidates(ctx context.Context, faces []candidate, named []*profile) {
	for _, p := range named {
		if p.born != "" || p.died != "" {
			for i := range faces {
				faces[i].day = s.takenDay(ctx, faces[i].photo)
			}
			return
		}
	}
}

// rejectedIn is who the faces of a group are not, by face, as the users have said.
func (s *Service) rejectedIn(ctx context.Context, groupID string) (map[string]map[string]bool, error) {
	rows, err := s.db.db.QueryContext(ctx, `SELECT r.face_id, r.person_id FROM rejections r JOIN faces f ON f.id = r.face_id WHERE f.person_id = ?`, groupID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]map[string]bool{}
	for rows.Next() {
		var face, person string
		if err := rows.Scan(&face, &person); err != nil {
			return nil, err
		}
		if out[face] == nil {
			out[face] = map[string]bool{}
		}
		out[face][person] = true
	}
	return out, rows.Err()
}

// namedIn is the people with a name that the user can see, by scope.
func (s *Service) namedIn(ctx context.Context, readable []string) (map[string][]*profile, map[string]string, error) {
	const page = 501
	var people []Person
	for {
		more, err := s.listPeople(ctx, readable, "", PeopleQuery{Filter: "named", Limit: page, Offset: len(people)})
		if err != nil {
			return nil, nil, err
		}
		if people = append(people, more...); len(more) < page {
			break
		}
	}
	byScope, names := map[string][]*profile{}, map[string]string{}
	for _, p := range people {
		if g := s.ix.profiles[p.ID]; g != nil && g.confirmed+g.auto > 0 {
			byScope[p.Scope] = append(byScope[p.Scope], g)
			names[p.ID] = p.Name
		}
	}
	return byScope, names, nil
}

// looksLike picks at most n faces that look like a person and like nobody else more, the most alike first.
func looksLike(faces []candidate, who *profile, named []*profile, rejected map[string]map[string]bool, n int) []candidate {
	type scored struct {
		at    int
		score float32
	}
	var list []scored
	for i := range faces {
		if rejected[faces[i].id][who.id] || !who.alive(faces[i].day) {
			continue
		}
		if x := who.score(&faces[i].emb); x >= suggestThreshold {
			list = append(list, scored{i, x})
		}
	}
	sort.SliceStable(list, func(i, j int) bool { return list[i].score > list[j].score })
	var out []candidate
next:
	for _, l := range list {
		f := &faces[l.at]
		for _, p := range named {
			if p != who && !rejected[f.id][p.id] && p.alive(f.day) && p.score(&f.emb) > l.score {
				continue next
			}
		}
		if out = append(out, *f); len(out) == n {
			break
		}
	}
	return out
}

// alike picks the faces of a group that are shown together: the clearest one, and those that look like the same person. A
// big group may hold several people who are alike, such as sisters.
func alike(faces []candidate, named []*profile, rejected map[string]map[string]bool, n int) []candidate {
	if len(faces) == 0 {
		return nil
	}
	first := faces[0]
	var who *profile
	var best float32 = suggestThreshold
	for _, p := range named {
		if x := p.score(&first.emb); x >= best && !rejected[first.id][p.id] && p.alive(first.day) {
			who, best = p, x
		}
	}
	out := []candidate{first}
	if who != nil {
		for _, f := range looksLike(faces, who, named, rejected, n) {
			if f.id != first.id && len(out) < n {
				out = append(out, f)
			}
		}
		return out
	}
	for i := 1; i < len(faces) && len(out) < n; i++ {
		if facecv.Similarity(&first.emb, &faces[i].emb) >= joinThreshold {
			out = append(out, faces[i])
		}
	}
	return out
}

// followFrom is how alike a group and the followed person must be for the faces of the group to be looked through. It is
// lower than for one face, as the group may hold others too.
const followFrom = 0.25

// near is how alike a group is to the person p, or -1 when the group is in another scope or too far from p to hold a face of p.
func (p *profile) near(g *profile) float32 {
	if g.scope != p.scope {
		return -1
	}
	from := float32(followFrom)
	if g.confirmed+g.auto == 1 {
		from = suggestThreshold
	}
	if x := p.score(&g.mean); x >= from {
		return x
	}
	return -1
}

// Training lists the groups that nobody has named yet and that the user can see, the biggest first (one answer then
// names the most faces), each with some faces of one person and the people that those look like. After the user has said
// who somebody is, the faces that look like that person come first, until there are none left (the owner, 2026-12-30).
func (s *Service) Training(ctx context.Context, readable []string, user string, limit, minPhotos int, frontOnly bool) ([]TrainingItem, error) {
	if len(readable) == 0 {
		return nil, nil
	}
	if limit <= 0 || limit > 20 {
		limit = 5
	}
	in, args := inList(readable)
	hidden, hiddenArgs := visibility.Clause(ctx, "f.photo_id")
	args = append(append(args, hiddenArgs...), s.now().Add(-skipFor).Unix())
	front := isFace("f.")
	if frontOnly {
		front += ` AND ` + fromFront("f.")
	}
	rows, err := s.db.db.QueryContext(ctx, `
SELECT p.id, COUNT(*), COUNT(DISTINCT f.photo_id)
FROM people p JOIN faces f ON f.person_id = p.id
WHERE p.name IS NULL AND p.ignored = 0 AND f.folder_id IN `+in+` AND f.state != '`+StateIgnored+`'`+front+hidden+` AND f.skipped_at < ?
GROUP BY p.id ORDER BY COUNT(*) DESC, MAX(f.score) DESC, p.id`, args...)
	if err != nil {
		return nil, err
	}
	var groups []TrainingItem
	for rows.Next() {
		var it TrainingItem
		if err := rows.Scan(&it.PersonID, &it.FaceCnt, &it.Photos); err != nil {
			rows.Close()
			return nil, err
		}
		groups = append(groups, it)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return nil, err
	}

	s.mu.Lock()
	defer s.mu.Unlock()
	if err := s.ensureIndex(ctx); err != nil {
		return nil, err
	}
	named, names, err := s.namedIn(ctx, readable)
	if err != nil {
		return nil, err
	}
	shown := map[string][]string{}
	finish := func(it *TrainingItem, g *profile, faces []candidate, rejected map[string]map[string]bool) error {
		for _, f := range faces {
			it.Faces = append(it.Faces, f.id)
		}
		shown[it.PersonID] = it.Faces
		if g == nil || len(faces) == 0 {
			return nil
		}
		var found []match
	people:
		for _, p := range named[g.scope] {
			var sum float32
			for i := range faces {
				if rejected[faces[i].id][p.id] || !p.alive(faces[i].day) {
					continue people
				}
				sum += p.score(&faces[i].emb)
			}
			if x := sum / float32(len(faces)); x >= suggestThreshold {
				found = append(found, match{p.id, x})
			}
		}
		sort.Slice(found, func(i, j int) bool {
			if found[i].Score != found[j].Score {
				return found[i].Score > found[j].Score
			}
			return found[i].ID < found[j].ID
		})
		for _, m := range found[:min(len(found), 3)] {
			cover, err := s.newestOf(ctx, readable, m.ID)
			if err != nil {
				return err
			}
			sg := Suggestion{PersonID: m.ID, Name: names[m.ID], Similarity: m.Score}
			if len(cover) > 0 {
				sg.CoverFace = cover[0]
			}
			it.Suggest = append(it.Suggest, sg)
		}
		return nil
	}

	var items []TrainingItem
	followed := ""
	if who := s.ix.profiles[s.following[user]]; who != nil && names[who.id] != "" {
		type near struct {
			at    int
			score float32
		}
		var list []near
		for i := range groups {
			if g := s.ix.profiles[groups[i].PersonID]; g != nil {
				if x := who.near(g); x >= 0 {
					list = append(list, near{i, x})
				}
			}
		}
		sort.SliceStable(list, func(i, j int) bool { return list[i].score > list[j].score })
		for _, l := range list {
			it := groups[l.at]
			faces, err := s.candidatesOf(ctx, readable, it.PersonID, frontOnly)
			if err != nil {
				return nil, err
			}
			rejected, err := s.rejectedIn(ctx, it.PersonID)
			if err != nil {
				return nil, err
			}
			s.dateCandidates(ctx, faces, named[who.scope])
			if faces = looksLike(faces, who, named[who.scope], rejected, sampleFaces); len(faces) == 0 {
				continue
			}
			if err := finish(&it, s.ix.profiles[it.PersonID], faces, rejected); err != nil {
				return nil, err
			}
			items, followed = append(items, it), it.PersonID
			break
		}
		if followed == "" {
			delete(s.following, user)
		}
	}
	for _, it := range groups {
		if len(items) == limit {
			break
		}
		if it.PersonID == followed || it.Photos < minPhotos {
			continue
		}
		faces, err := s.candidatesOf(ctx, readable, it.PersonID, frontOnly)
		if err != nil {
			return nil, err
		}
		rejected, err := s.rejectedIn(ctx, it.PersonID)
		if err != nil {
			return nil, err
		}
		g := s.ix.profiles[it.PersonID]
		var known []*profile
		if g != nil {
			known = named[g.scope]
		}
		s.dateCandidates(ctx, faces, known)
		if err := finish(&it, g, alike(faces, known, rejected, sampleFaces), rejected); err != nil {
			return nil, err
		}
		items = append(items, it)
	}
	s.shown[user] = shown
	return items, nil
}

// cleanName makes a name tidy: no leading, trailing or repeated spaces, no control characters, at most 80 characters.
func cleanName(name string) (string, error) {
	var b strings.Builder
	space := false
	for _, r := range strings.TrimSpace(name) {
		switch {
		case unicode.IsControl(r):
			return "", ErrBadName
		case unicode.IsSpace(r):
			space = true
		default:
			if space {
				b.WriteByte(' ')
				space = false
			}
			b.WriteRune(r)
		}
	}
	out := b.String()
	if out == "" || len([]rune(out)) > 80 {
		return "", ErrBadName
	}
	return out, nil
}

// visiblePerson checks that the user sees the person, and returns its scope.
func (s *Service) visiblePerson(ctx context.Context, readable []string, id string) (Person, error) {
	p, err := s.Person(ctx, readable, id)
	return p, err
}

// confirmSample marks the best faces of a person that the user can see as confirmed: the user has looked at them and
// said who it is. They are what the person's profile is made of from then on.
func (s *Service) confirmSample(ctx context.Context, tx execer, readable []string, personID string) error {
	ids, err := s.sampleOf(ctx, readable, personID, sampleFaces, false)
	if err != nil {
		return err
	}
	for _, id := range ids {
		if _, err := tx.ExecContext(ctx, `UPDATE faces SET state = ? WHERE id = ? AND state = ?`, StateConfirmed, id, StateAuto); err != nil {
			return err
		}
	}
	return nil
}

// NameResult says what naming a person did.
type NameResult struct {
	PersonID   string // the person that now has the name
	MergedInto string // set when a person with that name already existed and the faces went to that one
}

// shownFaces is the faces of a group that a user's answer is about: those that the app says it showed, or, when it does
// not say, the ones that the server shows. Nothing that the user has not seen is in it. It must be called with s.mu held.
func (s *Service) shownFaces(ctx context.Context, readable []string, user, groupID string, faces []string) ([]string, error) {
	if len(faces) == 0 {
		faces = s.shown[user][groupID]
	}
	if len(faces) == 0 {
		front, err := s.FrontOnly(ctx, user)
		if err != nil {
			return nil, err
		}
		return s.sampleOf(ctx, readable, groupID, sampleFaces, front)
	}
	if len(faces) > sampleFaces {
		faces = faces[:sampleFaces]
	}
	var out []string
	for _, id := range faces {
		f, err := s.VisibleFace(ctx, readable, id)
		if errors.Is(err, ErrNotFound) {
			continue
		}
		if err != nil {
			return nil, err
		}
		if f.PersonID == groupID {
			out = append(out, id)
		}
	}
	if len(out) == 0 {
		return nil, ErrNotFound
	}
	return out, nil
}

// moveFaces puts the shown faces in a person, as what the user has said.
func moveFaces(ctx context.Context, x execer, faces []string, into string) error {
	for _, id := range faces {
		if _, err := x.ExecContext(ctx, `DELETE FROM rejections WHERE face_id = ? AND person_id = ?`, id, into); err != nil {
			return err
		}
		if _, err := x.ExecContext(ctx, `UPDATE faces SET person_id = ?, state = ? WHERE id = ?`, into, StateConfirmed, id); err != nil {
			return err
		}
	}
	return nil
}

// Name gives a name. A person that has a name already is renamed, with every face. Of a group without a name only the
// shown faces (faces; see shownFaces) get the name: the others stay in the group and are asked about later. When a person
// that the user can see already has the name (capital letters do not count), the faces go to that one.
func (s *Service) Name(ctx context.Context, readable []string, user, personID, name string, faces ...string) (NameResult, error) {
	// An answer is carried through also when the app goes away before the server is done with it.
	ctx = context.WithoutCancel(ctx)
	clean, err := cleanName(name)
	if err != nil {
		return NameResult{}, err
	}
	p, err := s.visiblePerson(ctx, readable, personID)
	if err != nil {
		return NameResult{}, err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := s.ensureIndex(ctx); err != nil {
		return NameResult{}, err
	}
	var shown []string
	if p.Name == "" {
		if shown, err = s.shownFaces(ctx, readable, user, personID, faces); err != nil {
			return NameResult{}, err
		}
	}
	other, err := s.findNamed(ctx, readable, p.Scope, clean, personID, false)
	if err != nil {
		return NameResult{}, err
	}

	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return NameResult{}, err
	}
	defer tx.Rollback()
	target := personID
	if other != "" {
		target = other
	}
	res := NameResult{PersonID: target, MergedInto: other}
	if p.Name != "" {
		if other != "" {
			if err := mergeTx(ctx, tx, personID, other); err != nil {
				return NameResult{}, err
			}
		}
	} else {
		if other == "" {
			// When faces stay behind, the name goes to a new person that only the shown faces are put in.
			var all int
			if err := tx.QueryRowContext(ctx, `SELECT COUNT(*) FROM faces WHERE person_id = ? AND state != ?`, personID, StateIgnored).Scan(&all); err != nil {
				return NameResult{}, err
			}
			if all > len(shown) {
				target = newID()
				res.PersonID = target
				if _, err := tx.ExecContext(ctx, `INSERT INTO people(id, scope, created_at) VALUES(?, ?, ?)`, target, p.Scope, s.now().Unix()); err != nil {
					return NameResult{}, err
				}
			}
		}
		if err := moveFaces(ctx, tx, shown, target); err != nil {
			return NameResult{}, err
		}
		if err := deleteEmptyPeople(ctx, tx); err != nil {
			return NameResult{}, err
		}
	}
	if other == "" {
		if _, err := tx.ExecContext(ctx, `UPDATE people SET name = ? WHERE id = ?`, clean, target); err != nil {
			return NameResult{}, err
		}
		if _, err := tx.ExecContext(ctx, `UPDATE group_members SET name = ? WHERE person_id = ?`, clean, target); err != nil {
			return NameResult{}, err
		}
	}
	if err := rememberPlaces(ctx, tx, target); err != nil {
		return NameResult{}, err
	}
	if err := s.db.log(ctx, tx, user, "name", "", target, ""); err != nil {
		return NameResult{}, err
	}
	if err := tx.Commit(); err != nil {
		s.ix.built = false
		return NameResult{}, err
	}
	if p.Name == "" {
		s.following[user] = target
	}
	s.refreshLocked(ctx, personID, target)
	return res, nil
}

// Merge is the user's yes to "is this that person?". Of a group without a name only the shown faces go to the person; a
// person that has a name goes there with every face. into keeps its name.
func (s *Service) Merge(ctx context.Context, readable []string, user, from, into string, faces ...string) error {
	ctx = context.WithoutCancel(ctx) // as in Name
	if from == into {
		return nil
	}
	a, err := s.visiblePerson(ctx, readable, from)
	if err != nil {
		return err
	}
	b, err := s.visiblePerson(ctx, readable, into)
	if err != nil {
		return err
	}
	if a.Scope != b.Scope {
		return ErrOtherScope
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	var shown []string
	if a.Name == "" {
		if shown, err = s.shownFaces(ctx, readable, user, from, faces); err != nil {
			return err
		}
	}
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if a.Name != "" {
		if err := mergeTx(ctx, tx, from, into); err != nil {
			return err
		}
	} else {
		if err := moveFaces(ctx, tx, shown, into); err != nil {
			return err
		}
		if err := deleteEmptyPeople(ctx, tx); err != nil {
			return err
		}
	}
	if err := rememberPlaces(ctx, tx, into); err != nil {
		return err
	}
	if err := s.db.log(ctx, tx, user, "merge", "", into, from); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	if a.Name == "" {
		s.following[user] = into
	}
	s.refreshLocked(ctx, from, into)
	return nil
}

// Reject says that the shown faces of a group (faces; see shownFaces) are not a named person. The rest of the group, which
// the user has not seen, may still be. When the shown faces have left the group meanwhile there is nothing to say.
func (s *Service) Reject(ctx context.Context, readable []string, user, groupID, personID string, faces ...string) error {
	group, err := s.visiblePerson(ctx, readable, groupID)
	if err != nil {
		return err
	}
	// The other person must be one the user can see too: a hidden person looks exactly like one that does not exist.
	other, err := s.visiblePerson(ctx, readable, personID)
	if err != nil {
		return err
	}
	if group.Scope != other.Scope {
		return ErrOtherScope
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	shown, err := s.shownFaces(ctx, readable, user, groupID, faces)
	if errors.Is(err, ErrNotFound) {
		return nil
	}
	if err != nil {
		return err
	}
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	for _, id := range shown {
		if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO rejections(face_id, person_id) VALUES(?, ?)`, id, personID); err != nil {
			return err
		}
	}
	if err := s.db.log(ctx, tx, user, "reject", "", personID, groupID); err != nil {
		return err
	}
	return tx.Commit()
}

// Skip leaves the shown faces of a group (faces; see shownFaces) alone for a day: the user does not know who it is.
func (s *Service) Skip(ctx context.Context, readable []string, user, groupID string, faces ...string) error {
	if _, err := s.visiblePerson(ctx, readable, groupID); err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	shown, err := s.shownFaces(ctx, readable, user, groupID, faces)
	if err != nil {
		return err
	}
	in, args := inList(shown)
	_, err = s.db.db.ExecContext(ctx, `UPDATE faces SET skipped_at = ? WHERE id IN `+in, append([]any{s.now().Unix()}, args...)...)
	return err
}

// Unassign takes a face out of the person it is in: it is not that person. The face is placed again, in the most alike
// person that it was not taken out of, or in a group of its own.
func (s *Service) Unassign(ctx context.Context, readable []string, user, faceID string) error {
	f, err := s.VisibleFace(ctx, readable, faceID)
	if err != nil {
		return err
	}
	if f.State == StateManual {
		return s.removeManual(ctx, user, f)
	}
	if f.PersonID == "" {
		return nil
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := s.ensureIndex(ctx); err != nil {
		return err
	}
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO rejections(face_id, person_id) VALUES(?, ?)`, f.ID, f.PersonID); err != nil {
		return err
	}
	rej, err := rejectedPeople(ctx, tx, f.ID)
	if err != nil {
		return err
	}
	// The face leaves the profiles before it is compared again, so it does not find the person that it came from.
	s.ix.built = false
	if _, err := tx.ExecContext(ctx, `UPDATE faces SET person_id = NULL, state = ? WHERE id = ?`, StateAuto, f.ID); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	if err := s.ensureIndex(ctx); err != nil {
		return err
	}
	tx2, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx2.Rollback()
	target, sc := s.ix.best(f.Scope, &f.Emb, rej)
	if target != "" && sc >= joinThreshold {
		s.ix.profiles[target].add(&f.Emb, false)
	} else {
		target = newID()
		if _, err := tx2.ExecContext(ctx, `INSERT INTO people(id, scope, created_at) VALUES(?, ?, ?)`, target, f.Scope, s.now().Unix()); err != nil {
			return err
		}
		p := &profile{id: target, scope: f.Scope}
		p.add(&f.Emb, false)
		s.ix.put(p)
	}
	if _, err := tx2.ExecContext(ctx, `UPDATE faces SET person_id = ? WHERE id = ?`, target, f.ID); err != nil {
		s.ix.built = false
		return err
	}
	if err := deleteEmptyPeople(ctx, tx2); err != nil {
		return err
	}
	if err := s.db.log(ctx, tx2, user, "unassign", f.ID, f.PersonID, ""); err != nil {
		return err
	}
	if err := tx2.Commit(); err != nil {
		s.ix.built = false
		return err
	}
	s.ix.built = false // the person that the face left may be empty now
	return nil
}

// Ignore says that something is not a face (or is not to be looked at): it leaves every list and every profile.
func (s *Service) Ignore(ctx context.Context, readable []string, user, faceID string) error {
	f, err := s.VisibleFace(ctx, readable, faceID)
	if err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.ExecContext(ctx, `UPDATE faces SET person_id = NULL, state = ? WHERE id = ?`, StateIgnored, f.ID); err != nil {
		return err
	}
	if err := deleteEmptyPeople(ctx, tx); err != nil {
		return err
	}
	if err := s.db.log(ctx, tx, user, "ignore", f.ID, f.PersonID, ""); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	s.ix.built = false
	return nil
}

// NotAPerson says that the shown faces of a group (faces; see shownFaces) are not a person (a statue, a drawing): they are
// ignored, and new faces that look like them are not asked about either. The rest of the group stays. Of a person that has a
// name every face is meant.
func (s *Service) NotAPerson(ctx context.Context, readable []string, user, personID string, faces ...string) error {
	return s.putAway(ctx, readable, user, personID, faces, func(tx execer, target string, shown []string) error {
		for _, id := range shown {
			if _, err := tx.ExecContext(ctx, `UPDATE faces SET state = ? WHERE id = ?`, StateIgnored, id); err != nil {
				return err
			}
			if err := s.db.log(ctx, tx, user, "ignore", id, target, ""); err != nil {
				return err
			}
		}
		return nil
	})
}

// putAway puts the shown faces of a group in a group of their own that is never asked about or listed again, and leaves the
// rest of the group as it is. A person with a name, or a group of which every face was shown, is put away itself. mark
// writes what was said about the faces.
func (s *Service) putAway(ctx context.Context, readable []string, user, personID string, faces []string, mark func(tx execer, target string, shown []string) error) error {
	ctx = context.WithoutCancel(ctx) // as in Name
	p, err := s.visiblePerson(ctx, readable, personID)
	if err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	var shown []string
	if p.Name == "" {
		if shown, err = s.shownFaces(ctx, readable, user, p.ID, faces); err != nil {
			return err
		}
	}
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	target := p.ID
	if p.Name != "" {
		in, args := inList(readable)
		rows, err := tx.QueryContext(ctx, `SELECT id FROM faces WHERE person_id = ? AND state != ? AND folder_id IN `+in, append([]any{p.ID, StateIgnored}, args...)...)
		if err != nil {
			return err
		}
		for rows.Next() {
			var id string
			if err := rows.Scan(&id); err != nil {
				rows.Close()
				return err
			}
			shown = append(shown, id)
		}
		rows.Close()
		if err := rows.Err(); err != nil {
			return err
		}
	} else {
		var all int
		if err := tx.QueryRowContext(ctx, `SELECT COUNT(*) FROM faces WHERE person_id = ? AND state != ?`, p.ID, StateIgnored).Scan(&all); err != nil {
			return err
		}
		if all > len(shown) {
			target = newID()
			if _, err := tx.ExecContext(ctx, `INSERT INTO people(id, scope, created_at) VALUES(?, ?, ?)`, target, p.Scope, s.now().Unix()); err != nil {
				return err
			}
			for _, id := range shown {
				if _, err := tx.ExecContext(ctx, `UPDATE faces SET person_id = ? WHERE id = ?`, target, id); err != nil {
					return err
				}
			}
		}
	}
	if _, err := tx.ExecContext(ctx, `UPDATE people SET ignored = 1 WHERE id = ?`, target); err != nil {
		return err
	}
	if err := mark(tx, target, shown); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		s.ix.built = false
		return err
	}
	s.refreshLocked(ctx, p.ID, target)
	return nil
}

// refreshLocked reads the profiles of these people again, and nobody else's: reading every face of the library takes
// long, and the user is waiting. It must be called with s.mu held.
func (s *Service) refreshLocked(ctx context.Context, ids ...string) {
	if !s.ix.built {
		return // all of it is read the next time it is needed
	}
	for _, id := range ids {
		if err := s.ix.reload(ctx, s.db, id); err != nil {
			s.ix.built = false
			return
		}
	}
}

// IgnorePerson hides a person, or the shown faces of a group (faces; see shownFaces), for good: they are never asked about
// and never listed. The faces stay together, so that new photos of the same face join them and are not asked about either.
func (s *Service) IgnorePerson(ctx context.Context, readable []string, user, personID string, faces ...string) error {
	return s.putAway(ctx, readable, user, personID, faces, func(tx execer, target string, _ []string) error {
		// Confirmed faces are kept when the photos are read again by a new program, so the person stays ignored.
		if _, err := tx.ExecContext(ctx, `UPDATE faces SET state = ? WHERE person_id = ? AND state = ?`, StateConfirmed, target, StateAuto); err != nil {
			return err
		}
		return s.db.log(ctx, tx, user, "ignore_person", "", target, "")
	})
}

// CheckFaces lists the faces to ask "is this that person?" about: those that the program placed in the person and that
// nobody has answered about, and then those in the groups without a name that look like the person, the most alike first.
// None of them gets the name before somebody has said yes (the owner, 2026-12-30).
func (s *Service) CheckFaces(ctx context.Context, readable []string, id string, limit int) ([]string, error) {
	if _, err := s.Person(ctx, readable, id); err != nil {
		return nil, err
	}
	in, args := inList(readable)
	args = append([]any{id}, args...)
	hidden, hiddenArgs := visibility.Clause(ctx, "photo_id")
	args = append(append(args, hiddenArgs...), limit)
	rows, err := s.db.db.QueryContext(ctx, `
SELECT id FROM faces WHERE person_id = ? AND folder_id IN `+in+` AND state = '`+StateAuto+`'`+isFace("")+hidden+`
ORDER BY `+fromFront("")+` DESC, score * MIN(size_px, 400.0) DESC, id LIMIT ?`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	ids := []string{}
	for rows.Next() {
		var f string
		if err := rows.Scan(&f); err != nil {
			return nil, err
		}
		ids = append(ids, f)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	rows.Close()
	if len(ids) >= limit {
		return ids, nil
	}
	more, err := s.unnamedLike(ctx, readable, id, limit-len(ids))
	if err != nil {
		return nil, err
	}
	return append(ids, more...), nil
}

// unnamedLike lists at most n faces that look like a named person, from all the groups without a name, the most alike first.
func (s *Service) unnamedLike(ctx context.Context, readable []string, id string, n int) ([]string, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := s.ensureIndex(ctx); err != nil {
		return nil, err
	}
	named, names, err := s.namedIn(ctx, readable)
	if err != nil {
		return nil, err
	}
	who := s.ix.profiles[id]
	if who == nil || names[id] == "" {
		return nil, nil
	}
	in, args := inList(readable)
	rows, err := s.db.db.QueryContext(ctx, `
SELECT DISTINCT p.id FROM people p JOIN faces f ON f.person_id = p.id
WHERE p.name IS NULL AND p.ignored = 0 AND f.folder_id IN `+in+` ORDER BY p.id`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var groups []string
	for rows.Next() {
		var g string
		if err := rows.Scan(&g); err != nil {
			return nil, err
		}
		if p := s.ix.profiles[g]; p != nil && who.near(p) >= 0 {
			groups = append(groups, g)
		}
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	rows.Close()

	var found []candidate
	for _, g := range groups {
		faces, err := s.candidatesOf(ctx, readable, g, false)
		if err != nil {
			return nil, err
		}
		rejected, err := s.rejectedIn(ctx, g)
		if err != nil {
			return nil, err
		}
		s.dateCandidates(ctx, faces, named[who.scope])
		found = append(found, looksLike(faces, who, named[who.scope], rejected, n)...)
	}
	score := make(map[string]float32, len(found))
	for i := range found {
		score[found[i].id] = who.score(&found[i].emb)
	}
	sort.SliceStable(found, func(i, j int) bool { return score[found[i].id] > score[found[j].id] })
	var ids []string
	for _, f := range found[:min(len(found), n)] {
		ids = append(ids, f.id)
	}
	return ids, nil
}

// Answer is the user's yes or no to "is this face that person?". A new answer replaces the one before, and
// TakeBackAnswer undoes it: the decision keeps what stood before.
func (s *Service) Answer(ctx context.Context, readable []string, user, faceID, personID string, yes bool) error {
	f, err := s.VisibleFace(ctx, readable, faceID)
	if err != nil {
		return err
	}
	var scope string
	err = s.db.db.QueryRowContext(ctx, `SELECT scope FROM people WHERE id = ?`, personID).Scan(&scope)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrNotFound
	}
	if err != nil {
		return err
	}
	if scope != f.Scope {
		return ErrOtherScope
	}
	var rejected bool
	if err := s.db.db.QueryRowContext(ctx, `SELECT EXISTS(SELECT 1 FROM rejections WHERE face_id = ? AND person_id = ?)`, faceID, personID).Scan(&rejected); err != nil {
		return err
	}
	before, err := json.Marshal(answerBefore{Person: f.PersonID, State: f.State, Rejected: rejected})
	if err != nil {
		return err
	}
	if !yes {
		if f.PersonID == personID {
			if err := s.Unassign(ctx, readable, user, faceID); err != nil {
				return err
			}
		}
		s.mu.Lock()
		defer s.mu.Unlock()
		if _, err := s.db.db.ExecContext(ctx, `INSERT OR IGNORE INTO rejections(face_id, person_id) VALUES(?, ?)`, faceID, personID); err != nil {
			return err
		}
		return s.db.log(ctx, s.db.db, user, "no", faceID, personID, string(before))
	}
	// A face that was answered "no" has left the person; the person must still be one that the user can see.
	if f.PersonID != personID {
		if _, err := s.visiblePerson(ctx, readable, personID); err != nil {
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
	if _, err := tx.ExecContext(ctx, `DELETE FROM rejections WHERE face_id = ? AND person_id = ?`, faceID, personID); err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx, `UPDATE faces SET person_id = ?, state = ? WHERE id = ?`, personID, StateConfirmed, faceID); err != nil {
		return err
	}
	if err := deleteEmptyPeople(ctx, tx); err != nil {
		return err
	}
	if err := rememberPlaces(ctx, tx, personID); err != nil {
		return err
	}
	if err := s.db.log(ctx, tx, user, "yes", faceID, personID, string(before)); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	s.ix.built = false
	return nil
}

// answerBefore is how a face stood before an answer.
type answerBefore struct {
	Person   string `json:"person,omitempty"`
	State    string `json:"state"`
	Rejected bool   `json:"rejected,omitempty"`
}

// TakeBackAnswer undoes the latest yes or no of the user to "is this face that person?": the face stands as it did
// before. With no answer to take back nothing happens.
func (s *Service) TakeBackAnswer(ctx context.Context, readable []string, user, faceID, personID string) error {
	f, err := s.VisibleFace(ctx, readable, faceID)
	if err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	var id int64
	var kind, detail string
	err = tx.QueryRowContext(ctx, `SELECT id, kind, detail FROM decisions
WHERE user = ? AND face_id = ? AND person_id = ? AND kind IN ('yes', 'no') ORDER BY id DESC LIMIT 1`, user, faceID, personID).Scan(&id, &kind, &detail)
	if errors.Is(err, sql.ErrNoRows) {
		return nil
	}
	if err != nil {
		return err
	}
	var before answerBefore
	if err := json.Unmarshal([]byte(detail), &before); err != nil {
		return nil // an answer from a version that did not keep what stood before
	}
	if before.Person != "" {
		// A group without a name is removed when its last face leaves it.
		if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO people(id, scope, created_at) VALUES(?, ?, ?)`, before.Person, f.Scope, s.now().Unix()); err != nil {
			return err
		}
	}
	if _, err := tx.ExecContext(ctx, `UPDATE faces SET person_id = ?, state = ? WHERE id = ?`, nullIfEmpty(before.Person), before.State, faceID); err != nil {
		return err
	}
	if !before.Rejected {
		if _, err := tx.ExecContext(ctx, `DELETE FROM rejections WHERE face_id = ? AND person_id = ?`, faceID, personID); err != nil {
			return err
		}
	}
	// A yes has put the photo among the places of the name.
	if before.Person != personID {
		if _, err := tx.ExecContext(ctx, `DELETE FROM name_places WHERE person_id = ?1 AND photo_id = (SELECT photo_id FROM faces WHERE id = ?2)
AND NOT EXISTS (SELECT 1 FROM faces WHERE person_id = ?1 AND photo_id = name_places.photo_id)`, personID, faceID); err != nil {
			return err
		}
	}
	if _, err := tx.ExecContext(ctx, `DELETE FROM decisions WHERE id = ?`, id); err != nil {
		return err
	}
	// A no to a face that was in the person has also been written down as taken out of it.
	if kind == "no" && before.Person == personID {
		if _, err := tx.ExecContext(ctx, `DELETE FROM decisions WHERE id =
(SELECT max(id) FROM decisions WHERE user = ? AND face_id = ? AND person_id = ? AND kind = 'unassign')`, user, faceID, personID); err != nil {
			return err
		}
	}
	if err := deleteEmptyPeople(ctx, tx); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	s.ix.built = false
	return nil
}

// ResetChoices takes back what this user has said: names, yes and no, and ignored faces and persons. What other users have
// said stays. Persons that were joined stay joined.
func (s *Service) ResetChoices(ctx context.Context, user string) error {
	return s.resetChoices(ctx, user, "")
}

// ResetPersonChoices takes back what this user has said about one person only.
func (s *Service) ResetPersonChoices(ctx context.Context, readable []string, user, personID string) error {
	if _, err := s.Person(ctx, readable, personID); err != nil {
		return err
	}
	return s.resetChoices(ctx, user, personID)
}

// resetChoices takes back the choices of a user about one person, or about everybody when personID is "".
func (s *Service) resetChoices(ctx context.Context, user, personID string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	// others is true when another user has made the same kind of choice about the same thing.
	// about holds for the decisions d that are reset.
	const about = `(?2 = '' OR d.person_id = ?2 OR d.face_id IN (SELECT id FROM faces WHERE person_id = ?2))`
	const otherFace = `NOT EXISTS (SELECT 1 FROM decisions o WHERE o.user != d.user AND o.kind = d.kind AND o.face_id = d.face_id)`
	const otherPerson = `NOT EXISTS (SELECT 1 FROM decisions o WHERE o.user != d.user AND o.kind = d.kind AND o.person_id = d.person_id)`
	mine := func(column, kind, other string) string {
		return `SELECT d.` + column + ` FROM decisions d WHERE d.user = ?1 AND d.kind = '` + kind + `' AND ` + about + ` AND ` + other
	}
	named := mine("person_id", "name", otherPerson)
	for _, q := range []string{
		`UPDATE faces SET state = '` + StateAuto + `' WHERE state = '` + StateConfirmed + `' AND person_id IN (` + mine("person_id", "ignore_person", otherPerson) + `)`,
		`UPDATE people SET ignored = 0 WHERE id IN (` + mine("person_id", "ignore_person", otherPerson) + `)`,
		`UPDATE faces SET state = '` + StateAuto + `' WHERE state = '` + StateConfirmed + `' AND (id IN (` + mine("face_id", "yes", otherFace) + `) OR person_id IN (` + named + `))`,
		`UPDATE people SET name = NULL WHERE id IN (` + named + `)`,
		`DELETE FROM rejections WHERE EXISTS (SELECT 1 FROM decisions d WHERE d.user = ?1 AND d.kind IN ('no', 'unassign') AND ` + about + ` AND d.face_id = rejections.face_id AND d.person_id = rejections.person_id)`,
		`DELETE FROM rejections WHERE EXISTS (SELECT 1 FROM decisions d JOIN faces f ON f.person_id = d.detail WHERE d.user = ?1 AND d.kind = 'reject' AND ` + about + ` AND f.id = rejections.face_id AND d.person_id = rejections.person_id)`,
	} {
		if _, err := tx.ExecContext(ctx, q, user, personID); err != nil {
			return err
		}
	}
	// A face that was ignored comes back, in a group of its own.
	rows, err := tx.QueryContext(ctx, `SELECT id, scope FROM faces WHERE state = '`+StateIgnored+`' AND id IN (`+mine("face_id", "ignore", otherFace)+`)`, user, personID)
	if err != nil {
		return err
	}
	var back [][2]string
	for rows.Next() {
		var id, scope string
		if err := rows.Scan(&id, &scope); err != nil {
			rows.Close()
			return err
		}
		back = append(back, [2]string{id, scope})
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return err
	}
	for _, f := range back {
		group := newID()
		if _, err := tx.ExecContext(ctx, `INSERT INTO people(id, scope, created_at) VALUES(?, ?, ?)`, group, f[1], s.now().Unix()); err != nil {
			return err
		}
		if _, err := tx.ExecContext(ctx, `UPDATE faces SET person_id = ?, state = ? WHERE id = ?`, group, StateAuto, f[0]); err != nil {
			return err
		}
	}
	if _, err := tx.ExecContext(ctx, `DELETE FROM decisions AS d WHERE d.user = ?1 AND `+about, user, personID); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	s.ix.built = false
	return nil
}

// ---- Groups of people -----------------------------------------------------------------------------------------------

// Group is a group of named people that a user has made ("Family"). Only its owner changes it. Others see it when some of
// its people are on photos in the shared folders, and then only those people.
type Group struct {
	ID        string
	Name      string
	OwnerName string
	Mine      bool
	People    []Person
}

type groupMember struct{ person, name string }

// Groups lists the groups that the user sees. readable are the folders the user may read, shared those of them that are
// shared with others.
func (s *Service) Groups(ctx context.Context, user string, readable, shared []string) ([]Group, error) {
	named := func(folders []string) ([]Person, error) {
		if len(folders) == 0 {
			return nil, nil
		}
		return s.listPeople(ctx, folders, "", PeopleQuery{Filter: "named", Limit: 100000})
	}
	all, err := named(readable)
	if err != nil {
		return nil, err
	}
	common, err := named(shared)
	if err != nil {
		return nil, err
	}
	byID, byName, inCommon := map[string]Person{}, map[string]Person{}, map[string]bool{}
	for _, p := range all {
		byID[p.ID], byName[p.Name] = p, p
	}
	for _, p := range common {
		inCommon[p.ID] = true
	}

	rows, err := s.db.db.QueryContext(ctx, `
SELECT g.id, g.owner, g.owner_name, g.name, COALESCE(m.person_id, ''), COALESCE(m.name, '')
FROM groups_of_people g LEFT JOIN group_members m ON m.group_id = g.id
ORDER BY lower(g.name), g.created_at, g.id, lower(m.name), m.person_id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []Group{}
	seen := map[string]bool{}
	last := ""
	for rows.Next() {
		var g Group
		var owner string
		var m groupMember
		if err := rows.Scan(&g.ID, &owner, &g.OwnerName, &g.Name, &m.person, &m.name); err != nil {
			return nil, err
		}
		if g.ID != last {
			g.Mine, g.People = owner == user, []Person{}
			out = append(out, g)
			last, seen = g.ID, map[string]bool{}
		}
		p, ok := byID[m.person]
		if !ok {
			// The faces have been read anew since: the person of that name is meant.
			p, ok = byName[m.name]
		}
		at := &out[len(out)-1]
		if ok && !seen[p.ID] && (at.Mine || inCommon[p.ID]) {
			seen[p.ID] = true
			at.People = append(at.People, p)
		}
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	visible := out[:0]
	for _, g := range out {
		if g.Mine || len(g.People) > 0 {
			visible = append(visible, g)
		}
	}
	return visible, nil
}

// ownGroup is ErrNotFound for a group that is not the user's: only the owner changes a group.
func (s *Service) ownGroup(ctx context.Context, user, id string) error {
	var n int
	if err := s.db.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM groups_of_people WHERE id = ? AND owner = ?`, id, user).Scan(&n); err != nil {
		return err
	}
	if n == 0 {
		return ErrNotFound
	}
	return nil
}

// CreateGroup makes a new, empty group and returns its id.
func (s *Service) CreateGroup(ctx context.Context, user, userName, name string) (string, error) {
	clean, err := cleanName(name)
	if err != nil {
		return "", err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	id := newID()
	_, err = s.db.db.ExecContext(ctx, `INSERT INTO groups_of_people(id, owner, owner_name, name, created_at) VALUES(?, ?, ?, ?, ?)`,
		id, user, userName, clean, s.now().Unix())
	return id, err
}

// RenameGroup gives a group of the user a new name.
func (s *Service) RenameGroup(ctx context.Context, user, id, name string) error {
	clean, err := cleanName(name)
	if err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := s.ownGroup(ctx, user, id); err != nil {
		return err
	}
	_, err = s.db.db.ExecContext(ctx, `UPDATE groups_of_people SET name = ? WHERE id = ?`, clean, id)
	return err
}

// DeleteGroup removes a group of the user. The people and the photos stay.
func (s *Service) DeleteGroup(ctx context.Context, user, id string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := s.ownGroup(ctx, user, id); err != nil {
		return err
	}
	_, err := s.db.db.ExecContext(ctx, `DELETE FROM groups_of_people WHERE id = ?`, id)
	return err
}

// SetMember puts a named person that the user sees into a group of the user, or takes the person out of it.
func (s *Service) SetMember(ctx context.Context, user string, readable []string, group, personID string, in bool) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := s.ownGroup(ctx, user, group); err != nil {
		return err
	}
	p, err := s.Person(ctx, readable, personID)
	if err != nil {
		return err
	}
	if p.Name == "" {
		return ErrNotFound
	}
	if !in {
		_, err = s.db.db.ExecContext(ctx, `DELETE FROM group_members WHERE group_id = ? AND (person_id = ? OR name = ?)`, group, p.ID, p.Name)
		return err
	}
	_, err = s.db.db.ExecContext(ctx, `
INSERT INTO group_members(group_id, person_id, name) VALUES(?, ?, ?)
ON CONFLICT(group_id, person_id) DO UPDATE SET name = excluded.name`, group, p.ID, p.Name)
	return err
}

// ---- The day a person was born and died ----------------------------------------------------------------------------

// ErrBadDay is returned for a day that is no date, lies ahead, or a death before the birth.
var ErrBadDay = errors.New("the date is not valid")

// CaptureDates says when a photo was taken. ok is false when that is not surely known: the day that a file was copied,
// moved or changed is never given.
type CaptureDates func(ctx context.Context, photoID string) (time.Time, bool)

// SetCaptureDates tells the service how to find out when a photo was taken.
func (s *Service) SetCaptureDates(f CaptureDates) { s.captured = f }

// takenDay is the day (YYYY-MM-DD) that a photo was taken, or "" when that is not surely known.
func (s *Service) takenDay(ctx context.Context, photoID string) string {
	if s.captured == nil {
		return ""
	}
	t, ok := s.captured(ctx, photoID)
	if !ok {
		return ""
	}
	return t.Format(time.DateOnly)
}

// alive tells whether the person can be in a photo of that day. A day that is not known says nothing.
func (p *profile) alive(day string) bool {
	return day == "" || ((p.born == "" || day >= p.born) && (p.died == "" || compareDays(day, p.died) <= 0))
}

// compareDays compares two days as far as both are known: a day of birth or death may be a year alone, and the whole
// of that year then counts.
func compareDays(a, b string) int {
	n := min(len(a), len(b))
	return strings.Compare(a[:n], b[:n])
}

// Dates returns the day (YYYY-MM-DD, or the year alone) a person was born and died, each "" when nobody has said it.
func (s *Service) Dates(ctx context.Context, id string) (born, died string, err error) {
	err = s.db.db.QueryRowContext(ctx, `SELECT born, died FROM people WHERE id = ?`, id).Scan(&born, &died)
	if errors.Is(err, sql.ErrNoRows) {
		return "", "", ErrNotFound
	}
	return born, died, err
}

func validDay(day string, now time.Time) bool {
	if day == "" {
		return true
	}
	layout := time.DateOnly
	if len(day) == 4 {
		layout = "2006" // a year alone, for who does not remember the day
	}
	t, err := time.Parse(layout, day)
	return err == nil && t.Year() >= 1800 && !t.After(now.Add(24*time.Hour))
}

// SetDates saves the day a named person was born and died. The faces in photos that were surely taken before the birth
// leave the person. The faces from after the death stay: scans of old pictures often carry the day they were scanned
// (the owner, 2026-12-31). Neither is suggested for the person again.
func (s *Service) SetDates(ctx context.Context, readable []string, user, personID, born, died string) error {
	ctx = context.WithoutCancel(ctx) // as in Name
	p, err := s.visiblePerson(ctx, readable, personID)
	if err != nil {
		return err
	}
	now := s.now()
	if p.Name == "" || !validDay(born, now) || !validDay(died, now) || (born != "" && died != "" && compareDays(died, born) < 0) {
		return ErrBadDay
	}
	// The files are read before anybody is made to wait.
	early, err := s.facesBefore(ctx, personID, born)
	if err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.ExecContext(ctx, `UPDATE people SET born = ?, died = ? WHERE id = ?`, born, died, personID); err != nil {
		return err
	}
	for _, f := range early {
		if _, err := tx.ExecContext(ctx, `UPDATE faces SET person_id = NULL, state = ? WHERE id = ?`, StateAuto, f.ID); err != nil {
			return err
		}
	}
	if err := s.db.log(ctx, tx, user, "dates", "", personID, born+" "+died); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	s.ix.built = false
	if len(early) == 0 {
		return nil
	}
	// The faces that left are put in groups without a name, as new faces are.
	if err := s.ensureIndex(ctx); err != nil {
		return err
	}
	tx2, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx2.Rollback()
	for i := range early {
		id, err := s.ix.placeNew(ctx, tx2, &early[i], now.Unix())
		if err != nil {
			s.ix.built = false
			return err
		}
		if _, err := tx2.ExecContext(ctx, `UPDATE faces SET person_id = ? WHERE id = ?`, id, early[i].ID); err != nil {
			s.ix.built = false
			return err
		}
		s.dirty[id] = true
	}
	if err := tx2.Commit(); err != nil {
		s.ix.built = false
		return err
	}
	return nil
}

// facesBefore lists the faces of a person in photos that were surely taken before the day born. A face that a user put
// on a photo by hand stays.
func (s *Service) facesBefore(ctx context.Context, personID, born string) ([]Face, error) {
	if born == "" {
		return nil, nil
	}
	rows, err := s.db.db.QueryContext(ctx, `SELECT `+faceColumns+` FROM faces WHERE person_id = ? AND state IN (?, ?)`, personID, StateAuto, StateConfirmed)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var all []Face
	for rows.Next() {
		f, err := scanFace(rows)
		if err != nil {
			return nil, err
		}
		all = append(all, f)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	rows.Close()
	var out []Face
	for _, f := range all {
		if day := s.takenDay(ctx, f.PhotoID); day != "" && day < born {
			out = append(out, f)
		}
	}
	return out, nil
}
