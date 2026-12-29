package rename

import (
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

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
