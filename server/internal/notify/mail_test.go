package notify

import (
	"bytes"
	"context"
	"encoding/base64"
	"io"
	"mime"
	"mime/multipart"
	"net/mail"
	"strings"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

func TestMailWithPictures(t *testing.T) {
	port, got := mailServer(t, false)
	picture := bytes.Repeat([]byte{1, 2, 3}, 100)
	setup := store.MailSetup{Host: "127.0.0.1", Port: port, Security: "none", Sender: "a@example.com"}
	body := Body{Text: "Hej æ", HTML: `<p>Hej å</p><img src="cid:logo">`, Pictures: []Picture{{"logo", picture}}}
	if err := SendBody(context.Background(), setup, "b@example.com", "PhotoPack", body); err != nil {
		t.Fatal(err)
	}
	m, err := mail.ReadMessage(strings.NewReader(<-got))
	if err != nil {
		t.Fatal(err)
	}
	parts := func(kind, want string, r io.Reader) *multipart.Reader {
		t.Helper()
		media, params, err := mime.ParseMediaType(kind)
		if err != nil || media != want {
			t.Fatalf("%q: %v", kind, err)
		}
		return multipart.NewReader(r, params["boundary"])
	}
	next := func(r *multipart.Reader) (*multipart.Part, string) {
		t.Helper()
		p, err := r.NextPart()
		if err != nil {
			t.Fatal(err)
		}
		data, err := io.ReadAll(p)
		if err != nil {
			t.Fatal(err)
		}
		return p, string(data)
	}
	either := parts(m.Header.Get("Content-Type"), "multipart/alternative", m.Body)
	if _, text := next(either); text != "Hej æ\r\n" {
		t.Fatalf("text: %q", text)
	}
	p, inner := next(either)
	related := parts(p.Header.Get("Content-Type"), "multipart/related", strings.NewReader(inner))
	if _, html := next(related); !strings.Contains(html, "Hej å") {
		t.Fatalf("html: %q", html)
	}
	p, coded := next(related)
	data, err := base64.StdEncoding.DecodeString(strings.ReplaceAll(coded, "\r\n", ""))
	if err != nil || !bytes.Equal(data, picture) || p.Header.Get("Content-Id") != "<logo>" {
		t.Fatalf("picture: %v %v", err, p.Header)
	}
}
