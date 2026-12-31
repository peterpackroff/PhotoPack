// Package httpapi serves the PhotoPack HTTP API.
package httpapi

import (
	"context"
	"encoding/json"
	"errors"
	"log"
	"net/http"
	"path"
	"path/filepath"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/config"
	"github.com/Vandmollevej/PhotoPack/server/internal/ipplace"
	"github.com/Vandmollevej/PhotoPack/server/internal/people"
	"github.com/Vandmollevej/PhotoPack/server/internal/ratelimit"
	"github.com/Vandmollevej/PhotoPack/server/internal/rename"
	"github.com/Vandmollevej/PhotoPack/server/internal/shares"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
	"github.com/Vandmollevej/PhotoPack/server/internal/version"
	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
)

// Authenticator finds out who is calling. The DSM implementation checks the caller's DSM session.
type Authenticator interface {
	Authenticate(r *http.Request) (access.User, error)
}

// Scanner reads a folder into the index in the background.
type Scanner interface {
	Queue(folderID string)
}

// Deps are the parts the API needs.
type Deps struct {
	Store   *store.Store
	Access  access.Provider
	Auth    Authenticator
	Scanner Scanner // may be nil: attaching a folder then does not start a scan
	// Shares may be nil: nothing can then be shared.
	Shares        *shares.Service
	Directory     Directory
	Now           func() time.Time // the clock of sharing (default time.Now)
	People        *people.Service  // may be nil: the faces of the photos are then not available (503)
	Faces         FaceJob          // the background job that reads the photos for faces; may be nil
	Models        ModelFetcher     // gets the face models when face recognition is switched on; may be nil (the models are then taken to be there)
	Rename        *rename.Service  // may be nil: files cannot then be renamed (503)
	Trash         Trash            // may be nil: nothing can then be deleted
	Private       PrivateFolders   // may be nil: users then get no folder of their own
	Notifications *Notifications   // may be nil: nobody is then told of new photos
	Mailbox       Mailbox          // may be nil: the mail address of a user is then not filled in
	Accounts      Accounts         // may be nil: the windows then list only those who have used PhotoPack
	OwnShare      string           // PhotoPack's own shared folder, "" when there is none
	Quotas        Quotas           // may be nil: nobody then has a limit
	Places        *ipplace.Places  // may be nil: a log-in is then shown without its place
}

// Server holds the dependencies of the HTTP handlers.
type Server struct {
	cfg      config.Config
	deps     Deps
	thumbDir string        // where finished thumbnails are kept; empty means they are not kept
	thumbSem chan struct{} // limits how many pictures are decoded at the same time

	warmSem    chan struct{}       // the one place for making thumbnails ahead of time, next to the ones for the app
	warmPace   float64             // how long the warmer rests after a job, as a part of how long the job took
	warmFailed map[string]struct{} // the thumbnails that could not be made (only the warmer looks at it)
	warmNew    chan string         // photos that have just been uploaded, which get their thumbnails at once
	now        func() time.Time
	thumbKeys  keyLock
	zipSem     chan struct{} // limits how many zip files are sent at the same time
	tagMu      sync.Mutex    // one change of tags at a time
	prints     printQueue    // the files that wait to be hashed for finding duplicates
	tagJobs    sync.WaitGroup
	moveMu     sync.Mutex    // one move of photos at a time, so that two of them cannot take the same name
	emptyNow   chan struct{} // a user has saved rules for the recycle bin, which are then applied at once
	keyMu      sync.Mutex
	key        []byte // signs the cookie of a protected link

	mailTextsLock sync.Mutex // one change of the texts of the invitations at a time

	passMu     sync.Mutex
	passKey    []byte               // signs the cookie of the second step of a browser
	challenges map[string]challenge // the passkey challenges that wait for an answer, by user
	binSizes   sync.Map             // how much lies in the recycle bin of each user, see binUsed
	telling    sync.Map             // the users whose room is being looked at now, see tellRoom
	logins     sync.Map             // the logins whose device has been noted since the start, see noteDevice
	quotaMu    sync.Mutex
	quotaAsked map[string]time.Time // when DSM was last asked for a limit, see storageLimit
	// Limits on what can be tried (see package ratelimit).
	visitLimit, missLimit, passwordLimit, passwordIPLimit, createLimit, changeLimit *ratelimit.Limiter
}

// maxThumbJobs is how many pictures may be decoded at once: decoding a large photo uses a lot of memory.
const maxThumbJobs = 2

// New creates a server.
func New(cfg config.Config, deps Deps) *Server {
	s := &Server{
		cfg: cfg, deps: deps, thumbSem: make(chan struct{}, maxThumbJobs),
		warmSem: make(chan struct{}, 1), warmPace: 1, warmFailed: map[string]struct{}{}, warmNew: make(chan string, 1000),
		prints: printQueue{wake: make(chan struct{}, 1)}, emptyNow: make(chan struct{}, 1), quotaAsked: map[string]time.Time{},
	}
	if cfg.DataDir != "" {
		s.thumbDir = filepath.Join(cfg.DataDir, "thumbs")
	}
	s.now = deps.Now
	if s.now == nil {
		s.now = time.Now
	}
	s.zipSem = make(chan struct{}, 2)
	if deps.Access != nil {
		s.deps.Access = ruled{inner: deps.Access, s: s}
	}
	s.visitLimit = ratelimit.New(600, 100*time.Millisecond, s.now)
	s.missLimit = ratelimit.New(20, time.Minute, s.now)
	s.passwordLimit = ratelimit.New(5, 3*time.Minute, s.now)
	s.passwordIPLimit = ratelimit.New(10, time.Minute, s.now)
	s.createLimit = ratelimit.New(20, 10*time.Second, s.now)
	s.changeLimit = ratelimit.New(10, 30*time.Second, s.now)
	return s
}

// Handler returns the root handler with all routes.
func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", s.healthz)
	mux.HandleFunc("GET /api/v1/info", s.info)
	mux.HandleFunc("GET /api/v1/me", s.withUser(s.me))
	mux.HandleFunc("PUT /api/v1/me/setup", s.withUser(s.setupDone))
	mux.HandleFunc("GET /api/v1/folders", s.withUser(s.folders))
	mux.HandleFunc("GET /api/v1/view", s.withUser(s.getView))
	mux.HandleFunc("PUT /api/v1/view", s.withUser(s.putView))
	mux.HandleFunc("POST /api/v1/folders", s.withUser(s.attachFolder))
	mux.HandleFunc("GET /api/v1/myfolder", s.withUser(s.myFolder))
	mux.HandleFunc("GET /api/v1/myfolder/places", s.withUser(s.myFolderPlaces))
	mux.HandleFunc("POST /api/v1/myfolder", s.withUser(s.makeMyFolder))
	mux.HandleFunc("PUT /api/v1/folders/{id}/name", s.withUser(s.nameFolder))
	mux.HandleFunc("POST /api/v1/folders/{id}/scan", s.withUser(s.scanFolder))
	mux.HandleFunc("GET /api/v1/admin/directories", s.withUser(s.directories))
	mux.HandleFunc("GET /api/v1/admin/scans", s.withUser(s.scans))
	mux.HandleFunc("GET /api/v1/photos", s.withUser(s.photos))
	mux.HandleFunc("GET /api/v1/favorites/filters", s.withUser(s.favoriteFilters))
	mux.HandleFunc("GET /api/v1/places", s.withUser(s.places))
	mux.HandleFunc("GET /api/v1/places/map", s.withUser(s.mapPoints))
	mux.HandleFunc("GET /api/v1/countries", s.withUser(s.countries))
	mux.HandleFunc("GET /api/v1/cities", s.withUser(s.cities))
	mux.HandleFunc("POST /api/v1/geotags", s.withUser(s.editGeotags))
	mux.HandleFunc("POST /api/v1/geotags/{id}/undo", s.withUser(s.undoGeotags))
	mux.HandleFunc("GET /api/v1/photos/{id}", s.withUser(s.photo))
	mux.HandleFunc("GET /api/v1/photos/{id}/thumbnail", s.withUser(s.thumbnail))
	mux.HandleFunc("GET /api/v1/photos/{id}/original", s.withUser(s.original))
	mux.HandleFunc("GET /api/v1/photos/{id}/live", s.withUser(s.live))
	s.albumRoutes(mux)
	s.tagRoutes(mux)
	s.duplicateRoutes(mux)
	s.uploadRoutes(mux)
	s.storageRoutes(mux)
	s.notificationRoutes(mux)
	s.shareRoutes(mux)
	s.peopleRoutes(mux)
	s.renameRoutes(mux)
	s.tagAdminRoutes(mux)
	s.ownLogRoutes(mux)
	s.ownPlaceRoutes(mux)
	s.teamRoutes(mux)
	s.webRoutes(mux)
	s.securityRoutes(mux)
	return secureHeaders(mux)
}

// secureHeaders keeps search engines away from every response (requirement R64) and stops browsers from
// guessing what a file is: a file is only ever shown as the type the server says it is.
func secureHeaders(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Robots-Tag", "noindex, nofollow, noarchive")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Referrer-Policy", "no-referrer")
		next.ServeHTTP(w, r)
	})
}

type userHandler func(w http.ResponseWriter, r *http.Request, u access.User)

// withUser requires a logged-in user. Without an authenticator the API is closed, never open.
func (s *Server) withUser(h userHandler) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if s.deps.Auth == nil || s.deps.Store == nil || s.deps.Access == nil {
			writeError(w, http.StatusServiceUnavailable, "authentication is not configured")
			return
		}
		u, err := s.deps.Auth.Authenticate(r)
		if errors.Is(err, access.ErrAuthUnavailable) {
			writeError(w, http.StatusServiceUnavailable, "could not check the login")
			return
		}
		if err != nil {
			writeError(w, http.StatusUnauthorized, "not logged in")
			return
		}
		if !s.secondStepDone(r, u) {
			writeError(w, http.StatusUnauthorized, "the second step of the login is missing")
			return
		}
		if may, err := s.permission(r.Context(), u); err != nil {
			writeError(w, http.StatusInternalServerError, "could not check the rights")
			return
		} else if !may.UseApp {
			writeError(w, http.StatusForbidden, "you may not use PhotoPack")
			return
		}
		device := s.noteDevice(w, r, u)
		if only, err := s.deps.Store.TrustedOnly(r.Context(), u.ID); err != nil {
			writeError(w, http.StatusInternalServerError, "could not check the device")
			return
		} else if only && !openToAll(r) {
			if trusted, err := s.deps.Store.Trusted(r.Context(), u.ID, device); err != nil {
				writeError(w, http.StatusInternalServerError, "could not check the device")
				return
			} else if !trusted {
				writeError(w, http.StatusForbidden, notTrusted)
				return
			}
		}
		s.logged(h)(w, r, u)
	}
}

func (s *Server) healthz(w http.ResponseWriter, _ *http.Request) {
	w.Header().Set("Content-Type", "text/plain; charset=utf-8")
	_, _ = w.Write([]byte("ok\n"))
}

func (s *Server) info(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{
		"name":    "PhotoPack",
		"version": version.Version,
		"api":     "v1",
	})
}

type rightsJSON struct {
	Read   bool `json:"read"`
	Upload bool `json:"upload"`
	Delete bool `json:"delete"`
	Share  bool `json:"share"`
}

type folderJSON struct {
	ID     string     `json:"id"`
	Name   string     `json:"name"`
	Kind   string     `json:"kind"`
	Rights rightsJSON `json:"rights"`
	// Own is the user's own folder: its new name is seen by everybody who sees it, and not only by the user.
	Own bool `json:"own,omitempty"`
	// Reading is true while the first reading of the folder is not done: photos show as they are found, so more will come.
	Reading bool `json:"reading,omitempty"`
}

type photoJSON struct {
	ID         string   `json:"id"`
	FolderID   string   `json:"folder_id"`
	Name       string   `json:"name"`
	TakenAt    string   `json:"taken_at"`
	Media      string   `json:"media"`
	Screenshot bool     `json:"screenshot"`
	Width      int      `json:"width"`
	Height     int      `json:"height"`
	Favorite   bool     `json:"favorite"`
	Tags       []string `json:"tags"`
	Caption    string   `json:"caption,omitempty"`
	Synced     bool     `json:"synced"`
	Turn       int      `json:"turn,omitempty"` // degrees clockwise that the thumbnails are turned; width and height are as stored
	// Where the photo is: the country (ISO 3166-1 alpha-2), the city or place, and where it was taken when that is known.
	Country   string   `json:"country,omitempty"`
	Place     string   `json:"place,omitempty"`
	Latitude  *float64 `json:"latitude,omitempty"`
	Longitude *float64 `json:"longitude,omitempty"`

	// AddedAt is when PhotoPack first indexed the item. Favorite (above) and Mine are the caller's own.
	AddedAt      string `json:"added_at"`
	Edited       bool   `json:"edited"`
	Mine         bool   `json:"mine"`
	InAlbum      bool   `json:"in_album"`
	SharedWithMe bool   `json:"shared_with_me"`
	SharedByMe   bool   `json:"shared_by_me"`
	// SharedIn names the folders of shared albums that hold a copy, as "group" or "group/folder".
	SharedIn []string `json:"shared_in,omitempty"`
}

func toPhotoJSON(p store.Photo) photoJSON {
	return photoJSON{
		ID: p.ID, FolderID: p.FolderID, Name: path.Base(p.RelPath),
		TakenAt: p.TakenAt.UTC().Format(time.RFC3339), Media: p.Media, Screenshot: p.Screenshot(),
		Width: p.Width, Height: p.Height, Tags: []string{}, Synced: true,
	}
}

// mark fills in what the answers say about each photo beyond its file, as the user sees it. out and items are in the same
// order. It asks the index for a page at a time, never photo by photo.
func (s *Server) mark(ctx context.Context, u access.User, items []store.Photo, out []photoJSON) error {
	if len(items) == 0 {
		return nil
	}
	ids := make([]string, len(items))
	for i, p := range items {
		ids[i] = p.ID
	}
	flags, err := s.deps.Store.FlagsOf(ctx, u.ID, ids)
	if err != nil {
		return err
	}
	folders, err := s.deps.Store.Folders(ctx)
	if err != nil {
		return err
	}
	roots := make(map[string]string, len(folders))
	for _, f := range folders {
		roots[f.ID] = filepath.ToSlash(f.RootPath)
	}
	home, err := regexp.Compile(`(?i)^(/volume[0-9]+|/var/services)/homes/` + regexp.QuoteMeta(u.Name) + `/`)
	if err != nil {
		return err
	}
	shared, mine, err := s.shareMarks(ctx, u, items)
	if err != nil {
		return err
	}
	for i, p := range items {
		f := flags[p.ID]
		added := f.AddedAt
		if added.IsZero() {
			added = p.ModTime
		}
		out[i].AddedAt = added.UTC().Format(time.RFC3339)
		out[i].Favorite, out[i].Edited = f.Favorite, f.Edited
		out[i].Mine = f.Uploaded || (u.Name != "" && home.MatchString(path.Join(roots[p.FolderID], p.RelPath)))
		out[i].InAlbum = path.Dir(p.RelPath) != "."
		out[i].SharedWithMe = shared[p.ID]
		out[i].SharedByMe = mine[p.ID]
	}
	return s.markShared(ctx, u, ids, out)
}

// shareMarks says which of the photos are in a working share that names the user or a group of the user, and which are in
// one the user has made.
func (s *Server) shareMarks(ctx context.Context, u access.User, items []store.Photo) (withMe, byMe map[string]bool, err error) {
	if s.deps.Shares == nil {
		return nil, nil, nil
	}
	received, err := s.deps.Shares.ReceivedBy(ctx, u.ID, s.sharingGroups(u.Groups))
	if err != nil {
		return nil, nil, err
	}
	owned, err := s.deps.Shares.Owned(ctx, u.ID)
	if err != nil {
		return nil, nil, err
	}
	if withMe, err = s.inShares(ctx, u, received, items); err != nil {
		return nil, nil, err
	}
	byMe, err = s.inShares(ctx, u, owned, items)
	return withMe, byMe, err
}

// inShares says which of the photos are in one of the shares that still works.
func (s *Server) inShares(ctx context.Context, u access.User, found []shares.Share, items []store.Photo) (map[string]bool, error) {
	out := map[string]bool{}
	for _, sh := range found {
		if sh.Ended(s.now()) != "" {
			continue
		}
		ok, err := s.deps.Shares.OwnerMayStillShare(ctx, sh)
		if err == nil && ok {
			ok, err = s.inviteShows(ctx, u, sh)
		}
		if err != nil {
			return nil, err
		}
		if !ok {
			continue
		}
		limited, confirmed, err := s.shareContext(ctx, sh)
		if err != nil {
			return nil, err
		}
		if !confirmed {
			continue
		}
		var listed map[string]bool
		if sh.FolderID == "" {
			ids, err := s.deps.Shares.PhotoIDs(ctx, sh.ID)
			if err != nil {
				return nil, err
			}
			listed = make(map[string]bool, len(ids))
			for _, id := range ids {
				listed[id] = true
			}
		}
		hidden := visibility.From(limited)
		for _, p := range items {
			in := listed[p.ID] || (sh.FolderID != "" && sh.FolderID == p.FolderID)
			if in && !slices.Contains(hidden[p.FolderID], path.Dir(p.RelPath)) {
				out[p.ID] = true
			}
		}
	}
	return out, nil
}

// photosJSON turns photos into their answers, with where each one is.
func (s *Server) photosJSON(ctx context.Context, u access.User, items []store.Photo) ([]photoJSON, error) {
	ids := make([]string, len(items))
	for i, p := range items {
		ids[i] = p.ID
	}
	places, err := s.deps.Store.PlacesOf(ctx, ids)
	if err != nil {
		return nil, err
	}
	turns := s.turns(ctx, ids)
	tags, err := s.deps.Store.TagsOf(ctx, ids)
	if err != nil {
		return nil, err
	}
	captions, err := s.deps.Store.CaptionsOf(ctx, ids)
	if err != nil {
		return nil, err
	}
	out := make([]photoJSON, 0, len(items))
	for _, p := range items {
		j := toPhotoJSON(p)
		j.Caption = captions[p.ID]
		j.Turn = turns[p.ID]
		if t := tags[p.ID]; t != nil {
			j.Tags = t
		}
		if place, ok := places[p.ID]; ok {
			j.Country, j.Place = place.Country, place.Place
			if place.HasPosition {
				lat, lon := place.Latitude, place.Longitude
				j.Latitude, j.Longitude = &lat, &lon
			}
		}
		out = append(out, j)
	}
	if err := s.mark(ctx, u, items, out); err != nil {
		return nil, err
	}
	return out, nil
}

type userJSON struct {
	ID      string   `json:"id"`
	Name    string   `json:"name"`
	IsAdmin bool     `json:"is_admin"`
	Groups  []string `json:"groups"`
	// SetupDone says that the setup of the first login is done, in the app or on the web.
	SetupDone bool `json:"setup_done"`
	// ManageTags says whether the app offers to rename, merge and delete tags under Settings.
	ManageTags bool `json:"manage_tags"`
}

// me tells the app who is logged in, and so whether to show the setup of PhotoPack. It never hands back the session.
func (s *Server) me(w http.ResponseWriter, r *http.Request, u access.User) {
	// Only the groups that can be shared with: the app and the web list these where something is shared.
	groups := s.sharingGroups(u.Groups)
	// An administrator chooses the permissions of those who have been here; a failure to note it is no failure of the call.
	if s.deps.Store != nil {
		_ = s.deps.Store.SeeUser(r.Context(), u.ID, u.Name)
	}
	done := false
	if s.deps.Store != nil {
		v, err := s.deps.Store.Meta(r.Context(), setupDoneKey(u))
		done = err == nil && v != ""
	}
	manage := u.Admin
	if !manage && s.deps.Store != nil {
		p, err := s.permission(r.Context(), u)
		manage = err == nil && p.ManageTags // a failure to read it only hides the choice
	}
	writeJSON(w, http.StatusOK, userJSON{ID: u.ID, Name: u.Name, IsAdmin: u.Admin, Groups: groups, SetupDone: done, ManageTags: manage})
}

func setupDoneKey(u access.User) string { return "setup_done:" + u.ID }

// setupDone notes that the user has been through the setup of the first login, or put it off.
func (s *Server) setupDone(w http.ResponseWriter, r *http.Request, u access.User) {
	if s.deps.Store == nil {
		writeError(w, http.StatusServiceUnavailable, "PhotoPack cannot keep settings yet")
		return
	}
	if err := s.deps.Store.SetMeta(r.Context(), setupDoneKey(u), "1"); err != nil {
		writeError(w, http.StatusInternalServerError, "could not be saved")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// visibleFolders returns the attached folders the user may read, with the user's rights.
func (s *Server) visibleFolders(r *http.Request, u access.User) ([]folderJSON, error) {
	all, err := s.deps.Store.Folders(r.Context())
	if err != nil {
		return nil, err
	}
	named, err := s.folderNamer(r.Context(), u)
	if err != nil {
		return nil, err
	}
	out := []folderJSON{}
	hidden := visibility.Hidden{}
	for _, f := range all {
		rights, err := s.deps.Access.Rights(r.Context(), u, access.FolderID(f.ID))
		if err != nil {
			return nil, err
		}
		if !rights.Read {
			continue // a folder the user may not read does not exist for the user
		}
		dirs, err := s.hiddenDirs(r.Context(), u, f.ID)
		if err != nil {
			return nil, err
		}
		if len(dirs) > 0 {
			hidden[f.ID] = dirs
		}
		name, own := named(f)
		out = append(out, folderJSON{
			ID: f.ID, Name: name, Own: own, Kind: folderKind(f.RootPath),
			Rights: rightsJSON{Read: rights.Read, Upload: rights.Upload, Delete: rights.Delete, Share: rights.Share},
		})
	}
	// From here on every query of the index for this request leaves out what lies in a sub-folder that DSM denies the user.
	*r = *r.WithContext(visibility.With(r.Context(), hidden))
	return out, nil
}

// hiddenDirs returns the sub-folders of an attached folder, among those that have items, that the user may not read.
func (s *Server) hiddenDirs(ctx context.Context, u access.User, folderID string) ([]string, error) {
	if _, ok := s.deps.Access.(access.PathProvider); !ok {
		return nil, nil
	}
	dirs, err := s.deps.Store.Dirs(ctx, folderID)
	if err != nil {
		return nil, err
	}
	return access.Denied(ctx, s.deps.Access, u, access.FolderID(folderID), dirs, true)
}

// mayReadFile says whether DSM lets the user read the files of this photo, and the folder that they lie in.
func (s *Server) mayReadFile(ctx context.Context, u access.User, p store.Photo) (bool, error) {
	files := []string{p.RelPath}
	if p.VideoPath != "" {
		files = append(files, p.VideoPath)
	}
	id := access.FolderID(p.FolderID)
	if dir := path.Dir(p.RelPath); dir != "." {
		denied, err := access.Denied(ctx, s.deps.Access, u, id, []string{dir}, true)
		if err != nil || len(denied) > 0 {
			return false, err
		}
	}
	denied, err := access.Denied(ctx, s.deps.Access, u, id, files, false)
	return err == nil && len(denied) == 0, err
}

func viewHiddenKey(u access.User) string { return "view_hidden:" + u.ID }

// viewChosenKey keeps the folders that are not shown from the start and that the user has chosen to see.
func viewChosenKey(u access.User) string { return "view_chosen:" + u.ID }

// viewNotifyKey holds "0" when the user does not want to be told of new things that are shared with them.
func viewNotifyKey(userID string) string { return "view_notify:" + userID }

// userNameKey keeps the DSM name of a user, so that the groups of the user can be asked for when something is shared.
func userNameKey(userID string) string { return "user_name:" + userID }

// folderSet reads a list of folder ids that was kept with commas between them.
func (s *Server) folderSet(ctx context.Context, key string) (map[string]bool, error) {
	text, err := s.deps.Store.Meta(ctx, key)
	if err != nil {
		return nil, err
	}
	out := map[string]bool{}
	for _, id := range strings.Split(text, ",") {
		if id != "" {
			out[id] = true
		}
	}
	return out, nil
}

// viewHidden returns those of the folders that the user does not see in the app. From the start everybody, administrators
// too, sees the folder of their own and the shared albums (the owner, 2026-12-30). Any other folder that DSM lets the user
// read is seen only once the user has chosen it, and every folder can be chosen away.
func (s *Server) viewHidden(ctx context.Context, u access.User, visible []folderJSON) (map[string]bool, error) {
	away, err := s.folderSet(ctx, viewHiddenKey(u))
	if err != nil {
		return nil, err
	}
	chosen, err := s.folderSet(ctx, viewChosenKey(u))
	if err != nil {
		return nil, err
	}
	team, err := s.teamFolders(ctx)
	if err != nil {
		return nil, err
	}
	out := map[string]bool{}
	for _, f := range visible {
		if away[f.ID] || !(f.Own || team[f.ID] || chosen[f.ID]) {
			out[f.ID] = true
		}
	}
	return out, nil
}

// shownFolders is visibleFolders without those that the user does not see (viewHidden). It is what photos, places, people,
// tags and albums are listed from. It is a choice of what to see, not a right: a folder that is asked for by itself,
// and uploading and sharing, still go by visibleFolders.
func (s *Server) shownFolders(r *http.Request, u access.User) ([]folderJSON, error) {
	visible, err := s.visibleFolders(r, u)
	if err != nil {
		return nil, err
	}
	hidden, err := s.viewHidden(r.Context(), u, visible)
	if err != nil {
		return nil, err
	}
	out := []folderJSON{}
	for _, f := range visible {
		if !hidden[f.ID] {
			out = append(out, f)
		}
	}
	return out, nil
}

type viewFolderJSON struct {
	ID    string `json:"id"`
	Name  string `json:"name"`
	Kind  string `json:"kind"`
	Own   bool   `json:"own,omitempty"`
	Shown bool   `json:"shown"`
}

type viewJSON struct {
	Folders []viewFolderJSON `json:"folders"`
	Notify  bool             `json:"notify"`
}

// getView gives every folder the user may read, whether it is shown, and whether new shared things are told.
func (s *Server) getView(w http.ResponseWriter, r *http.Request, u access.User) {
	visible, err := s.visibleFolders(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	hidden, err := s.viewHidden(r.Context(), u, visible)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the settings")
		return
	}
	notify, err := s.deps.Store.Meta(r.Context(), viewNotifyKey(u.ID))
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the settings")
		return
	}
	out := viewJSON{Folders: []viewFolderJSON{}, Notify: notify != "0"}
	for _, f := range visible {
		out.Folders = append(out.Folders, viewFolderJSON{ID: f.ID, Name: f.Name, Kind: f.Kind, Own: f.Own, Shown: !hidden[f.ID]})
	}
	writeJSON(w, http.StatusOK, out)
}

// putView keeps the choice of folders and of being told.
func (s *Server) putView(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		Hidden []string `json:"hidden"`
		Notify *bool    `json:"notify"` // left out by those that have it under the messages
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	for _, id := range req.Hidden {
		if id == "" || len(id) > 100 || strings.Contains(id, ",") {
			writeError(w, http.StatusBadRequest, "hidden must be folder ids")
			return
		}
	}
	visible, err := s.visibleFolders(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	chosen, err := s.folderSet(r.Context(), viewChosenKey(u))
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the settings")
		return
	}
	// What is not hidden has been chosen. The choice of a folder that the user may not read just now is kept.
	for _, f := range visible {
		chosen[f.ID] = !slices.Contains(req.Hidden, f.ID)
	}
	var keep []string
	for id, on := range chosen {
		if on {
			keep = append(keep, id)
		}
	}
	slices.Sort(keep)
	err = s.deps.Store.SetMeta(r.Context(), viewHiddenKey(u), strings.Join(req.Hidden, ","))
	if err == nil {
		err = s.deps.Store.SetMeta(r.Context(), viewChosenKey(u), strings.Join(keep, ","))
	}
	if err == nil && req.Notify != nil {
		err = s.deps.Store.SaveNotifyChoices(r.Context(), u.ID, store.NotifyChoices{Push: map[string]bool{store.NotifyShared: *req.Notify}})
	}
	if err == nil {
		err = s.deps.Store.SetMeta(r.Context(), userNameKey(u.ID), u.Name)
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not save the settings")
		return
	}
	s.getView(w, r, u)
}

func (s *Server) folders(w http.ResponseWriter, r *http.Request, u access.User) {
	s.attachPrivate(r.Context(), u)
	out, err := s.visibleFolders(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	s.markReading(r.Context(), out)
	if s.deps.Shares != nil {
		// The app is open: what the user's links and shares may show is confirmed with DSM again.
		if owned, err := s.deps.Shares.Owned(r.Context(), u.ID); err == nil {
			s.recheckOwner(r.Context(), u, owned)
		}
	}
	writeJSON(w, http.StatusOK, out)
}

func (s *Server) photos(w http.ResponseWriter, r *http.Request, u access.User) {
	visible, err := s.visibleFolders(r, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list folders")
		return
	}
	if !s.onlyPerson(w, r, visible) {
		return
	}
	q := r.URL.Query()
	var ids []string
	if want := q.Get("folder_id"); want != "" {
		for _, f := range visible {
			if f.ID == want {
				ids = []string{want}
			}
		}
		if ids == nil {
			writeError(w, http.StatusNotFound, "not found")
			return
		}
	} else {
		// The copies in the shared albums are not among a user's own photos: each would be there twice.
		team, err := s.teamFolders(r.Context())
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not list folders")
			return
		}
		hidden, err := s.viewHidden(r.Context(), u, visible)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not list folders")
			return
		}
		for _, f := range visible {
			if !team[f.ID] && !hidden[f.ID] {
				ids = append(ids, f.ID)
			}
		}
	}

	query := store.Query{FolderIDs: ids, Cursor: q.Get("cursor"), Tag: q.Get("tag")}
	switch m := q.Get("media"); m {
	case "", "photo", "live", "video":
		query.Media = m
	default:
		writeError(w, http.StatusBadRequest, "media must be photo, live or video")
		return
	}
	for name, dst := range map[string]*time.Time{"from": &query.From, "to": &query.To} {
		if v := q.Get(name); v != "" {
			t, err := time.Parse(time.RFC3339, v)
			if err != nil {
				writeError(w, http.StatusBadRequest, name+" must be an RFC 3339 time")
				return
			}
			*dst = t
		}
	}
	if v := q.Get("limit"); v != "" {
		n, err := strconv.Atoi(v)
		if err != nil || n < 1 || n > 500 {
			writeError(w, http.StatusBadRequest, "limit must be 1 to 500")
			return
		}
		query.Limit = n
	}
	// The widgets and the page of the favourites: only the caller's own favourites, or the photos of one day of the year.
	switch q.Get("favorite") {
	case "":
	case "true":
		query.FavoriteOf = u.ID
	default:
		writeError(w, http.StatusBadRequest, "favorite must be true")
		return
	}
	if v := q.Get("day"); v != "" {
		if _, err := time.Parse("2006-01-02", "2000-"+v); err != nil {
			writeError(w, http.StatusBadRequest, "day must be MM-DD")
			return
		}
		query.Day = v
	}
	if album := q.Get("album"); album != "" {
		if q.Get("folder_id") == "" {
			writeError(w, http.StatusBadRequest, "album needs folder_id")
			return
		}
		query.InAlbum, query.Album = true, album
	}
	if id := q.Get("own_place"); id != "" {
		place, found, err := s.deps.Store.OwnPlaceByID(r.Context(), id)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not read the place")
			return
		}
		if !found {
			writeError(w, http.StatusNotFound, "not found")
			return
		}
		query.OwnPlace = &place
	}
	if msg := placeFilter(q, &query); msg != "" {
		writeError(w, http.StatusBadRequest, msg)
		return
	}

	items, next, err := s.deps.Store.ListPhotos(r.Context(), query)
	if errors.Is(err, store.ErrBadCursor) {
		writeError(w, http.StatusBadRequest, "bad cursor")
		return
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list photos")
		return
	}
	out, err := s.photosJSON(r.Context(), u, items)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list photos")
		return
	}
	resp := map[string]any{"items": out}
	if next != "" {
		resp["next_cursor"] = next
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) photo(w http.ResponseWriter, r *http.Request, u access.User) {
	p, _, ok := s.readable(w, r, u)
	if !ok {
		return
	}
	out, err := s.photosJSON(r.Context(), u, []store.Photo{p})
	if err != nil || len(out) != 1 {
		writeError(w, http.StatusInternalServerError, "could not read the photo")
		return
	}
	writeJSON(w, http.StatusOK, out[0])
}

// logPhoto notes why a photo could not be sent, unless the app has gone away.
func logPhoto(r *http.Request, id, what string, err error) {
	if r.Context().Err() == nil {
		log.Printf("photo %s: %s: %v", id, what, err)
	}
}

// readable finds the photo and its folder and checks that the user may read it. On failure it has already answered.
// Without the right to read the folder the photo does not exist for the user: the answer is the same as for a missing id.
func (s *Server) readable(w http.ResponseWriter, r *http.Request, u access.User) (store.Photo, store.Folder, bool) {
	p, err := s.deps.Store.PhotoByID(r.Context(), r.PathValue("id"))
	if errors.Is(err, store.ErrNotFound) {
		writeError(w, http.StatusNotFound, "not found")
		return store.Photo{}, store.Folder{}, false
	}
	if err != nil {
		logPhoto(r, r.PathValue("id"), "could not be read", err)
		writeError(w, http.StatusInternalServerError, "could not read the photo")
		return store.Photo{}, store.Folder{}, false
	}
	switch err := access.Authorize(r.Context(), s.deps.Access, u, access.FolderID(p.FolderID), access.Read); {
	case err == nil:
	case errors.Is(err, access.ErrNotFound), errors.Is(err, access.ErrForbidden):
		writeError(w, http.StatusNotFound, "not found")
		return store.Photo{}, store.Folder{}, false
	default:
		logPhoto(r, p.ID, "rights could not be checked", err)
		writeError(w, http.StatusInternalServerError, "could not check the rights")
		return store.Photo{}, store.Folder{}, false
	}
	if ok, err := s.mayReadFile(r.Context(), u, p); err != nil {
		logPhoto(r, p.ID, "rights could not be checked", err)
		writeError(w, http.StatusInternalServerError, "could not check the rights")
		return store.Photo{}, store.Folder{}, false
	} else if !ok {
		writeError(w, http.StatusNotFound, "not found")
		return store.Photo{}, store.Folder{}, false
	}
	folder, err := s.deps.Store.Folder(r.Context(), p.FolderID)
	if errors.Is(err, store.ErrNotFound) {
		writeError(w, http.StatusNotFound, "not found")
		return store.Photo{}, store.Folder{}, false
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the folder")
		return store.Photo{}, store.Folder{}, false
	}
	return p, folder, true
}

func writeError(w http.ResponseWriter, status int, msg string) {
	writeJSON(w, status, map[string]string{"error": msg})
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}
