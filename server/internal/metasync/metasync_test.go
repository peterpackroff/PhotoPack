package metasync

import (
	"bytes"
	"context"
	"image"
	"image/jpeg"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/exif"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

func TestPropertiesGoIntoTheFileAndComeOutAgain(t *testing.T) {
	var pic bytes.Buffer
	if err := jpeg.Encode(&pic, image.NewRGBA(image.Rect(0, 0, 40, 30)), nil); err != nil {
		t.Fatal(err)
	}
	data, err := exif.AddKeywords(pic.Bytes(), []string{"holiday"})
	if err != nil {
		t.Fatal(err)
	}
	want := record{
		Names: []string{"Anna"}, Regions: []region{{"Anna", 0.1, 0.2, 0.3, 0.4}}, Caption: "A & B", Date: 1000000,
		Favorite: true, Country: "DK", Place: "Aarhus", Position: true, Lat: 56.15, Lon: 10.2,
	}
	out, err := exif.SetXMP(data, properties(exif.ReadXMP(data), want, record{}, data, store.Photo{}, 0))
	if err != nil {
		t.Fatal(err)
	}
	xmp := string(exif.ReadXMP(out))
	for _, s := range []string{"Anna", `stArea:x="0.250000"`, `stDim:w="40"`, "A &amp; B", "1970-01-12T13:46:40", "<xmp:Rating", "Aarhus", "Denmark", "56,9.000000N"} {
		if !strings.Contains(xmp, s) {
			t.Errorf("%q is missing from %s", s, xmp)
		}
	}
	if got := exif.ReadKeywords(bytes.NewReader(out), int64(len(out))); len(got) != 1 || got[0] != "holiday" {
		t.Errorf("the tags stay: %v", got)
	}
	again, err := exif.SetXMP(out, properties(exif.ReadXMP(out), want, want, out, store.Photo{}, 0))
	if err != nil || bytes.Count(exif.ReadXMP(again), []byte("<Iptc4xmpExt:PersonInImage")) != 1 {
		t.Fatalf("writing again must not double: %v", err)
	}
	gone, err := exif.SetXMP(out, properties(exif.ReadXMP(out), record{}, want, out, store.Photo{}, 0))
	if err != nil {
		t.Fatal(err)
	}
	if s := string(exif.ReadXMP(gone)); strings.Contains(s, "Anna") || strings.Contains(s, "Aarhus") || !strings.Contains(s, "holiday") {
		t.Errorf("only what PhotoPack wrote is taken out: %s", s)
	}
}

func TestWhatAUserGaveIsWrittenOnce(t *testing.T) {
	ctx := context.Background()
	dir, root := t.TempDir(), t.TempDir()
	st, err := store.Open(filepath.Join(dir, "p.sqlite"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	var pic bytes.Buffer
	if err := jpeg.Encode(&pic, image.NewRGBA(image.Rect(0, 0, 8, 8)), nil); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(root, "a.jpg"), pic.Bytes(), 0o644); err != nil {
		t.Fatal(err)
	}
	for _, q := range []string{
		`INSERT INTO folders(id, name, root_path, created_at) VALUES('f', 'f', '` + filepath.ToSlash(root) + `', 0)`,
		`INSERT INTO photos(id, folder_id, rel_path, media, taken_at, width, height, size, mtime) VALUES('p', 'f', 'a.jpg', 'photo', 0, 8, 8, 1, 0)`,
		`INSERT INTO photo_caption(photo_id, caption) VALUES('p', 'Beach')`,
	} {
		if _, err := st.DB().Exec(q); err != nil {
			t.Fatal(err)
		}
	}
	w, err := New(st, nil, t.Logf)
	if err != nil {
		t.Fatal(err)
	}
	for round, expected := range []int{1, 0} {
		written, failed, err := w.Sync(ctx)
		if err != nil || failed != 0 || written != expected {
			t.Fatalf("round %d: written %d failed %d %v", round, written, failed, err)
		}
	}
	data, err := os.ReadFile(filepath.Join(root, "a.jpg"))
	if err != nil || !strings.Contains(string(exif.ReadXMP(data)), "Beach") {
		t.Fatalf("the caption is not in the file: %v", err)
	}
}
