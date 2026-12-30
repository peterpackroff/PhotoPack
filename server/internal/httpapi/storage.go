package httpapi

// The room that the administrator has given each user (Quota in DSM). The files are written by the package and not by the
// user, so DSM does not count them for the user: PhotoPack counts what each has uploaded, and stops at the limit. Nothing
// is ever deleted because of it.

import (
	"context"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

// Quotas knows the limits that the administrator has set. *dsm.FileStation is one.
type Quotas interface {
	// Quota is the limit of the account name in bytes; 0 is none. It fails when DSM does not let u ask.
	Quota(ctx context.Context, u access.User, name string) (int64, error)
	// Limited says whether the limit counts for a folder.
	Limited(root string) bool
}

const (
	storageFull        = "your storage is full"
	defaultStorageWarn = 80
	quotaLifetime      = time.Minute
	allQuotasLifetime  = 5 * time.Minute
)

type storageJSON struct {
	Limit int64 `json:"limit"` // bytes; 0 when the administrator has set none
	Used  int64 `json:"used"`  // with what lies in the recycle bin
	Bin   int64 `json:"bin"`
	Warn  bool  `json:"warn"`
	// WarnAt is in percent, and is kept while Warn is off.
	WarnAt int `json:"warn_at"`
	// Notice is what the user has not been told yet: "warning", "full" or "".
	Notice string `json:"notice"`
}

func (s *Server) storageRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /api/v1/storage", s.withUser(s.getStorage))
	mux.HandleFunc("PUT /api/v1/storage", s.withUser(s.putStorage))
}

func (s *Server) metaNumber(ctx context.Context, key string, or int64) (int64, error) {
	v, err := s.deps.Store.Meta(ctx, key)
	if err != nil || v == "" {
		return or, err
	}
	n, err := strconv.ParseInt(v, 10, 64)
	if err != nil {
		return or, nil
	}
	return n, nil
}

func (s *Server) setMetaNumber(ctx context.Context, key string, n int64) error {
	return s.deps.Store.SetMeta(ctx, key, strconv.FormatInt(n, 10))
}

// quotaDue says whether it is time to ask DSM about key again, and notes that it is asked now.
func (s *Server) quotaDue(key string, lifetime time.Duration) bool {
	s.quotaMu.Lock()
	defer s.quotaMu.Unlock()
	now := s.now()
	if at, ok := s.quotaAsked[key]; ok && now.Sub(at) < lifetime {
		return false
	}
	s.quotaAsked[key] = now
	return true
}

// storageLimit is the limit of the user in bytes. DSM may tell it only to an administrator, so the last known one is kept,
// and those of all users are read anew when an administrator uses PhotoPack.
func (s *Server) storageLimit(ctx context.Context, u access.User) (int64, error) {
	if s.deps.Quotas == nil {
		return 0, nil
	}
	if s.quotaDue("user:"+u.ID, quotaLifetime) {
		if n, err := s.deps.Quotas.Quota(ctx, u, u.Name); err == nil {
			if err := s.setMetaNumber(ctx, "quota:"+u.ID, n); err != nil {
				return 0, err
			}
		}
	}
	return s.metaNumber(ctx, "quota:"+u.ID, 0)
}

// readQuotas keeps the limits of all users, asked with the session of an administrator.
func (s *Server) readQuotas(ctx context.Context, admin access.User) {
	for _, a := range s.accounts(ctx, admin) {
		n, err := s.deps.Quotas.Quota(ctx, admin, a.Name)
		if err != nil {
			continue
		}
		if err := s.setMetaNumber(ctx, "quota:"+strings.ToLower(a.Name), n); err != nil {
			log.Printf("storage: could not keep a limit: %v", err)
		}
	}
}

// limited says whether what lies in the folder counts for the user: everything does when there are no limits.
func (s *Server) limited(root string) bool {
	return s.deps.Quotas == nil || s.deps.Quotas.Limited(root)
}

// binLifetime is how long the size of a recycle bin is trusted: DSM may have emptied it. A change made here is seen at once.
const binLifetime = time.Minute

type binSize struct {
	at    time.Time
	bytes int64
}

// binUsed is how many bytes of what the user has deleted lie in the recycle bins of the folders that the limit counts for.
func (s *Server) binUsed(ctx context.Context, userID string) (int64, error) {
	if v, ok := s.binSizes.Load(userID); ok {
		if b := v.(binSize); s.now().Sub(b.at) < binLifetime {
			return b.bytes, nil
		}
	}
	files, folders, err := s.binnedOf(ctx, userID)
	if err != nil {
		return 0, err
	}
	var total int64
	for _, b := range files {
		if s.limited(folders[b.item.FolderID].RootPath) {
			total += b.bytes
		}
	}
	s.binSizes.Store(userID, binSize{s.now(), total})
	return total, nil
}

// storageUsed is how many bytes of the user's uploads lie in the folders that the limit counts for, and in the recycle bin.
func (s *Server) storageUsed(ctx context.Context, userID string) (used, bin int64, err error) {
	if used, err = s.uploadsUsed(ctx, userID); err == nil {
		bin, err = s.binUsed(ctx, userID)
	}
	return used + bin, bin, err
}

func (s *Server) uploadsUsed(ctx context.Context, userID string) (int64, error) {
	folders, err := s.deps.Store.UploadedBytes(ctx, userID)
	if err != nil {
		return 0, err
	}
	var used int64
	for _, f := range folders {
		if !s.limited(f.Root) {
			continue
		}
		used += f.Bytes
		for _, video := range f.Videos {
			if info, err := os.Lstat(filepath.Join(f.Root, filepath.FromSlash(video))); err == nil {
				used += info.Size()
			}
		}
	}
	return used, nil
}

// roomFor says whether a file of that size may be uploaded to the folder, and answers the request when it may not.
func (s *Server) roomFor(w http.ResponseWriter, r *http.Request, u access.User, root string, size int64) bool {
	if s.deps.Quotas == nil || !s.deps.Quotas.Limited(root) {
		return true
	}
	limit, err := s.storageLimit(r.Context(), u)
	if err == nil && limit == 0 {
		return true
	}
	var used int64
	if err == nil {
		used, _, err = s.storageUsed(r.Context(), u.ID)
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not check the storage")
		return false
	}
	if used+size <= limit {
		return true
	}
	// Kept, so that the user is told also when there is a little room left.
	if err := s.setMetaNumber(r.Context(), "storage_refused:"+u.ID, size); err != nil {
		log.Printf("storage: could not note a refused upload: %v", err)
	}
	writeError(w, http.StatusInsufficientStorage, storageFull)
	return false
}

// storage reads everything about the user's room, and what the user is to be told.
func (s *Server) storage(ctx context.Context, u access.User) (out storageJSON, err error) {
	at, err := s.metaNumber(ctx, "storage_warn_at:"+u.ID, defaultStorageWarn)
	if err != nil {
		return out, err
	}
	off, err := s.metaNumber(ctx, "storage_warn_off:"+u.ID, 0)
	if err != nil {
		return out, err
	}
	out = storageJSON{Warn: off == 0, WarnAt: int(at)}
	if out.Limit, err = s.storageLimit(ctx, u); err != nil {
		return out, err
	}
	if out.Used, out.Bin, err = s.storageUsed(ctx, u.ID); err != nil || out.Limit == 0 {
		return out, err
	}
	refused, err := s.metaNumber(ctx, "storage_refused:"+u.ID, 0)
	if err != nil {
		return out, err
	}
	if refused > 0 && out.Used+refused <= out.Limit {
		refused = 0
		if err := s.setMetaNumber(ctx, "storage_refused:"+u.ID, 0); err != nil {
			return out, err
		}
	}
	level := ""
	switch {
	case refused > 0 || out.Used >= out.Limit:
		level = "full"
	case out.Warn && float64(out.Used)*100 >= float64(out.Limit)*float64(out.WarnAt):
		level = "warning"
	}
	told, err := s.deps.Store.Meta(ctx, "storage_told:"+u.ID)
	if err != nil {
		return out, err
	}
	switch {
	case level == told || level == "warning" && told == "full":
		// Told already. When there is room again below the limit, being full is new the next time.
		if level != told {
			err = s.deps.Store.SetMeta(ctx, "storage_told:"+u.ID, level)
		}
	case level == "":
		err = s.deps.Store.SetMeta(ctx, "storage_told:"+u.ID, "")
	default:
		out.Notice = level
	}
	return out, err
}

func (s *Server) getStorage(w http.ResponseWriter, r *http.Request, u access.User) {
	if s.deps.Quotas != nil && u.Admin && s.quotaDue("all", allQuotasLifetime) {
		go func() {
			ctx, cancel := context.WithTimeout(context.WithoutCancel(r.Context()), 2*time.Minute)
			defer cancel()
			s.readQuotas(ctx, u)
		}()
	}
	out, err := s.storage(r.Context(), u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the storage")
		return
	}
	writeJSON(w, http.StatusOK, out)
}

// putStorage changes the choices of the user, or with told notes that the user has seen the notice.
func (s *Server) putStorage(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		Warn   *bool  `json:"warn"`
		WarnAt *int   `json:"warn_at"`
		Told   string `json:"told"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	if req.WarnAt != nil && (*req.WarnAt < 1 || *req.WarnAt > 99) || req.Told != "" && req.Told != "warning" && req.Told != "full" {
		writeError(w, http.StatusBadRequest, "warn_at must be 1 to 99, and told warning or full")
		return
	}
	ctx := r.Context()
	var err error
	if req.Warn != nil {
		off := int64(1)
		if *req.Warn {
			off = 0
		}
		err = s.setMetaNumber(ctx, "storage_warn_off:"+u.ID, off)
	}
	if err == nil && req.WarnAt != nil {
		err = s.setMetaNumber(ctx, "storage_warn_at:"+u.ID, int64(*req.WarnAt))
	}
	if err == nil && req.Told != "" {
		err = s.deps.Store.SetMeta(ctx, "storage_told:"+u.ID, req.Told)
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not be saved")
		return
	}
	out, err := s.storage(ctx, u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the storage")
		return
	}
	writeJSON(w, http.StatusOK, out)
}
