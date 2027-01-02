package httpapi

// The log that an administrator reads in the window at /photopack/permissions. Every request that changes something and
// goes well becomes a line, whoever sent it: logged stands around all handlers, so that a new one cannot be forgotten.

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"log"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/shares"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// maxLogged is how much of a request and of its answer is looked at for the log.
const maxLogged = 1 << 17

// change is a request that has gone well, as the log sees it.
type change struct {
	s     *Server
	r     *http.Request
	req   map[string]any // the JSON that was sent
	res   map[string]any // the JSON that was answered
	where string         // the name of the folder it was about, found before it was carried out
	share shares.Share   // the share it was about, as it was before
}

func (c *change) text(name string) string {
	v, _ := c.req[name].(string)
	return v
}

func (c *change) list(name string) string {
	var out []string
	values, _ := c.req[name].([]any)
	for _, v := range values {
		if t, ok := v.(string); ok {
			out = append(out, t)
		}
	}
	return strings.Join(out, ", ")
}

// count reads a number of the answer.
func (c *change) count(name string) int {
	n, _ := c.res[name].(float64)
	return int(n)
}

// said is an event without anything to put in; with the folder, when it was about one, as {0}.
func said(event string) func(*change) store.Activity {
	return func(*change) store.Activity { return store.Activity{Event: event} }
}

func inFolder(event string) func(*change) store.Activity {
	return func(c *change) store.Activity { return store.Activity{Event: event, Args: []string{c.where}} }
}

func named(event, field string) func(*change) store.Activity {
	return func(c *change) store.Activity { return store.Activity{Event: event, Args: []string{c.text(field)}} }
}

// counted is an event about a number of photos in a folder; nothing is said when none was changed.
func counted(event, field string) func(*change) store.Activity {
	return func(c *change) store.Activity {
		n := c.count(field)
		if n == 0 {
			return store.Activity{}
		}
		return store.Activity{Event: event, Args: []string{c.where}, Count: n}
	}
}

func one(event string) func(*change) store.Activity {
	return func(c *change) store.Activity {
		return store.Activity{Event: event, Args: []string{c.where}, Count: 1}
	}
}

// unlogged are the requests that change nothing that anybody would look for: questions, and what a program does by itself.
var unlogged = map[string]bool{
	"PUT /api/v1/notifications/device":        true,
	"DELETE /api/v1/notifications/device":     true,
	"POST /api/v1/web/passkey/challenge":      true,
	"POST /api/v1/web/passkey/verify":         true,
	"POST /api/v1/rename/preview":             true,
	"POST /api/v1/folders/{id}/uploads/check": true,
}

const facesChanged = "Changed who is in the photos"

// events says what each request is called in the log. One that is missing here is logged with its address.
var events = map[string]func(*change) store.Activity{
	"POST /api/v1/albums": func(c *change) store.Activity {
		return store.Activity{Event: "Made the folder {0} in {1}", Args: []string{c.text("name"), c.where}}
	},
	"POST /api/v1/albums/delete": func(c *change) store.Activity {
		return store.Activity{Event: "Deleted the folder {0} in {1}", Args: []string{c.text("path"), c.where}}
	},
	"POST /api/v1/albums/move": func(c *change) store.Activity {
		n := c.count("moved")
		if n == 0 {
			return store.Activity{}
		}
		return store.Activity{Event: "Moved a photo to {0} in {1}|Moved {n} photos to {0} in {1}", Args: []string{c.text("path"), c.where}, Count: n}
	},
	"POST /api/v1/photos/rename":         counted("Renamed a photo in {0}|Renamed {n} photos in {0}", "renamed"),
	"POST /api/v1/photos/{id}/name":      one("Renamed a photo in {0}|Renamed {n} photos in {0}"),
	"POST /api/v1/photos/{id}/caption":   one("Changed the caption of a photo in {0}|Changed the caption of {n} photos in {0}"),
	"POST /api/v1/photos/{id}/edit":      one("Edited a photo in {0}|Edited {n} photos in {0}"),
	"POST /api/v1/photos/{id}/people":    said(facesChanged),
	"POST /api/v1/photos/delete":         counted("Deleted a photo in {0}|Deleted {n} photos in {0}", "deleted"),
	"POST /api/v1/photos/favorite":       counted("Changed a favorite in {0}|Changed {n} favorites in {0}", "changed"),
	"POST /api/v1/photos/duplicate":      counted("Copied a photo in {0}|Copied {n} photos in {0}", "changed"),
	"POST /api/v1/photos/date":           counted("Changed the date of a photo in {0}|Changed the date of {n} photos in {0}", "changed"),
	"POST /api/v1/duplicates/resolve":    counted("Deleted a duplicate in {0}|Deleted {n} duplicates in {0}", "deleted"),
	"POST /api/v1/duplicates/ignore":     said("Changed which photos are duplicates"),
	"POST /api/v1/duplicates/unignore":   said("Changed which photos are duplicates"),
	"PUT /api/v1/folders/{id}/files":     one("Uploaded a photo to {0}|Uploaded {n} photos to {0}"),
	"POST /api/v1/recycle/restore":       counted("Restored a photo from the recycle bin|Restored {n} photos from the recycle bin", "restored"),
	"POST /api/v1/recycle/purge":         counted("Deleted a photo in the recycle bin for good|Deleted {n} photos in the recycle bin for good", "purged"),
	"PUT /api/v1/recycle/rules":          said("Changed the rules of the recycle bin"),
	"POST /api/v1/geotags":               counted("Changed the place of a photo in {0}|Changed the place of {n} photos in {0}", "changed"),
	"POST /api/v1/geotags/{id}/undo":     said("Undid a change of places"),
	"POST /api/v1/myplaces":              named("Made the place {0}", "name"),
	"PUT /api/v1/notifications":          said("Changed own notifications"),
	"PUT /api/v1/notifications/settings": said("Changed own notifications"),
	"PUT /api/v1/me/setup":               said("Finished the setup"),
	"PUT /api/v1/view":                   said("Changed what is shown"),
	"POST /api/v1/myfolder":              said("Made an own folder"),
	"PUT /api/v1/security":               said("Changed the trusted devices"),
	"PUT /api/v1/security/devices/{id}":  said("Changed the trusted devices"),
	"PUT /api/v1/storage":                said("Changed the warning about storage"),
	"PUT /api/v1/log":                    said("Changed what is kept in the own log"),
	"DELETE /api/v1/log":                 said("Cleared the own log"),
	"POST /api/v1/web/passkey/register":  said("Added a passkey"),
	"DELETE /api/v1/web/passkey":         said("Removed the passkey"),

	"POST /api/v1/tags": func(c *change) store.Activity {
		n := c.count("tagged")
		if n == 0 {
			return store.Activity{}
		}
		return store.Activity{Event: "Added {0} to a photo|Added {0} to {n} photos", Args: []string{c.list("tags")}, Count: n}
	},
	"POST /api/v1/tags/remove": func(c *change) store.Activity {
		if c.count("tagged") == 0 {
			return store.Activity{}
		}
		return store.Activity{Event: "Removed {0} from a photo|Removed {0} from {n} photos", Args: []string{c.list("tags")}, Count: c.count("tagged")}
	},
	"POST /api/v1/tags/icon": named("Changed the icon of the tag {0}", "name"),
	"POST /api/v1/admin/tags/new": named("Made the tag {0}", "name"),
	"POST /api/v1/admin/tags/change": func(c *change) store.Activity {
		a := store.Activity{Event: "Deleted the tags {0} everywhere", Args: []string{c.list("from")}}
		if to := c.text("to"); to != "" {
			a = store.Activity{Event: "Changed the tags {0} to {1}", Args: []string{c.list("from"), to}}
			if c.list("from") == to {
				a = store.Activity{Event: "Changed the tag {0}", Args: []string{to}}
			}
		}
		if id, _ := c.res["run_id"].(string); id != "" {
			a.Undo = "admin/tags/runs/" + id + "/undo"
		}
		return a
	},
	"POST /api/v1/admin/tags/runs/{id}/undo": func(c *change) store.Activity {
		c.undone("admin/tags/runs/")
		return store.Activity{Event: "Undid a change of tags"}
	},
	"POST /api/v1/rename/apply": func(c *change) store.Activity {
		a := store.Activity{Event: "Set how new files are named in {0}", Args: []string{c.where}}
		if id, _ := c.res["run_id"].(string); id != "" {
			a.Event, a.Undo = "Renamed all files in {0}", "rename/runs/"+id+"/undo"
		}
		return a
	},
	"POST /api/v1/rename/runs/{id}/undo": func(c *change) store.Activity {
		c.undone("rename/runs/")
		return store.Activity{Event: "Undid the renaming of files"}
	},
	"DELETE /api/v1/rename/rules/{id}": inFolder("Stopped naming new files in {0}"),
	"PUT /api/v1/admin/rename":         said("Changed who may rename files"),

	"POST /api/v1/people/{id}/name":                     named("Named the person {0}", "name"),
	"PUT /api/v1/people/{id}/dates":                     said("Changed the dates of a person"),
	"POST /api/v1/people/{id}/merge":                    said(facesChanged),
	"POST /api/v1/people/{id}/unlink":                   said(facesChanged),
	"POST /api/v1/people/who/name":                      said(facesChanged),
	"POST /api/v1/people/{id}/reject":                   said(facesChanged),
	"POST /api/v1/people/{id}/skip":                     said(facesChanged),
	"POST /api/v1/people/{id}/ignore":                   said(facesChanged),
	"POST /api/v1/people/{id}/not-a-person":             said(facesChanged),
	"POST /api/v1/faces/{id}/answer":                    said(facesChanged),
	"DELETE /api/v1/faces/{id}/answer":                  said(facesChanged),
	"POST /api/v1/faces/{id}/unassign":                  said(facesChanged),
	"POST /api/v1/faces/{id}/ignore":                    said(facesChanged),
	"DELETE /api/v1/people/choices":                     said(facesChanged),
	"DELETE /api/v1/people/{id}/choices":                said(facesChanged),
	"PUT /api/v1/people/preferences":                    said("Changed how people are shown"),
	"POST /api/v1/people-groups":                        named("Made the group of people {0}", "name"),
	"POST /api/v1/people-groups/{id}/name":              named("Renamed a group of people to {0}", "name"),
	"DELETE /api/v1/people-groups/{id}":                 said("Deleted a group of people"),
	"PUT /api/v1/people-groups/{id}/people/{person}":    said("Changed a group of people"),
	"DELETE /api/v1/people-groups/{id}/people/{person}": said("Changed a group of people"),
	"PUT /api/v1/admin/people":                          said("Changed the face recognition"),
	"DELETE /api/v1/admin/people/data":                  said("Deleted all faces"),

	"POST /api/v1/shares": func(c *change) store.Activity {
		title, _ := c.res["title"].(string)
		if c.where != "" && c.text("folder_id") != "" {
			title = c.where
		}
		switch c.text("kind") {
		case "users":
			return store.Activity{Event: "Invited {0} to see {1}", Args: []string{c.list("user_ids"), title}}
		case "group":
			return store.Activity{Event: "Shared {1} with {0}", Args: []string{c.text("group"), title}}
		}
		return store.Activity{Event: "Made a link to {0}", Args: []string{title}}
	},
	"PATCH /api/v1/shares/{id}": func(c *change) store.Activity {
		return store.Activity{Event: "Changed the sharing of {0}", Args: []string{c.share.Title}}
	},
	"DELETE /api/v1/shares/{id}": func(c *change) store.Activity {
		return store.Activity{Event: "Stopped sharing {0}", Args: []string{c.share.Title}}
	},
	"PUT /api/v1/admin/sharing":              said("Changed the address of links"),
	"PUT /api/v1/admin/sharing/folders/{id}": inFolder("Changed who may share in {0}"),

	"POST /api/v1/team/share": func(c *change) store.Activity {
		n := c.count("changed")
		if n == 0 {
			return store.Activity{}
		}
		return store.Activity{Event: "Shared a photo in {0}|Shared {n} photos in {0}", Args: []string{c.where}, Count: n}
	},
	"POST /api/v1/team/revoke": counted("Took a shared photo back|Took {n} shared photos back", "changed"),
	"PUT /api/v1/team/auto":    said("Changed the automatic sharing"),
	"POST /api/v1/team/folders": func(c *change) store.Activity {
		return store.Activity{Event: "Made the folder {0} in {1}", Args: []string{c.text("path"), c.where}}
	},
	// The name itself is only the user's own, so it does not stand in the log.
	"PUT /api/v1/team/name":         said("Renamed a folder"),
	"PUT /api/v1/folders/{id}/name": said("Renamed a folder"),
	"PUT /api/v1/admin/team":        named("Changed access for the group {0}", "group"),
	"PUT /api/v1/admin/team/rule": func(c *change) store.Activity {
		return store.Activity{Event: "Changed access for {0} in {1}", Args: []string{c.text("user"), c.text("group")}}
	},
	"DELETE /api/v1/admin/team": func(c *change) store.Activity {
		return store.Activity{Event: "Removed the shared album {0}", Args: []string{c.r.URL.Query().Get("group")}}
	},
	"PUT /api/v1/admin/rules":        said("Changed access for everyone"),
	"PUT /api/v1/admin/permissions":  named("Changed the permissions of {0}", "id"),
	"PUT /api/v1/admin/invite":       said("Turned invitations to test on or off"),
	"POST /api/v1/admin/invite":      named("Invited {0} to test the app", "id"),
	"PUT /api/v1/admin/invite/texts": said("Changed the text of the test mails"),
	"PUT /api/v1/admin/app/android":  said("Uploaded the Android app"),
	"PUT /api/v1/admin/mail":         said("Changed the mail server"),
	"POST /api/v1/admin/mail/test": func(c *change) store.Activity {
		if ok, _ := c.res["ok"].(bool); !ok {
			return store.Activity{Event: "A test mail could not be sent"}
		}
		to, _ := c.res["to"].(string)
		return store.Activity{Event: "Sent a test mail to {0}", Args: []string{to}}
	},
	"POST /api/v1/folders":           named("Added the folder {0}", "name"),
	"POST /api/v1/folders/{id}/scan": inFolder("Read the folder {0} again"),

	"POST /api/v1/log/deletions/{id}/undo": counted("Restored a photo from the recycle bin|Restored {n} photos from the recycle bin", "restored"),
}

// undone notes that what the request names has been undone.
func (c *change) undone(below string) {
	if err := c.s.deps.Store.EndUndo(c.r.Context(), below+c.r.PathValue("id")+"/undo"); err != nil {
		log.Printf("log: %v", err)
	}
}

// folderOf finds the name of the folder that a request is about, from what it names. It is asked before the request is
// carried out: a photo that has been deleted is in no folder.
func (c *change) folderOf(ctx context.Context) string {
	st := c.s.deps.Store
	id := c.text("folder_id")
	if id == "" && strings.Contains(c.r.Pattern, "/folders/{id}") || strings.Contains(c.r.Pattern, "/rename/rules/{id}") {
		id = c.r.PathValue("id")
	}
	all, err := st.TeamAlbums(ctx)
	if err != nil {
		return ""
	}
	if group := c.text("group"); group != "" {
		for _, a := range all {
			if strings.EqualFold(a.Group, group) {
				return a.Name
			}
		}
	}
	if id == "" {
		photo := c.text("photo_id")
		if strings.Contains(c.r.Pattern, "/photos/{id}") {
			photo = c.r.PathValue("id")
		}
		if ids, _ := c.req["photo_ids"].([]any); photo == "" && len(ids) > 0 {
			photo, _ = ids[0].(string)
		}
		for _, field := range []string{"items", "groups"} {
			list, _ := c.req[field].([]any)
			if len(list) == 0 {
				continue
			}
			first, _ := list[0].(map[string]any)
			if v, ok := first["photo_id"].(string); ok {
				photo = v
			}
			if v, ok := first["folder_id"].(string); ok {
				id = v
			}
			if v, _ := first["delete"].([]any); len(v) > 0 {
				photo, _ = v[0].(string)
			}
		}
		if photo != "" {
			if p, err := st.PhotoByID(ctx, photo); err == nil {
				id = p.FolderID
			}
		}
	}
	for _, a := range all {
		if a.FolderID == id {
			return a.Name
		}
	}
	f, err := st.Folder(ctx, id)
	if err != nil {
		return ""
	}
	return f.Name
}

// listener keeps the status and the beginning of an answer.
type listener struct {
	http.ResponseWriter
	status int
	body   bytes.Buffer
}

func (l *listener) WriteHeader(status int) {
	if l.status == 0 {
		l.status = status
	}
	l.ResponseWriter.WriteHeader(status)
}

func (l *listener) Write(p []byte) (int, error) {
	if l.status == 0 {
		l.status = http.StatusOK
	}
	if room := maxLogged - l.body.Len(); room > 0 {
		l.body.Write(p[:min(room, len(p))])
	}
	return l.ResponseWriter.Write(p)
}

// Unwrap lets http.ResponseController reach what is below.
func (l *listener) Unwrap() http.ResponseWriter { return l.ResponseWriter }

type joined struct {
	io.Reader
	io.Closer
}

// logged writes a line for a request that changes something, when it has gone well.
func (s *Server) logged(h userHandler) userHandler {
	return func(w http.ResponseWriter, r *http.Request, u access.User) {
		if r.Method == http.MethodGet || r.Method == http.MethodHead || unlogged[r.Pattern] {
			h(w, r, u)
			return
		}
		c := &change{s: s, r: r}
		if !strings.HasSuffix(r.Pattern, "/files") && !strings.HasSuffix(r.Pattern, "/android") {
			// The files themselves are left alone; everything else is JSON.
			start, _ := io.ReadAll(io.LimitReader(r.Body, maxLogged))
			_ = json.Unmarshal(start, &c.req)
			r.Body = joined{io.MultiReader(bytes.NewReader(start), r.Body), r.Body}
		}
		c.where = c.folderOf(r.Context())
		if s.deps.Shares != nil && strings.Contains(r.Pattern, "/shares/{id}") {
			c.share, _ = s.deps.Shares.Get(r.Context(), r.PathValue("id"))
		}
		l := &listener{ResponseWriter: w}
		h(l, r, u)
		if l.status >= 300 {
			return
		}
		_ = json.Unmarshal(l.body.Bytes(), &c.res)
		a := store.Activity{Event: "{0}", Args: []string{r.Method + " " + r.URL.Path}}
		if of := events[r.Pattern]; of != nil {
			a = of(c)
		}
		s.note(r.Context(), u.Name, a)
	}
}

// note writes a line in the log. The log never makes what it tells of fail.
func (s *Server) note(ctx context.Context, user string, a store.Activity) {
	if a.Event == "" || s.deps.Store == nil {
		return
	}
	a.At, a.User = s.now(), user
	for i, v := range a.Args {
		a.Args[i] = clip(v)
	}
	if err := s.deps.Store.AddActivity(context.WithoutCancel(ctx), a); err != nil {
		log.Printf("log: %v", err)
	}
}

type activityJSON struct {
	ID    int64    `json:"id"`
	At    string   `json:"at"`
	User  string   `json:"user"`
	Event string   `json:"event"`
	Args  []string `json:"args"`
	Count int      `json:"count,omitempty"`
	Undo  string   `json:"undo,omitempty"`
}

// activityPage is how many lines one answer has.
const activityPage = 200

func (s *Server) activityList(w http.ResponseWriter, r *http.Request, _ access.User) {
	before := int64(0)
	if v := r.URL.Query().Get("before"); v != "" {
		n, err := strconv.ParseInt(v, 10, 64)
		if err != nil || n < 1 {
			writeError(w, http.StatusBadRequest, "before must be the id of a line")
			return
		}
		before = n
	}
	list, err := s.deps.Store.Activities(r.Context(), before, activityPage)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the log")
		return
	}
	out := []activityJSON{}
	for _, a := range list {
		out = append(out, activityJSON{a.ID, a.At.Format(time.RFC3339), a.User, a.Event, a.Args, a.Count, a.Undo})
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": out, "more": len(list) == activityPage})
}

// noteLink tells of a visitor who has opened a link, or fetched files through it.
func (s *Server) noteLink(ctx context.Context, sh shares.Share, event string) {
	s.note(ctx, sh.OwnerName, store.Activity{Event: event, Args: []string{sh.Title}, Count: 1})
}
