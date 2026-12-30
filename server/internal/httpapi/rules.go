package httpapi

// What an administrator has chosen for the shared albums, for each group and for each person, on top of what DSM says. A
// shared album is seen by the members of its group and by the guests whom a member has invited, and by nobody else: not
// by an administrator of the NAS either, who sees it after becoming a member of the group.

import (
	"context"
	"encoding/json"
	"net/http"
	"path"
	"slices"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/shares"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// The two rules that hold for everybody, kept as settings.
const (
	ownRulesKey     = "rules_own"     // what users may do in their own folders: everything, from the start
	invitedRulesKey = "rules_invited" // what somebody may do who has been invited to see an album: only see it
)

func (s *Server) savedRights(ctx context.Context, key string, unset store.TeamRights) (store.TeamRights, error) {
	text, err := s.deps.Store.Meta(ctx, key)
	if err != nil || text == "" {
		return unset, err
	}
	var out store.TeamRights
	err = json.Unmarshal([]byte(text), &out)
	return out, err
}

func (s *Server) ownRights(ctx context.Context) (store.TeamRights, error) {
	return s.savedRights(ctx, ownRulesKey, store.AllTeamRights)
}

func (s *Server) invitedRights(ctx context.Context) (store.TeamRights, error) {
	return s.savedRights(ctx, invitedRulesKey, store.TeamRights{CanRead: true})
}

// place is what somebody is to a shared album.
type place struct {
	store.TeamRights
	Admin  bool // may do everything in it
	Member bool
	Invite *shares.Share // how a guest came to see it
}

// invites are the working invitations of single users to see a folder.
func (s *Server) invites(ctx context.Context, userID, folderID string) (*shares.Share, error) {
	if s.deps.Shares == nil {
		return nil, nil
	}
	got, err := s.deps.Shares.ReceivedBy(ctx, userID, nil)
	if err != nil {
		return nil, err
	}
	for _, sh := range got {
		if sh.Kind != shares.KindUsers || sh.FolderID != folderID || sh.Ended(s.now()) != "" {
			continue
		}
		ok, err := s.deps.Shares.OwnerMayStillShare(ctx, sh)
		if err != nil {
			return nil, err
		}
		if ok {
			return &sh, nil
		}
	}
	return nil, nil
}

func (s *Server) teamRule(ctx context.Context, group, userID string, guest bool) (*store.TeamRule, error) {
	all, err := s.deps.Store.TeamRules(ctx)
	if err != nil {
		return nil, err
	}
	for _, r := range all {
		if r.Guest == guest && strings.EqualFold(r.Group, group) && strings.EqualFold(r.UserID, userID) {
			return &r, nil
		}
	}
	return nil, nil
}

// placeIn returns what the user is to the album and may do in it. For somebody who is neither a member nor a guest that
// is nothing.
func (s *Server) placeIn(ctx context.Context, u access.User, a store.TeamAlbum) (place, error) {
	if member(u, a.Group) {
		if u.Admin {
			return place{TeamRights: store.AllTeamRights, Admin: true, Member: true}, nil
		}
		rule, err := s.teamRule(ctx, a.Group, u.ID, false)
		switch {
		case err != nil:
			return place{}, err
		case rule == nil:
			return place{TeamRights: a.TeamRights, Member: true}, nil
		case rule.Admin:
			return place{TeamRights: store.AllTeamRights, Admin: true, Member: true}, nil
		}
		return place{TeamRights: rule.TeamRights, Member: true}, nil
	}
	sh, err := s.invites(ctx, u.ID, a.FolderID)
	if err != nil || sh == nil {
		return place{}, err
	}
	rights, err := s.invitedRights(ctx)
	if err != nil {
		return place{}, err
	}
	rule, err := s.teamRule(ctx, a.Group, u.ID, true)
	if err != nil {
		return place{}, err
	}
	if rule != nil {
		rights = rule.TeamRights
	}
	if !rights.CanRead {
		return place{}, nil
	}
	return place{TeamRights: rights, Invite: sh}, nil
}

// inviteShows says whether a share that names the user may be seen by the user, as the administrator has chosen.
func (s *Server) inviteShows(ctx context.Context, u access.User, sh shares.Share) (bool, error) {
	if sh.Kind != shares.KindUsers || sh.OwnerID == u.ID {
		return true, nil
	}
	if sh.FolderID != "" {
		a, err := s.teamAlbum(ctx, sh.FolderID)
		if err != nil {
			return false, err
		}
		if a != nil {
			p, err := s.placeIn(ctx, u, *a)
			return p.CanRead, err
		}
	}
	rights, err := s.invitedRights(ctx)
	return rights.CanRead, err
}

// isAdmin says whether the account is an administrator of the NAS.
func (s *Server) isAdmin(name string) bool {
	if s.deps.Directory == nil {
		return false
	}
	groups, err := s.deps.Directory.GroupsOf(name)
	return err == nil && slices.Contains(groups, "administrators")
}

// rightsIn returns what the administrator lets the user do in a folder, and whether it is a shared album.
func (s *Server) rightsIn(ctx context.Context, u access.User, folderID string) (place, bool, error) {
	a, err := s.teamAlbum(ctx, folderID)
	if err != nil {
		return place{}, false, err
	}
	if a != nil {
		p, err := s.placeIn(ctx, u, *a)
		return p, true, err
	}
	all := place{TeamRights: store.AllTeamRights}
	own, err := s.ownRights(ctx)
	if err != nil || own == store.AllTeamRights {
		return all, false, err
	}
	f, err := s.deps.Store.Folder(ctx, folderID)
	if err != nil {
		return place{}, false, err
	}
	if folderKind(f.RootPath) == "personal" {
		return place{TeamRights: own}, false, nil
	}
	return all, false, nil
}

// mayLinkIn says whether the user may make links to what is in the folder.
func (s *Server) mayLinkIn(ctx context.Context, u access.User, folderID string) (bool, error) {
	p, _, err := s.rightsIn(ctx, u, folderID)
	return p.CanLink, err
}

// ruled narrows what DSM says by what the administrator has chosen, and lets guests in where they were given more than
// to see. (A guest who may only see an album sees it among the shared items, through the invitation itself.)
type ruled struct {
	inner access.Provider
	s     *Server
}

// Rights implements access.Provider.
func (p ruled) Rights(ctx context.Context, u access.User, f access.FolderID) (access.Rights, error) {
	if p.s.deps.Store == nil {
		return p.inner.Rights(ctx, u, f)
	}
	chosen, team, err := p.s.rightsIn(ctx, u, string(f))
	if err != nil {
		return access.Rights{}, err
	}
	if team && !chosen.Member {
		if chosen.Invite == nil || (!chosen.CanUpload && !chosen.CanEdit && !chosen.CanMkdir) {
			return access.Rights{}, nil
		}
		// Never the right to delete, nor to invite others.
		return access.Rights{Read: true, Upload: chosen.CanUpload}, nil
	}
	r, err := p.inner.Rights(ctx, u, f)
	if err != nil || !r.Read || !chosen.CanRead {
		return access.Rights{}, err
	}
	r.Upload = r.Upload && chosen.CanUpload
	if team {
		// Every member may invite somebody to see the album; links have a right of their own.
		r.Share = true
		if p.s.deps.Shares != nil {
			if r.Share, err = p.s.deps.Shares.MayShare(ctx, string(f), u.ID, u.Groups, true); err != nil {
				return access.Rights{}, err
			}
		}
	}
	return r, nil
}

// Denied implements access.PathProvider. DSM knows nothing of a guest, who sees what the one who invited sees.
func (p ruled) Denied(ctx context.Context, u access.User, f access.FolderID, paths []string, dirs bool) ([]string, error) {
	if len(paths) == 0 || p.s.deps.Store == nil {
		return access.Denied(ctx, p.inner, u, f, paths, dirs)
	}
	chosen, team, err := p.s.rightsIn(ctx, u, string(f))
	if err != nil {
		return nil, err
	}
	if !team || chosen.Member {
		return access.Denied(ctx, p.inner, u, f, paths, dirs)
	}
	if chosen.Invite == nil {
		return paths, nil
	}
	seen, _, err := p.s.deps.Shares.Dirs(ctx, chosen.Invite.ID, string(f))
	if err != nil {
		return nil, err
	}
	var out []string
	for _, x := range paths {
		dir := x
		if !dirs {
			dir = path.Dir(x)
		}
		if dir != "." && dir != "" && !slices.Contains(seen, dir) {
			out = append(out, x)
		}
	}
	return out, nil
}

type rulesJSON struct {
	Own     store.TeamRights `json:"own"`
	Invited store.TeamRights `json:"invited"`
}

func (s *Server) getRules(w http.ResponseWriter, r *http.Request, _ access.User) {
	own, err := s.ownRights(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the settings")
		return
	}
	invited, err := s.invitedRights(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the settings")
		return
	}
	writeJSON(w, http.StatusOK, rulesJSON{own, invited})
}

func (s *Server) putRules(w http.ResponseWriter, r *http.Request, _ access.User) {
	var req struct {
		Own     *store.TeamRights `json:"own"`
		Invited *store.TeamRights `json:"invited"`
	}
	if !decodeShareJSON(w, r, &req) {
		return
	}
	for key, rights := range map[string]*store.TeamRights{ownRulesKey: req.Own, invitedRulesKey: req.Invited} {
		if rights == nil {
			continue
		}
		text, err := json.Marshal(rights)
		if err == nil {
			err = s.deps.Store.SetMeta(r.Context(), key, string(text))
		}
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not save")
			return
		}
	}
	w.WriteHeader(http.StatusNoContent)
}

type teamPersonJSON struct {
	User string `json:"user"`
	store.TeamRights
	Admin bool `json:"admin"`
	// By names the one who has invited a guest.
	By string `json:"by,omitempty"`
}

// teamPeople lists the rules of single members of the album, and its guests.
func (s *Server) teamPeople(ctx context.Context, a store.TeamAlbum) (rules, guests []teamPersonJSON, err error) {
	rules, guests = []teamPersonJSON{}, []teamPersonJSON{}
	all, err := s.deps.Store.TeamRules(ctx)
	if err != nil {
		return nil, nil, err
	}
	theirs := map[string]store.TeamRights{}
	for _, r := range all {
		switch {
		case !strings.EqualFold(r.Group, a.Group):
		case r.Guest:
			theirs[r.UserID] = r.TeamRights
		default:
			rules = append(rules, teamPersonJSON{User: r.UserID, TeamRights: r.TeamRights, Admin: r.Admin})
		}
	}
	if s.deps.Shares == nil {
		return rules, guests, nil
	}
	unset, err := s.invitedRights(ctx)
	if err != nil {
		return nil, nil, err
	}
	found, err := s.deps.Shares.OfFolder(ctx, a.FolderID)
	if err != nil {
		return nil, nil, err
	}
	for _, sh := range found {
		if sh.Kind != shares.KindUsers || sh.Ended(s.now()) != "" {
			continue
		}
		for _, name := range sh.Users {
			if slices.ContainsFunc(guests, func(g teamPersonJSON) bool { return g.User == name }) {
				continue
			}
			rights, ok := theirs[name]
			if !ok {
				rights = unset
			}
			guests = append(guests, teamPersonJSON{User: name, TeamRights: rights, By: sh.OwnerName})
		}
	}
	return rules, guests, nil
}

// teamAdminRule saves what one person may do in a shared album.
func (s *Server) teamAdminRule(w http.ResponseWriter, r *http.Request, _ access.User) {
	var req struct {
		Group string `json:"group"`
		User  string `json:"user"`
		Guest bool   `json:"guest"`
		store.TeamRights
		Admin bool `json:"admin"`
	}
	if !decodeShareJSON(w, r, &req) {
		return
	}
	all, err := s.deps.Store.TeamAlbums(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the shared albums")
		return
	}
	at := slices.IndexFunc(all, func(a store.TeamAlbum) bool { return strings.EqualFold(a.Group, req.Group) })
	if at < 0 || !validName(req.User) || (req.Guest && req.Admin) {
		writeError(w, http.StatusBadRequest, "there is no such shared album")
		return
	}
	rule := store.TeamRule{Group: all[at].Group, UserID: strings.ToLower(req.User), Guest: req.Guest, TeamRights: req.TeamRights, Admin: req.Admin}
	if rule.Admin {
		rule.TeamRights = store.AllTeamRights
	}
	if err := s.deps.Store.SaveTeamRule(r.Context(), rule); err != nil {
		writeError(w, http.StatusInternalServerError, "could not save")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// followGroup gives the members who have a choice of their own, except the administrators of the album, what has been
// changed for the whole group.
func (s *Server) followGroup(ctx context.Context, old, now store.TeamAlbum) error {
	all, err := s.deps.Store.TeamRules(ctx)
	if err != nil {
		return err
	}
	for _, r := range all {
		if r.Guest || r.Admin || !strings.EqualFold(r.Group, now.Group) {
			continue
		}
		was := r.TeamRights
		for _, c := range []struct {
			mine      *bool
			from, too bool
		}{
			{&r.CanRead, old.CanRead, now.CanRead}, {&r.CanUpload, old.CanUpload, now.CanUpload}, {&r.CanEdit, old.CanEdit, now.CanEdit},
			{&r.CanMkdir, old.CanMkdir, now.CanMkdir}, {&r.CanLink, old.CanLink, now.CanLink},
		} {
			if c.from != c.too {
				*c.mine = c.too
			}
		}
		if r.TeamRights != was {
			if err := s.deps.Store.SaveTeamRule(ctx, r); err != nil {
				return err
			}
		}
	}
	return nil
}
