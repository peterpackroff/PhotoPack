package httpapi

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"strings"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/dsm"
)

type fakeAccounts struct{}

func (fakeAccounts) Accounts(context.Context, access.User) ([]dsm.Account, error) {
	return []dsm.Account{{Name: "Anna", Email: "anna@example.com"}, {Name: "Bo", Email: "bo@example.com"}, {Name: "Cy", Email: "cy@example.com"}}, nil
}

func (fakeAccounts) MayLogIn(_ context.Context, _ access.User, name string) (bool, error) {
	if name == "Cy" {
		return true, errors.New("no answer")
	}
	return name == "Anna", nil
}

func TestOnlyWhoMayLogInIsInvited(t *testing.T) {
	fx := newAttach(t)
	fx.server.cfg.DataDir = t.TempDir()
	fx.server.deps.Accounts = fakeAccounts{}
	for _, c := range []struct {
		body, says string
		status     int
	}{
		{`{"id":"bo"}`, "may not use", http.StatusConflict},
		{`{"id":"cy"}`, "could not send", http.StatusInternalServerError},
		{`{"id":"nobody"}`, "not found", http.StatusNotFound},
		{`{"id":"anna","mail":"other"}`, "choices", http.StatusBadRequest},
		{`{"id":"anna","mail":"android"}`, "no link", http.StatusConflict},
		{`{"id":"anna","mail":"web"}`, "set up the mail server", http.StatusConflict},
	} {
		if rec := post(fx.handler, "/api/v1/admin/invite", "admin", c.body); rec.Code != c.status || !strings.Contains(rec.Body.String(), c.says) {
			t.Errorf("%s: %d %s", c.body, rec.Code, rec.Body)
		}
	}
	var got struct {
		Users []struct {
			ID      string
			Allowed bool
		}
	}
	rec := getWith(fx.handler, "/api/v1/admin/invite", "admin", nil)
	if err := json.Unmarshal(rec.Body.Bytes(), &got); err != nil || len(got.Users) != 3 || !got.Users[0].Allowed || got.Users[1].Allowed || got.Users[2].Allowed {
		t.Fatalf("list: %s", rec.Body)
	}
	if rec := getWith(fx.handler, "/api/v1/admin/invite/mails/web", "parent", nil); rec.Code != http.StatusForbidden {
		t.Fatalf("mail, not an administrator: %d", rec.Code)
	}
	rec = getWith(fx.handler, "/api/v1/admin/invite/mails/web", "admin", nil)
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), "Hej {name}") || strings.Contains(rec.Body.String(), "cid:") {
		t.Fatalf("mail: %d", rec.Code)
	}
}

func TestInviteMails(t *testing.T) {
	links := inviteLinks{Google: "https://g.example/1", Apple: "https://a.example/2", Android: "https://n.example/app?key=x", Web: "https://n.example/web"}
	for kind, want := range map[string][]string{"google": {links.Google, links.Web}, "apple": {links.Apple, links.Web},
		"android": {links.Android, links.Web}, "web": {links.Web}, "all": {links.Apple, links.Google, links.Android, links.Web}} {
		_, body, err := inviteBody(kind, "<b>Bo", inviteTexts, links, false)
		if err != nil {
			t.Fatal(err)
		}
		if len(body.Pictures) != len(want)+1 || strings.Count(body.HTML, "<a href=") != len(want) {
			t.Errorf("%s: %d pictures", kind, len(body.Pictures))
		}
		for _, link := range want {
			if !strings.Contains(body.Text, link) || !strings.Contains(body.HTML, `href="`+link+`"`) {
				t.Errorf("%s is without %s", kind, link)
			}
		}
		for _, p := range body.Pictures {
			if !strings.Contains(body.HTML, `src="cid:`+p.ID+`"`) {
				t.Errorf("%s does not show %s", kind, p.ID)
			}
		}
		if strings.Contains(body.HTML, "ZgotmplZ") || strings.Contains(body.HTML, "<b>Bo") {
			t.Errorf("%s: %s", kind, body.HTML)
		}
	}
	links.Apple = ""
	if _, body, err := inviteBody("all", "Bo", inviteTexts, links, false); err != nil || strings.Contains(body.HTML+body.Text, "iPhone") {
		t.Error("a way without a link is in the mail")
	}
}

func TestTheTextsOfTheMailsCanBeChanged(t *testing.T) {
	fx := newAttach(t)
	change := func(user, body string, status int) {
		t.Helper()
		if rec := put(fx.handler, "/api/v1/admin/invite/texts", user, body); rec.Code != status {
			t.Fatalf("%s: %d %s", body, rec.Code, rec.Body)
		}
	}
	change("parent", `{"texts":{"lead":"x"}}`, http.StatusForbidden)
	change("admin", `{"texts":{"other":"x"}}`, http.StatusBadRequest)
	change("admin", `{"texts":{"lead":"Kære {name}\nPrøv <i>","google.note":""}}`, http.StatusNoContent)
	texts, err := fx.server.mailTexts(context.Background())
	if err != nil {
		t.Fatal(err)
	}
	_, body, err := inviteBody("google", "Bo", texts, inviteLinks{Google: "https://g.example", Web: "https://n.example/web"}, false)
	if err != nil || !strings.Contains(body.HTML, "Kære Bo<br>Prøv &lt;i&gt;") || strings.Contains(body.HTML, "Kræver") || strings.Contains(body.HTML, "data-text") {
		t.Fatalf("%v %s", err, body.HTML)
	}
	rec := getWith(fx.handler, "/api/v1/admin/invite/mails/google", "admin", nil)
	var got struct{ HTML string }
	if err := json.Unmarshal(rec.Body.Bytes(), &got); err != nil || !strings.Contains(got.HTML, `data-text="google.note"`) || !strings.Contains(got.HTML, "Kære {name}\nPrøv") {
		t.Fatalf("%v %s", err, got.HTML)
	}
	change("admin", `{"texts":{"lead":null}}`, http.StatusNoContent)
	if texts, _ = fx.server.mailTexts(context.Background()); texts["lead"] != inviteTexts["lead"] || texts["google.note"] != "" {
		t.Fatalf("%v", texts)
	}
}
