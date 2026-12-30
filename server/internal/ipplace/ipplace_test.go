package ipplace

import (
	"bytes"
	"compress/gzip"
	"context"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"testing"
	"time"
)

func str(s string) []byte { return append([]byte{2<<5 | byte(len(s))}, s...) }

func object(n int, parts ...[]byte) []byte {
	return append([]byte{7<<5 | byte(n)}, bytes.Join(parts, nil)...)
}

// sample is a file with one node: addresses that start with a 0 bit are in Kolding, the others are not known.
func sample() []byte {
	small := func(n byte) []byte { return []byte{5<<5 | 1, n} }
	place := object(1, str("city"), object(1, str("names"), object(1, str("en"), str("Kolding (Vest)"))))
	out := []byte{0, 0, 17, 0, 0, 1} // 1 node: 1+16 is the first place in the data
	out = append(out, make([]byte, 16)...)
	out = append(out, place...)
	out = append(out, metadataMark...)
	return append(out, object(3, str("node_count"), small(1), str("record_size"), small(24), str("ip_version"), small(4))...)
}

func TestFind(t *testing.T) {
	d, err := openDB(bytes.NewReader(sample()), int64(len(sample())))
	if err != nil {
		t.Fatal(err)
	}
	p := &Places{db: d}
	for address, want := range map[string]string{"8.8.8.8": "Kolding", "::ffff:8.8.8.8": "Kolding", "200.1.1.1": "",
		"192.168.1.4": "", "10.0.0.1": "", "2a00::1": "", "x": ""} {
		if got := p.Find(address); got != want {
			t.Errorf("%s: %q, want %q", address, got, want)
		}
	}
	if !Home("192.168.1.4") || !Home("fe80::1") || Home("8.8.8.8") || Home("") {
		t.Error("home")
	}
	var none *Places
	if none.Find("8.8.8.8") != "" {
		t.Error("nil")
	}
}

// A damaged file must give an error or nothing, and never stop the server.
func TestDamaged(t *testing.T) {
	good := sample()
	for i := range good {
		for _, v := range []byte{0, 0x20, 0x3f, 0x7f, 0xff} {
			bad := bytes.Clone(good)
			bad[i] = v
			if d, err := openDB(bytes.NewReader(bad), int64(len(bad))); err == nil {
				_, _ = d.find(netip.MustParseAddr("8.8.8.8"))
			}
		}
		if d, err := openDB(bytes.NewReader(good[:i]), int64(i)); err == nil {
			_, _ = d.find(netip.MustParseAddr("8.8.8.8"))
		}
	}
}

func TestFetch(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/2026-11":
			z := gzip.NewWriter(w)
			_, _ = z.Write(sample())
			_ = z.Close()
		case "/2026-09", "/2026-08":
			z := gzip.NewWriter(w)
			_, _ = z.Write([]byte("something else"))
			_ = z.Close()
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()
	dir := t.TempDir()
	p := New(dir)
	p.source = srv.URL + "/%s"
	if err := p.fetch(context.Background(), time.Date(2026, 9, 3, 0, 0, 0, 0, time.UTC)); err == nil {
		t.Fatal("a wrong file was kept")
	}
	if err := p.fetch(context.Background(), time.Date(2026, 12, 31, 0, 0, 0, 0, time.UTC)); err != nil {
		t.Fatal(err)
	}
	for _, x := range []*Places{p, New(dir)} {
		if got := x.Find("8.8.8.8"); got != "Kolding" {
			t.Fatalf("%q", got)
		}
		x.file.Close()
	}
}
