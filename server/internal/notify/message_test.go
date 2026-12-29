package notify

import (
	"bufio"
	"context"
	"errors"
	"net"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

type collect struct{ got []Message }

func (c *collect) Send(_ context.Context, _ store.NotifyDevice, m Message) error {
	c.got = append(c.got, m)
	return nil
}

func TestMessagesWaitForTheirDay(t *testing.T) {
	ctx := context.Background()
	st, err := store.Open(filepath.Join(t.TempDir(), "db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	if err := st.AddFolder(ctx, store.Folder{ID: "f", Name: "Ferie", RootPath: t.TempDir()}); err != nil {
		t.Fatal(err)
	}
	if err := st.SetNotifyFolders(ctx, "anna", []store.NotifyFolder{{FolderID: "f"}}, nil); err != nil {
		t.Fatal(err)
	}
	if err := st.SaveNotifyDevice(ctx, store.NotifyDevice{Token: "t", UserID: "anna", Kind: "web", Lang: "da"}); err != nil {
		t.Fatal(err)
	}
	now := time.Now()
	if err := st.SaveNotifySettings(ctx, store.NotifySettings{UserID: "anna", FolderDays: 2, FolderSent: now.Unix()}); err != nil {
		t.Fatal(err)
	}
	sent := &collect{}
	n := New(ctx, st, map[string]Sender{"web": sent})
	n.Added("f", []store.Photo{{ID: "1", FolderID: "f", RelPath: "a.jpg"}, {ID: "2", FolderID: "f", RelPath: "b.jpg"}})
	n.flush(target{"anna", "f", ""})
	n.Tick(now.Add(24 * time.Hour))
	if len(sent.got) != 0 {
		t.Fatalf("too early: %v", sent.got)
	}
	n.Tick(now.Add(49 * time.Hour))
	n.Tick(now.Add(120 * time.Hour))
	if len(sent.got) != 1 || sent.got[0].Body != "2 nye billeder" || sent.got[0].Title != "Ferie" {
		t.Fatalf("sent: %v", sent.got)
	}
}

// A mail server that takes one message, and refuses the sender when told to.
func mailServer(t *testing.T, refuse bool) (int, <-chan string) {
	t.Helper()
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { l.Close() })
	got := make(chan string, 1)
	go func() {
		c, err := l.Accept()
		if err != nil {
			return
		}
		defer c.Close()
		r := bufio.NewReader(c)
		say := func(s string) { _, _ = c.Write([]byte(s + "\r\n")) }
		say("220 hi")
		var data strings.Builder
		reading := false
		for {
			line, err := r.ReadString('\n')
			if err != nil {
				return
			}
			switch {
			case reading && line == ".\r\n":
				reading = false
				got <- data.String()
				say("250 ok")
			case reading:
				data.WriteString(line)
			case strings.HasPrefix(line, "MAIL") && refuse:
				say("550 no")
			case strings.HasPrefix(line, "DATA"):
				reading = true
				say("354 go")
			case strings.HasPrefix(line, "QUIT"):
				say("221 bye")
				return
			default:
				say("250 ok")
			}
		}
	}()
	_, port, _ := net.SplitHostPort(l.Addr().String())
	n, _ := strconv.Atoi(port)
	return n, got
}

func TestSendMail(t *testing.T) {
	port, got := mailServer(t, false)
	setup := store.MailSetup{Host: "127.0.0.1", Port: port, Security: "none", Sender: "a@example.com"}
	if err := SendMail(context.Background(), setup, "b@example.com", "PhotoPack", "Hej æ"); err != nil {
		t.Fatal(err)
	}
	if m := <-got; !strings.Contains(m, "To: <b@example.com>") || !strings.Contains(m, "Hej =C3=A6") {
		t.Fatal(m)
	}
	setup.Port, _ = mailServer(t, true)
	if err := SendMail(context.Background(), setup, "b@example.com", "x", "y"); !errors.Is(err, ErrMailServer) {
		t.Fatal(err)
	}
}

func TestUnsharedCountStartsAgain(t *testing.T) {
	ctx := context.Background()
	st, err := store.Open(filepath.Join(t.TempDir(), "db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	if err := st.AddFolder(ctx, store.Folder{ID: "f", Name: "Ferie", RootPath: t.TempDir()}); err != nil {
		t.Fatal(err)
	}
	var photos []store.Photo
	for i := range 11 {
		id := strconv.Itoa(i)
		photos = append(photos, store.Photo{ID: id, FolderID: "f", RelPath: id + ".jpg"})
	}
	if err := st.SavePhotos(ctx, photos); err != nil {
		t.Fatal(err)
	}
	for _, p := range photos {
		if err := st.SetUploaded(ctx, p.ID, "anna"); err != nil {
			t.Fatal(err)
		}
	}
	if err := st.SaveNotifyDevice(ctx, store.NotifyDevice{Token: "t", UserID: "anna", Kind: "web", Lang: "en"}); err != nil {
		t.Fatal(err)
	}
	since := time.Now().Add(-time.Hour).Unix()
	if err := st.SaveNotifySettings(ctx, store.NotifySettings{UserID: "anna", Unshared: true, UnsharedOver: 10, UnsharedSince: since}); err != nil {
		t.Fatal(err)
	}
	sent := &collect{}
	n := New(ctx, st, map[string]Sender{"web": sent})
	later := time.Now().Add(time.Minute)
	n.Tick(later)
	n.Tick(later.Add(time.Minute))
	if len(sent.got) != 1 || sent.got[0].Body != "11 new photos are not shared" {
		t.Fatalf("sent: %v", sent.got)
	}
}
