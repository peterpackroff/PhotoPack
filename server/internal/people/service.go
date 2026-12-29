package people

import (
	"context"
	"crypto/rand"
	"database/sql"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"log"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode"

	"github.com/Vandmollevej/PhotoPack/server/internal/facecv"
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

	cropDir string // where the small pictures of the faces are kept ("" when they are not)

	// LearnInBackground lets a name or a merge be answered before the groups that look like that person are joined with
	// it, so that the next face is shown at once. Set it before the service is used.
	LearnInBackground bool
	learning          sync.WaitGroup
}

// NewService creates the service on a database.
func NewService(db *DB) *Service {
	return &Service{db: db, ix: newIndex(), dirty: map[string]bool{}, now: time.Now}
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

// Consolidate joins groups of faces that are alike, so one person does not stay in many groups. Two groups become one when
// they are alike enough (mergeThreshold), unless they are two named people, or a user has said that they are not the same.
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
		if g == nil || g.confirmed+g.auto == 0 {
			continue
		}
		var bestID string
		var best float32 = mergeThreshold
		for pid, p := range s.ix.byScope[g.scope] {
			if pid == id || p.confirmed+p.auto == 0 || (g.named && p.named) {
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
		// A group with a name is kept; of two groups without names the bigger is kept.
		if g.named || (!p.named && g.confirmed+g.auto > p.confirmed+p.auto) {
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
   ORDER BY ` + fromFront("c.") + ` DESC, c.taken_at DESC, (c.state = '` + StateConfirmed + `') DESC, c.score * MIN(c.size_px, 400.0) DESC, c.id LIMIT 1)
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

const sampleFaces = 5

// skipFor is how long a group that was skipped is left alone.
const skipFor = 24 * time.Hour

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

// Training lists the groups that nobody has named yet and that the user can see, the biggest first (one answer then
// names the most faces), each with the people it looks like.
func (s *Service) Training(ctx context.Context, readable []string, limit, minPhotos int, frontOnly bool) ([]TrainingItem, error) {
	if len(readable) == 0 {
		return nil, nil
	}
	if limit <= 0 || limit > 20 {
		limit = 5
	}
	in, args := inList(readable)
	hidden, hiddenArgs := visibility.Clause(ctx, "f.photo_id")
	args = append(append(args, hiddenArgs...), s.now().Add(-skipFor).Unix(), minPhotos, limit)
	front := isFace("f.")
	if frontOnly {
		front += ` AND ` + fromFront("f.")
	}
	rows, err := s.db.db.QueryContext(ctx, `
SELECT p.id, COUNT(*), COUNT(DISTINCT f.photo_id)
FROM people p JOIN faces f ON f.person_id = p.id
WHERE p.name IS NULL AND p.ignored = 0 AND f.folder_id IN `+in+` AND f.state != '`+StateIgnored+`'`+front+hidden+` AND p.skipped_at < ?
GROUP BY p.id HAVING COUNT(DISTINCT f.photo_id) >= ? ORDER BY COUNT(*) DESC, MAX(f.score) DESC, p.id LIMIT ?`, args...)
	if err != nil {
		return nil, err
	}
	var items []TrainingItem
	for rows.Next() {
		var it TrainingItem
		if err := rows.Scan(&it.PersonID, &it.FaceCnt, &it.Photos); err != nil {
			rows.Close()
			return nil, err
		}
		items = append(items, it)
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
	for i := range items {
		it := &items[i]
		if it.Faces, err = s.sampleOf(ctx, readable, it.PersonID, sampleFaces, frontOnly); err != nil {
			return nil, err
		}
		g := s.ix.profiles[it.PersonID]
		if g == nil {
			continue
		}
		var visible func(string) bool
		visible = func(pid string) bool {
			var ignored bool
			if err := s.db.db.QueryRowContext(ctx, `SELECT ignored FROM people WHERE id = ?`, pid).Scan(&ignored); err != nil || ignored {
				return false
			}
			var n int
			in2, args2 := inList(readable)
			hidden2, hiddenArgs2 := visibility.Clause(ctx, "photo_id")
			args2 = append(append([]any{pid}, args2...), hiddenArgs2...)
			err := s.db.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM faces WHERE person_id = ? AND folder_id IN `+in2+` AND state != '`+StateIgnored+`'`+isFace("")+hidden2, args2...).Scan(&n)
			if err != nil || n == 0 {
				return false
			}
			rej, err := s.pairRejected(ctx, it.PersonID, pid)
			return err == nil && !rej
		}
		for _, m := range s.ix.similarTo(g.scope, g, suggestThreshold, 3, visible) {
			var name string
			if err := s.db.db.QueryRowContext(ctx, `SELECT COALESCE(name, '') FROM people WHERE id = ?`, m.ID).Scan(&name); err != nil {
				return nil, err
			}
			cover, err := s.sampleOf(ctx, readable, m.ID, 1, false)
			if err != nil {
				return nil, err
			}
			sg := Suggestion{PersonID: m.ID, Name: name, Similarity: m.Score}
			if len(cover) > 0 {
				sg.CoverFace = cover[0]
			}
			it.Suggest = append(it.Suggest, sg)
		}
	}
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
	PersonID   string // the person that now has the name: the one asked for, or the one that it was joined with
	MergedInto string // set when a person with that name already existed and the two became one
}

// Name gives a person (or a group of faces) a name. When another person that the user can see already has the same
// name (capital letters do not count), the two become one. Every face that was shown to the user is confirmed, and the
// groups that look like the named person are joined with it.
func (s *Service) Name(ctx context.Context, readable []string, user, personID, name string) (NameResult, error) {
	// An answer is carried through also when the app goes away before the server is done learning from it.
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

	// Is there a person with this name that the user can see, in the same scope?
	in, args := inList(readable)
	hidden, hiddenArgs := visibility.Clause(ctx, "f.photo_id")
	args = append(append([]any{p.Scope, strings.ToLower(clean), personID}, args...), hiddenArgs...)
	var other string
	err = s.db.db.QueryRowContext(ctx, `
SELECT p.id FROM people p WHERE p.ignored = 0 AND p.scope = ? AND LOWER(p.name) = ? AND p.id != ?
  AND EXISTS (SELECT 1 FROM faces f WHERE f.person_id = p.id AND f.folder_id IN `+in+` AND f.state != '`+StateIgnored+`'`+hidden+`)
ORDER BY p.created_at, p.id LIMIT 1`, args...).Scan(&other)
	if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return NameResult{}, err
	}

	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return NameResult{}, err
	}
	defer tx.Rollback()
	if err := s.confirmSample(ctx, tx, readable, personID); err != nil {
		return NameResult{}, err
	}
	res := NameResult{PersonID: personID}
	if other == "" {
		if _, err := tx.ExecContext(ctx, `UPDATE people SET name = ? WHERE id = ?`, clean, personID); err != nil {
			return NameResult{}, err
		}
		if _, err := tx.ExecContext(ctx, `UPDATE group_members SET name = ? WHERE person_id = ?`, clean, personID); err != nil {
			return NameResult{}, err
		}
	} else {
		if err := mergeTx(ctx, tx, personID, other); err != nil {
			return NameResult{}, err
		}
		res = NameResult{PersonID: other, MergedInto: other}
	}
	if err := s.db.log(ctx, tx, user, "name", "", res.PersonID, ""); err != nil {
		return NameResult{}, err
	}
	if err := tx.Commit(); err != nil {
		s.ix.built = false
		return NameResult{}, err
	}
	// The profiles of the two are made again from what the user confirmed.
	s.refreshLocked(ctx, personID, res.PersonID)
	if s.LearnInBackground {
		s.learnLater(p.Scope)
		return res, nil
	}
	if err := s.learnLocked(ctx, p.Scope); err != nil {
		return res, err
	}
	return res, nil
}

// Merge makes two people one: the faces of from go to into, which keeps its name.
func (s *Service) Merge(ctx context.Context, readable []string, user, from, into string) error {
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
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if err := s.confirmSample(ctx, tx, readable, from); err != nil {
		return err
	}
	if err := mergeTx(ctx, tx, from, into); err != nil {
		return err
	}
	if err := s.db.log(ctx, tx, user, "merge", "", into, from); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	s.refreshLocked(ctx, from, into)
	if s.LearnInBackground {
		s.learnLater(a.Scope)
		return nil
	}
	return s.learnLocked(ctx, a.Scope)
}

// Reject says that a group of faces is not a named person: none of its faces will be placed in that person again.
func (s *Service) Reject(ctx context.Context, readable []string, user, groupID, personID string) error {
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
	tx, err := s.db.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO rejections(face_id, person_id) SELECT id, ? FROM faces WHERE person_id = ?`, personID, groupID); err != nil {
		return err
	}
	if err := s.db.log(ctx, tx, user, "reject", "", personID, groupID); err != nil {
		return err
	}
	return tx.Commit()
}

// Skip leaves a group alone for a day: the user does not know who it is.
func (s *Service) Skip(ctx context.Context, readable []string, groupID string) error {
	if _, err := s.visiblePerson(ctx, readable, groupID); err != nil {
		return err
	}
	_, err := s.db.db.ExecContext(ctx, `UPDATE people SET skipped_at = ? WHERE id = ?`, s.now().Unix(), groupID)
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

// NotAPerson says that a whole group is not a person (a statue, a drawing): every face in it is ignored, and the group is
// never asked about or listed again. The faces stay together, so that new photos of the same thing join them.
func (s *Service) NotAPerson(ctx context.Context, readable []string, user, personID string) error {
	p, err := s.visiblePerson(ctx, readable, personID)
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
	in, args := inList(readable)
	args = append([]any{p.ID, StateIgnored}, args...)
	rows, err := tx.QueryContext(ctx, `SELECT id FROM faces WHERE person_id = ? AND state != ? AND folder_id IN `+in, args...)
	if err != nil {
		return err
	}
	var ids []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			rows.Close()
			return err
		}
		ids = append(ids, id)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return err
	}
	for _, id := range ids {
		if _, err := tx.ExecContext(ctx, `UPDATE faces SET state = ? WHERE id = ?`, StateIgnored, id); err != nil {
			return err
		}
		if err := s.db.log(ctx, tx, user, "ignore", id, p.ID, ""); err != nil {
			return err
		}
	}
	if _, err := tx.ExecContext(ctx, `UPDATE people SET ignored = 1 WHERE id = ?`, p.ID); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	s.ix.built = false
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

// joining is a group without a name that looks like a named person.
type joining struct{ group, person string }

// matchesLocked lists the groups without a name that the profiles say are a named person. It must be called with s.mu held.
func (s *Service) matchesLocked(ctx context.Context, scope string) ([]joining, error) {
	if err := s.ensureIndex(ctx); err != nil {
		return nil, err
	}
	rejected := map[[2]string]bool{}
	rows, err := s.db.db.QueryContext(ctx, `
SELECT DISTINCT f.person_id, r.person_id FROM rejections r JOIN faces f ON f.id = r.face_id
WHERE f.scope = ? AND f.person_id IS NOT NULL`, scope)
	if err != nil {
		return nil, err
	}
	for rows.Next() {
		var a, b string
		if err := rows.Scan(&a, &b); err != nil {
			rows.Close()
			return nil, err
		}
		rejected[[2]string{a, b}] = true
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return nil, err
	}

	var out []joining
	for gid, g := range s.ix.byScope[scope] {
		if g.named || g.confirmed+g.auto == 0 {
			continue
		}
		var bestID string
		var best float32 = joinThreshold
		for pid, p := range s.ix.byScope[scope] {
			if !p.named || p.confirmed == 0 || rejected[[2]string{gid, pid}] {
				continue
			}
			if sc := p.score(&g.mean); sc >= best {
				bestID, best = pid, sc
			}
		}
		if bestID != "" {
			out = append(out, joining{gid, bestID})
		}
	}
	return out, nil
}

func (s *Service) learnLocked(ctx context.Context, scope string) error {
	matches, err := s.matchesLocked(ctx, scope)
	if err != nil {
		return err
	}
	for _, m := range matches {
		if err := s.mergeInto(ctx, m.group, m.person); err != nil {
			return fmt.Errorf("learning from the answers: %w", err)
		}
	}
	return nil
}

// learnLater learns from an answer after it has been given. The lock is let go between the groups, so that the user's
// next request does not wait for all of them.
func (s *Service) learnLater(scope string) {
	s.learning.Add(1)
	go func() {
		defer s.learning.Done()
		ctx := context.Background()
		s.mu.Lock()
		matches, err := s.matchesLocked(ctx, scope)
		s.mu.Unlock()
		for _, m := range matches {
			if err != nil {
				break
			}
			err = s.joinIfStill(ctx, m)
		}
		if err != nil {
			log.Printf("faces: learning from the answers: %v", err)
		}
	}()
}

// joinIfStill joins one group with a person, unless another answer has changed one of them in the meantime.
func (s *Service) joinIfStill(ctx context.Context, m joining) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := s.ensureIndex(ctx); err != nil {
		return err
	}
	g, p := s.ix.profiles[m.group], s.ix.profiles[m.person]
	if g == nil || p == nil || g.named || !p.named || p.confirmed == 0 || g.confirmed+g.auto == 0 || p.score(&g.mean) < joinThreshold {
		return nil
	}
	rejected, err := s.pairRejected(ctx, m.group, m.person)
	if err != nil || rejected {
		return err
	}
	return s.mergeInto(ctx, m.group, m.person)
}

// WaitLearning returns when the learning that runs after the answers is done.
func (s *Service) WaitLearning() { s.learning.Wait() }

// IgnorePerson hides a person or a group for good: it is never asked about and never listed. Its faces stay together, so
// that new photos of the same face join it and are not asked about either.
func (s *Service) IgnorePerson(ctx context.Context, readable []string, user, personID string) error {
	if _, err := s.visiblePerson(ctx, readable, personID); err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if _, err := s.db.db.ExecContext(ctx, `UPDATE people SET ignored = 1 WHERE id = ?`, personID); err != nil {
		return err
	}
	// Confirmed faces are kept when the photos are read again by a new program, so the person stays ignored.
	if _, err := s.db.db.ExecContext(ctx, `UPDATE faces SET state = ? WHERE person_id = ? AND state = ?`, StateConfirmed, personID, StateAuto); err != nil {
		return err
	}
	s.ix.built = false
	return s.db.log(ctx, s.db.db, user, "ignore_person", "", personID, "")
}

// CheckFaces lists the faces that the program placed in a person and that nobody has answered about, the clearest first.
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
	return ids, rows.Err()
}

// Answer is the user's yes or no to "is this face that person?". A new answer replaces the one before.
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
		return s.db.log(ctx, s.db.db, user, "no", faceID, personID, "")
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
	if err := s.db.log(ctx, tx, user, "yes", faceID, personID, ""); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	s.ix.built = false
	return s.learnLocked(ctx, scope)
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
