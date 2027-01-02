package dsm

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"net/http"
	"net/url"
	"path"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"sync"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// FolderLookup finds an attached folder. *store.Store is one.
type FolderLookup interface {
	Folder(ctx context.Context, id string) (store.Folder, error)
}

// FileStationOptions are the settings of a FileStation. Zero values mean the defaults.
type FileStationOptions struct {
	// Lifetime is how long an answer from DSM is believed (default 15 seconds). A grid of pictures asks for the same
	// folder dozens of times a second.
	Lifetime time.Duration
	// Client is the HTTP client (default: one with a 5 second limit that does not follow redirects).
	Client *http.Client
	// Now is the clock (default time.Now).
	Now func() time.Time
	// Stat looks up the recycle bin of a shared folder (default os.Lstat).
	Stat func(string) (fs.FileInfo, error)
	// OwnShare is the shared folder that DSM makes for the package and gives only the package: every user has a folder
	// of the user's own in it. "" when there is none.
	OwnShare string
}

type rightsAnswer struct {
	rights access.Rights
	until  time.Time
	stale  time.Time
}

// FileStation tells what a user may do in a folder by asking DSM's File Station API with the user's own session. DSM
// answers with the rights of the logged-in user (Synology's File Station API guide: "a logged-in user has a privilege
// to ..."), so the rights are the ones of the Shared Folder, the same as in File Station. It implements access.Provider.
//
// It fails closed: what it cannot confirm is no right. A session that DSM does not accept, a folder that DSM does not show
// to the user, and a folder whose real path is not the one that was asked for, all give no rights at all, which hides the
// folder. Only a DSM that cannot be reached at all is an error, so that a broken setup is not mistaken for a hidden folder.
type FileStation struct {
	base    string
	folders FolderLookup
	opt     FileStationOptions
	mu      sync.Mutex
	cache   map[string]rightsAnswer
	paths   map[string]pathAnswer // what DSM said about sub-folders and files
	again   map[string]bool       // what is being asked about again right now
}

type pathAnswer struct {
	ok    bool
	until time.Time
	stale time.Time
}

const (
	pathBatch       = 100 // how many paths DSM is asked about at a time
	maxCachedPaths  = 50000
	// staleLifetime is how long an answer may still be used by a request that only reads, while DSM is asked again behind
	// it (access.AllowStale): a right that is taken away in DSM is gone from PhotoPack within this time.
	staleLifetime = 10 * time.Minute
	pathAskers    = 4 // how many batches of paths are asked about at a time
	pathLifetimeMin = 60 * time.Second // a library has many sub-folders, so an answer about one is believed this long
)

// NewFileStation makes a FileStation that asks DSM at baseURL, which is this NAS (for example http://127.0.0.1:5000).
func NewFileStation(baseURL string, folders FolderLookup, o FileStationOptions) *FileStation {
	if o.Lifetime <= 0 {
		o.Lifetime = 15 * time.Second
	}
	if o.Client == nil {
		o.Client = &http.Client{
			Timeout:       5 * time.Second,
			CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
		}
	}
	if o.Now == nil {
		o.Now = time.Now
	}
	if o.OwnShare != "" {
		// The package is given a link to the share; DSM and the index speak of the folder itself.
		if real, err := filepath.EvalSymlinks(o.OwnShare); err == nil {
			o.OwnShare = filepath.ToSlash(real)
		} else {
			o.OwnShare = ""
		}
	}
	return &FileStation{base: strings.TrimSuffix(baseURL, "/"), folders: folders, opt: o, cache: map[string]rightsAnswer{}, paths: map[string]pathAnswer{}, again: map[string]bool{}}
}

// Rights implements access.Provider. Share is never given here: DSM has no such right, and PhotoPack's own is not built.
func (p *FileStation) Rights(ctx context.Context, u access.User, id access.FolderID) (access.Rights, error) {
	if u.Session.SID == "" {
		return access.Rights{}, nil
	}
	key := u.Session.SID + "\x00" + string(id)
	hit, fresh, found := p.cached(key)
	if found && fresh {
		return hit, nil
	}
	folder, err := p.folders.Folder(ctx, string(id))
	if errors.Is(err, store.ErrNotFound) {
		return access.Rights{}, nil
	}
	if err != nil {
		return access.Rights{}, err
	}
	// In PhotoPack's own share it is PhotoPack that says whose a folder is: the user's own, and nobody else's.
	if owner, own := p.ownerOf(folder.RootPath); own {
		mine := sameUser(owner, u.Name)
		return access.Rights{Read: mine, Upload: mine, Delete: mine}, nil
	}
	virtual, ok := virtualPathFor(u.Name, folder.RootPath)
	if !ok {
		return access.Rights{}, nil
	}
	if found && access.StaleAllowed(ctx) {
		p.behind(key, func(ctx context.Context) {
			if rights, err := p.ask(ctx, u.Session, virtual, folder.RootPath); err == nil {
				p.remember(key, rights)
			}
		})
		return hit, nil
	}
	rights, err := p.ask(ctx, u.Session, virtual, folder.RootPath)
	if err != nil {
		return access.Rights{}, err
	}
	p.remember(key, rights)
	return rights, nil
}

// behind runs ask on its own, unless the same is being asked already.
func (p *FileStation) behind(key string, ask func(context.Context)) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.again[key] {
		return
	}
	p.again[key] = true
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
		defer cancel()
		defer func() {
			p.mu.Lock()
			delete(p.again, key)
			p.mu.Unlock()
		}()
		ask(ctx)
	}()
}

// cached says what is kept for the key: fresh within its lifetime, and found for as long as a reading may still use it.
func (p *FileStation) cached(key string) (rights access.Rights, fresh, found bool) {
	p.mu.Lock()
	defer p.mu.Unlock()
	hit, ok := p.cache[key]
	if !ok {
		return access.Rights{}, false, false
	}
	now := p.opt.Now()
	if now.Before(hit.until) {
		return hit.rights, true, true
	}
	if !now.Before(hit.stale) {
		delete(p.cache, key)
		return access.Rights{}, false, false
	}
	return hit.rights, false, true
}

func (p *FileStation) remember(key string, r access.Rights) {
	p.mu.Lock()
	defer p.mu.Unlock()
	now := p.opt.Now()
	if len(p.cache) >= maxCached {
		for k, v := range p.cache {
			if !now.Before(v.stale) {
				delete(p.cache, k)
			}
		}
		if len(p.cache) >= maxCached {
			p.cache = map[string]rightsAnswer{}
		}
	}
	p.cache[key] = rightsAnswer{rights: r, until: now.Add(p.opt.Lifetime), stale: now.Add(max(p.opt.Lifetime, staleLifetime))}
}

var volumePath = regexp.MustCompile(`^/volume[0-9]+(/.+)$`)

// fileStationPath turns the real path of a folder (/volume1/photo/2024) into the path File Station knows it by (/photo/2024).
func fileStationPath(realPath string) (string, bool) {
	clean := path.Clean(filepath.ToSlash(realPath))
	m := volumePath.FindStringSubmatch(clean)
	if m == nil {
		return "", false
	}
	return m[1], true
}

type permAnswer struct {
	Success bool `json:"success"`
	Error   struct {
		Code int `json:"code"`
	} `json:"error"`
	Data struct {
		Files []struct {
			Code       int `json:"code"`
			Additional struct {
				RealPath string `json:"real_path"`
				Perm     struct {
					ACL struct {
						Append bool `json:"append"`
						Del    bool `json:"del"`
						Exec   bool `json:"exec"`
						Read   bool `json:"read"`
						Write  bool `json:"write"`
					} `json:"acl"`
				} `json:"perm"`
			} `json:"additional"`
		} `json:"files"`
	} `json:"data"`
}

// DSM's answers that mean "this session does not count": no permission, timed out, replaced by another login, not found,
// or from another address. Every other error means that the question itself is wrong.
var sessionErrors = map[int]bool{105: true, 106: true, 107: true, 119: true, 150: true}

// getinfo asks DSM about paths. A session that DSM does not accept gives an empty answer.
func (p *FileStation) getinfo(ctx context.Context, s access.Session, virtualPaths []string) (permAnswer, error) {
	var none permAnswer
	paths, _ := json.Marshal(virtualPaths)
	additional, _ := json.Marshal([]string{"real_path", "perm"})
	form := url.Values{
		"api":        {"SYNO.FileStation.List"},
		"version":    {"2"},
		"method":     {"getinfo"},
		"path":       {string(paths)},
		"additional": {string(additional)},
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, p.base+"/webapi/entry.cgi", strings.NewReader(form.Encode()))
	if err != nil {
		return none, err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	req.Header.Set("Accept", "application/json")
	req.Header.Set("Cookie", cookieName+"="+s.SID)
	if s.Token != "" {
		req.Header.Set("X-SYNO-TOKEN", s.Token)
	}
	if s.Address != "" {
		req.Header.Set("X-Real-IP", s.Address)
		req.Header.Set("X-Forwarded-For", s.Address)
	}
	resp, err := p.opt.Client.Do(req)
	if err != nil {
		return none, fmt.Errorf("DSM could not be asked: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return none, fmt.Errorf("DSM answered with HTTP %d", resp.StatusCode)
	}
	var a permAnswer
	if err := json.NewDecoder(io.LimitReader(resp.Body, 4<<20)).Decode(&a); err != nil {
		return none, errors.New("DSM answered with something that is not JSON")
	}
	if !a.Success {
		if sessionErrors[a.Error.Code] {
			return none, nil
		}
		return none, fmt.Errorf("DSM answered with error %d", a.Error.Code)
	}
	return a, nil
}

func (p *FileStation) ask(ctx context.Context, s access.Session, virtualPath, realPath string) (access.Rights, error) {
	a, err := p.getinfo(ctx, s, []string{virtualPath})
	if err != nil {
		return access.Rights{}, err
	}
	if len(a.Data.Files) != 1 {
		return access.Rights{}, nil
	}
	f := a.Data.Files[0]
	if f.Code != 0 {
		return access.Rights{}, nil
	}
	// The folder DSM means must be the folder that was attached.
	if path.Clean(f.Additional.RealPath) != path.Clean(filepath.ToSlash(realPath)) {
		return access.Rights{}, nil
	}
	acl := f.Additional.Perm.ACL
	read := acl.Read && acl.Exec
	return access.Rights{
		Read:   read,
		Upload: read && acl.Write && acl.Append,
		Delete: read && acl.Del,
	}, nil
}

// Denied implements access.PathProvider. It fails closed: a path that DSM does not confirm as readable is denied.
func (p *FileStation) Denied(ctx context.Context, u access.User, id access.FolderID, paths []string, dirs bool) ([]string, error) {
	if u.Session.SID == "" {
		return paths, nil
	}
	folder, err := p.folders.Folder(ctx, string(id))
	if errors.Is(err, store.ErrNotFound) {
		return paths, nil
	}
	if err != nil {
		return nil, err
	}
	if owner, own := p.ownerOf(folder.RootPath); own {
		if sameUser(owner, u.Name) {
			return nil, nil
		}
		return paths, nil
	}
	virtual, ok := virtualPathFor(u.Name, folder.RootPath)
	if !ok {
		return paths, nil
	}
	lifetime := max(p.opt.Lifetime, pathLifetimeMin)
	if !dirs {
		lifetime = p.opt.Lifetime
	}
	prefix := u.Session.SID + "\x00" + string(id) + "\x00" + fmt.Sprint(dirs) + "\x00"
	var denied, unknown, old []string
	now := p.opt.Now()
	staleOK := access.StaleAllowed(ctx)
	p.mu.Lock()
	for _, rel := range paths {
		hit, found := p.paths[prefix+rel]
		switch {
		case found && now.Before(hit.until):
		case found && staleOK && now.Before(hit.stale):
			old = append(old, rel)
		default:
			unknown = append(unknown, rel)
			continue
		}
		if !hit.ok {
			denied = append(denied, rel)
		}
	}
	p.mu.Unlock()
	ask := func(ctx context.Context, rels []string) ([]string, error) {
		return p.askAll(ctx, u.Session, virtual, folder.RootPath, prefix, rels, dirs, lifetime)
	}
	if len(old) > 0 {
		p.behind(prefix, func(ctx context.Context) { _, _ = ask(ctx, old) })
	}
	more, err := ask(ctx, unknown)
	if err != nil {
		return nil, err
	}
	return append(denied, more...), nil
}

// askAll asks DSM about the paths, a few batches at a time, keeps the answers and returns those that are denied.
func (p *FileStation) askAll(ctx context.Context, s access.Session, virtualRoot, realRoot, prefix string, rels []string, dirs bool, lifetime time.Duration) ([]string, error) {
	if len(rels) == 0 {
		return nil, nil
	}
	batches := slices.Collect(slices.Chunk(rels, pathBatch))
	answers := make([]map[string]bool, len(batches))
	errs := make([]error, len(batches))
	slots := make(chan struct{}, pathAskers)
	var wg sync.WaitGroup
	for i, batch := range batches {
		slots <- struct{}{}
		wg.Add(1)
		go func() {
			defer wg.Done()
			defer func() { <-slots }()
			answers[i], errs[i] = p.askPaths(ctx, s, virtualRoot, realRoot, batch, dirs)
		}()
	}
	wg.Wait()
	if err := errors.Join(errs...); err != nil {
		return nil, err
	}
	var denied []string
	now := p.opt.Now()
	p.mu.Lock()
	defer p.mu.Unlock()
	for i, batch := range batches {
		if len(p.paths)+len(batch) > maxCachedPaths {
			p.paths = map[string]pathAnswer{}
		}
		for _, rel := range batch {
			ok := answers[i][rel]
			p.paths[prefix+rel] = pathAnswer{ok: ok, until: now.Add(lifetime), stale: now.Add(max(lifetime, staleLifetime))}
			if !ok {
				denied = append(denied, rel)
			}
		}
	}
	return denied, nil
}

func (p *FileStation) askPaths(ctx context.Context, s access.Session, virtualRoot, realRoot string, rels []string, dirs bool) (map[string]bool, error) {
	virtual := make([]string, len(rels))
	wanted := make(map[string]string, len(rels))
	for i, rel := range rels {
		virtual[i] = path.Join(virtualRoot, rel)
		wanted[path.Join(filepath.ToSlash(realRoot), rel)] = rel
	}
	a, err := p.getinfo(ctx, s, virtual)
	if err != nil {
		return nil, err
	}
	out := map[string]bool{}
	for _, f := range a.Data.Files {
		rel, ok := wanted[path.Clean(f.Additional.RealPath)]
		acl := f.Additional.Perm.ACL
		if ok && f.Code == 0 && acl.Read && (!dirs || acl.Exec) {
			out[rel] = true
		}
	}
	return out, nil
}
