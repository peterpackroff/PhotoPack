package indexer

import (
	"path"
	"regexp"
	"strconv"
	"strings"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/exif"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// A file that was copied or moved gets a new modification time, so for files without a date of their own the name
// and the folders are a better witness.
var (
	// 20190512_143322, 2019-05-12 14.33.22, IMG-20190512-WA0001
	nameDate = regexp.MustCompile(`(?:^|\D)((?:19|20)\d\d)[-_.]?(0[1-9]|1[0-2])[-_.]?(0[1-9]|[12]\d|3[01])(?:(?:[-_ T.]| at )([01]\d|2[0-3])[-_.:]?([0-5]\d)[-_.:]?([0-5]\d))?(?:\D|$)`)
	// a folder such as 2012, 2012-07 Summer or 2012.07.14
	folderDate = regexp.MustCompile(`^((?:19|20)\d\d)(?:[-_. ]?(0[1-9]|1[0-2])(?:[-_. ]?(0[1-9]|[12]\d|3[01]))?)?(?:\D|$)`)
)

// guessDate dates an item from its name or its folders when its file says nothing. A date in the name also wins over
// one in the file that is more than two days later: an export or an edit writes the day it was done into the file.
func guessDate(p *store.Photo) {
	if t, ok := dateFromName(p.RelPath); ok {
		if !p.Dated || p.TakenAt.Sub(t) > 48*time.Hour {
			p.TakenAt = t
		}
	} else if t, ok := dateFromFolder(p.RelPath, p.ModTime); ok && !p.Dated {
		p.TakenAt = t
	}
}

// CaptureDate is when the picture or video at rel was surely taken: the date that the camera wrote in the file or in
// its name. The day a file was copied, moved, exported or changed is never given; ok is false then.
func CaptureDate(root, rel string, video bool) (time.Time, bool) {
	var taken time.Time
	if f, err := pathsafe.Open(root, rel); err == nil {
		defer f.Close()
		if info, err := f.Stat(); err == nil {
			if video {
				taken, _ = exif.VideoTakenAt(f, info.Size(), time.Local)
			} else if exifExt[strings.ToLower(path.Ext(rel))] {
				if x, ok := exif.Read(f, info.Size()); ok && !x.FromChange {
					taken = x.TakenAt
				}
			}
		}
	}
	// As for the date that is shown: a date in the name wins over one in the file that is more than two days later.
	if t, ok := dateFromName(rel); ok && (taken.IsZero() || taken.Sub(t) > 48*time.Hour) {
		return t, true
	}
	return taken, !taken.IsZero()
}

// dateFromName reads the date that a camera or an app wrote into the file name.
func dateFromName(rel string) (time.Time, bool) {
	m := nameDate.FindStringSubmatch(path.Base(rel))
	if m == nil {
		return time.Time{}, false
	}
	return date(m[1:])
}

// dateFromFolder reads the date of the nearest folder that is named after one. It is only trusted when its year is
// before the year the file was last changed: that is what a file that was moved later looks like.
func dateFromFolder(rel string, modTime time.Time) (time.Time, bool) {
	parts := strings.Split(path.Dir(rel), "/")
	for i := len(parts) - 1; i >= 0; i-- {
		if m := folderDate.FindStringSubmatch(parts[i]); m != nil {
			t, ok := date(m[1:])
			return t, ok && t.Year() < modTime.Year()
		}
	}
	return time.Time{}, false
}

// date makes a time of year, month, day, hour, minute and second; the parts that are missing are the first ones.
func date(parts []string) (time.Time, bool) {
	v := [6]int{0, 1, 1, 12, 0, 0}
	for i, s := range parts {
		if n, err := strconv.Atoi(s); err == nil {
			v[i] = n
		}
	}
	t := time.Date(v[0], time.Month(v[1]), v[2], v[3], v[4], v[5], 0, time.UTC)
	if t.Day() != v[2] || t.After(time.Now().Add(48*time.Hour)) {
		return time.Time{}, false
	}
	return t, true
}
