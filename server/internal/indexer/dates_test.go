package indexer

import (
	"testing"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

func TestDatesFromNamesAndFolders(t *testing.T) {
	moved := time.Date(2026, 12, 1, 0, 0, 0, 0, time.UTC)
	for rel, want := range map[string]string{
		"a/IMG_20190512_143322.jpg":             "2019-05-12T14:33:22Z",
		"a/IMG-20150203-WA0001.jpg":             "2015-02-03T12:00:00Z",
		"a/2018-07-01 09.08.07.png":             "2018-07-01T09:08:07Z",
		"2012/x.jpg":                            "2012-01-01T12:00:00Z",
		"2012-07 Summer/x.jpg":                  "2012-07-01T12:00:00Z",
		"2009/Screenshot_20100102-030405.png":   "2010-01-02T03:04:05Z",
		"Trip/DSC01234.jpg":                     "",
		"Trip/123456201905123456.jpg":           "",
		"Trip/20190231.jpg":                     "",
		"2026/later this year, so no guess.jpg": "",
	} {
		got, ok := dateFromName(rel)
		if !ok {
			got, ok = dateFromFolder(rel, moved)
		}
		s := ""
		if ok {
			s = got.Format(time.RFC3339)
		}
		if s != want {
			t.Errorf("%s: got %q, want %q", rel, s, want)
		}
	}
}

func TestAnEarlierDateInTheNameWinsOverTheFile(t *testing.T) {
	saved := time.Date(2026, 1, 4, 16, 9, 17, 0, time.UTC)
	p := store.Photo{RelPath: "a/2025_08_15 - IMG_6657.jpg", TakenAt: saved, Dated: true}
	guessDate(&p)
	if p.TakenAt.Format("2006-01-02") != "2025-08-15" {
		t.Errorf("the name should win: %v", p.TakenAt)
	}
	p = store.Photo{RelPath: "a/20260104_090000.jpg", TakenAt: saved, Dated: true}
	guessDate(&p)
	if !p.TakenAt.Equal(saved) {
		t.Errorf("the same day keeps the time of the file: %v", p.TakenAt)
	}
}
