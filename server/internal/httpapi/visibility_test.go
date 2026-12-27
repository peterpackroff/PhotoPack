package httpapi

import (
	"context"
	"path/filepath"
	"testing"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/store"
	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
)

func TestAHiddenSubFolderIsLeftOutOfTheIndex(t *testing.T) {
	ctx := context.Background()
	st, err := store.Open(filepath.Join(t.TempDir(), "index.sqlite"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { st.Close() })
	if err := st.AddFolder(ctx, store.Folder{ID: "f", Name: "f", RootPath: "/x/f"}); err != nil {
		t.Fatal(err)
	}
	var photos []store.Photo
	for i, rel := range []string{"a.jpg", "open/b.jpg", "secret/c.jpg", "secret/deeper/d.jpg"} {
		photos = append(photos, store.Photo{ID: rel, FolderID: "f", RelPath: rel, Media: "photo", TakenAt: time.Unix(int64(i), 0)})
	}
	if err := st.SavePhotos(ctx, photos); err != nil {
		t.Fatal(err)
	}
	dirs, err := st.Dirs(ctx, "f")
	if err != nil || len(dirs) != 3 {
		t.Fatalf("dirs: %v %v", dirs, err)
	}
	hidden := visibility.With(ctx, visibility.Hidden{"f": {"secret"}})
	got, _, err := st.ListPhotos(hidden, store.Query{FolderIDs: []string{"f"}})
	if err != nil || len(got) != 3 {
		t.Fatalf("list: %v %v", got, err)
	}
	for _, p := range got {
		if p.RelPath == "secret/c.jpg" {
			t.Error("a hidden photo was listed")
		}
	}
	byID, err := st.PhotosByIDs(hidden, []string{"secret/c.jpg", "a.jpg"})
	if err != nil || len(byID) != 1 {
		t.Fatalf("by id: %v %v", byID, err)
	}
}
