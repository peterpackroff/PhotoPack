package people

import (
	"context"
	"math"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/facecv"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// Everything here is made up. A "face" is a vector that is built from the unit vectors of 128 directions, so the cosine
// between two faces is exactly what a test says; no photo and no real face data is used anywhere.

// unit makes a face from coefficients on the directions e0, e1, e2, ... and makes it length one.
func unit(coef ...float64) [facecv.EmbeddingSize]float32 {
	var v [facecv.EmbeddingSize]float32
	var n float64
	for _, c := range coef {
		n += c * c
	}
	n = math.Sqrt(n)
	for i, c := range coef {
		v[i] = float32(c / n)
	}
	return v
}

// at makes a face that has the given cosine with direction d, and is otherwise in the direction e(noise).
func at(d, noise int, cos float64) [facecv.EmbeddingSize]float32 {
	coef := make([]float64, max(d, noise)+1)
	coef[d] = cos
	coef[noise] += math.Sqrt(1 - cos*cos)
	return unit(coef...)
}

// near makes a face that has cosine 0.49 with direction 0 (the first person), and is otherwise in direction 1: a second
// person who is alike the first, but not alike enough to be taken for the same. i gives every face its own small noise.
func near(i int) [facecv.EmbeddingSize]float32 {
	coef := make([]float64, 51+i)
	coef[0], coef[1], coef[50+i] = 0.49, 0.859, 0.15
	return unit(coef...)
}

func face(emb [facecv.EmbeddingSize]float32) facecv.Face {
	return facecv.Face{X: 100, Y: 100, W: 200, H: 200, Score: 0.95, Embedding: emb}
}

type env struct {
	t    *testing.T
	svc  *Service
	n    int
	base time.Time
}

func newEnv(t *testing.T) *env {
	t.Helper()
	db, err := Open(filepath.Join(t.TempDir(), "faces.sqlite"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { db.Close() })
	svc := NewService(db)
	svc.SetCropDir(filepath.Join(t.TempDir(), "faces"))
	return &env{t: t, svc: svc, base: time.Date(2025, 5, 1, 12, 0, 0, 0, time.UTC)}
}

// record stores one photo with the given faces in a folder, and returns the ids of the faces.
func (e *env) record(folder, scope string, faces ...[facecv.EmbeddingSize]float32) []string {
	e.t.Helper()
	e.n++
	var fs []facecv.Face
	for _, emb := range faces {
		fs = append(fs, face(emb))
	}
	ids, err := e.svc.Record(context.Background(), Recording{
		PhotoID: "photo-" + string(rune('a'+e.n/26)) + string(rune('a'+e.n%26)), FolderID: folder, Scope: scope,
		TakenAt: e.base.Add(time.Duration(e.n) * time.Hour), Size: 1000, ModTime: e.base,
		Width: 1000, Height: 800, Faces: fs,
	})
	if err != nil {
		e.t.Fatal(err)
	}
	return ids
}

func (e *env) people(readable []string, filter string) []Person {
	e.t.Helper()
	got, err := e.svc.People(context.Background(), readable, PeopleQuery{Filter: filter, MinPhotos: 1})
	if err != nil {
		e.t.Fatal(err)
	}
	return got
}

var (
	ctx   = context.Background()
	open  = []string{"open"}
	both  = []string{"open", "private"}
	priv  = []string{"private"}
	nobod = []string(nil)
)

func TestFacesOfOnePersonAreGroupedAndOthersAreApart(t *testing.T) {
	e := newEnv(t)
	// Three photos of person A (direction 0) and two of person B (direction 1), each face a little different.
	e.record("open", "g", at(0, 10, 0.95))
	e.record("open", "g", at(0, 11, 0.93), at(1, 12, 0.94))
	e.record("open", "g", at(0, 13, 0.96))
	e.record("open", "g", at(1, 14, 0.92))

	got := e.people(open, "")
	if len(got) != 2 {
		t.Fatalf("got %d groups, want 2: %+v", len(got), got)
	}
	if got[0].Faces != 3 || got[0].Photos != 3 || got[1].Faces != 2 {
		t.Errorf("groups of %d and %d faces, want 3 and 2", got[0].Faces, got[1].Faces)
	}
	for _, p := range got {
		if p.Name != "" || p.CoverFace == "" {
			t.Errorf("a group has no name yet and has a face to show: %+v", p)
		}
	}
}

// R31: what the user may not read does not exist for the user, also not through people.
func TestAUserSeesOnlyWhatTheFoldersOfTheUserShow(t *testing.T) {
	e := newEnv(t)
	// Person A is in both folders (two photos); person B only in the private folder (three photos).
	e.record("open", "g", at(0, 10, 0.95))
	e.record("private", "g", at(0, 11, 0.94), at(1, 12, 0.95))
	e.record("private", "g", at(1, 13, 0.93))
	e.record("private", "g", at(1, 14, 0.94))
	all := e.people(both, "")
	if len(all) != 2 {
		t.Fatalf("with both folders: %d groups, want 2", len(all))
	}
	var a, b Person
	for _, p := range all {
		if p.Faces == 3 {
			b = p
		} else {
			a = p
		}
	}
	if a.ID == "" || a.Faces != 2 || b.ID == "" || b.Photos != 3 {
		t.Fatalf("groups: %+v", all)
	}
	// Name both as the owner of the private folder.
	if _, err := e.svc.Name(ctx, both, "owner", a.ID, "Anna"); err != nil {
		t.Fatal(err)
	}
	if _, err := e.svc.Name(ctx, both, "owner", b.ID, "Secret Bo"); err != nil {
		t.Fatal(err)
	}

	// A guest who can read only the open folder sees Anna with the one photo that is open, and never Bo.
	guest := e.people(open, "")
	if len(guest) != 1 || guest[0].Name != "Anna" || guest[0].Faces != 1 || guest[0].Photos != 1 {
		t.Fatalf("the guest sees %+v", guest)
	}
	if _, err := e.svc.Person(ctx, open, b.ID); err != ErrNotFound {
		t.Errorf("a person that lives only in the private folder must not exist for the guest: %v", err)
	}
	if _, _, err := e.svc.PersonPhotos(ctx, open, b.ID, "", 10); err != ErrNotFound {
		t.Errorf("the photos of that person must not exist either: %v", err)
	}
	refs, _, err := e.svc.PersonPhotos(ctx, open, a.ID, "", 10)
	if err != nil || len(refs) != 1 {
		t.Fatalf("the guest may see the one open photo of Anna: %v %v", refs, err)
	}
	// The faces of the private folder cannot be fetched by the guest, but can by the owner.
	var privateFace string
	if err := e.svc.db.db.QueryRowContext(ctx, `SELECT id FROM faces WHERE folder_id = 'private' LIMIT 1`).Scan(&privateFace); err != nil {
		t.Fatal(err)
	}
	if _, err := e.svc.VisibleFace(ctx, open, privateFace); err != ErrNotFound {
		t.Errorf("a face in the private folder must not exist for the guest: %v", err)
	}
	if _, err := e.svc.VisibleFace(ctx, priv, privateFace); err != nil {
		t.Errorf("the owner may fetch it: %v", err)
	}
	// Nobody who can read no folder sees anything, and cannot change anything.
	if got := e.people(nobod, ""); len(got) != 0 {
		t.Errorf("a user with no folder sees %+v", got)
	}
	if _, err := e.svc.Name(ctx, nobod, "nobody", a.ID, "Eve"); err != ErrNotFound {
		t.Errorf("a user with no folder must not be able to name a person: %v", err)
	}
	if _, err := e.svc.Name(ctx, open, "guest", b.ID, "Mallory"); err != ErrNotFound {
		t.Errorf("the guest must not be able to name a person that is only in the private folder: %v", err)
	}
	if err := e.svc.Ignore(ctx, open, "guest", privateFace); err != ErrNotFound {
		t.Errorf("the guest must not be able to act on a private face: %v", err)
	}
	if err := e.svc.Unassign(ctx, open, "guest", privateFace); err != ErrNotFound {
		t.Errorf("the guest must not be able to act on a private face: %v", err)
	}
	faces, photos, _, err := e.svc.Counts(ctx, open)
	if err != nil || faces != 1 || photos != 1 {
		t.Errorf("the guest's counts: %d faces, %d photos, %v", faces, photos, err)
	}

	// A face in the open folder that is like Bo, but not enough to be taken for him, is asked about. The guest is never told
	// "is this Secret Bo?", because the guest cannot see him. The owner is.
	e.record("open", "g", at(1, 20, 0.49))
	items, err := e.svc.Training(ctx, open, "u", 10, 1, false)
	if err != nil || len(items) != 1 {
		t.Fatalf("the guest is asked about the one new group: %+v %v", items, err)
	}
	for _, it := range items {
		for _, sg := range it.Suggest {
			if sg.Name == "Secret Bo" {
				t.Errorf("the name of a person from the private folder was suggested to the guest")
			}
		}
	}
	items, err = e.svc.Training(ctx, both, "u", 10, 1, false)
	if err != nil {
		t.Fatal(err)
	}
	asked := false
	for _, it := range items {
		for _, sg := range it.Suggest {
			asked = asked || sg.Name == "Secret Bo"
		}
	}
	if !asked {
		t.Errorf("the owner must be asked \"is this Secret Bo?\": %+v", items)
	}
}

func TestNamingOneGroupTeachesTheOthers(t *testing.T) {
	e := newEnv(t)
	// Person X lives in direction 0. Person Y is alike X (cosine 0.49): apart from X, but alike enough to be asked about.
	for i := 0; i < 3; i++ {
		e.record("open", "g", at(0, 10+i, 0.95))
	}
	for i := 0; i < 3; i++ {
		e.record("open", "g", near(i))
	}
	if got := e.people(open, ""); len(got) != 2 {
		t.Fatalf("X and Y must be two groups, got %d", len(got))
	}
	// Before any answer, a new face like Y joins Y's group, not X.
	e.record("open", "g", near(3))
	groups := e.people(open, "")
	if len(groups) != 2 || groups[0].Faces+groups[1].Faces != 7 {
		t.Fatalf("groups: %+v", groups)
	}
	var gx, gy Person
	for _, g := range groups {
		if g.Faces == 3 {
			gx = g
		} else {
			gy = g
		}
	}
	if gx.ID == "" || gy.Faces != 4 {
		t.Fatalf("groups: %+v", groups)
	}

	// The user names X.
	if _, err := e.svc.Name(ctx, open, "u", gx.ID, "Xena"); err != nil {
		t.Fatal(err)
	}
	// Y is now asked about, and Xena is suggested, because the two are alike enough.
	items, err := e.svc.Training(ctx, open, "u", 5, 1, false)
	if err != nil {
		t.Fatal(err)
	}
	if len(items) != 1 || items[0].PersonID != gy.ID || items[0].FaceCnt != 4 {
		t.Fatalf("training: %+v", items)
	}
	if len(items[0].Suggest) != 1 || items[0].Suggest[0].Name != "Xena" || items[0].Suggest[0].Similarity < 0.45 {
		t.Fatalf("suggestions: %+v", items[0].Suggest)
	}
	if len(items[0].Faces) != 4 {
		t.Errorf("the group is shown by its faces: %v", items[0].Faces)
	}
	// The user says: yes, Y is Xena.
	if err := e.svc.Merge(ctx, open, "u", gy.ID, gx.ID); err != nil {
		t.Fatal(err)
	}
	got := e.people(open, "")
	if len(got) != 1 || got[0].Name != "Xena" || got[0].Faces != 7 {
		t.Fatalf("after the answer: %+v", got)
	}
	// A new face like Y is not placed in Xena by the program: it is asked about, with Xena suggested.
	e.record("open", "g", near(4))
	if err := e.svc.Consolidate(ctx); err != nil {
		t.Fatal(err)
	}
	got = e.people(open, "")
	if len(got) != 2 || got[0].Name != "Xena" || got[0].Faces != 7 {
		t.Fatalf("a new face like Y must wait for a yes: %+v", got)
	}
}

func TestADifferentAnswerIsRemembered(t *testing.T) {
	e := newEnv(t)
	for i := 0; i < 3; i++ {
		e.record("open", "g", at(0, 10+i, 0.95))
	}
	for i := 0; i < 3; i++ {
		e.record("open", "g", near(i))
	}
	groups := e.people(open, "")
	if len(groups) != 2 {
		t.Fatalf("got %+v", groups)
	}
	var gx, gy Person
	for _, g := range groups {
		if g.Faces == 3 && gx.ID == "" {
			gx = g
		} else {
			gy = g
		}
	}
	if gx.ID == gy.ID || gy.ID == "" {
		t.Fatalf("groups: %+v", groups)
	}
	if _, err := e.svc.Name(ctx, open, "u", gx.ID, "Xena"); err != nil {
		t.Fatal(err)
	}
	items, _ := e.svc.Training(ctx, open, "u", 5, 1, false)
	if len(items) != 1 || len(items[0].Suggest) == 0 {
		t.Fatalf("the group must be asked about, with a suggestion: %+v", items)
	}
	// No, it is not Xena.
	if err := e.svc.Reject(ctx, open, "u", items[0].PersonID, gx.ID); err != nil {
		t.Fatal(err)
	}
	items, _ = e.svc.Training(ctx, open, "u", 5, 1, false)
	if len(items) != 1 || len(items[0].Suggest) != 0 {
		t.Errorf("Xena must not be suggested again: %+v", items)
	}
	// Naming X again does not join them.
	if _, err := e.svc.Name(ctx, open, "u", gx.ID, "Xena"); err != nil {
		t.Fatal(err)
	}
	if got := e.people(open, ""); len(got) != 2 {
		t.Errorf("a group that was rejected must stay apart: %+v", got)
	}
}

func TestTheSameNameJoinsPeopleAndNamesAreChecked(t *testing.T) {
	e := newEnv(t)
	e.record("open", "g", at(0, 10, 0.95))
	e.record("open", "g", at(1, 11, 0.95))
	got := e.people(open, "")
	if len(got) != 2 {
		t.Fatalf("got %+v", got)
	}
	r1, err := e.svc.Name(ctx, open, "u", got[0].ID, "  Anna   Lund ")
	if err != nil || r1.MergedInto != "" {
		t.Fatalf("%+v %v", r1, err)
	}
	r2, err := e.svc.Name(ctx, open, "u", got[1].ID, "anna lund")
	if err != nil || r2.MergedInto != got[0].ID || r2.PersonID != got[0].ID {
		t.Fatalf("the same name (capital letters do not count) must join the two: %+v %v", r2, err)
	}
	all := e.people(open, "")
	if len(all) != 1 || all[0].Name != "Anna Lund" || all[0].Faces != 2 {
		t.Fatalf("after naming: %+v", all)
	}
	for _, bad := range []string{"", "   ", "tab\there", strings.Repeat("x", 81)} {
		if _, err := e.svc.Name(ctx, open, "u", all[0].ID, bad); err != ErrBadName {
			t.Errorf("the name %q must be refused: %v", bad, err)
		}
	}
}

func TestAWrongFaceCanBeTakenOutAndIgnored(t *testing.T) {
	e := newEnv(t)
	var ids []string
	for i := 0; i < 3; i++ {
		ids = append(ids, e.record("open", "g", at(0, 10+i, 0.95))...)
	}
	g := e.people(open, "")
	if len(g) != 1 || g[0].Faces != 3 {
		t.Fatalf("got %+v", g)
	}
	if _, err := e.svc.Name(ctx, open, "u", g[0].ID, "Anna"); err != nil {
		t.Fatal(err)
	}
	// The user says that the third face is not Anna: it leaves, into a group of its own, and does not come back.
	if err := e.svc.Unassign(ctx, open, "u", ids[2]); err != nil {
		t.Fatal(err)
	}
	all := e.people(open, "")
	if len(all) != 2 {
		t.Fatalf("after taking a face out: %+v", all)
	}
	for _, p := range all {
		if p.Name == "Anna" && p.Faces != 2 {
			t.Errorf("Anna must have two faces now: %+v", p)
		}
		if p.Name == "" && p.Faces != 1 {
			t.Errorf("the face that left is alone: %+v", p)
		}
	}
	// And a face that is not a face at all can be ignored: it is gone from every list.
	if err := e.svc.Ignore(ctx, open, "u", ids[2]); err != nil {
		t.Fatal(err)
	}
	if got := e.people(open, ""); len(got) != 1 || got[0].Faces != 2 {
		t.Errorf("after ignoring: %+v", got)
	}
	if _, err := e.svc.VisibleFace(ctx, open, ids[2]); err != ErrNotFound {
		t.Errorf("an ignored face must not be shown: %v", err)
	}
}

func TestNotAPersonNeverComesBack(t *testing.T) {
	e := newEnv(t)
	for range 3 {
		e.record("open", "g", at(0, 10, 0.95))
	}
	g := e.people(open, "")[0]
	if err := e.svc.NotAPerson(ctx, open, "u", g.ID); err != nil {
		t.Fatal(err)
	}
	refs, err := e.svc.db.db.Query(`SELECT photo_id FROM faces`)
	if err != nil {
		t.Fatal(err)
	}
	var photos []string
	for refs.Next() {
		var id string
		if err := refs.Scan(&id); err != nil {
			t.Fatal(err)
		}
		photos = append(photos, id)
	}
	refs.Close()
	// The photos are read again (their files changed), and a new photo of the same thing comes.
	for _, id := range photos {
		if _, err := e.svc.Record(ctx, Recording{
			PhotoID: id, FolderID: "open", Scope: "g", TakenAt: e.base, Size: 2000, ModTime: e.base,
			Width: 1000, Height: 800, Faces: []facecv.Face{face(at(0, 10, 0.95))},
		}); err != nil {
			t.Fatal(err)
		}
	}
	e.record("open", "g", at(0, 10, 0.95))
	if items, _ := e.svc.Training(ctx, open, "u", 5, 1, false); len(items) != 0 {
		t.Errorf("not a person must not be asked about again: %+v", items)
	}
}

func TestSkippedGroupsComeBackAfterADay(t *testing.T) {
	e := newEnv(t)
	e.record("open", "g", at(0, 10, 0.95))
	g := e.people(open, "")[0]
	if err := e.svc.Skip(ctx, open, "u", g.ID); err != nil {
		t.Fatal(err)
	}
	if items, _ := e.svc.Training(ctx, open, "u", 5, 1, false); len(items) != 0 {
		t.Errorf("a skipped group must not be asked about now: %+v", items)
	}
	e.svc.now = func() time.Time { return time.Now().Add(25 * time.Hour) }
	if items, _ := e.svc.Training(ctx, open, "u", 5, 1, false); len(items) != 1 {
		t.Errorf("a skipped group comes back after a day: %+v", items)
	}
}

func TestFragmentsAreJoined(t *testing.T) {
	e := newEnv(t)
	f1 := unit(1)
	f2 := unit(0.45, math.Sqrt(1-0.45*0.45)) // cosine 0.45 with f1: a group of its own
	e.record("open", "g", f1)
	e.record("open", "g", f2)
	if len(e.people(open, "")) != 2 {
		t.Fatal("f1 and f2 must start as two groups")
	}
	// A face between them: it joins one of the two, and the two groups are then alike enough to be one.
	f3 := unit(1+0.45, math.Sqrt(1-0.45*0.45))
	e.record("open", "g", f3)
	if err := e.svc.Consolidate(ctx); err != nil {
		t.Fatal(err)
	}
	got := e.people(open, "")
	if len(got) != 1 || got[0].Faces != 3 {
		t.Fatalf("after joining: %+v", got)
	}
}

func TestFoldersThatKeepTheirPeopleDoNotMix(t *testing.T) {
	e := newEnv(t)
	// The same person in a global folder and in a folder that keeps its people to itself.
	e.record("open", "g", at(0, 10, 0.95))
	e.record("private", "f:private", at(0, 11, 0.95))
	e.record("private", "f:private", at(0, 12, 0.95))
	got := e.people(both, "")
	if len(got) != 2 {
		t.Fatalf("two groups were expected, one for each scope: %+v", got)
	}
	// Two people of different scopes cannot be made one.
	if err := e.svc.Merge(ctx, both, "u", got[0].ID, got[1].ID); err != ErrOtherScope {
		t.Errorf("merging across scopes: %v", err)
	}
}

func TestChangingTheModeOfAFolderStartsOver(t *testing.T) {
	e := newEnv(t)
	if err := e.svc.SetFolderMode(ctx, "open", ModeGlobal); err != nil {
		t.Fatal(err)
	}
	ids := e.record("open", "g", at(0, 10, 0.95))
	if modes, _ := e.svc.FolderModes(ctx); modes["open"] != ModeGlobal {
		t.Fatalf("modes %v", modes)
	}
	if err := e.svc.SetFolderMode(ctx, "open", ""); err != nil {
		t.Fatal(err)
	}
	if modes, _ := e.svc.FolderModes(ctx); len(modes) != 0 {
		t.Errorf("a folder that is off has no mode: %v", modes)
	}
	if got := e.people(open, ""); len(got) != 0 {
		t.Errorf("turning a folder off deletes what was found in it: %+v", got)
	}
	if _, err := e.svc.db.Face(ctx, ids[0]); err != ErrNotFound {
		t.Errorf("the face is gone: %v", err)
	}
	if err := e.svc.SetFolderMode(ctx, "open", "nonsense"); err == nil {
		t.Error("a mode that does not exist was accepted")
	}
}

func TestAPhotoThatIsReadAgainKeepsWhatTheUserSaid(t *testing.T) {
	e := newEnv(t)
	ids := e.record("open", "g", at(0, 10, 0.95))
	g := e.people(open, "")[0]
	if _, err := e.svc.Name(ctx, open, "u", g.ID, "Anna"); err != nil {
		t.Fatal(err)
	}
	// The same photo is read again (the file changed, or a new model): same place, new numbers.
	f, err := e.svc.db.Face(ctx, ids[0])
	if err != nil || f.State != StateConfirmed {
		t.Fatalf("the face was confirmed by naming: %+v %v", f, err)
	}
	_, err = e.svc.Record(ctx, Recording{
		PhotoID: f.PhotoID, FolderID: "open", Scope: "g", TakenAt: f.TakenAt, Size: 1000, ModTime: e.base,
		Width: 1000, Height: 800, Faces: []facecv.Face{face(at(0, 30, 0.9))},
	})
	if err != nil {
		t.Fatal(err)
	}
	got := e.people(open, "")
	if len(got) != 1 || got[0].Name != "Anna" || got[0].Faces != 1 {
		t.Fatalf("the answer must survive a new reading: %+v", got)
	}
}

func TestPhotosThatAreGoneAreForgotten(t *testing.T) {
	e := newEnv(t)
	e.record("open", "g", at(0, 10, 0.95))
	e.record("open", "g", at(0, 11, 0.95))
	var photo string
	if err := e.svc.db.db.QueryRowContext(ctx, `SELECT photo_id FROM faces LIMIT 1`).Scan(&photo); err != nil {
		t.Fatal(err)
	}
	if err := e.svc.Forget(ctx, []string{photo}); err != nil {
		t.Fatal(err)
	}
	if got := e.people(open, ""); len(got) != 1 || got[0].Faces != 1 {
		t.Errorf("after forgetting a photo: %+v", got)
	}
	done, _ := e.svc.analyzedPhotos(ctx, "open")
	if _, ok := done[photo]; ok || len(done) != 1 {
		t.Errorf("the photo must be unnoted: %v", done)
	}
}

func TestPersonPhotosArePagedNewestFirst(t *testing.T) {
	e := newEnv(t)
	for i := 0; i < 5; i++ {
		e.record("open", "g", at(0, 10+i, 0.95))
	}
	g := e.people(open, "")[0]
	first, next, err := e.svc.PersonPhotos(ctx, open, g.ID, "", 2)
	if err != nil || len(first) != 2 || next == "" {
		t.Fatalf("first page: %v %q %v", first, next, err)
	}
	second, next2, err := e.svc.PersonPhotos(ctx, open, g.ID, next, 2)
	if err != nil || len(second) != 2 || next2 == "" {
		t.Fatalf("second page: %v %q %v", second, next2, err)
	}
	third, next3, err := e.svc.PersonPhotos(ctx, open, g.ID, next2, 2)
	if err != nil || len(third) != 1 || next3 != "" {
		t.Fatalf("third page: %v %q %v", third, next3, err)
	}
	if !first[0].TakenAt.After(first[1].TakenAt) || !first[1].TakenAt.After(second[0].TakenAt) || !second[1].TakenAt.After(third[0].TakenAt) {
		t.Errorf("the photos must come newest first: %v %v %v", first, second, third)
	}
	if _, _, err := e.svc.PersonPhotos(ctx, open, g.ID, "!!not a cursor", 2); err == nil {
		t.Error("a bad cursor was accepted")
	}
}

func TestTheFacesOfAPersonArePagedAndFollowTheFolders(t *testing.T) {
	e := newEnv(t)
	// Person A has three faces in the open folder and two in the private one.
	for i := 0; i < 3; i++ {
		e.record("open", "g", at(0, 10+i, 0.95))
	}
	for i := 0; i < 2; i++ {
		e.record("private", "g", at(0, 20+i, 0.95))
	}
	a := e.people(both, "")[0]
	// Four faces are named at a time; the fifth is named after them and goes to the same Anna.
	res, err := e.svc.Name(ctx, both, "u", a.ID, "Anna") // the named faces are confirmed
	if err != nil {
		t.Fatal(err)
	}
	for _, rest := range e.people(both, "unnamed") {
		if _, err := e.svc.Name(ctx, both, "u", rest.ID, "Anna"); err != nil {
			t.Fatal(err)
		}
	}
	a.ID = res.PersonID
	all, err := e.svc.PersonFaces(ctx, both, a.ID, 0, 100)
	if err != nil || len(all) != 5 || !all[0].Confirmed {
		t.Fatalf("all faces: %v %v", all, err)
	}
	guest, err := e.svc.PersonFaces(ctx, open, a.ID, 0, 100)
	if err != nil || len(guest) != 3 {
		t.Fatalf("the guest sees only the faces of the open folder: %v %v", guest, err)
	}
	page, err := e.svc.PersonFaces(ctx, both, a.ID, 4, 100)
	if err != nil || len(page) != 1 {
		t.Fatalf("the last page: %v %v", page, err)
	}
	if _, err := e.svc.PersonFaces(ctx, nobod, a.ID, 0, 10); err != ErrNotFound {
		t.Errorf("a user with no folder: %v", err)
	}
	// A face that is taken out is no longer one of the person's.
	if err := e.svc.Unassign(ctx, both, "u", all[4].ID); err != nil {
		t.Fatal(err)
	}
	left, _ := e.svc.PersonFaces(ctx, both, a.ID, 0, 100)
	if len(left) != 4 {
		t.Errorf("after taking one out: %v", left)
	}
}

func TestTheListOfPeopleCanBeFilteredAndPaged(t *testing.T) {
	e := newEnv(t)
	// Direction 0: five photos. Direction 1: one photo. Direction 2: three photos.
	for i := 0; i < 5; i++ {
		e.record("open", "g", at(0, 10+i, 0.95))
	}
	e.record("open", "g", at(1, 20, 0.95))
	for i := 0; i < 3; i++ {
		e.record("open", "g", at(2, 30+i, 0.95))
	}
	named, _ := e.svc.People(ctx, open, PeopleQuery{Filter: "all"}) // groups of three photos or more
	if len(named) != 2 || named[0].Photos != 5 || named[1].Photos != 3 {
		t.Errorf("the default list: %+v", named)
	}
	if _, err := e.svc.Name(ctx, open, "u", named[1].ID, "Cleo"); err != nil {
		t.Fatal(err)
	}
	all, _ := e.svc.People(ctx, open, PeopleQuery{MinPhotos: 1})
	if len(all) != 3 || all[0].Name != "Cleo" {
		t.Errorf("a named person comes first: %+v", all)
	}
	if got, _ := e.svc.People(ctx, open, PeopleQuery{Filter: "named", MinPhotos: 1}); len(got) != 1 {
		t.Errorf("named: %+v", got)
	}
	if got, _ := e.svc.People(ctx, open, PeopleQuery{Filter: "unnamed", MinPhotos: 1}); len(got) != 2 {
		t.Errorf("unnamed: %+v", got)
	}
	if got, _ := e.svc.People(ctx, open, PeopleQuery{MinPhotos: 1, Limit: 1, Offset: 1}); len(got) != 1 || got[0].ID != all[1].ID {
		t.Errorf("a page: %+v", got)
	}
}

func TestSettingsAndWipe(t *testing.T) {
	e := newEnv(t)
	if on, _ := e.svc.Enabled(ctx); !on {
		t.Fatal("face recognition must be on without anybody switching it on")
	}
	if err := e.svc.SetEnabled(ctx, true); err != nil {
		t.Fatal(err)
	}
	if err := e.svc.SetPaused(ctx, true); err != nil {
		t.Fatal(err)
	}
	if on, _ := e.svc.Enabled(ctx); !on {
		t.Error("enabled")
	}
	if p, _ := e.svc.Paused(ctx); !p {
		t.Error("paused")
	}
	e.record("open", "g", at(0, 10, 0.95))
	if err := e.svc.Wipe(ctx); err != nil {
		t.Fatal(err)
	}
	if got := e.people(open, ""); len(got) != 0 {
		t.Errorf("after the wipe: %+v", got)
	}
	if on, _ := e.svc.Enabled(ctx); !on {
		t.Error("the settings stay after a wipe")
	}
	// A new face after the wipe starts a new group (the profiles were forgotten too).
	e.record("open", "g", at(0, 10, 0.95))
	if got := e.people(open, ""); len(got) != 1 || got[0].Faces != 1 {
		t.Errorf("after the wipe and a new face: %+v", got)
	}
}

func TestANameOutlivesANewReadingThatFindsNothing(t *testing.T) {
	for _, failed := range []string{"", "could not read"} {
		e := newEnv(t)
		ids := e.record("open", "g", at(0, 10, 0.95))
		g := e.people(open, "")[0]
		if _, err := e.svc.Name(ctx, open, "u", g.ID, "Anna"); err != nil {
			t.Fatal(err)
		}
		f, err := e.svc.db.Face(ctx, ids[0])
		if err != nil {
			t.Fatal(err)
		}
		var size, mtime int64
		if err := e.svc.db.db.QueryRowContext(ctx, `SELECT size, mtime FROM analyzed WHERE photo_id = ?`, f.PhotoID).Scan(&size, &mtime); err != nil {
			t.Fatal(err)
		}
		if _, err := e.svc.Record(ctx, Recording{
			PhotoID: f.PhotoID, FolderID: "open", Scope: "g", TakenAt: f.TakenAt, Size: size, ModTime: time.Unix(mtime, 0),
			Width: 1000, Height: 800, Error: failed,
		}); err != nil {
			t.Fatal(err)
		}
		if got := e.people(open, ""); len(got) != 1 || got[0].Name != "Anna" || got[0].Faces != 1 {
			t.Fatalf("%q: the name must stay on the face: %+v", failed, got)
		}
		if err := e.svc.Forget(ctx, []string{f.PhotoID}); err != nil {
			t.Fatal(err)
		}
		var named int
		if err := e.svc.db.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM people WHERE name = 'Anna'`).Scan(&named); err != nil || named != 1 {
			t.Fatalf("a name is never deleted on its own: %d %v", named, err)
		}
	}
}

// A name is given to the shown faces only; the rest of the group is asked about again.
func TestOnlyTheShownFacesGetTheName(t *testing.T) {
	e := newEnv(t)
	for i := 0; i < 7; i++ {
		e.record("open", "g", at(0, 10+i, 0.95))
	}
	items, err := e.svc.Training(ctx, open, "u", 5, 1, false)
	if err != nil || len(items) != 1 || len(items[0].Faces) != 4 {
		t.Fatalf("training: %+v %v", items, err)
	}
	// The user takes one of the four away with its cross, and saves the other three.
	if err := e.svc.Unassign(ctx, open, "u", items[0].Faces[3]); err != nil {
		t.Fatal(err)
	}
	res, err := e.svc.Name(ctx, open, "u", items[0].PersonID, "Anna", items[0].Faces[:3]...)
	if err != nil {
		t.Fatal(err)
	}
	anna, err := e.svc.Person(ctx, open, res.PersonID)
	if err != nil || anna.Name != "Anna" || anna.Faces != 3 {
		t.Fatalf("Anna has the three faces that were saved: %+v %v", anna, err)
	}
	named := 0
	for _, p := range e.people(open, "") {
		if p.Name != "" {
			named += p.Faces
		}
	}
	if named != 3 {
		t.Errorf("no other face may have a name: %+v", e.people(open, ""))
	}
}

func TestTheOldLinksAreTakenAwayOnceAndTheNamesStay(t *testing.T) {
	e := newEnv(t)
	for i := 0; i < 3; i++ {
		e.record("open", "g", at(0, 10+i, 0.95))
	}
	g := e.people(open, "")[0]
	res, err := e.svc.Name(ctx, open, "u", g.ID, "Øjvind")
	if err != nil {
		t.Fatal(err)
	}
	if err := e.svc.ResetLinksOnce(ctx); err != nil {
		t.Fatal(err)
	}
	got := e.people(open, "")
	if len(got) != 1 || got[0].Name != "" || got[0].Faces != 3 {
		t.Fatalf("after the reset: %+v", got)
	}
	names, err := e.svc.Names(ctx, open)
	if err != nil || len(names) != 1 || names[0].Name != "Øjvind" || names[0].ID != res.PersonID {
		t.Fatalf("the name stays: %+v %v", names, err)
	}
	if other, _ := e.svc.Names(ctx, priv); len(other) != 0 {
		t.Errorf("a user who never could see the photos does not see the name: %+v", other)
	}
	// The name is typed again: the faces go to the person that was there, also with other capital letters.
	again, err := e.svc.Name(ctx, open, "u", got[0].ID, "øjvind")
	if err != nil || again.PersonID != res.PersonID {
		t.Fatalf("the same person is used: %+v %v", again, err)
	}
	if err := e.svc.ResetLinksOnce(ctx); err != nil {
		t.Fatal(err)
	}
	if got := e.people(open, "named"); len(got) != 1 {
		t.Errorf("a second time does nothing: %+v", got)
	}
}

// While the user names one person, the faces that look like that person come first, until there are none left. Then the
// others come, with their own name suggested, even when all of them lie in one big group.
func TestTrainingFollowsThePersonThatWasNamed(t *testing.T) {
	e := newEnv(t)
	var ellen, sirid []string
	for i := 0; i < 11; i++ {
		ellen = append(ellen, e.record("open", "g", at(0, 10+i, 0.95))...)
	}
	for i := 0; i < 14; i++ {
		sirid = append(sirid, e.record("open", "g", at(1, 30+i, 0.95))...)
	}
	el, err := e.svc.Name(ctx, open, "u", faceGroup(e, ellen[0]), "Ellen", ellen[:3]...)
	if err != nil {
		t.Fatal(err)
	}
	si, err := e.svc.Name(ctx, open, "u", faceGroup(e, sirid[0]), "Sirid", sirid[:3]...)
	if err != nil {
		t.Fatal(err)
	}
	// Everybody else is in one group, as sisters may be.
	group := faceGroup(e, sirid[5])
	for _, id := range append(append([]string{}, ellen[3:]...), sirid[3:]...) {
		if _, err := e.svc.db.db.Exec(`UPDATE faces SET person_id = ? WHERE id = ?`, group, id); err != nil {
			t.Fatal(err)
		}
	}
	e.svc.ix = newIndex()
	isEllen := map[string]bool{}
	for _, id := range ellen {
		isEllen[id] = true
	}
	next := func() TrainingItem {
		t.Helper()
		items, err := e.svc.Training(ctx, open, "u", 5, 1, false)
		if err != nil || len(items) == 0 {
			t.Fatalf("training: %+v %v", items, err)
		}
		return items[0]
	}
	// The user corrects one: it is Ellen.
	if err := e.svc.Merge(ctx, open, "u", group, el.PersonID, ellen[3]); err != nil {
		t.Fatal(err)
	}
	for left := 7; left > 0; {
		it := next()
		if len(it.Suggest) == 0 || it.Suggest[0].Name != "Ellen" {
			t.Fatalf("Ellen must be suggested for her own faces: %+v", it)
		}
		for _, id := range it.Faces {
			if !isEllen[id] {
				t.Fatalf("only Ellen's faces are shown until there are none left")
			}
		}
		if err := e.svc.Merge(ctx, open, "u", it.PersonID, el.PersonID, it.Faces...); err != nil {
			t.Fatal(err)
		}
		left -= len(it.Faces)
	}
	it := next()
	if len(it.Suggest) == 0 || it.Suggest[0].Name != "Sirid" || it.Suggest[0].PersonID != si.PersonID {
		t.Fatalf("when Ellen is done, Sirid is suggested for Sirid's faces: %+v", it)
	}
	// A "no" is about the shown faces, not about the rest of the group. The app that sends no faces means the shown ones.
	if err := e.svc.Reject(ctx, open, "u", it.PersonID, si.PersonID); err != nil {
		t.Fatal(err)
	}
	var n int
	if err := e.svc.db.db.QueryRow(`SELECT COUNT(*) FROM rejections`).Scan(&n); err != nil || n != len(it.Faces) {
		t.Fatalf("%d faces were rejected, %d were shown: %v", n, len(it.Faces), err)
	}
}

func faceGroup(e *env, id string) string {
	e.t.Helper()
	var g string
	if err := e.svc.db.db.QueryRow(`SELECT person_id FROM faces WHERE id = ?`, id).Scan(&g); err != nil {
		e.t.Fatal(err)
	}
	return g
}

// The old "no" about a whole group is taken back once; a "no" about one face stays, and so do the names.
func TestOldAnswersAboutWholeGroupsAreTakenBack(t *testing.T) {
	path := filepath.Join(t.TempDir(), "faces.sqlite")
	db, err := Open(path)
	if err != nil {
		t.Fatal(err)
	}
	e := &env{t: t, svc: NewService(db), base: time.Date(2025, 5, 1, 12, 0, 0, 0, time.UTC)}
	var ids []string
	for i := 0; i < 4; i++ {
		ids = append(ids, e.record("open", "g", at(0, 10+i, 0.95))...)
	}
	anna, err := e.svc.Name(ctx, open, "u", faceGroup(e, e.record("open", "g", at(1, 40, 0.95))[0]), "Anna")
	if err != nil {
		t.Fatal(err)
	}
	group := faceGroup(e, ids[0])
	for _, q := range []string{
		`INSERT INTO rejections(face_id, person_id) SELECT id, '` + anna.PersonID + `' FROM faces WHERE person_id = '` + group + `'`,
		`DELETE FROM settings WHERE key = 'group_rejections_1'`,
	} {
		if _, err := db.db.Exec(q); err != nil {
			t.Fatal(err)
		}
	}
	tx, err := db.db.Begin()
	if err != nil {
		t.Fatal(err)
	}
	if err := e.svc.db.log(ctx, tx, "u", "reject", "", anna.PersonID, group); err != nil {
		t.Fatal(err)
	}
	if err := e.svc.db.log(ctx, tx, "u", "no", ids[1], anna.PersonID, ""); err != nil {
		t.Fatal(err)
	}
	if err := tx.Commit(); err != nil {
		t.Fatal(err)
	}
	db.Close()
	if db, err = Open(path); err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	var n, named int
	var left string
	if err := db.db.QueryRow(`SELECT COUNT(*), MAX(face_id) FROM rejections`).Scan(&n, &left); err != nil || n != 1 || left != ids[1] {
		t.Errorf("only the answer about one face stays: %d %s %v", n, left, err)
	}
	if err := db.db.QueryRow(`SELECT COUNT(*) FROM people WHERE name = 'Anna'`).Scan(&named); err != nil || named != 1 {
		t.Errorf("names are kept: %d %v", named, err)
	}
}

// Skip, Not a person and Ignore person are about the shown faces. The rest of a big group is still asked about, and what
// was put away does not come back with it.
func TestTheThreeButtonsAreAboutTheShownFaces(t *testing.T) {
	for name, press := range map[string]func(e *env, it TrainingItem) error{
		"skip": func(e *env, it TrainingItem) error { return e.svc.Skip(ctx, open, "u", it.PersonID, it.Faces...) },
		"not a person": func(e *env, it TrainingItem) error {
			return e.svc.NotAPerson(ctx, open, "u", it.PersonID, it.Faces...)
		},
		"ignore": func(e *env, it TrainingItem) error {
			return e.svc.IgnorePerson(ctx, open, "u", it.PersonID) // an app that sends no faces means the shown ones
		},
	} {
		t.Run(name, func(t *testing.T) {
			e := newEnv(t)
			for i := 0; i < 10; i++ {
				e.record("open", "g", at(0, 10+i, 0.95))
			}
			gone := map[string]bool{}
			for _, left := range []int{10, 6, 2} {
				items, err := e.svc.Training(ctx, open, "u", 5, 1, false)
				if err != nil || len(items) != 1 || items[0].FaceCnt != left {
					t.Fatalf("%d faces must be left to ask about: %+v %v", left, items, err)
				}
				for _, id := range items[0].Faces {
					if gone[id] {
						t.Fatalf("a face is asked about again")
					}
					gone[id] = true
				}
				if err := press(e, items[0]); err != nil {
					t.Fatal(err)
				}
				for id := range e.svc.ix.profiles {
					e.svc.dirty[id] = true
				}
				if err := e.svc.Consolidate(ctx); err != nil {
					t.Fatal(err)
				}
			}
			if items, _ := e.svc.Training(ctx, open, "u", 5, 1, false); len(items) != 0 {
				t.Fatalf("nothing is left: %+v", items)
			}
			if name == "skip" {
				return
			}
			if err := e.svc.ResetChoices(ctx, "u"); err != nil {
				t.Fatal(err)
			}
			items, _ := e.svc.Training(ctx, open, "u", 20, 1, false)
			back := 0
			for _, it := range items {
				back += it.FaceCnt
			}
			if back != 10 {
				t.Errorf("all come back when the choices are taken back: %d", back)
			}
		})
	}
}

// Check faces and Swipe faces ask about the faces without a name that look like the person, also when all of them lie in
// one big group, and nobody gets the name before the user has said yes. An answered face does not come back.
func TestTheFacesToCheckComeFromTheOnesWithoutAName(t *testing.T) {
	e := newEnv(t)
	var ellen, sirid []string
	for i := 0; i < 8; i++ {
		ellen = append(ellen, e.record("open", "g", at(0, 10+i, 0.95))...)
	}
	for i := 0; i < 8; i++ {
		sirid = append(sirid, e.record("open", "g", at(1, 30+i, 0.95))...)
	}
	el, err := e.svc.Name(ctx, open, "u", faceGroup(e, ellen[0]), "Ellen", ellen[:3]...)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := e.svc.Name(ctx, open, "u", faceGroup(e, sirid[0]), "Sirid", sirid[:3]...); err != nil {
		t.Fatal(err)
	}
	group := faceGroup(e, sirid[5])
	for _, id := range append(append([]string{}, ellen[3:]...), sirid[3:]...) {
		if _, err := e.svc.db.db.Exec(`UPDATE faces SET person_id = ? WHERE id = ?`, group, id); err != nil {
			t.Fatal(err)
		}
	}
	e.svc.ix = newIndex()
	check := func(limit int) map[string]bool {
		t.Helper()
		ids, err := e.svc.CheckFaces(ctx, open, el.PersonID, limit)
		if err != nil {
			t.Fatal(err)
		}
		got := map[string]bool{}
		for _, id := range ids {
			got[id] = true
		}
		if len(got) != len(ids) {
			t.Fatalf("a face is listed twice: %v", ids)
		}
		return got
	}
	got := check(30)
	if len(got) != 5 {
		t.Fatalf("%d faces to check, want Ellen's 5 without a name", len(got))
	}
	for _, id := range ellen[3:] {
		if !got[id] {
			t.Fatalf("a face of Ellen is missing")
		}
		if faceGroup(e, id) != group {
			t.Fatalf("a face has got the name without an answer")
		}
	}
	if n := len(check(2)); n != 2 {
		t.Fatalf("%d faces, want the 2 asked for", n)
	}
	if err := e.svc.Answer(ctx, open, "u", ellen[3], el.PersonID, true); err != nil {
		t.Fatal(err)
	}
	if err := e.svc.Answer(ctx, open, "u", ellen[4], el.PersonID, false); err != nil {
		t.Fatal(err)
	}
	if faceGroup(e, ellen[3]) != el.PersonID || faceGroup(e, ellen[4]) != group {
		t.Fatalf("yes gives the name and no leaves the face where it is")
	}
	if got = check(30); len(got) != 3 || got[ellen[3]] || got[ellen[4]] {
		t.Fatalf("answered faces come back: %v", got)
	}
	for _, id := range []string{ellen[3], ellen[4]} {
		if err := e.svc.TakeBackAnswer(ctx, open, "u", id, el.PersonID); err != nil {
			t.Fatal(err)
		}
	}
	if faceGroup(e, ellen[3]) != group || faceGroup(e, ellen[4]) != group {
		t.Fatalf("an answer that is taken back leaves the face where it was")
	}
	if got = check(30); len(got) != 5 || !got[ellen[3]] || !got[ellen[4]] {
		t.Fatalf("faces are asked about again once the answer is taken back: %v", got)
	}
}

// Nobody is in a photo from before the birth or after the death (the owner, 2026-12-31).
func TestBirthAndDeathDaysKeepOtherFacesAway(t *testing.T) {
	e := newEnv(t)
	days := map[string]time.Time{}
	e.svc.SetCaptureDates(func(_ context.Context, photo string) (time.Time, bool) {
		at, ok := days[photo]
		return at, ok
	})
	day := func(year int) time.Time { return time.Date(year, 6, 1, 12, 0, 0, 0, time.UTC) }
	photo := func(id string) string {
		f, err := e.svc.db.Face(ctx, id)
		if err != nil {
			t.Fatal(err)
		}
		return f.PhotoID
	}
	old := e.record("open", "g", at(0, 10, 0.95))[0]
	new := e.record("open", "g", at(0, 11, 0.95))[0]
	unsure := e.record("open", "g", at(0, 12, 0.95))[0]
	days[photo(old)], days[photo(new)] = day(1990), day(2020)

	group := faceGroup(e, old)
	named, err := e.svc.Name(ctx, open, "u", group, "Anna", old, new, unsure)
	if err != nil {
		t.Fatal(err)
	}
	if err := e.svc.SetDates(ctx, open, "u", named.PersonID, "2000-01-01", "2010-01-01"); err != nil {
		t.Fatal(err)
	}
	if got := faceGroup(e, old); got == named.PersonID {
		t.Error("the face from before the birth is still the person")
	}
	// From after the death, and without a sure date: both stay.
	if faceGroup(e, new) != named.PersonID || faceGroup(e, unsure) != named.PersonID {
		t.Error("a face that must stay has left")
	}
	born, died, err := e.svc.Dates(ctx, named.PersonID)
	if err != nil || born != "2000-01-01" || died != "2010-01-01" {
		t.Fatalf("dates %q %q %v", born, died, err)
	}
	// A new face from after the death is not asked about.
	later := e.record("open", "g", at(0, 13, 0.95))[0]
	days[photo(later)] = day(2021)
	asked, err := e.svc.CheckFaces(ctx, open, named.PersonID, 30)
	if err != nil {
		t.Fatal(err)
	}
	for _, id := range asked {
		if id == later || id == old {
			t.Errorf("asked about a face from a day the person was not alive: %v", asked)
		}
	}
	items, err := e.svc.Training(ctx, open, "u", 5, 1, false)
	if err != nil {
		t.Fatal(err)
	}
	for _, it := range items {
		if len(it.Suggest) != 0 {
			t.Errorf("suggested a person for a photo from a day they were not alive: %+v", it)
		}
	}
	if err := e.svc.SetDates(ctx, open, "u", named.PersonID, "2010-01-01", "2000-01-01"); err != ErrBadDay {
		t.Errorf("death before birth: %v", err)
	}
}

// A year alone is enough: the whole of that year counts (the owner, 2027-01-01).
func TestAYearAloneOfBirthAndDeath(t *testing.T) {
	p := &profile{born: "2000", died: "2010"}
	for day, want := range map[string]bool{"1999-12-31": false, "2000-01-01": true, "2010-12-31": true, "2011-01-01": false} {
		if p.alive(day) != want {
			t.Errorf("%s: %v", day, !want)
		}
	}
	now := time.Date(2027, 1, 1, 0, 0, 0, 0, time.UTC)
	if !validDay("2000", now) || validDay("20000", now) || validDay("2030", now) {
		t.Error("years are not checked")
	}
	if compareDays("2000", "2000-05-01") != 0 {
		t.Error("a birth and a death in the same year are refused")
	}
}

func TestAPersonIsKnownByTheNewestPhoto(t *testing.T) {
	e := newEnv(t)
	first := e.record("open", "g", at(0, 10, 0.95))
	second := e.record("open", "g", at(0, 11, 0.6))
	cover := func() string { return e.people(open, "")[0].CoverFace }
	if got := cover(); got != second[0] {
		t.Fatalf("the face of the newest photo: %s, want %s", got, second[0])
	}
	// The newest turns out to have no date of its own: only the day that its file was changed.
	photos := map[string]store.Photo{}
	for i, id := range []string{first[0], second[0]} {
		f, err := e.svc.db.Face(ctx, id)
		if err != nil {
			t.Fatal(err)
		}
		photos[f.PhotoID] = store.Photo{ID: f.PhotoID, FolderID: "open", TakenAt: f.TakenAt, Dated: i == 0}
	}
	if err := e.svc.SyncDates(ctx, "open", photos); err != nil {
		t.Fatal(err)
	}
	if got := cover(); got != first[0] {
		t.Errorf("a dated photo comes first: %s, want %s", got, first[0])
	}
}
