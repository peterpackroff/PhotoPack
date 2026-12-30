package dsm

import (
	"context"
	"net/http"
	"net/http/httptest"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

func TestQuota(t *testing.T) {
	answer := ""
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.FormValue("api") != "SYNO.Core.Quota" || r.FormValue("name") != `"anna"` {
			t.Errorf("asked %v", r.Form)
		}
		_, _ = w.Write([]byte(answer))
	}))
	defer srv.Close()
	p := &FileStation{base: srv.URL, opt: FileStationOptions{OwnShare: "/volume1/PhotoPack", Client: srv.Client()}}
	u := access.User{Session: access.Session{SID: "s"}}
	shares := func(own string) string {
		return `{"success":true,"data":{"user_quota":[{"volume":"/volume1","shares":[{"name":"homes","quota":5},` + own + `]}]}}`
	}
	for _, c := range []struct {
		answer string
		want   int64
		ok     bool
	}{
		{shares(`{"name":"PhotoPack","quota":102400,"group_limit":7,"used":1.5}`), 100 << 30, true},
		{shares(`{"name":"PhotoPack","quota":0,"group_limit":1024}`), 1 << 30, true},
		{shares(`{"name":"PhotoPack","quota":0,"group_limit":0}`), 0, true},
		{`{"success":true,"data":{"user_quota":[{"volume":"/volume1","quota":2048}]}}`, 2 << 30, true},
		{`{"success":true,"data":{"user_quota":[{"volume":"/volume2","quota":2048}]}}`, 0, false},
		{`{"success":false,"error":{"code":105}}`, 0, false},
	} {
		answer = c.answer
		got, err := p.Quota(context.Background(), u, "anna")
		if got != c.want || (err == nil) != c.ok {
			t.Errorf("%s: %d %v", c.answer, got, err)
		}
	}
	if !p.Limited("/volume1/PhotoPack/anna") || p.Limited("/volume1/PhotoPack2") || p.Limited("/volume1/photo") {
		t.Error("the wrong folders count")
	}
}
