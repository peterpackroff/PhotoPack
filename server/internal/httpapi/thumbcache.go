package httpapi

import (
	"context"
	"io/fs"
	"os"
	"path/filepath"
	"slices"
	"sync"
	"time"
)

const (
	trimEvery       = 10 * time.Minute
	maxThumbWaiting = 256   // how many requests may wait for a thumbnail to be made
	maxBrokenKept   = 10000 // how many pictures that could not be decoded are remembered
)

// TrimThumbnails keeps the thumbnail cache within its size, until ctx ends: the oldest thumbnails go first. A thumbnail
// that is removed is made again when it is asked for, and those of files that are gone are never asked for again.
func (s *Server) TrimThumbnails(ctx context.Context) {
	if s.thumbDir == "" || s.cfg.ThumbCacheMB <= 0 {
		return
	}
	for {
		trimDir(s.thumbDir, int64(s.cfg.ThumbCacheMB)<<20)
		if !sleepCtx(ctx, trimEvery) {
			return
		}
	}
}

// trimDir removes the oldest files under dir until they take at most limit bytes (with a tenth to spare).
func trimDir(dir string, limit int64) {
	type file struct {
		path string
		size int64
		at   time.Time
	}
	var files []file
	var total int64
	_ = filepath.WalkDir(dir, func(p string, d fs.DirEntry, err error) error {
		if err != nil || d.IsDir() {
			return nil
		}
		if info, err := d.Info(); err == nil {
			files = append(files, file{p, info.Size(), info.ModTime()})
			total += info.Size()
		}
		return nil
	})
	if total <= limit {
		return
	}
	slices.SortFunc(files, func(a, b file) int { return a.at.Compare(b.at) })
	for _, f := range files {
		if total <= limit-limit/10 {
			return
		}
		if os.Remove(f.path) == nil {
			total -= f.size
		}
	}
}

// keyLock lets only one request at a time make the thumbnail of one key; the others then find it in the cache.
type keyLock struct {
	mu      sync.Mutex
	locks   map[string]*keyEntry
	waiting int
	broken  map[string]bool
}

type keyEntry struct {
	ch    chan struct{}
	users int
}

// lock waits for the key. ok is false when too many are waiting already, or ctx ended.
func (k *keyLock) lock(ctx context.Context, key string) (unlock func(), ok bool) {
	k.mu.Lock()
	if k.waiting >= maxThumbWaiting {
		k.mu.Unlock()
		return nil, false
	}
	if k.locks == nil {
		k.locks = map[string]*keyEntry{}
	}
	e := k.locks[key]
	if e == nil {
		e = &keyEntry{ch: make(chan struct{}, 1)}
		k.locks[key] = e
	}
	e.users++
	k.waiting++
	k.mu.Unlock()
	leave := func() {
		k.mu.Lock()
		defer k.mu.Unlock()
		k.waiting--
		if e.users--; e.users == 0 {
			delete(k.locks, key)
		}
	}
	select {
	case e.ch <- struct{}{}:
		return func() { <-e.ch; leave() }, true
	case <-ctx.Done():
		leave()
		return nil, false
	}
}

func (k *keyLock) isBroken(key string) bool {
	k.mu.Lock()
	defer k.mu.Unlock()
	return k.broken[key]
}

func (k *keyLock) setBroken(key string) {
	k.mu.Lock()
	defer k.mu.Unlock()
	if k.broken == nil || len(k.broken) >= maxBrokenKept {
		k.broken = map[string]bool{}
	}
	k.broken[key] = true
}
