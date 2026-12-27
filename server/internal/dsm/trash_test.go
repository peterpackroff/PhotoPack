package dsm

import (
	"context"
	"errors"
	"io/fs"
	"net/http"
	"net/http/httptest"
	"os"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

func TestTrash(t *testing.T) {
	var asked []string
	dsm := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.FormValue("api") != "SYNO.FileStation.Delete" || r.FormValue("method") != "delete" {
			t.Errorf("unexpected request: %s", r.FormValue("api"))
		}
		asked = append(asked, r.FormValue("path"))
		_, _ = w.Write([]byte(`{"success":true}`))
	}))
	defer dsm.Close()

	dir, err := os.Stat(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	has := map[string]bool{"/volume1/photo/#recycle": true}
	p := NewFileStation(dsm.URL, nil, FileStationOptions{Stat: func(name string) (fs.FileInfo, error) {
		if has[name] {
			return dir, nil
		}
		return nil, fs.ErrNotExist
	}})
	u := access.User{Session: access.Session{SID: "abcdefgh"}}

	if err := p.Trash(context.Background(), u, []string{"/volume1/photo/a.jpg"}); err != nil {
		t.Fatal(err)
	}
	if len(asked) != 1 || asked[0] != `["/photo/a.jpg"]` {
		t.Fatalf("%v", asked)
	}
	err = p.Trash(context.Background(), u, []string{"/volume1/other/a.jpg"})
	if !errors.Is(err, access.ErrNoRecycleBin) || len(asked) != 1 {
		t.Fatalf("deleted without a recycle bin: %v %v", err, asked)
	}
}
