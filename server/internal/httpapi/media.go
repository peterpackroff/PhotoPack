package httpapi

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"log"
	"mime"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"strings"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/facecv"
	"github.com/Vandmollevej/PhotoPack/server/internal/exif"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
	"github.com/Vandmollevej/PhotoPack/server/internal/thumb"
)

// thumbVersion goes into the cache key, so changing how thumbnails are made never serves old ones.
const thumbVersion = 1

// thumbSizes are the sizes a client may ask for: the longest side in pixels. "zoom" is for a picture that is zoomed into.
var thumbSizes = map[string]int{"small": 200, "medium": 400, "large": 1000, "zoom": 4096}

// contentTypes are the types the server answers with. They are set from the file name, never guessed from the
// content, and responses carry nosniff, so a file can never be shown as something it is not.
var contentTypes = map[string]string{
	".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".png": "image/png", ".gif": "image/gif", ".webp": "image/webp",
	".heic": "image/heic", ".heif": "image/heif", ".tif": "image/tiff", ".tiff": "image/tiff", ".dng": "image/x-adobe-dng",
	".mov": "video/quicktime", ".mp4": "video/mp4", ".m4v": "video/x-m4v", ".avi": "video/x-msvideo",
	".mkv": "video/x-matroska", ".3gp": "video/3gpp",
}

// thumbnailable are the file types the thumbnail maker can read. RAW and video need more work (see docs).
var thumbnailable = map[string]bool{
	".jpg": true, ".jpeg": true, ".png": true, ".gif": true, ".webp": true, ".tif": true, ".tiff": true,
	".heic": true, ".heif": true,
}

func extOf(rel string) string { return strings.ToLower(path.Ext(rel)) }

func contentType(rel string) string {
	if t, ok := contentTypes[extOf(rel)]; ok {
		return t
	}
	return "application/octet-stream"
}

// original sends the original file. Range requests work, so a video can be played and a download can be resumed.
func (s *Server) original(w http.ResponseWriter, r *http.Request, u access.User) {
	p, folder, ok := s.readable(w, r, u)
	if !ok {
		return
	}
	serveFile(w, r, folder, p.RelPath)
}

// live sends the video part of a Live Photo.
func (s *Server) live(w http.ResponseWriter, r *http.Request, u access.User) {
	p, folder, ok := s.readable(w, r, u)
	if !ok {
		return
	}
	if p.VideoPath == "" {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	serveFile(w, r, folder, p.VideoPath)
}

func serveFile(w http.ResponseWriter, r *http.Request, folder store.Folder, rel string) {
	f, err := pathsafe.Open(folder.RootPath, rel)
	if err != nil {
		fileError(w, err)
		return
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil || !info.Mode().IsRegular() {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	name := path.Base(rel)
	w.Header().Set("Content-Type", contentType(rel))
	if cd := mime.FormatMediaType("inline", map[string]string{"filename": name}); cd != "" {
		w.Header().Set("Content-Disposition", cd)
	}
	w.Header().Set("Cache-Control", "private, max-age=3600")
	http.ServeContent(w, r, name, info.ModTime(), f)
}

// fileError answers for a file that could not be opened. A path that leaves the folder looks like a missing file.
func fileError(w http.ResponseWriter, err error) {
	if errors.Is(err, pathsafe.ErrOutside) || errors.Is(err, fs.ErrNotExist) {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	writeError(w, http.StatusInternalServerError, "could not open the file")
}

// thumbnail sends a JPEG thumbnail, turned upright. size is small, medium or large; fit is original or square.
func (s *Server) thumbnail(w http.ResponseWriter, r *http.Request, u access.User) {
	size, fit, msg := thumbQuery(r)
	if msg != "" {
		writeError(w, http.StatusBadRequest, msg)
		return
	}
	p, folder, ok := s.readable(w, r, u)
	if !ok {
		return
	}
	s.serveThumb(w, r, p, folder, size, fit, "private, max-age=86400")
}

// thumbQuery reads size and fit; msg says what is wrong with them.
func thumbQuery(r *http.Request) (size int, fit thumb.Fit, msg string) {
	q := r.URL.Query()
	sizeName := q.Get("size")
	if sizeName == "" {
		sizeName = "medium"
	}
	size, ok := thumbSizes[sizeName]
	if !ok {
		return 0, 0, "size must be small, medium, large or zoom"
	}
	fit = thumb.FitOriginal
	switch q.Get("fit") {
	case "", "original":
	case "square":
		fit = thumb.FitSquare
	default:
		return 0, 0, "fit must be original or square"
	}
	return size, fit, ""
}

// serveThumb sends the thumbnail of a photo that the caller has decided may be seen.
func (s *Server) serveThumb(w http.ResponseWriter, r *http.Request, p store.Photo, folder store.Folder, size int, fit thumb.Fit, cache string) {
	if !canThumbnail(folder, p) {
		writeError(w, http.StatusUnsupportedMediaType, "there is no thumbnail for this file type yet")
		return
	}

	// A kept thumbnail of a file that is gone is not sent.
	source, err := pathsafe.Open(folder.RootPath, p.RelPath)
	if err != nil {
		fileError(w, err)
		return
	}
	source.Close()

	v := thumbVariant{size: size, fit: fit, turn: s.turns(r.Context(), []string{p.ID})[p.ID]}
	cachePath := s.thumbCachePath(p, v)
	sendKept := func() bool {
		if cachePath == "" {
			return false
		}
		f, err := os.Open(cachePath)
		if err != nil {
			return false
		}
		defer f.Close()
		sendThumbnail(w, r, p, f, cache)
		return true
	}
	if sendKept() {
		return
	}
	key := fmt.Sprintf("%s|%d|%d|%d|%d", p.ID, size, fit, p.Size, p.ModTime.Unix())
	broken := func() {
		writeError(w, http.StatusUnprocessableEntity, "the picture could not be decoded")
	}
	if s.thumbKeys.isBroken(key) {
		broken()
		return
	}
	unlock, ok := s.thumbKeys.lock(r.Context(), key)
	if !ok {
		if r.Context().Err() == nil {
			w.Header().Set("Retry-After", "2")
			writeError(w, http.StatusServiceUnavailable, "the server is busy")
		}
		return
	}
	defer unlock()
	if sendKept() { // another request made it while this one waited
		return
	}
	if s.thumbKeys.isBroken(key) {
		broken()
		return
	}

	// Decoding a big photo uses a lot of memory, so only a few run at once; the rest wait their turn.
	select {
	case s.thumbSem <- struct{}{}:
		defer func() { <-s.thumbSem }()
	case <-r.Context().Done():
		return
	}

	data, err := s.render(folder, p, []thumbVariant{v})
	if err != nil {
		log.Printf("thumbnail of photo %s could not be made: %v", p.ID, err)
	}
	switch {
	case errors.Is(err, thumb.ErrUnsupported):
		writeError(w, http.StatusUnsupportedMediaType, "there is no thumbnail for this file type yet")
		return
	case errors.Is(err, thumb.ErrBroken):
		s.thumbKeys.setBroken(key)
		broken()
		return
	case errors.Is(err, pathsafe.ErrOutside), errors.Is(err, fs.ErrNotExist):
		fileError(w, err)
		return
	case err != nil:
		writeError(w, http.StatusInternalServerError, "could not make the thumbnail")
		return
	}
	sendThumbnail(w, r, p, bytes.NewReader(data[0]), cache)
}

// synologyThumbs are the thumbnails that DSM has already made of a file, kept in @eaDir/<file name>/ beside it, the
// best one for the size first. They are upright JPEG files, also for HEIC, RAW and video.
func synologyThumbs(rel string, size int) []string {
	names := []string{"M", "XL", "SM"}
	if size > thumbSizes["medium"] {
		names = []string{"XL", "M", "SM"}
	}
	for i, n := range names {
		names[i] = path.Join(path.Dir(rel), "@eaDir", path.Base(rel), "SYNOPHOTO_THUMB_"+n+".jpg")
	}
	return names
}

// canThumbnail says whether there is something to make a thumbnail from.
func canThumbnail(folder store.Folder, p store.Photo) bool {
	if p.Media != "video" && thumbnailable[extOf(p.RelPath)] {
		return true
	}
	for _, rel := range synologyThumbs(p.RelPath, 0) {
		if f, err := pathsafe.Open(folder.RootPath, rel); err == nil {
			f.Close()
			return true
		}
	}
	return false
}

// renderFrom starts from the thumbnail that DSM made, which is small and quick to decode, and reads the original only
// when there is none.
func renderFrom(folder store.Folder, p store.Photo, variants []thumbVariant) ([][]byte, error) {
	opts := make([]thumb.Options, len(variants))
	size, turn := 0, 0
	for i, v := range variants {
		turn = v.turn // the same for all: they are of one photo
		opts[i] = thumb.Options{Size: v.size, Fit: v.fit}
		size = max(size, v.size)
	}
	readable := p.Media != "video" && thumbnailable[extOf(p.RelPath)]
	fromDSM := func() [][]byte {
		for _, rel := range synologyThumbs(p.RelPath, size) {
			f, err := pathsafe.Open(folder.RootPath, rel)
			if err != nil {
				continue
			}
			data, err := thumb.RenderAll(f, facecv.Turned(1, turn), opts)
			f.Close()
			if err == nil {
				return data
			}
		}
		return nil
	}
	// DSM's thumbnails are about 1280 pixels, so a bigger one is made from the original, and from DSM's only when
	// the original cannot be read.
	bigger := size > thumbSizes["large"]
	if !bigger || !readable {
		if data := fromDSM(); data != nil {
			return data, nil
		}
	}
	if !readable {
		return nil, thumb.ErrUnsupported
	}
	if bigger {
		if data, err := renderOriginal(folder, p, turn, opts); err == nil {
			return data, nil
		}
		if data := fromDSM(); data != nil {
			return data, nil
		}
	}
	return renderOriginal(folder, p, turn, opts)
}

func renderOriginal(folder store.Folder, p store.Photo, turn int, opts []thumb.Options) ([][]byte, error) {
	src, err := pathsafe.Open(folder.RootPath, p.RelPath)
	if err != nil {
		return nil, err
	}
	defer src.Close()
	orientation := 1
	if ext := extOf(p.RelPath); ext == ".jpg" || ext == ".jpeg" {
		if info, err := src.Stat(); err == nil {
			if x, ok := exif.Read(src, info.Size()); ok {
				orientation = x.Orientation
			}
		}
	}
	return thumb.RenderAll(src, facecv.Turned(orientation, turn), opts)
}

// thumbVariant is one thumbnail of a photo: how big, and what shape.
type thumbVariant struct {
	size int
	fit  thumb.Fit
	turn int // degrees clockwise, see people.Service.Turns
}

// turns says which of these photos are to be turned. Without face recognition none is, and a failure turns none.
func (s *Server) turns(ctx context.Context, ids []string) map[string]int {
	if s.deps.People == nil {
		return nil
	}
	turns, err := s.deps.People.Turns(ctx, ids)
	if err != nil {
		return nil
	}
	return turns
}

// thumbCachePath is where a thumbnail of the photo is kept, or "" when thumbnails are not kept. The name holds the
// size, the shape and what the file looked like, so a changed file never gets an old thumbnail.
func (s *Server) thumbCachePath(p store.Photo, v thumbVariant) string {
	if s.thumbDir == "" {
		return ""
	}
	name := fmt.Sprintf("%d|%s|%d|%d|%d|%d", thumbVersion, p.ID, v.size, v.fit, p.Size, p.ModTime.Unix())
	if v.turn != 0 {
		name += fmt.Sprintf("|%d", v.turn)
	}
	sum := sha256.Sum256([]byte(name))
	key := hex.EncodeToString(sum[:])
	return filepath.Join(s.thumbDir, key[:2], key+".jpg")
}

// render makes the thumbnails of a photo, one for each variant, in the order of the variants, from one reading and one
// decoding of the file, and keeps them.
func (s *Server) render(folder store.Folder, p store.Photo, variants []thumbVariant) ([][]byte, error) {
	data, err := renderFrom(folder, p, variants)
	if err != nil {
		return nil, err
	}
	for i, v := range variants {
		if cachePath := s.thumbCachePath(p, v); cachePath != "" {
			writeCache(cachePath, data[i])
		}
	}
	return data, nil
}

func sendThumbnail(w http.ResponseWriter, r *http.Request, p store.Photo, content io.ReadSeeker, cache string) {
	w.Header().Set("Content-Type", "image/jpeg")
	w.Header().Set("Cache-Control", cache)
	http.ServeContent(w, r, "thumbnail.jpg", p.ModTime, content)
}

// writeCache keeps a finished thumbnail. It is best effort: a thumbnail that cannot be kept is simply made again.
func writeCache(cachePath string, data []byte) {
	dir := filepath.Dir(cachePath)
	if err := os.MkdirAll(dir, 0o750); err != nil {
		return
	}
	tmp, err := os.CreateTemp(dir, ".tmp-*")
	if err != nil {
		return
	}
	_, werr := tmp.Write(data)
	cerr := tmp.Close()
	if werr != nil || cerr != nil || os.Rename(tmp.Name(), cachePath) != nil {
		_ = os.Remove(tmp.Name())
	}
}

// warmVariants are all the thumbnails that the app and the web ask for: the squares view and the other views at the
// medium size, the small one of the web's search and the large one of a single photo on the whole screen. They are made
// from one decoding of the file. The "zoom" picture is the photo itself, and is made when somebody zooms in.
var warmVariants = []thumbVariant{
	{size: thumbSizes["medium"], fit: thumb.FitSquare},
	{size: thumbSizes["medium"], fit: thumb.FitOriginal},
	{size: thumbSizes["small"], fit: thumb.FitOriginal},
	{size: thumbSizes["large"], fit: thumb.FitOriginal},
}

const (
	warmEvery = 5 * time.Minute        // how long to wait before looking for photos without thumbnails again
	warmYield = 250 * time.Millisecond // how long to wait for a thumbnail that someone is waiting for
)

// WarmThumbnails makes the thumbnails of the newest photos ahead of time, in the background, so that they are there the
// first time the app shows them. A thumbnail is made from the whole picture and takes about a second on a NAS, so the
// first look at a library would otherwise be slow. It works on one photo at a time, rests as long as the work took
// (about half of one processor at most), and lets a thumbnail that someone is waiting for go first. It looks again every
// few minutes, because a reading finds new photos. It stops when ctx ends, and does nothing when thumbnails are not kept
// or Config.ThumbsAhead is 0.
func (s *Server) WarmThumbnails(ctx context.Context) {
	if s.thumbDir == "" || s.cfg.ThumbsAhead <= 0 || s.deps.Store == nil {
		return
	}
	for {
		started := time.Now()
		if n := s.warmRound(ctx); n > 0 {
			log.Printf("thumbnails made ahead of time for %d photos in %s", n, time.Since(started).Round(time.Second))
		}
		if !s.warmUploads(ctx, warmEvery) {
			return
		}
	}
}

// warmUploads makes the thumbnails of the photos that are uploaded in the next d, one after the other, so that the app
// has them when it shows its new photos. It says false if ctx ended first.
func (s *Server) warmUploads(ctx context.Context, d time.Duration) bool {
	t := time.NewTimer(d)
	defer t.Stop()
	for {
		select {
		case <-ctx.Done():
			return false
		case <-t.C:
			return true
		case id := <-s.warmNew:
			s.warmByID(ctx, id)
		}
	}
}

// warmByID makes the thumbnails of one photo that has just come.
func (s *Server) warmByID(ctx context.Context, id string) {
	p, err := s.deps.Store.PhotoByID(ctx, id)
	if err != nil {
		return
	}
	if folder, err := s.deps.Store.Folder(ctx, p.FolderID); err == nil {
		s.warmOne(ctx, folder, p)
	}
}

// warmRound goes through the newest photos of every folder, newest first, and makes the thumbnails that are missing.
// It returns for how many photos it made some.
func (s *Server) warmRound(ctx context.Context) (made int) {
	folders, err := s.deps.Store.Folders(ctx)
	if err != nil || len(folders) == 0 {
		return
	}
	byID := make(map[string]store.Folder, len(folders))
	ids := make([]string, 0, len(folders))
	for _, f := range folders {
		byID[f.ID] = f
		ids = append(ids, f.ID)
	}
	cursor := ""
	for done := 0; done < s.cfg.ThumbsAhead; {
		photos, next, err := s.deps.Store.ListPhotos(ctx, store.Query{FolderIDs: ids, Limit: 500, Cursor: cursor})
		if err != nil {
			return
		}
		for _, p := range photos {
			if ctx.Err() != nil || done >= s.cfg.ThumbsAhead {
				return
			}
			done++
			// A round through a whole library takes long: a photo that is uploaded meanwhile does not wait for its end.
			for len(s.warmNew) > 0 && ctx.Err() == nil {
				s.warmByID(ctx, <-s.warmNew)
			}
			if s.warmOne(ctx, byID[p.FolderID], p) {
				made++
			}
		}
		if next == "" {
			return
		}
		cursor = next
	}
	return made
}

// warmOne makes the thumbnails of one photo that are not there yet.
func (s *Server) warmOne(ctx context.Context, folder store.Folder, p store.Photo) bool {
	var missing []thumbVariant
	turn := s.turns(ctx, []string{p.ID})[p.ID]
	for _, v := range warmVariants {
		v.turn = turn
		if _, err := os.Stat(s.thumbCachePath(p, v)); err != nil {
			missing = append(missing, v)
		}
	}
	// Looked at only now: a round goes over every photo, and most have their thumbnails already.
	if len(missing) == 0 || !canThumbnail(folder, p) {
		return false
	}
	failedKey := s.thumbCachePath(p, missing[0])
	if _, bad := s.warmFailed[failedKey]; bad {
		return false
	}
	// Whoever is waiting for a thumbnail goes first: while a thumbnail for the app is being made, wait.
	for len(s.thumbSem) > 0 {
		if !sleepCtx(ctx, warmYield) {
			return false
		}
	}
	select {
	case s.warmSem <- struct{}{}:
		defer func() { <-s.warmSem }()
	case <-ctx.Done():
		return false
	}
	started := time.Now()
	if _, err := s.render(folder, p, missing); err != nil {
		log.Printf("thumbnail of photo %s could not be made ahead of time: %v", p.ID, err)
		// A picture that cannot be made into a thumbnail is not tried again until the next start; another failure is.
		if errors.Is(err, thumb.ErrBroken) || errors.Is(err, thumb.ErrUnsupported) {
			s.warmFailed[failedKey] = struct{}{}
		}
		return false
	}
	sleepCtx(ctx, time.Duration(float64(time.Since(started))*s.warmPace))
	return true
}

// sleepCtx waits for d, and says false if ctx ended first.
func sleepCtx(ctx context.Context, d time.Duration) bool {
	if d <= 0 {
		return ctx.Err() == nil
	}
	t := time.NewTimer(d)
	defer t.Stop()
	select {
	case <-ctx.Done():
		return false
	case <-t.C:
		return true
	}
}
