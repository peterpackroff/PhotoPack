package notify

import (
	"context"
	"crypto/ecdh"
	"crypto/rand"
	"path/filepath"
	"testing"

	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

func TestAddedCountsOncePerUserAndSkipsOwnAndHidden(t *testing.T) {
	ctx := context.Background()
	st, err := store.Open(filepath.Join(t.TempDir(), "index.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	if err := st.AddFolder(ctx, store.Folder{ID: "f", Name: "Ferie", RootPath: t.TempDir()}); err != nil {
		t.Fatal(err)
	}
	// anna chose the folder and one below it, and may not read "secret"; bo uploaded the photo.
	if err := st.SetNotifyFolders(ctx, "anna", []store.NotifyFolder{{FolderID: "f"}, {FolderID: "f", Path: "it"}}, map[string][]string{"f": {"secret"}}); err != nil {
		t.Fatal(err)
	}
	if err := st.SetNotifyFolders(ctx, "bo", []store.NotifyFolder{{FolderID: "f"}}, nil); err != nil {
		t.Fatal(err)
	}
	if err := st.SetUploaded(ctx, "1", "bo"); err != nil {
		t.Fatal(err)
	}
	n := New(ctx, st, nil)
	photos := []store.Photo{{ID: "1", FolderID: "f", RelPath: "it/a.jpg"}, {ID: "2", FolderID: "f", RelPath: "secret/b.jpg"}}
	n.Added("f", photos)
	n.Added("f", photos)
	if len(n.pending) != 2 {
		t.Fatalf("pending: %v", n.pending)
	}
	if got := len(n.pending[target{"anna", "f", ""}].ids); got != 1 {
		t.Errorf("anna: %d", got)
	}
	if got := len(n.pending[target{"bo", "f", ""}].ids); got != 1 {
		t.Errorf("bo: %d", got)
	}
}

func TestEncryptAndEndpoints(t *testing.T) {
	key, err := ecdh.P256().GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	body, err := encrypt([]byte("hello"), b64.EncodeToString(key.PublicKey().Bytes()), b64.EncodeToString(make([]byte, 16)))
	if err != nil || len(body) != 16+4+1+65+5+1+16 {
		t.Fatalf("%d %v", len(body), err)
	}
	if !ValidEndpoint("https://web.push.apple.com/abc") || ValidEndpoint("https://example.com/abc") || ValidEndpoint("http://fcm.googleapis.com/x") {
		t.Error("endpoints")
	}
}
