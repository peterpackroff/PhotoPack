package rename_test

import (
	"bytes"
	"context"
	"os"
	"path/filepath"
	"slices"
	"testing"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/exif/exiftest"
	"github.com/Vandmollevej/PhotoPack/server/internal/rename"
	"github.com/Vandmollevej/PhotoPack/server/internal/scan"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

var mtime = time.Date(2026, 3, 4, 5, 6, 7, 0, time.UTC)

type library struct {
	t       *testing.T
	root    string
	store   *store.Store
	scanner *scan.Scanner
	service *rename.Service
	folder  store.Folder
}

func (l *library) put(rel string, data []byte) {
	l.t.Helper()
	p := filepath.Join(l.root, filepath.FromSlash(rel))
	if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
		l.t.Fatal(err)
	}
	if err := os.WriteFile(p, data, 0o644); err != nil {
		l.t.Fatal(err)
	}
	if err := os.Chtimes(p, mtime, mtime); err != nil {
		l.t.Fatal(err)
	}
}

func (l *library) read() {
	l.scanner.Queue(l.folder.ID)
	l.scanner.Wait()
}

// files returns every file of the library, in order.
func (l *library) files() []string {
	var out []string
	err := filepath.WalkDir(l.root, func(p string, d os.DirEntry, err error) error {
		if err == nil && !d.IsDir() {
			rel, _ := filepath.Rel(l.root, p)
			out = append(out, filepath.ToSlash(rel))
		}
		return err
	})
	if err != nil {
		l.t.Fatal(err)
	}
	slices.Sort(out)
	return out
}

func (l *library) ids() map[string]string {
	photos, err := l.store.FolderPhotos(context.Background(), l.folder.ID)
	if err != nil {
		l.t.Fatal(err)
	}
	out := map[string]string{}
	for rel, p := range photos {
		out[rel] = p.ID
	}
	return out
}

func newLibrary(t *testing.T) *library {
	t.Helper()
	ctx := context.Background()
	st, err := store.Open(filepath.Join(t.TempDir(), "index.sqlite"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { st.Close() })
	l := &library{t: t, root: t.TempDir(), store: st, scanner: scan.New(ctx, st)}
	if l.service, err = rename.New(ctx, st, l.scanner); err != nil {
		t.Fatal(err)
	}
	l.scanner.SetAfter(l.service.AfterScan)
	l.folder = store.Folder{ID: "f", Name: "Photos", RootPath: l.root}
	if err := st.AddFolder(ctx, l.folder); err != nil {
		t.Fatal(err)
	}
	return l
}

func picture(date string) []byte { return exiftest.JPEG(exiftest.Options{Date: date}) }

func TestRenameAndUndoKeepContentTimeAndIdentity(t *testing.T) {
	ctx := context.Background()
	l := newLibrary(t)
	a := picture("2024:05:06 07:08:09")
	l.put("trip/IMG_1.jpg", a)
	l.put("trip/IMG_2.heic", exiftest.HEIC(exiftest.Options{Date: "2024:05:06 07:08:10"}))
	l.put("trip/IMG_2.mov", []byte("video"))
	l.put("trip/nodate.jpg", []byte("no date"))
	// The new name of IMG_1 is taken by another file: nothing may be written over it.
	l.put("trip/2024-05-06 07.08.09 IMG.jpg", picture("2020:01:01 00:00:00"))
	l.read()
	before, ids := l.files(), l.ids()

	options := rename.Options{Template: "{date} {time} IMG", Subfolder: "trip"}
	changes, skipped, _, err := l.service.Preview(ctx, l.folder, options)
	if err != nil {
		t.Fatal(err)
	}
	if len(changes) != 3 || len(skipped) != 1 || skipped[0].Name != "trip/nodate.jpg" {
		t.Fatalf("preview: %+v, skipped %+v", changes, skipped)
	}
	if !slices.Equal(l.files(), before) {
		t.Fatal("a preview changed files")
	}
	run, err := l.service.Start(ctx, l.folder, "admin", options)
	if err != nil {
		t.Fatal(err)
	}
	l.service.Wait()
	got := l.files()
	want := []string{
		"trip/2020-01-01 00.00.00 IMG.jpg", "trip/2024-05-06 07.08.09 IMG (2).jpg", "trip/2024-05-06 07.08.10 IMG.heic",
		"trip/2024-05-06 07.08.10 IMG.mov", "trip/nodate.jpg",
	}
	if !slices.Equal(got, want) {
		t.Fatalf("after renaming: %q", got)
	}
	newPath := filepath.Join(l.root, "trip", "2024-05-06 07.08.09 IMG (2).jpg")
	data, err := os.ReadFile(newPath)
	if err != nil || !bytes.Equal(data, a) {
		t.Fatal("the content changed")
	}
	if info, err := os.Stat(newPath); err != nil || !info.ModTime().Equal(mtime) {
		t.Fatal("the time of the file changed")
	}
	l.read()
	if l.ids()["trip/2024-05-06 07.08.09 IMG (2).jpg"] != ids["trip/IMG_1.jpg"] {
		t.Fatal("the photo did not keep its id")
	}
	// A new file at an old name is another photo.
	l.put("trip/IMG_1.jpg", picture("2025:01:01 00:00:00"))
	l.read()
	if l.ids()["trip/IMG_1.jpg"] == ids["trip/IMG_1.jpg"] {
		t.Fatal("a new file took over the id of the renamed photo")
	}
	if err := os.Remove(filepath.Join(l.root, "trip", "IMG_1.jpg")); err != nil {
		t.Fatal(err)
	}
	l.read()

	if err := l.service.Undo(ctx, l.folder, run); err != nil {
		t.Fatal(err)
	}
	l.service.Wait()
	if !slices.Equal(l.files(), before) {
		t.Fatalf("after undo: %q", l.files())
	}
	r, err := l.service.Run(ctx, run)
	if err != nil || r.State != rename.Undone || r.Renamed != 3 {
		t.Fatalf("log: %+v %v", r, err)
	}
}

func TestOnlyNewFilesAreRenamedOnceTheyRest(t *testing.T) {
	ctx := context.Background()
	l := newLibrary(t)
	l.put("old.jpg", picture("2024:05:06 07:08:09"))
	l.read()
	if err := l.service.SetRule(ctx, l.folder.ID, "admin", rename.Options{Template: "{date} {name}"}); err != nil {
		t.Fatal(err)
	}
	l.put("new.jpg", picture("2024:06:07 08:09:10"))
	l.read() // found, and left alone
	if want := []string{"new.jpg", "old.jpg"}; !slices.Equal(l.files(), want) {
		t.Fatalf("renamed at once: %q", l.files())
	}
	l.read() // unchanged since: renamed
	if want := []string{"2024-06-07 new.jpg", "old.jpg"}; !slices.Equal(l.files(), want) {
		t.Fatalf("after the second reading: %q", l.files())
	}
	l.read()
	if want := []string{"2024-06-07 new.jpg", "old.jpg"}; !slices.Equal(l.files(), want) {
		t.Fatalf("renamed again: %q", l.files())
	}
}

func TestBadOptions(t *testing.T) {
	l := newLibrary(t)
	l.put("a.jpg", picture("2024:05:06 07:08:09"))
	l.read()
	for _, o := range []rename.Options{
		{Template: ""}, {Template: "{nothing}"}, {Template: "{name}", Find: "(", Regex: true}, {Template: "x", Subfolder: "../x"},
	} {
		if _, _, _, err := l.service.Preview(context.Background(), l.folder, o); err == nil {
			t.Errorf("%+v was accepted", o)
		}
	}
	changes, skipped, _, err := l.service.Preview(context.Background(), l.folder, rename.Options{Template: "{name}", Find: "a", Replace: "../b"})
	if err != nil || len(changes) != 0 || len(skipped) != 1 {
		t.Errorf("a name with a slash: %+v %+v %v", changes, skipped, err)
	}
}

func TestScreenshotPrefix(t *testing.T) {
	m, err := newMaker(Options{Template: "{name}", ScreenshotPrefix: true})
	if err != nil {
		t.Fatal(err)
	}
	for rel, want := range map[string]string{
		"Screenshots/IMG_1.png":          "Screenshot - IMG_1",
		"Screenshots/Screenshot - 2.png": "Screenshot - 2",
		"2026/IMG_3.jpg":                 "IMG_3",
	} {
		if got := m.name(store.Photo{RelPath: rel}, "photo", 1); got != want {
			t.Errorf("%s: got %q, want %q", rel, got, want)
		}
	}
}
