package people

import (
	"context"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/facecv"
)

func TestFrontOnlyIsOnUntilSwitchedOff(t *testing.T) {
	e := newEnv(t)
	ctx := context.Background()
	if on, err := e.svc.FrontOnly(ctx, "a"); err != nil || !on {
		t.Fatalf("front only = %v, %v; want on", on, err)
	}
	if err := e.svc.SetFrontOnly(ctx, "a", false); err != nil {
		t.Fatal(err)
	}
	if on, _ := e.svc.FrontOnly(ctx, "a"); on {
		t.Error("front only is still on")
	}
	if n, _ := e.svc.MinPhotos(ctx, "a"); n != DefaultMinPhotos {
		t.Errorf("min photos = %d, want %d", n, DefaultMinPhotos)
	}
	if facecv.PoseUnknown != 0 {
		t.Error("faces stored before must be unknown")
	}
}

func TestProfilesAndNonFacesAreNotSuggested(t *testing.T) {
	e := newEnv(t)
	ctx := context.Background()
	add := func(n int, photo string, pose int) {
		f := face(at(n, 1, 0.95))
		f.Pose = pose
		if _, err := e.svc.Record(ctx, Recording{PhotoID: photo, FolderID: "open", Scope: "g", TakenAt: e.base, Size: 1, ModTime: e.base,
			Width: 1000, Height: 800, Faces: []facecv.Face{f}}); err != nil {
			t.Fatal(err)
		}
	}
	add(1, "front", facecv.PoseFront)
	add(2, "side", facecv.PoseSide)
	add(3, "neck", facecv.PoseNone)
	count := func(frontOnly bool) int {
		items, err := e.svc.Training(ctx, []string{"open"}, "u", 10, 1, frontOnly)
		if err != nil {
			t.Fatal(err)
		}
		return len(items)
	}
	if got := count(true); got != 1 {
		t.Errorf("front only: %d groups, want 1", got)
	}
	// A profile is not used at all, also when the user asks for every face.
	if got := count(false); got != 1 {
		t.Errorf("all faces: %d groups, want 1", got)
	}
}
