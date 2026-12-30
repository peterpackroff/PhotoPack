package httpapi

// What the invitations say: one mail for each way to test, and one with all of them. An administrator changes the texts in
// the window at /photopack/mails; what has not been changed is as written here, in Danish.

import (
	"bytes"
	"context"
	"embed"
	"encoding/base64"
	"encoding/json"
	"html/template"
	"io"
	"net/http"
	"slices"
	"strings"
	"unicode/utf8"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/notify"
)

//go:embed invitemail/mail.html invitemail/*.png
var inviteFiles embed.FS

//go:embed mails.html
var mailsPageHTML string

//go:embed mails.js
var mailsPageJS string

var inviteTemplate = template.Must(template.New("mail.html").Funcs(template.FuncMap{
	"logo": func() template.URL { return "cid:logo" },
	// Outlook on Windows does not put blocks beside each other; it reads this table, which others skip.
	"mso": func(table string) template.HTML { return template.HTML("<!--[if mso]>" + table + "<![endif]-->") },
}).ParseFS(inviteFiles, "invitemail/mail.html"))

// inviteKinds are the mails that can be sent.
var inviteKinds = []string{"google", "apple", "android", "web", "all"}

// inviteTexts are the texts as they are until someone changes them. A text is the same in every mail that has it.
// {name} stands for the name of the user.
var inviteTexts = map[string]string{
	"subject":       "Test PhotoPack",
	"title":         "Test PhotoPack",
	"hello":         "Hej {name}",
	"lead":          "Du er inviteret til at teste PhotoPack udviklet af Peter Packroff.",
	"apple.title":   "iPhone fra App Store",
	"apple.text":    "Åbn linket på din iPhone.\nHent appen, og log ind med din bruger på serveren.",
	"google.title":  "Android fra Google Play",
	"google.text":   "Åbn linket på din telefon.",
	"google.note":   "*Kræver at du er logget ind på Google med denne adresse",
	"android.title": "Android direkte fra serveren",
	"android.text":  "Linket er kun til dig.\nLog ind med din bruger på serveren.\nGiv telefonen lov til at installere appen.",
	"web.title":     "I browseren",
	"web.text":      "Åbn linket på din computer eller telefon.\nLog ind med din bruger på serveren.",
	"also.text":     "Du kan også logge ind direkte på din personlige profil her.",
}

const (
	inviteTextsKey = "invite_texts" // the changed texts, as JSON
	maxInviteText  = 2000
)

// inviteLinks are the addresses in a mail. A way to test without one is left out.
type inviteLinks struct{ Google, Apple, Android, Web string }

// inviteWords is one text of a mail. When the mail is shown to be changed, it is marked with its key.
type inviteWords struct {
	Key  string
	Text string
	Edit bool
}

func (w inviteWords) Lines() []string { return strings.Split(w.Text, "\n") }

// Shown: an empty text takes no room in a mail, but has to be there to be written in again.
func (w inviteWords) Shown() bool { return w.Key != "" && (w.Edit || w.Text != "") }

type invitePart struct {
	Title, Words, Note inviteWords
	Link               template.URL
	Button             string // the picture of the button
	Alt                string
	Width              int
}

// Source is where the mail finds the picture. html/template only lets known kinds of addresses through.
func (p invitePart) Source() template.URL { return template.URL("cid:" + p.Button) }

// inviteBody makes a mail of the texts, and its subject. With edit it is the one that is shown to be changed.
func inviteBody(kind, name string, texts map[string]string, links inviteLinks, edit bool) (string, notify.Body, error) {
	words := func(key string) inviteWords {
		text := texts[key]
		if !edit {
			text = strings.ReplaceAll(text, "{name}", name)
		}
		return inviteWords{key, text, edit}
	}
	apple := invitePart{Title: words("apple.title"), Words: words("apple.text"),
		Link: template.URL(links.Apple), Button: "apple", Alt: "Hent i App Store", Width: 150}
	google := invitePart{Title: words("google.title"), Words: words("google.text"), Note: words("google.note"),
		Link: template.URL(links.Google), Button: "google", Alt: "Nu på Google Play", Width: 169}
	android := invitePart{Title: words("android.title"), Words: words("android.text"),
		Link: template.URL(links.Android), Button: "direct", Alt: "Hent direkte fra serveren", Width: 169}
	web := invitePart{Words: words("also.text"), Link: template.URL(links.Web), Button: "browser", Alt: "Prøv i browseren", Width: 169}

	// Each row has one part, or two beside each other.
	var rows [][]invitePart
	switch kind {
	case "google":
		rows = [][]invitePart{{google}, {web}}
	case "apple":
		rows = [][]invitePart{{apple}, {web}}
	case "android":
		rows = [][]invitePart{{android}, {web}}
	case "web":
		web.Title, web.Words = words("web.title"), words("web.text")
		rows = [][]invitePart{{web}}
	default:
		rows = [][]invitePart{{apple}, {google, android}, {web}}
	}

	title, hello, lead := words("title"), words("hello"), words("lead")
	subject := strings.TrimSpace(strings.ReplaceAll(words("subject").Text, "\n", " "))
	if subject == "" {
		subject = inviteTexts["subject"]
	}
	body := notify.Body{}
	text := &strings.Builder{}
	say := func(lines ...string) {
		for _, l := range lines {
			if l != "" {
				text.WriteString(l + "\n")
			}
		}
	}
	say(hello.Text)
	text.WriteString("\n")
	say(lead.Text)
	shown := [][]invitePart{}
	pictures := []string{"logo"}
	for _, row := range rows {
		var parts []invitePart
		for _, p := range row {
			if p.Link == "" {
				continue
			}
			parts = append(parts, p)
			pictures = append(pictures, p.Button)
			text.WriteString("\n")
			say(p.Title.Text, p.Words.Text, string(p.Link), p.Note.Text)
		}
		if len(parts) > 0 {
			shown = append(shown, parts)
		}
	}
	html := &bytes.Buffer{}
	page := map[string]any{"Subject": subject, "Title": title, "Hello": hello, "Lead": lead, "Rows": shown}
	of := "mail.html"
	if edit {
		of = "mail" // without the page around it
	}
	if err := inviteTemplate.ExecuteTemplate(html, of, page); err != nil {
		return "", body, err
	}
	for _, id := range pictures {
		data, err := inviteFiles.ReadFile("invitemail/" + id + ".png")
		if err != nil {
			return "", body, err
		}
		body.Pictures = append(body.Pictures, notify.Picture{ID: id, Data: data})
	}
	body.Text, body.HTML = strings.ReplaceAll(text.String(), "\n", "\r\n"), html.String()
	return subject, body, nil
}

// changedTexts are the texts that an administrator has changed, by key.
func (s *Server) changedTexts(ctx context.Context) (map[string]string, error) {
	changed := map[string]string{}
	kept, err := s.deps.Store.Meta(ctx, inviteTextsKey)
	if err != nil || kept == "" {
		return changed, err
	}
	return changed, json.Unmarshal([]byte(kept), &changed)
}

func (s *Server) mailTexts(ctx context.Context) (map[string]string, error) {
	changed, err := s.changedTexts(ctx)
	if err != nil {
		return nil, err
	}
	texts := map[string]string{}
	for key, text := range inviteTexts {
		texts[key] = text
		if own, ok := changed[key]; ok {
			texts[key] = own
		}
	}
	return texts, nil
}

// inviteMail shows a mail to be changed. The pictures are in the page and the links lead nowhere.
func (s *Server) inviteMail(w http.ResponseWriter, r *http.Request, _ access.User) {
	kind := r.PathValue("mail")
	if !slices.Contains(inviteKinds, kind) {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	texts, err := s.mailTexts(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not show the mail")
		return
	}
	_, body, err := inviteBody(kind, "", texts, inviteLinks{"#", "#", "#", "#"}, true)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not show the mail")
		return
	}
	html := body.HTML
	for _, p := range body.Pictures {
		html = strings.ReplaceAll(html, "cid:"+p.ID, "data:image/png;base64,"+base64.StdEncoding.EncodeToString(p.Data))
	}
	writeJSON(w, http.StatusOK, map[string]string{"subject": texts["subject"], "html": html})
}

// setMailTexts changes the texts that are given; null brings back the one that PhotoPack came with.
func (s *Server) setMailTexts(w http.ResponseWriter, r *http.Request, _ access.User) {
	var req struct {
		Texts map[string]*string `json:"texts"`
	}
	if !decodeShareJSON(w, r, &req) {
		return
	}
	for key, text := range req.Texts {
		if _, known := inviteTexts[key]; !known || text != nil && (utf8.RuneCountInString(*text) > maxInviteText || strings.ContainsRune(*text, 0)) {
			writeError(w, http.StatusBadRequest, "this text cannot be used")
			return
		}
	}
	s.mailTextsLock.Lock()
	defer s.mailTextsLock.Unlock()
	changed, err := s.changedTexts(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not save")
		return
	}
	for key, text := range req.Texts {
		if text == nil {
			delete(changed, key)
			continue
		}
		changed[key] = strings.TrimSpace(strings.ReplaceAll(*text, "\r\n", "\n"))
	}
	kept, err := json.Marshal(changed)
	if err == nil {
		err = s.deps.Store.SetMeta(r.Context(), inviteTextsKey, string(kept))
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not save")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// The mail has its look in the elements themselves, as mail programs want it, so the page has to allow that.
var mailsPolicy = func() string {
	return "default-src 'none'; connect-src 'self'; style-src 'unsafe-inline'; script-src " + cspHash(inlineScript(mailsPageJS)) +
		"; img-src data:; form-action 'none'; frame-ancestors 'self'; base-uri 'none'"
}()

func (s *Server) mailsPage(w http.ResponseWriter, _ *http.Request) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Content-Security-Policy", mailsPolicy)
	w.Header().Set("Cache-Control", "no-store")
	_, _ = io.WriteString(w, "<!doctype html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n"+
		"<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n<title>PhotoPack - Test mail</title>\n<style>"+
		permissionsPageCSS+"[data-text]{white-space:pre-wrap;min-height:1em;cursor:text}</style>\n</head>\n<body>\n"+mailsPageHTML+
		"<script>"+inlineScript(mailsPageJS)+"</script>\n</body>\n</html>\n")
}
