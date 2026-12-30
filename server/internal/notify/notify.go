// Package notify tells users on their phones and in their browsers that there are new photos or videos in a folder they
// have chosen.
package notify

import (
	"context"
	"errors"
	"log"
	"path"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// ErrGone is returned by a Sender when the device no longer takes messages, so that it is forgotten.
var ErrGone = errors.New("the device is gone")

// Message is what is shown on the device. A tap on it opens the folder.
type Message struct {
	Title    string `json:"title"`
	Body     string `json:"body"`
	FolderID string `json:"folder_id"`
	Path     string `json:"path"`
}

// Sender sends messages to one kind of device.
type Sender interface {
	Send(ctx context.Context, d store.NotifyDevice, m Message) error
}

// The messages are held back until nothing more has come for a while, so that many photos make one message.
const (
	quiet   = time.Minute
	longest = 5 * time.Minute
)

type target struct{ user, folder, path string }

type waiting struct {
	ids   map[string]bool
	first time.Time
	timer *time.Timer
}

// Notifier collects new items and sends the messages.
type Notifier struct {
	ctx     context.Context
	store   *store.Store
	senders map[string]Sender // by the kind of device

	mu      sync.Mutex
	pending map[target]*waiting
	seen    map[string]time.Time // user and photo that have been counted, so that an upload and a reading count it once
}

// New makes a notifier. A kind of device without a sender gets nothing.
func New(ctx context.Context, st *store.Store, senders map[string]Sender) *Notifier {
	return &Notifier{ctx: ctx, store: st, senders: senders, pending: map[target]*waiting{}, seen: map[string]time.Time{}}
}

// Added tells of new items in a folder. An item that a user uploaded is not told to that user.
func (n *Notifier) Added(folderID string, added []store.Photo) {
	if len(added) == 0 {
		return
	}
	choices, err := n.store.NotifyFolders(n.ctx, "")
	if err != nil {
		log.Printf("notify: the choices could not be read: %v", err)
		return
	}
	for _, p := range added {
		dir := path.Dir(p.RelPath)
		if dir == "." {
			dir = ""
		}
		// For each user the topmost chosen folder that the item lies in: the choices of a user are sorted by path.
		done := map[string]bool{}
		for _, c := range choices {
			if c.FolderID != folderID || done[c.UserID] || !inside(dir, c.Path) {
				continue
			}
			done[c.UserID] = true
			if own, err := n.store.UploadedBy(n.ctx, p.ID, c.UserID); err != nil || own {
				continue
			}
			if dir != "" {
				if hidden, err := n.store.NotifyHidden(n.ctx, c.UserID, folderID, dir); err != nil || hidden {
					continue
				}
			}
			n.add(target{c.UserID, folderID, c.Path}, p.ID)
		}
	}
}

// Shared tells a user of something that another has just shared with them: from is who, title is what.
func (n *Notifier) Shared(userID, from, title string) {
	settings, err := n.store.NotifySettingsOf(n.ctx, userID)
	if err != nil {
		log.Printf("notify: the settings could not be read: %v", err)
		return
	}
	n.deliver(settings, store.NotifyShared, func(string) Message { return Message{Title: from, Body: title} })
}

// inside says whether the folder dir is the chosen one or lies below it.
func inside(dir, chosen string) bool {
	return chosen == "" || dir == chosen || strings.HasPrefix(dir, chosen+"/")
}

func (n *Notifier) add(t target, photoID string) {
	n.mu.Lock()
	defer n.mu.Unlock()
	now := time.Now()
	key := t.user + "\x00" + photoID
	if at, ok := n.seen[key]; ok && now.Sub(at) < time.Hour {
		return
	}
	for k, at := range n.seen {
		if now.Sub(at) >= time.Hour {
			delete(n.seen, k)
		}
	}
	n.seen[key] = now
	w := n.pending[t]
	if w == nil {
		w = &waiting{ids: map[string]bool{}, first: now}
		w.timer = time.AfterFunc(quiet, func() { n.flush(t) })
		n.pending[t] = w
	} else if now.Sub(w.first) < longest-quiet {
		w.timer.Reset(quiet)
	}
	w.ids[photoID] = true
}

func (n *Notifier) flush(t target) {
	n.mu.Lock()
	w := n.pending[t]
	delete(n.pending, t)
	n.mu.Unlock()
	if w == nil || n.ctx.Err() != nil {
		return
	}
	settings, err := n.store.NotifySettingsOf(n.ctx, t.user)
	if err != nil {
		log.Printf("notify: the settings could not be read: %v", err)
		return
	}
	if settings.FolderDays > 0 {
		for id := range w.ids {
			if err := n.store.QueueNotice(n.ctx, t.user, store.NoticeWaiting{FolderID: t.folder, Path: t.path, PhotoID: id}); err != nil {
				log.Printf("notify: a new item could not be kept: %v", err)
				return
			}
		}
		return
	}
	n.folderMessage(settings, t, len(w.ids))
}

func (n *Notifier) folderMessage(settings store.NotifySettings, t target, count int) {
	title := ""
	if t.path == "" {
		f, err := n.store.Folder(n.ctx, t.folder)
		if err != nil {
			return
		}
		title = f.Name
		if names, err := n.store.FolderNames(n.ctx, t.user); err == nil && names[t.folder] != "" {
			title = names[t.folder]
		}
	}
	n.deliver(settings, store.NotifyFolders, func(lang string) Message {
		name := title
		if name == "" {
			name = folderTitle(lang, t.path)
		}
		return Message{Title: name, Body: body(lang, count), FolderID: t.folder, Path: t.path}
	})
}

// The months of the languages of the app.
var months = map[string][12]string{
	"da": {"Januar", "Februar", "Marts", "April", "Maj", "Juni", "Juli", "August", "September", "Oktober", "November", "December"},
	"en": {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"},
	"fr": {"Janvier", "Février", "Mars", "Avril", "Mai", "Juin", "Juillet", "Août", "Septembre", "Octobre", "Novembre", "Décembre"},
	"es": {"Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre"},
	"de": {"Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember"},
}

// folderTitle is what the app calls a folder: a folder "01" to "12" in a year, or right in the attached folder, goes by
// the month's name.
func folderTitle(lang, p string) string {
	name, parent := path.Base(p), path.Dir(p)
	month, err := strconv.Atoi(name)
	if len(name) != 2 || err != nil || month < 1 || month > 12 {
		return name
	}
	if parent != "." {
		year := path.Base(parent)
		if _, err := strconv.ParseUint(year, 10, 16); len(year) != 4 || err != nil {
			return name
		}
	}
	names, ok := months[lang]
	if !ok {
		names = months["en"]
	}
	return names[month-1]
}

// deliver sends a message to the devices of a user and by mail, as the user has chosen for that kind of message.
func (n *Notifier) deliver(settings store.NotifySettings, kind string, message func(lang string) Message) {
	choices, err := n.store.NotifyChoicesOf(n.ctx, settings)
	if err != nil {
		log.Printf("notify: the choices could not be read: %v", err)
		return
	}
	var devices []store.NotifyDevice
	if choices.Push[kind] {
		if devices, err = n.store.NotifyDevices(n.ctx, settings.UserID); err != nil {
			log.Printf("notify: the devices could not be read: %v", err)
		}
	}
	for _, d := range devices {
		sender := n.senders[d.Kind]
		if sender == nil {
			continue
		}
		ctx, cancel := context.WithTimeout(n.ctx, 30*time.Second)
		err := sender.Send(ctx, d, message(d.Lang))
		cancel()
		switch {
		case errors.Is(err, ErrGone):
			_ = n.store.DeleteNotifyDevice(n.ctx, "", d.Token)
		case err != nil:
			log.Printf("notify: a message to a device of kind %s could not be sent: %v", d.Kind, err)
		}
	}
	if !choices.Mail[kind] || settings.Address == "" {
		return
	}
	setup, err := n.store.MailSetupOf(n.ctx)
	if err != nil || !setup.OK {
		return
	}
	m := message(settings.Lang)
	if err := SendMail(n.ctx, setup, settings.Address, "PhotoPack: "+m.Title, m.Title+": "+m.Body); err != nil {
		log.Printf("notify: a mail could not be sent: %v", err)
		if errors.Is(err, ErrMailServer) {
			// Hidden from the users until the administrator has sent a test mail again.
			_ = n.store.SetMailOK(n.ctx, false)
		}
	}
}

// Run sends what waits for its day, now and then until the server stops.
func (n *Notifier) Run(every time.Duration) {
	ticker := time.NewTicker(every)
	defer ticker.Stop()
	for {
		select {
		case <-n.ctx.Done():
			return
		case now := <-ticker.C:
			n.Tick(now)
		}
	}
}

const day = 24 * 60 * 60

// Tick sends the collected messages about folders, and those about photos that are not shared, whose time has come.
func (n *Notifier) Tick(now time.Time) {
	users, err := n.store.QueuedUsers(n.ctx)
	if err != nil {
		log.Printf("notify: what waits could not be read: %v", err)
	}
	for _, user := range users {
		if err := n.sendQueued(user, now.Unix()); err != nil {
			log.Printf("notify: what waits could not be sent: %v", err)
		}
	}
	users, err = n.store.UnsharedUsers(n.ctx)
	if err != nil {
		log.Printf("notify: the users could not be read: %v", err)
	}
	for _, user := range users {
		if err := n.sendUnshared(user, now.Unix()); err != nil {
			log.Printf("notify: the photos that are not shared could not be counted: %v", err)
		}
	}
}

func (n *Notifier) sendQueued(user string, now int64) error {
	settings, err := n.store.NotifySettingsOf(n.ctx, user)
	if err != nil || now-settings.FolderSent < int64(settings.FolderDays)*day {
		return err
	}
	choices, err := n.store.NotifyFolders(n.ctx, user)
	if err != nil {
		return err
	}
	chosen := map[target]bool{}
	for _, c := range choices {
		chosen[target{user, c.FolderID, c.Path}] = true
	}
	waiting, err := n.store.TakeNotices(n.ctx, user)
	if err != nil || len(waiting) == 0 {
		return err
	}
	counts := map[target]int{}
	for _, w := range waiting {
		if t := (target{user, w.FolderID, w.Path}); chosen[t] {
			counts[t]++
		}
	}
	settings.FolderSent = now
	if err := n.store.SaveNotifySettings(n.ctx, settings); err != nil {
		return err
	}
	for t, count := range counts {
		n.folderMessage(settings, t, count)
	}
	return nil
}

func (n *Notifier) sendUnshared(user string, now int64) error {
	settings, err := n.store.NotifySettingsOf(n.ctx, user)
	if err != nil || now-settings.UnsharedSince < int64(settings.UnsharedDays)*day {
		return err
	}
	count, err := n.store.UnsharedSince(n.ctx, user, settings.UnsharedSince)
	if err != nil || count <= settings.UnsharedOver {
		return err
	}
	settings.UnsharedSince = now
	if err := n.store.SaveNotifySettings(n.ctx, settings); err != nil {
		return err
	}
	n.deliver(settings, store.NotifyUnshared, func(lang string) Message {
		return Message{Title: "PhotoPack", Body: unsharedBody(lang, count)}
	})
	return nil
}

// Room is what a user is told about storage.
type Room string

const (
	StorageAlmostFull Room = "storage"
	StorageFull       Room = "full"
	BinAlmostFull     Room = "bin"
)

var roomTexts = map[Room]map[string]string{
	StorageAlmostFull: {
		"da": "Din lagerplads er næsten brugt op",
		"en": "Your storage is almost full",
		"de": "Dein Speicherplatz ist fast voll",
		"es": "Tu almacenamiento está casi lleno",
		"fr": "Votre stockage est presque plein",
	},
	StorageFull: {
		"da": "Din lagerplads er brugt op",
		"en": "Your storage is full",
		"de": "Dein Speicherplatz ist voll",
		"es": "Tu almacenamiento está lleno",
		"fr": "Votre stockage est plein",
	},
	BinAlmostFull: {
		"da": "Papirkurven er næsten fuld",
		"en": "The recycle bin is almost full",
		"de": "Der Papierkorb ist fast voll",
		"es": "La papelera está casi llena",
		"fr": "La corbeille est presque pleine",
	},
}

// Room tells a user that there is little room left.
func (n *Notifier) Room(userID string, room Room) {
	settings, err := n.store.NotifySettingsOf(n.ctx, userID)
	if err != nil {
		log.Printf("notify: the settings could not be read: %v", err)
		return
	}
	kind := store.NotifyStorage
	if room == BinAlmostFull {
		kind = store.NotifyBin
	}
	n.deliver(settings, kind, func(lang string) Message {
		text, ok := roomTexts[room][lang]
		if !ok {
			text = roomTexts[room]["en"]
		}
		return Message{Title: "PhotoPack", Body: text}
	})
}

var unsharedTexts = map[string]string{
	"da": "{} nye billeder er ikke delt",
	"en": "{} new photos are not shared",
	"de": "{} neue Fotos sind nicht geteilt",
	"es": "{} fotos nuevas no están compartidas",
	"fr": "{} nouvelles photos ne sont pas partagées",
}

func unsharedBody(lang string, count int) string {
	text, ok := unsharedTexts[lang]
	if !ok {
		text = unsharedTexts["en"]
	}
	return strings.Replace(text, "{}", strconv.Itoa(count), 1)
}

// The text in the languages of the app: for one and for several.
var texts = map[string][2]string{
	"da": {"1 nyt billede", "{} nye billeder"},
	"en": {"1 new photo", "{} new photos"},
	"de": {"1 neues Foto", "{} neue Fotos"},
	"es": {"1 foto nueva", "{} fotos nuevas"},
	"fr": {"1 nouvelle photo", "{} nouvelles photos"},
}

func body(lang string, count int) string {
	text, ok := texts[lang]
	if !ok {
		text = texts["en"]
	}
	if count == 1 {
		return text[0]
	}
	return strings.Replace(text[1], "{}", strconv.Itoa(count), 1)
}
