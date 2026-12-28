package httpapi

import (
	"bytes"
	"image"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/gen2brain/h265/heic"

	picedit "github.com/Vandmollevej/PhotoPack/server/internal/edit"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

func TestAHEICPictureIsSavedAsAJPEGBesideIt(t *testing.T) {
	var buf bytes.Buffer
	if err := heic.Encode(&buf, image.NewNRGBA(image.Rect(0, 0, 64, 32))); err != nil {
		t.Fatal(err)
	}
	dir := t.TempDir()
	if err := os.WriteFile(filepath.Join(dir, "a.heic"), buf.Bytes(), 0o640); err != nil {
		t.Fatal(err)
	}
	p := store.Photo{RelPath: "a.heic", Media: "photo", ModTime: time.Now()}
	for mode, want := range map[string]string{editCopy: "a (redigeret).jpg", editOverwrite: "a.jpg"} {
		rel, err := saveEdit(store.Folder{RootPath: dir}, p, picedit.Spec{Rotate: 90}, 0, mode)
		if err != nil || rel != want {
			t.Fatalf("%s: %q %v", mode, rel, err)
		}
		f, err := os.Open(filepath.Join(dir, rel))
		if err != nil {
			t.Fatal(err)
		}
		cfg, format, err := image.DecodeConfig(f)
		f.Close()
		if err != nil || format != "jpeg" || cfg.Width != 32 || cfg.Height != 64 {
			t.Fatalf("%s: %s %dx%d %v", mode, format, cfg.Width, cfg.Height, err)
		}
	}
}
