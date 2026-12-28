package httpapi

import (
	"context"
	"encoding/json"
	"image"
	"image/color"
	"image/jpeg"
	"net/http"
	"os"
	"path/filepath"
	"testing"
	"time"

	"bytes"
	"github.com/Vandmollevej/PhotoPack/server/internal/access"
)

// checks is a picture with much to tell it by.
func checks(t *testing.T, w, h, quality int) []byte {
	t.Helper()
	img := image.NewRGBA(image.Rect(0, 0, w, h))
	for y := 0; y < h; y++ {
		for x := 0; x < w; x++ {
			v := uint8(((x*8/w)*37 + (y*8/h)*91) % 256)
			img.Set(x, y, color.RGBA{v, v, v, 255})
		}
	}
	var buf bytes.Buffer
	if err := jpeg.Encode(&buf, img, &jpeg.Options{Quality: quality}); err != nil {
		t.Fatal(err)
	}
	return buf.Bytes()
}

type dupAnswer struct {
	Groups  []duplicateGroupJSON `json:"groups"`
	Pending int                  `json:"pending"`
}

func TestDuplicates(t *testing.T) {
	f := newAttach(t)
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	go func() { defer close(done); f.server.FingerprintDuplicates(ctx) }()
	defer func() { cancel(); <-done }()
	bin := &binTrash{}
	f.server.deps.Trash = bin

	lib := filepath.Join(f.root, "dups")
	put := func(rel string, data []byte) {
		p := filepath.Join(lib, filepath.FromSlash(rel))
		if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(p, data, 0o644); err != nil {
			t.Fatal(err)
		}
	}
	big := checks(t, 320, 160, 90)
	put("one.jpg", big)
	put("2024/one (2).jpg", big)
	put("small.jpg", checks(t, 160, 80, 60))
	put("other.jpg", jpegData(t, 100, 100))

	rec := post(f.handler, "/api/v1/folders", "admin", attachBody("Dups", lib))
	if rec.Code != http.StatusCreated {
		t.Fatalf("attach: %d %s", rec.Code, rec.Body)
	}
	var folder folderJSON
	if err := json.Unmarshal(rec.Body.Bytes(), &folder); err != nil {
		t.Fatal(err)
	}
	id := access.FolderID(folder.ID)
	f.grants["parent"][id] = access.Rights{Read: true, Delete: true}
	f.grants["guest"][id] = access.Rights{Read: true}
	f.scanner.Wait()

	find := func(user, query string) dupAnswer {
		t.Helper()
		for end := time.Now().Add(20 * time.Second); ; time.Sleep(20 * time.Millisecond) {
			rec := getWith(f.handler, "/api/v1/duplicates?"+query, user, nil)
			if rec.Code != http.StatusOK {
				t.Fatalf("%s: %d %s", query, rec.Code, rec.Body)
			}
			var a dupAnswer
			if err := json.Unmarshal(rec.Body.Bytes(), &a); err != nil {
				t.Fatal(err)
			}
			if a.Pending == 0 || time.Now().After(end) {
				return a
			}
		}
	}

	same := find("parent", "match=content")
	if len(same.Groups) != 1 || len(same.Groups[0].Photos) != 2 {
		t.Fatalf("same content: %+v", same)
	}
	paths := map[string]string{}
	for _, p := range same.Groups[0].Photos {
		paths[p.Location.Path] = p.ID
	}
	first, second := paths["/Dups/one.jpg"], paths["/Dups/2024/one (2).jpg"]
	if first == "" || second == "" {
		t.Fatalf("locations: %v", paths)
	}
	if a := find("parent", "match=name"); len(a.Groups) != 1 {
		t.Fatalf("same name: %+v", a)
	}
	if a := find("parent", "match=visual"); len(a.Groups) != 1 || len(a.Groups[0].Photos) != 3 {
		t.Fatalf("looks the same: %+v", a)
	}
	if a := find("parent", "match=visual,dimensions"); len(a.Groups) != 1 || len(a.Groups[0].Photos) != 2 {
		t.Fatalf("looks and measures the same: %+v", a)
	}
	if a := find("admin", "match=content"); len(a.Groups) != 0 {
		t.Fatalf("someone without rights sees: %+v", a)
	}
	if rec := getWith(f.handler, "/api/v1/duplicates?match=colour", "parent", nil); rec.Code != http.StatusBadRequest {
		t.Fatalf("unknown parameter: %d", rec.Code)
	}

	body := func(v any) string { b, _ := json.Marshal(v); return string(b) }
	ids := body(map[string]any{"photo_ids": []string{first, second}})
	if rec := post(f.handler, "/api/v1/duplicates/ignore", "parent", ids); rec.Code != http.StatusOK {
		t.Fatalf("ignore: %d %s", rec.Code, rec.Body)
	}
	if a := find("parent", "match=content"); len(a.Groups) != 0 {
		t.Fatalf("still listed: %+v", a)
	}
	if a := find("guest", "match=content"); len(a.Groups) != 1 {
		t.Fatalf("one user's choice reached another: %+v", a)
	}
	if a := find("parent", "match=content&include_ignored=true"); len(a.Groups) != 1 || !a.Groups[0].Ignored {
		t.Fatalf("with the ignored: %+v", a)
	}
	if rec := post(f.handler, "/api/v1/duplicates/unignore", "parent", ids); rec.Code != http.StatusOK {
		t.Fatalf("unignore: %d %s", rec.Code, rec.Body)
	}

	resolve := func(user string, keep, del string) deleteResultJSON {
		t.Helper()
		rec := post(f.handler, "/api/v1/duplicates/resolve", user,
			body(map[string]any{"groups": []any{map[string]any{"keep": []string{keep}, "delete": []string{del}}}}))
		var out deleteResultJSON
		if rec.Code == http.StatusOK {
			_ = json.Unmarshal(rec.Body.Bytes(), &out)
		}
		return out
	}
	if out := resolve("guest", first, second); out.Deleted != 0 || len(bin.moved) != 0 {
		t.Fatalf("a reader deleted: %+v", out)
	}
	if out := resolve("parent", "nothing", second); out.Deleted != 0 || len(bin.moved) != 0 {
		t.Fatalf("deleted without a keeper: %+v", out)
	}
	if out := resolve("parent", first, second); out.Deleted != 1 || len(bin.moved) != 1 {
		t.Fatalf("resolve: %+v", out)
	}
	if _, err := os.Stat(filepath.Join(lib, "one.jpg")); err != nil {
		t.Fatalf("the kept file is gone: %v", err)
	}
	if a := find("parent", "match=content"); len(a.Groups) != 0 {
		t.Fatalf("after deleting: %+v", a)
	}
}
