package httpapi

// Finding duplicates: the user chooses what must be alike, gets the groups with where each file lies, and decides for
// each group what goes to the recycle bin and what is not a duplicate after all. Nothing is ever removed by itself.

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"image/jpeg"
	"io"
	"log"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"strconv"
	"sync"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/duplicates"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
	"github.com/Vandmollevej/PhotoPack/server/internal/thumb"
)

const (
	maxIgnored  = 100 // how many photos of one group can be marked as not duplicates
	hashPicture = 64  // the longest side of the thumbnail that a picture is hashed from
)

func (s *Server) duplicateRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /api/v1/duplicates", s.withUser(s.listDuplicates))
	mux.HandleFunc("POST /api/v1/duplicates/resolve", s.withUser(s.resolveDuplicates))
	mux.HandleFunc("POST /api/v1/duplicates/ignore", s.withUser(s.ignoreDuplicates(true)))
	mux.HandleFunc("POST /api/v1/duplicates/unignore", s.withUser(s.ignoreDuplicates(false)))
}

// printJob is what is still to be read of one photo.
type printJob struct{ sha, picture bool }

// printQueue holds the photos that wait to be hashed, each once.
type printQueue struct {
	mu    sync.Mutex
	jobs  map[string]printJob
	order []string
	wake  chan struct{}
}

func (q *printQueue) add(id string, job printJob) {
	q.mu.Lock()
	defer q.mu.Unlock()
	if q.jobs == nil {
		q.jobs = map[string]printJob{}
	}
	old, ok := q.jobs[id]
	if !ok {
		q.order = append(q.order, id)
	}
	q.jobs[id] = printJob{sha: old.sha || job.sha, picture: old.picture || job.picture}
	select {
	case q.wake <- struct{}{}:
	default:
	}
}

func (q *printQueue) next() (string, printJob, bool) {
	q.mu.Lock()
	defer q.mu.Unlock()
	if len(q.order) == 0 {
		return "", printJob{}, false
	}
	id := q.order[0]
	q.order = q.order[1:]
	job := q.jobs[id]
	delete(q.jobs, id)
	return id, job, true
}

// FingerprintDuplicates reads the files that a search for duplicates waits for, one at a time, until ctx ends.
func (s *Server) FingerprintDuplicates(ctx context.Context) {
	for ctx.Err() == nil {
		id, job, ok := s.prints.next()
		if !ok {
			select {
			case <-ctx.Done():
				return
			case <-s.prints.wake:
			}
			continue
		}
		if err := s.fingerprint(ctx, id, job); err != nil && ctx.Err() == nil {
			log.Printf("duplicates: could not read a photo: %v", err)
		}
	}
}

func current(f store.Fingerprint, p store.Photo) bool {
	return f.Size == p.Size && f.MTime == p.ModTime.Unix()
}

func (s *Server) fingerprint(ctx context.Context, id string, job printJob) error {
	p, err := s.deps.Store.PhotoByID(ctx, id)
	if err != nil {
		return err
	}
	folder, err := s.deps.Store.Folder(ctx, p.FolderID)
	if err != nil {
		return err
	}
	have, err := s.deps.Store.Fingerprints(ctx, []string{id})
	if err != nil {
		return err
	}
	f := have[id]
	if !current(f, p) {
		f = store.Fingerprint{Size: p.Size, MTime: p.ModTime.Unix()}
	}
	if job.sha && f.SHA == nil {
		sum, err := contentHash(ctx, folder, p)
		if ctx.Err() != nil {
			return ctx.Err()
		}
		if err != nil {
			log.Printf("duplicates: could not read a file: %v", err)
		}
		f.SHA = &sum
	}
	if job.picture && !f.PHashTried {
		f.PHashTried = true
		s.thumbSem <- struct{}{}
		data, err := renderFrom(folder, p, []thumbVariant{{size: hashPicture, fit: thumb.FitOriginal}})
		<-s.thumbSem
		if err == nil {
			if img, err := jpeg.Decode(bytes.NewReader(data[0])); err == nil {
				if h, ok := duplicates.PictureHash(img); ok {
					f.PHash = &h
				}
			}
		}
	}
	return s.deps.Store.SaveFingerprint(ctx, id, f)
}

// cancelReader stops the reading of a big file when the server is told to stop.
type cancelReader struct {
	ctx context.Context
	r   io.Reader
}

func (c cancelReader) Read(b []byte) (int, error) {
	if err := c.ctx.Err(); err != nil {
		return 0, err
	}
	return c.r.Read(b)
}

// contentHash is the SHA-256 of the file of a photo, followed by that of the video of a Live Photo, or "" with the error.
func contentHash(ctx context.Context, folder store.Folder, p store.Photo) (string, error) {
	var out string
	for _, rel := range []string{p.RelPath, p.VideoPath} {
		if rel == "" {
			continue
		}
		f, err := pathsafe.Open(folder.RootPath, rel)
		if err != nil {
			return "", err
		}
		h := sha256.New()
		_, err = io.Copy(h, cancelReader{ctx, f})
		f.Close()
		if err != nil {
			return "", err
		}
		out += hex.EncodeToString(h.Sum(nil))
	}
	return out, nil
}

type locationJSON struct {
	FolderName string `json:"folder_name"`
	FolderKind string `json:"folder_kind"`
	Album      string `json:"album"` // the sub-folder below the attached folder; "" at the top
	Path       string `json:"path"`  // as File Station shows it, such as /photo/2024/a.jpg
	VideoPath  string `json:"video_path,omitempty"`
}

type duplicateJSON struct {
	photoJSON
	Size     int64        `json:"size"`
	Location locationJSON `json:"location"`
}

type duplicateGroupJSON struct {
	Photos []duplicateJSON `json:"photos"`
	// SuggestedKeep is the one with the most pixels, then the most bytes, then the one indexed first. It is only advice.
	SuggestedKeep string `json:"suggested_keep"`
	// Reclaimable is how many bytes of still files are freed when only the suggested one is kept.
	Reclaimable int64 `json:"reclaimable_bytes"`
	// Ignored says that the user has marked all of these as not duplicates (only listed with include_ignored).
	Ignored bool `json:"ignored,omitempty"`
}

// sharePath is where a file is, as the user knows it from File Station: without the volume.
func sharePath(folder store.Folder, rel string) string {
	if m := shareRootPattern.FindStringSubmatch(filepath.ToSlash(folder.RootPath)); m != nil {
		return path.Join("/", path.Base(m[1]), m[2], rel)
	}
	return path.Join("/", folder.Name, rel)
}

func (s *Server) listDuplicates(w http.ResponseWriter, r *http.Request, u access.User) {
	q := r.URL.Query()
	number := func(name string, def, lo, hi int) (int, bool) {
		v := q.Get(name)
		if v == "" {
			return def, true
		}
		n, err := strconv.Atoi(v)
		if err != nil || n < lo || n > hi {
			writeError(w, http.StatusBadRequest, name+" must be "+strconv.Itoa(lo)+" to "+strconv.Itoa(hi))
			return 0, false
		}
		return n, true
	}
	similarity, ok := number("similarity", 4, 0, duplicates.MaxSimilarity)
	if !ok {
		return
	}
	offset, ok := number("offset", 0, 0, 1<<30)
	if !ok {
		return
	}
	limit, ok := number("limit", 50, 1, 200)
	if !ok {
		return
	}
	rules, err := duplicates.Parse(q.Get("match"), similarity)
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	includeIgnored := q.Get("include_ignored") == "true"

	visible, err := s.visibleFolders(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	hidden, err := s.viewHidden(r.Context(), u, visible)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	var folderIDs []string
	want := q["folder_id"]
	for _, f := range visible {
		if len(want) == 0 {
			if !hidden[f.ID] {
				folderIDs = append(folderIDs, f.ID)
			}
			continue
		}
		for _, id := range want {
			if id == f.ID {
				folderIDs = append(folderIDs, f.ID)
				break
			}
		}
	}
	if len(want) > 0 && len(folderIDs) == 0 {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	found, err := s.findDuplicates(r.Context(), u, rules, folderIDs, includeIgnored)
	if err != nil {
		log.Printf("duplicates: %v", err)
		writeError(w, http.StatusInternalServerError, "could not look for duplicates")
		return
	}

	out := []duplicateGroupJSON{}
	next := offset
	for ; next < len(found.groups) && len(out) < limit; next++ {
		g, err := s.duplicateGroup(r.Context(), u, found, found.groups[next])
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not look for duplicates")
			return
		}
		if g != nil {
			out = append(out, *g)
		}
	}
	resp := map[string]any{
		"match": rules.By, "groups": out, "total_groups": len(found.groups),
		// Pending is how many files are still to be read: ask again until it is 0 to have every group.
		"pending": found.pending,
	}
	if next < len(found.groups) {
		resp["next_offset"] = next
	}
	writeJSON(w, http.StatusOK, resp)
}

type foundDuplicates struct {
	items   []duplicates.Item
	photos  map[string]store.Photo
	folders map[string]store.Folder
	ignored map[duplicates.Pair]bool // only with include_ignored, to mark the groups
	groups  [][]int
	pending int
}

func (s *Server) findDuplicates(ctx context.Context, u access.User, rules duplicates.Rules, folderIDs []string, includeIgnored bool) (*foundDuplicates, error) {
	found := &foundDuplicates{photos: map[string]store.Photo{}, folders: map[string]store.Folder{}}
	folders, err := s.deps.Store.Folders(ctx)
	if err != nil {
		return nil, err
	}
	for _, f := range folders {
		found.folders[f.ID] = f
	}
	photos, err := s.deps.Store.AllPhotos(ctx, folderIDs)
	if err != nil {
		return nil, err
	}
	var places map[string]store.PhotoPlace
	if rules.Uses(duplicates.Position) {
		ids := make([]string, len(photos))
		for i, p := range photos {
			ids[i] = p.ID
		}
		if places, err = s.deps.Store.PlacesOf(ctx, ids); err != nil {
			return nil, err
		}
	}
	// A folder that is attached inside another has the same files twice in the index: one file is not two duplicates.
	seen := make(map[string]bool, len(photos))
	items := make([]duplicates.Item, 0, len(photos))
	for _, p := range photos {
		file := filepath.Join(found.folders[p.FolderID].RootPath, filepath.FromSlash(p.RelPath))
		if seen[file] {
			continue
		}
		seen[file] = true
		found.photos[p.ID] = p
		it := duplicates.Item{ID: p.ID, Path: p.RelPath, Media: p.Media, Size: p.Size, Width: p.Width, Height: p.Height}
		if p.Dated {
			it.Taken = p.TakenAt.Unix()
		}
		if place, ok := places[p.ID]; ok && place.HasPosition {
			it.HasPosition, it.Lat, it.Lon = true, place.Latitude, place.Longitude
		}
		items = append(items, it)
	}

	needSHA, needPicture := rules.Uses(duplicates.Content), rules.Uses(duplicates.Visual)
	if needSHA || needPicture {
		items = rules.Candidates(items)
		ids := make([]string, len(items))
		for i, it := range items {
			ids[i] = it.ID
		}
		prints, err := s.deps.Store.Fingerprints(ctx, ids)
		if err != nil {
			return nil, err
		}
		for i := range items {
			id := items[i].ID
			f, ok := prints[id]
			if !ok || !current(f, found.photos[id]) {
				f = store.Fingerprint{}
			}
			job := printJob{sha: needSHA && f.SHA == nil, picture: needPicture && !f.PHashTried}
			if job.sha || job.picture {
				found.pending++
				s.prints.add(id, job)
			}
			if f.SHA != nil {
				items[i].SHA = *f.SHA
			}
			if f.PHash != nil {
				items[i].Hash, items[i].HasHash = *f.PHash, true
			}
		}
	}

	pairs, err := s.deps.Store.IgnoredDuplicates(ctx, u.ID)
	if err != nil {
		return nil, err
	}
	ignored := make(map[duplicates.Pair]bool, len(pairs))
	for _, p := range pairs {
		ignored[duplicates.Pair{A: p[0], B: p[1]}] = true
	}
	if includeIgnored {
		found.ignored, ignored = ignored, nil
	}
	found.items = items
	found.groups = rules.Groups(items, ignored)
	return found, nil
}

// duplicateGroup is the answer for one group, or nil when fewer than two of its files may be read by the user.
func (s *Server) duplicateGroup(ctx context.Context, u access.User, found *foundDuplicates, group []int) (*duplicateGroupJSON, error) {
	var photos []store.Photo
	for _, i := range group {
		p := found.photos[found.items[i].ID]
		ok, err := s.mayReadFile(ctx, u, p)
		if err != nil {
			return nil, err
		}
		if ok {
			photos = append(photos, p)
		}
	}
	if len(photos) < 2 {
		return nil, nil
	}
	answers, err := s.photosJSON(ctx, u, photos)
	if err != nil {
		return nil, err
	}
	named, err := s.folderNamer(ctx, u)
	if err != nil {
		return nil, err
	}
	g := &duplicateGroupJSON{Ignored: len(found.ignored) > 0}
	best, bestAdded := 0, ""
	for i, p := range photos {
		folder := found.folders[p.FolderID]
		name, _ := named(folder)
		where := locationJSON{FolderName: name, FolderKind: folderKind(folder.RootPath), Path: sharePath(folder, p.RelPath)}
		if dir := path.Dir(p.RelPath); dir != "." {
			where.Album = dir
		}
		if p.VideoPath != "" {
			where.VideoPath = sharePath(folder, p.VideoPath)
		}
		g.Photos = append(g.Photos, duplicateJSON{photoJSON: answers[i], Size: p.Size, Location: where})
		g.Reclaimable += p.Size

		b := photos[best]
		pixels, most := p.Width*p.Height, b.Width*b.Height
		if i == 0 || pixels > most || (pixels == most && (p.Size > b.Size || (p.Size == b.Size && answers[i].AddedAt < bestAdded))) {
			best, bestAdded = i, answers[i].AddedAt
		}
		for _, other := range photos[i+1:] {
			if !found.ignored[duplicates.PairOf(p.ID, other.ID)] {
				g.Ignored = false
			}
		}
	}
	g.SuggestedKeep = photos[best].ID
	g.Reclaimable -= photos[best].Size
	return g, nil
}

type resolveRequest struct {
	Groups []struct {
		Keep   []string `json:"keep"`
		Delete []string `json:"delete"`
	} `json:"groups"`
}

// filesOf stats the files of a photo that the user may read. ok is false when it cannot be seen to be there.
func (s *Server) filesOf(ctx context.Context, u access.User, id string) ([]os.FileInfo, bool) {
	p, err := s.deps.Store.PhotoByID(ctx, id)
	if err != nil {
		return nil, false
	}
	if access.Authorize(ctx, s.deps.Access, u, access.FolderID(p.FolderID), access.Read) != nil {
		return nil, false
	}
	if ok, err := s.mayReadFile(ctx, u, p); err != nil || !ok {
		return nil, false
	}
	folder, err := s.deps.Store.Folder(ctx, p.FolderID)
	if err != nil {
		return nil, false
	}
	var out []os.FileInfo
	for _, rel := range []string{p.RelPath, p.VideoPath} {
		if rel == "" {
			continue
		}
		f, err := pathsafe.Open(folder.RootPath, rel)
		if err != nil {
			return nil, false
		}
		info, err := f.Stat()
		f.Close()
		if err != nil {
			return nil, false
		}
		out = append(out, info)
	}
	return out, true
}

// resolveDuplicates carries out what the user has decided: in each group the files of the "delete" photos go to the
// recycle bin, and only while the "keep" photos are there. The favorites of a deleted one go to the first kept one.
func (s *Server) resolveDuplicates(w http.ResponseWriter, r *http.Request, u access.User) {
	var req resolveRequest
	if !decodeBigJSON(w, r, &req) {
		return
	}
	kept, total := map[string]bool{}, 0
	for _, g := range req.Groups {
		if len(g.Keep) == 0 || len(g.Keep) > maxDeleted || len(g.Delete) == 0 {
			writeError(w, http.StatusBadRequest, "every group must name what to keep and what to delete")
			return
		}
		for _, id := range g.Keep {
			kept[id] = true
		}
		total += len(g.Delete)
	}
	if total == 0 || total > maxDeleted {
		writeError(w, http.StatusBadRequest, "1 to 500 photos can be deleted at a time")
		return
	}
	for _, g := range req.Groups {
		for _, id := range g.Delete {
			if kept[id] {
				writeError(w, http.StatusBadRequest, "a photo cannot be both kept and deleted")
				return
			}
		}
	}

	s.moveMu.Lock()
	defer s.moveMu.Unlock()
	ctx := context.WithoutCancel(r.Context())
	result := deleteResultJSON{Failed: []failedJSON{}}
	run := store.NewID()
	fail := func(id, why string) { result.Failed = append(result.Failed, failedJSON{PhotoID: id, Error: why}) }
	// All that is kept, so that no file of it can go under another name (a folder that is attached twice, a hard link).
	var keepFiles []os.FileInfo
	there := map[string]bool{}
	for id := range kept {
		files, ok := s.filesOf(ctx, u, id)
		keepFiles = append(keepFiles, files...)
		there[id] = ok
	}
	isKept := func(files []os.FileInfo) bool {
		for _, a := range files {
			for _, b := range keepFiles {
				if os.SameFile(a, b) {
					return true
				}
			}
		}
		return false
	}
	for _, g := range req.Groups {
		missing := false
		for _, id := range g.Keep {
			missing = missing || !there[id]
		}
		for _, id := range g.Delete {
			if missing {
				fail(id, "what was to be kept is not there")
				continue
			}
			if files, ok := s.filesOf(ctx, u, id); ok && isKept(files) {
				fail(id, "it is the same file as the one to keep")
				continue
			}
			// Not before the right to delete is known: a favorite must not move for a photo that stays.
			p, err := s.deps.Store.PhotoByID(ctx, id)
			if err == nil && access.Authorize(ctx, s.deps.Access, u, access.FolderID(p.FolderID), access.Delete) == nil {
				if err := s.deps.Store.KeepFavorites(ctx, id, g.Keep[0]); err != nil {
					log.Printf("duplicates: could not move a favorite: %v", err)
				}
			}
			if why := s.deleteOne(ctx, u, run, id); why != "" {
				fail(id, why)
				continue
			}
			result.Deleted++
			result.Changed++
		}
	}
	if err := s.deps.Store.AddDeletion(ctx, run, u.Name, s.now()); err != nil {
		log.Printf("log: %v", err)
	}
	writeJSON(w, http.StatusOK, result)
}

// ignoreDuplicates notes that the named photos are not duplicates of each other, for this user, or takes that back.
func (s *Server) ignoreDuplicates(ignore bool) userHandler {
	return func(w http.ResponseWriter, r *http.Request, u access.User) {
		var req struct {
			PhotoIDs []string `json:"photo_ids"`
		}
		if !decodeBigJSON(w, r, &req) {
			return
		}
		if len(req.PhotoIDs) < 2 || len(req.PhotoIDs) > maxIgnored {
			writeError(w, http.StatusBadRequest, "photo_ids must name 2 to 100 photos")
			return
		}
		for _, id := range req.PhotoIDs {
			if _, ok := s.filesOf(r.Context(), u, id); !ok {
				writeError(w, http.StatusNotFound, "not found")
				return
			}
		}
		if err := s.deps.Store.IgnoreDuplicates(r.Context(), u.ID, req.PhotoIDs, ignore); err != nil {
			writeError(w, http.StatusInternalServerError, "could not save")
			return
		}
		writeJSON(w, http.StatusOK, map[string]int{"changed": len(req.PhotoIDs)})
	}
}
