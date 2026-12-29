// Package rename gives the files of an attached folder new names, many at a time. It only ever renames: the content of a
// file, and so everything that is written inside it (the date it was taken, the place, all other metadata), and the time
// the file was last changed stay as they were. Every name is logged, so that a run can be taken back.
package rename

import (
	"errors"
	"fmt"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"unicode"

	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// Options say how the new name of a file is made. The extension of a file never changes.
type Options struct {
	// Template holds text and fields: {name} {date} {time} {year} {month} {day} {hour} {minute} {second} {folder} {number}.
	Template string `json:"template"`
	// Find and Replace change the name that the template made. With Regex, Find is a regular expression and Replace can
	// use its groups ($1).
	Find    string `json:"find,omitempty"`
	Replace string `json:"replace,omitempty"`
	Regex   bool   `json:"regex,omitempty"`
	// Start and Digits are the first {number} and how many digits it has at least.
	Start  int `json:"start,omitempty"`
	Digits int `json:"digits,omitempty"`
	// Subfolder limits the run to one folder (and the folders in it), relative to the attached folder.
	Subfolder string `json:"subfolder,omitempty"`
	// ScreenshotPrefix puts "Screenshot - " first in the names of screenshots.
	ScreenshotPrefix bool `json:"screenshot_prefix,omitempty"`
}

// DefaultTemplate is the date and time the picture was taken, followed by the name it had.
const DefaultTemplate = "{date} {time} {name}"

// Change is one item and its new names. The paths are relative to the attached folder.
type Change struct {
	PhotoID  string `json:"photo_id"`
	Old      string `json:"old"`
	New      string `json:"new"`
	OldVideo string `json:"old_video,omitempty"` // the video of a Live Photo, which follows its picture
	NewVideo string `json:"new_video,omitempty"`

	size, mtime int64
}

// Skip is an item that keeps its name although it was looked at, and why.
type Skip struct {
	Name string `json:"name"`
	Why  string `json:"why"`
}

// The reasons for a Skip.
const (
	whyNoDate = "the file does not say when it was taken"
	whyName   = "the new name is not allowed for a file"
)

// ErrOptions is returned for options that cannot make names. The text says what is wrong.
var ErrOptions = errors.New("bad options")

var fieldPattern = regexp.MustCompile(`\{[^{}]*\}`)

var fields = map[string]string{ // a field and, for the date fields, how it is written
	"{name}": "", "{folder}": "", "{number}": "",
	"{date}": "2006-01-02", "{time}": "15.04.05", "{year}": "2006", "{month}": "01", "{day}": "02",
	"{hour}": "15", "{minute}": "04", "{second}": "05",
}

type maker struct {
	o         Options
	find      *regexp.Regexp
	needsDate bool
}

func newMaker(o Options) (*maker, error) {
	if strings.TrimSpace(o.Template) == "" || len(o.Template) > 200 || len(o.Find) > 200 || len(o.Replace) > 200 {
		return nil, fmt.Errorf("%w: give a name pattern of at most 200 characters", ErrOptions)
	}
	if o.Start < 0 || o.Digits < 0 || o.Digits > 10 {
		return nil, fmt.Errorf("%w: the number must start at 0 or more, with at most 10 digits", ErrOptions)
	}
	if o.Subfolder != "" && (!filepath.IsLocal(filepath.FromSlash(o.Subfolder)) || path.Clean(o.Subfolder) != o.Subfolder) {
		return nil, fmt.Errorf("%w: the subfolder must be a path inside the folder, like 2024/Summer", ErrOptions)
	}
	m := &maker{o: o}
	for _, f := range fieldPattern.FindAllString(o.Template, -1) {
		layout, ok := fields[f]
		if !ok {
			return nil, fmt.Errorf("%w: there is no field %s", ErrOptions, f)
		}
		if layout != "" {
			m.needsDate = true
		}
	}
	if o.Regex && o.Find != "" {
		re, err := regexp.Compile(o.Find)
		if err != nil {
			return nil, fmt.Errorf("%w: the regular expression is not valid", ErrOptions)
		}
		m.find = re
	}
	return m, nil
}

// name makes the new name, without extension, of an item.
func (m *maker) name(p store.Photo, folderName string, number int) string {
	old := path.Base(p.RelPath)
	parent := folderName
	if dir := path.Dir(p.RelPath); dir != "." {
		parent = path.Base(dir)
	}
	out := fieldPattern.ReplaceAllStringFunc(m.o.Template, func(f string) string {
		switch f {
		case "{name}":
			stem := strings.TrimSuffix(old, path.Ext(old))
			if m.o.ScreenshotPrefix {
				stem = strings.TrimPrefix(stem, store.ScreenshotPrefix) // it is put first again below
			}
			return stem
		case "{folder}":
			return parent
		case "{number}":
			return fmt.Sprintf("%0*d", m.o.Digits, number)
		}
		return p.TakenAt.UTC().Format(fields[f]) // the clock time of the camera
	})
	switch {
	case m.find != nil:
		out = m.find.ReplaceAllString(out, m.o.Replace)
	case m.o.Find != "":
		out = strings.ReplaceAll(out, m.o.Find, m.o.Replace)
	}
	out = strings.TrimSpace(out)
	if m.o.ScreenshotPrefix && out != "" && p.Screenshot() && !strings.HasPrefix(out, store.ScreenshotPrefix) {
		out = store.ScreenshotPrefix + out
	}
	return out
}

func validName(name, ext string) bool {
	if name == "" || len(name)+len(ext) > 250 || strings.ContainsAny(name, `/\:*?"<>|`) || strings.IndexFunc(name, unicode.IsControl) >= 0 {
		return false
	}
	// The scanner passes over files that begin with a dot.
	return !strings.HasPrefix(name, ".")
}

// dated says whether the name already holds the date and time the picture was taken.
func dated(p store.Photo) bool {
	base := path.Base(p.RelPath)
	t := p.TakenAt.UTC()
	return strings.Contains(base, t.Format("2006-01-02")) || strings.Contains(base, t.Format("20060102"))
}

// makePlan works out the new names of the items of a folder that is at root. It changes nothing. A name that is taken,
// on the disk or by an earlier item of the plan, gets " (2)", " (3)" and so on: no file is ever written over.
func makePlan(root, folderName string, photos []store.Photo, o Options) (changes []Change, skipped []Skip, unchanged int, err error) {
	m, err := newMaker(o)
	if err != nil {
		return nil, nil, 0, err
	}
	slices.SortFunc(photos, func(a, b store.Photo) int {
		if c := a.TakenAt.Compare(b.TakenAt); c != 0 {
			return c
		}
		return strings.Compare(a.RelPath, b.RelPath)
	})
	taken := map[string]map[string]bool{} // by directory: the names in it, in lower case
	names := func(dir string) map[string]bool {
		if have, ok := taken[dir]; ok {
			return have
		}
		have := map[string]bool{}
		entries, _ := os.ReadDir(filepath.Join(root, filepath.FromSlash(dir)))
		for _, e := range entries {
			have[strings.ToLower(e.Name())] = true
		}
		taken[dir] = have
		return have
	}
	number := o.Start
	for _, p := range photos {
		if o.Subfolder != "" && !strings.HasPrefix(p.RelPath, o.Subfolder+"/") {
			continue
		}
		old := path.Base(p.RelPath)
		if m.needsDate && !p.Dated {
			skipped = append(skipped, Skip{Name: p.RelPath, Why: whyNoDate})
			continue
		}
		base := m.name(p, folderName, number)
		ext := path.Ext(p.RelPath)
		if !validName(base, ext) {
			skipped = append(skipped, Skip{Name: p.RelPath, Why: whyName})
			continue
		}
		number++
		if base+ext == old {
			unchanged++
			continue
		}
		dir := path.Dir(p.RelPath)
		here := names(dir)
		videoExt, oldVideo := "", ""
		if p.VideoPath != "" {
			videoExt, oldVideo = path.Ext(p.VideoPath), path.Base(p.VideoPath)
		}
		free := func(name, own string) bool { // the item's own name, in other capitals, is free
			return !here[strings.ToLower(name)] || strings.EqualFold(name, own)
		}
		candidate := base
		for i := 2; !free(candidate+ext, old) || (videoExt != "" && !free(candidate+videoExt, oldVideo)); i++ {
			candidate = base + " (" + strconv.Itoa(i) + ")"
		}
		c := Change{PhotoID: p.ID, Old: p.RelPath, New: path.Join(dir, candidate+ext), size: p.Size, mtime: p.ModTime.Unix()}
		here[strings.ToLower(candidate+ext)] = true
		if videoExt != "" {
			c.OldVideo, c.NewVideo = p.VideoPath, path.Join(dir, candidate+videoExt)
			here[strings.ToLower(candidate+videoExt)] = true
		}
		changes = append(changes, c)
	}
	return changes, skipped, unchanged, nil
}
