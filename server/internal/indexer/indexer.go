// Package indexer reads an attached folder, only for reading, and builds the list of its photos.
package indexer

import (
	"context"
	"crypto/sha1" // only to make a stable id from folder and path, not for security
	"encoding/hex"
	"errors"
	"image"
	_ "image/gif"  // register the decoders that image.DecodeConfig needs
	_ "image/jpeg" // register the decoders that image.DecodeConfig needs
	_ "image/png"  // register the decoders that image.DecodeConfig needs
	"os"
	"path"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/exif"
	"github.com/Vandmollevej/PhotoPack/server/internal/media"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// Version changes whenever the scanner starts to read more, or something different, from the files. An index
// that was made with another version is read again in full, instead of trusting what it holds.
//
//	1  the date and the orientation of JPEG files
//	2  the position (GPS) of JPEG, HEIC and TIFF files, and the date and orientation of HEIC and TIFF files too
//	3  the date of videos and of PNG files, and whether the date of an item comes from the file itself
//	4  without a date in the file: the date in its name or of its folder, before the modification time
//	5  a date in the name that is days before the one in the file wins: the file was saved again later
const Version = 5

// Scan walks root and returns the photos in it, grouped so a Live Photo is one item.
// Hidden folders and Synology's system folders (@eaDir, #recycle and so on) are skipped, and symlinks are
// neither followed nor indexed, so the scan can never leave the folder.
func Scan(folderID, root string) ([]store.Photo, error) {
	return ScanWith(context.Background(), folderID, root, nil)
}

// ScanWith is Scan that can be stopped, and that does not read a file again when it has not changed: known holds
// what an earlier scan found, by relative path, and an item with the same size and modification time (and the
// same kind) keeps its date and size from there.
//
// It returns an error when the folder itself cannot be read. An empty folder is not an error.
func ScanWith(ctx context.Context, folderID, root string, known map[string]store.Photo) ([]store.Photo, error) {
	r, err := ScanReport(ctx, folderID, root, known)
	if err != nil {
		return nil, err
	}
	return r.Items, nil
}

// Report is what a scan found, and how much work it took.
type Report struct {
	Items      []store.Photo
	Read       int // new or changed items, which were read from the file
	Reused     int // unchanged items, which were not read again: they keep what the earlier scan found
	Unreadable int // sub-folders that could not be read, so what is in them is missing from Items
}

// ScanReport is ScanWith that also says how much it had to read, and that returns the items sorted by path. A folder
// that the program may not list is an error, and not an empty folder: on a Synology that means the package user has
// no read access to the shared folder.
func ScanReport(ctx context.Context, folderID, root string, known map[string]store.Photo) (Report, error) {
	var items []store.Photo
	found, err := ScanStream(ctx, folderID, root, known, Options{All: true}, func(batch []store.Photo, _ Progress) error {
		items = append(items, batch...)
		return nil
	})
	if err != nil {
		return Report{}, err
	}
	sort.Slice(items, func(i, j int) bool { return items[i].RelPath < items[j].RelPath })
	return Report{Items: items, Read: found.Read, Reused: found.Reused, Unreadable: found.Unreadable}, nil
}

// Options tune how a streaming scan hands over what it finds.
type Options struct {
	BatchSize int           // how many items to hand over at a time (default 100)
	Every     time.Duration // and how long to wait at most before handing over, or saying how far it has come (default 2 seconds)
	All       bool          // hand over the unchanged items too, and not only the new and changed ones
	// IDs holds the id that each path already has in the index. An item keeps it, so that a file that PhotoPack has
	// renamed stays the same photo (in shares, faces and places).
	IDs map[string]string
}

// Progress is how far a scan has come.
type Progress struct {
	Items      int // items found so far
	Read       int // of those, new or changed ones, which were read from the file
	Reused     int // and unchanged ones, which were not read again
	Unreadable int // sub-folders that could not be read
}

// Found is what a finished streaming scan leaves behind.
type Found struct {
	Progress                     // the totals
	IDs      map[string]struct{} // the id of every item that is on disk, changed or not
}

// ScanStream reads root one folder at a time, its own files first and then its sub-folders in name order, and hands
// over what it finds a little at a time: the new and changed items (all items with Options.All), together with how far
// it has come. The caller can save each batch at once, and so list photos while a big folder is still being read. A
// batch can be empty: that only says how far the scan has come.
//
// It does not read a file again when it has not changed (see ScanWith), and it never leaves root: hidden folders and
// Synology's system folders are skipped, and links are neither followed nor indexed. It returns an error when the folder
// itself cannot be read, when emit returns an error, or when ctx ends. An empty folder is not an error.
func ScanStream(ctx context.Context, folderID, root string, known map[string]store.Photo, opt Options, emit func(batch []store.Photo, p Progress) error) (Found, error) {
	if info, err := os.Stat(root); err != nil {
		return Found{}, err
	} else if !info.IsDir() {
		return Found{}, errors.New("not a folder: " + root)
	}
	if err := pathsafe.CheckListable(root); err != nil {
		return Found{}, err
	}
	if opt.BatchSize <= 0 {
		opt.BatchSize = 100
	}
	if opt.Every <= 0 {
		opt.Every = 2 * time.Second
	}
	handle, err := pathsafe.OpenRoot(root)
	if err != nil {
		return Found{}, err
	}
	defer handle.Close()
	s := &streamer{handle: handle, ctx: ctx, folderID: folderID, root: root, known: known, opt: opt, emit: emit, ids: map[string]struct{}{}, last: time.Now()}
	s.taken = make(map[string]string, len(opt.IDs))
	for rel, id := range opt.IDs {
		s.taken[id] = rel
	}
	if err := s.walk(""); err != nil {
		return Found{}, err
	}
	if err := s.flush(); err != nil {
		return Found{}, err
	}
	return Found{Progress: s.p, IDs: s.ids}, nil
}

type streamer struct {
	handle   *os.Root
	ctx      context.Context
	folderID string
	root     string
	known    map[string]store.Photo
	opt      Options
	emit     func([]store.Photo, Progress) error
	p        Progress
	ids      map[string]struct{}
	batch    []store.Photo
	unread   []int // the items of the batch whose files are still to be read
	last     time.Time         // when something was last handed over
	n        int               // items looked at, so the context is looked at now and then
	taken    map[string]string // the ids that are in use, and by which path
}

// itemID is the id the path already has, or one made from the path. A new file at the old name of a renamed photo must
// not take over the id of that photo.
func (s *streamer) itemID(rel string) string {
	if have, ok := s.opt.IDs[rel]; ok {
		return have
	}
	made := ID(s.folderID, rel)
	for i := 1; ; i++ {
		if owner, used := s.taken[made]; !used || owner == rel {
			s.taken[made] = rel
			return made
		}
		made = ID(s.folderID, rel+"\x00"+strconv.Itoa(i))
	}
}

// walk reads the folder rel (slash-separated, "" for the root): its own files first, then each sub-folder.
func (s *streamer) walk(rel string) error {
	if err := s.ctx.Err(); err != nil {
		return err
	}
	entries, err := readDir(s.handle, rel)
	if err != nil {
		if rel == "" {
			return err
		}
		s.p.Unreadable++ // something unreadable: skip it and carry on
		return nil
	}
	var files, dirs []string
	for _, e := range entries { // sorted by name
		name := e.Name()
		switch {
		case e.IsDir():
			if !skipDir(name) {
				dirs = append(dirs, path.Join(rel, name))
			}
		case e.Type().IsRegular() && !strings.HasPrefix(name, "."): // a link is not a regular file, so it is skipped
			files = append(files, path.Join(rel, name))
		}
	}
	if err := s.items(media.Group(files)); err != nil {
		return err
	}
	for _, d := range dirs {
		if err := s.walk(d); err != nil {
			return err
		}
	}
	return nil
}

func (s *streamer) items(items []media.Item) error {
	for _, it := range items {
		s.n++
		if s.n%256 == 0 {
			if err := s.ctx.Err(); err != nil {
				return err
			}
		}
		p := store.Photo{ID: s.itemID(primary(it)), FolderID: s.folderID, RelPath: primary(it)}
		switch {
		case it.Kind == media.Video:
			p.Media = "video"
		case it.Live:
			p.Media = "live"
			p.VideoPath = it.Video
		default:
			p.Media = "photo"
		}
		info, err := s.handle.Lstat(filepath.FromSlash(p.RelPath))
		if err != nil || !info.Mode().IsRegular() {
			continue
		}
		p.Size = info.Size()
		p.ModTime = info.ModTime().UTC().Truncate(time.Second) // the index keeps whole seconds
		p.TakenAt = p.ModTime
		s.ids[p.ID] = struct{}{}
		s.p.Items++
		if k, ok := s.known[p.RelPath]; ok && k.Size == p.Size && k.ModTime.Equal(p.ModTime) && k.Media == p.Media && k.VideoPath == p.VideoPath && k.KeywordsRead {
			p.TakenAt, p.Width, p.Height, p.Dated = k.TakenAt, k.Width, k.Height, k.Dated
			p.KeywordsRead = true
			p.KeepKeywords()
			s.p.Reused++
			if s.opt.All {
				s.batch = append(s.batch, p)
			}
		} else {
			s.p.Read++
			p.KeywordsRead = true
			s.unread = append(s.unread, len(s.batch)) // read from its file just before the batch is handed over
			s.batch = append(s.batch, p)
		}
		if len(s.batch) >= s.opt.BatchSize || time.Since(s.last) >= s.opt.Every {
			if err := s.flush(); err != nil {
				return err
			}
		}
	}
	return nil
}

// flush hands over what is waiting, and how far the scan has come.
func (s *streamer) flush() error {
	s.read()
	batch := s.batch
	s.batch = nil
	s.last = time.Now()
	return s.emit(batch, s.p)
}

// readers is how many files are read at a time: most of the time of reading one goes with waiting for the disk.
const readers = 4

// read fills in what the files of the waiting new and changed items say about them.
func (s *streamer) read() {
	slots := make(chan struct{}, readers)
	var wg sync.WaitGroup
	for _, i := range s.unread {
		slots <- struct{}{}
		wg.Add(1)
		go func(p *store.Photo) {
			defer wg.Done()
			defer func() { <-slots }()
			if p.Media == "video" {
				readVideoDetails(s.root, p)
			} else {
				readPhotoDetails(s.root, p)
			}
			guessDate(p)
		}(&s.batch[i])
	}
	wg.Wait()
	s.unread = s.unread[:0]
}

func primary(it media.Item) string {
	if it.Still != "" {
		return it.Still
	}
	return it.Video
}

// ID is the id of the item at rel (its primary file, slash-separated) in an attached folder.
func ID(folderID, rel string) string {
	sum := sha1.Sum([]byte(folderID + "\x00" + rel))
	return hex.EncodeToString(sum[:16])
}

func skipDir(name string) bool {
	return strings.HasPrefix(name, ".") || strings.HasPrefix(name, "@") || strings.HasPrefix(name, "#")
}

// exifExt are the kinds of file whose EXIF data is read (see package exif).
var exifExt = map[string]bool{
	".jpg": true, ".jpeg": true, ".heic": true, ".heif": true, ".tif": true, ".tiff": true, ".dng": true, ".png": true,
}

// readVideoDetails fills in the moment a video was recorded, when the file tells.
func readVideoDetails(root string, p *store.Photo) {
	f, err := pathsafe.Open(root, p.RelPath)
	if err != nil {
		return
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil {
		return
	}
	if t, ok := exif.VideoTakenAt(f, info.Size(), time.Local); ok {
		p.TakenAt, p.Dated = t, true
	}
}

// readPhotoDetails fills in the size of the picture, the moment it was taken and where, when the file tells.
func readPhotoDetails(root string, p *store.Photo) {
	f, err := pathsafe.Open(root, p.RelPath)
	if err != nil {
		return
	}
	defer f.Close()
	if cfg, _, err := image.DecodeConfig(f); err == nil {
		p.Width, p.Height = cfg.Width, cfg.Height
	}
	ext := strings.ToLower(path.Ext(p.RelPath))
	if exifExt[ext] {
		if info, err := f.Stat(); err == nil {
			p.Keywords = strings.Join(exif.ReadKeywords(f, info.Size()), "\n")
			if x, ok := exif.Read(f, info.Size()); ok {
				if !x.TakenAt.IsZero() {
					p.TakenAt, p.Dated = x.TakenAt, true
				}
				if x.HasPosition {
					p.HasPosition, p.Latitude, p.Longitude = true, x.Latitude, x.Longitude
				}
				// A picture that is stored on its side is shown upright, so its width and height swap.
				if x.Orientation >= 5 {
					p.Width, p.Height = p.Height, p.Width
				}
			}
		}
	}
}

// readDir lists a folder below the root, sorted by name. The folder that is listed is the one that was looked at: a
// folder that is swapped for a link while the scan runs is not followed.
func readDir(root *os.Root, rel string) ([]os.DirEntry, error) {
	name := "."
	if rel != "" {
		name = filepath.FromSlash(rel)
	}
	before, err := root.Lstat(name)
	if err != nil {
		return nil, err
	}
	if !before.IsDir() {
		return nil, errors.New("not a folder any more")
	}
	f, err := root.Open(name)
	if err != nil {
		return nil, err
	}
	defer f.Close()
	after, err := f.Stat()
	if err != nil || !os.SameFile(before, after) {
		return nil, errors.New("the folder was replaced while it was read")
	}
	entries, err := f.ReadDir(-1)
	if err != nil {
		return nil, err
	}
	sort.Slice(entries, func(i, j int) bool { return entries[i].Name() < entries[j].Name() })
	return entries, nil
}
