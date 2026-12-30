package dsm

import (
	"context"
	"io"
	"net/http"
	"net/http/httptest"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

func TestMayLogIn(t *testing.T) {
	answers := map[string]string{
		`"anna"`: `{"success":true,"data":{"applications":[{"app_id":"SYNO.FTP","privilelge":"deny"},{"app_id":"SYNO.Desktop","privilelge":"allow"}]}}`,
		`"bo"`:   `{"success":true,"data":{"applications":[{"app_id":"SYNO.Desktop","privilelge":"deny"}]}}`,
		`"cy"`:   `{"success":true,"data":{"applications":[]}}`,
	}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if a, ok := answers[r.FormValue("username")]; ok && r.FormValue("method") == "preview" {
			_, _ = io.WriteString(w, a)
			return
		}
		_, _ = io.WriteString(w, `{"success":false,"error":{"code":3403}}`)
	}))
	defer srv.Close()
	p := NewFileStation(srv.URL, nil, FileStationOptions{})
	u := access.User{ID: "admin", Session: access.Session{SID: "s"}}
	for name, want := range map[string]bool{"anna": true, "bo": false, "cy": false} {
		if got, err := p.MayLogIn(context.Background(), u, name); err != nil || got != want {
			t.Errorf("%s: %v %v", name, got, err)
		}
	}
	if _, err := p.MayLogIn(context.Background(), u, "nobody"); err == nil {
		t.Error("an account that DSM does not know")
	}
}
