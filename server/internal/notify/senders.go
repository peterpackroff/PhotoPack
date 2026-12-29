package notify

import (
	"bytes"
	"context"
	"crypto"
	"crypto/aes"
	"crypto/cipher"
	"crypto/ecdh"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/hkdf"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

var b64 = base64.RawURLEncoding

var httpClient = &http.Client{
	Timeout:       30 * time.Second,
	CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
}

// PushServices are the only hosts that a browser may ask to be sent to: the address comes from the browser, and the
// server must not be made to call anything else.
var PushServices = []string{"fcm.googleapis.com", "updates.push.services.mozilla.com", "web.push.apple.com", ".push.apple.com", ".notify.windows.com"}

// ValidEndpoint says whether the address of a browser is one of a push service.
func ValidEndpoint(endpoint string) bool {
	u, err := url.Parse(endpoint)
	if err != nil || u.Scheme != "https" || u.User != nil || u.Port() != "" {
		return false
	}
	for _, h := range PushServices {
		if u.Hostname() == h || strings.HasPrefix(h, ".") && strings.HasSuffix(u.Hostname(), h) {
			return true
		}
	}
	return false
}

// signJWT signs a token of the claims with an ECDSA (ES256) or RSA (RS256) key.
func signJWT(key crypto.Signer, header, claims map[string]any) (string, error) {
	head, err := json.Marshal(header)
	if err != nil {
		return "", err
	}
	body, err := json.Marshal(claims)
	if err != nil {
		return "", err
	}
	signed := b64.EncodeToString(head) + "." + b64.EncodeToString(body)
	hash := sha256.Sum256([]byte(signed))
	var signature []byte
	switch k := key.(type) {
	case *ecdsa.PrivateKey:
		r, s, err := ecdsa.Sign(rand.Reader, k, hash[:])
		if err != nil {
			return "", err
		}
		signature = make([]byte, 64)
		r.FillBytes(signature[:32])
		s.FillBytes(signature[32:])
	case *rsa.PrivateKey:
		signature, err = rsa.SignPKCS1v15(rand.Reader, k, crypto.SHA256, hash[:])
		if err != nil {
			return "", err
		}
	default:
		return "", errors.New("a key of an unknown kind")
	}
	return signed + "." + b64.EncodeToString(signature), nil
}

func readKey(pemText []byte) (crypto.Signer, error) {
	block, _ := pem.Decode(pemText)
	if block == nil {
		return nil, errors.New("not a key")
	}
	key, err := x509.ParsePKCS8PrivateKey(block.Bytes)
	if err != nil {
		return nil, err
	}
	signer, ok := key.(crypto.Signer)
	if !ok {
		return nil, errors.New("not a key that signs")
	}
	return signer, nil
}

func send(req *http.Request) (int, []byte, error) {
	res, err := httpClient.Do(req)
	if err != nil {
		return 0, nil, err
	}
	defer res.Body.Close()
	data, _ := io.ReadAll(io.LimitReader(res.Body, 4096))
	return res.StatusCode, data, nil
}

// ---- browsers (Web Push: RFC 8030, 8291 and 8292) ----

// WebPush sends to browsers. It needs no account: the server makes a key of its own.
type WebPush struct {
	key *ecdsa.PrivateKey
	// Public is the key that a browser subscribes with.
	Public string
}

// NewWebPush reads the key kept in the index, and makes it the first time.
func NewWebPush(ctx context.Context, st *store.Store) (*WebPush, error) {
	kept, err := st.Meta(ctx, "webpush_key")
	if err != nil {
		return nil, err
	}
	var key *ecdsa.PrivateKey
	if kept == "" {
		if key, err = ecdsa.GenerateKey(elliptic.P256(), rand.Reader); err != nil {
			return nil, err
		}
		der, err := x509.MarshalPKCS8PrivateKey(key)
		if err != nil {
			return nil, err
		}
		if err := st.SetMeta(ctx, "webpush_key", base64.StdEncoding.EncodeToString(der)); err != nil {
			return nil, err
		}
	} else {
		der, err := base64.StdEncoding.DecodeString(kept)
		if err != nil {
			return nil, err
		}
		parsed, err := x509.ParsePKCS8PrivateKey(der)
		if err != nil {
			return nil, err
		}
		var ok bool
		if key, ok = parsed.(*ecdsa.PrivateKey); !ok {
			return nil, errors.New("the key for browsers is of the wrong kind")
		}
	}
	public, err := key.PublicKey.ECDH()
	if err != nil {
		return nil, err
	}
	return &WebPush{key: key, Public: b64.EncodeToString(public.Bytes())}, nil
}

// Send implements Sender.
func (w *WebPush) Send(ctx context.Context, d store.NotifyDevice, m Message) error {
	if !ValidEndpoint(d.Token) {
		return ErrGone
	}
	plain, err := json.Marshal(m)
	if err != nil {
		return err
	}
	body, err := encrypt(plain, d.P256dh, d.Auth)
	if err != nil {
		return ErrGone // the keys of the browser cannot be used
	}
	u, _ := url.Parse(d.Token)
	token, err := signJWT(w.key, map[string]any{"typ": "JWT", "alg": "ES256"},
		map[string]any{"aud": u.Scheme + "://" + u.Host, "exp": time.Now().Add(12 * time.Hour).Unix(), "sub": "https://github.com/peterpackroff/PhotoPack"})
	if err != nil {
		return err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, d.Token, bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "vapid t="+token+", k="+w.Public)
	req.Header.Set("Content-Encoding", "aes128gcm")
	req.Header.Set("Content-Type", "application/octet-stream")
	req.Header.Set("TTL", "86400")
	status, _, err := send(req)
	switch {
	case err != nil:
		return err
	case status == http.StatusNotFound || status == http.StatusGone:
		return ErrGone
	case status >= 300:
		return fmt.Errorf("the push service answered %d", status)
	}
	return nil
}

// encrypt makes the body that only the browser can read (RFC 8291).
func encrypt(plain []byte, p256dh, auth string) ([]byte, error) {
	theirs, err := b64.DecodeString(strings.TrimRight(p256dh, "="))
	if err != nil {
		return nil, err
	}
	secret, err := b64.DecodeString(strings.TrimRight(auth, "="))
	if err != nil {
		return nil, err
	}
	public, err := ecdh.P256().NewPublicKey(theirs)
	if err != nil {
		return nil, err
	}
	own, err := ecdh.P256().GenerateKey(rand.Reader)
	if err != nil {
		return nil, err
	}
	shared, err := own.ECDH(public)
	if err != nil {
		return nil, err
	}
	salt := make([]byte, 16)
	if _, err := rand.Read(salt); err != nil {
		return nil, err
	}
	ownPublic := own.PublicKey().Bytes()
	info := "WebPush: info\x00" + string(theirs) + string(ownPublic)
	ikm, err := hkdf.Key(sha256.New, shared, secret, info, 32)
	if err != nil {
		return nil, err
	}
	cek, err := hkdf.Key(sha256.New, ikm, salt, "Content-Encoding: aes128gcm\x00", 16)
	if err != nil {
		return nil, err
	}
	nonce, err := hkdf.Key(sha256.New, ikm, salt, "Content-Encoding: nonce\x00", 12)
	if err != nil {
		return nil, err
	}
	block, err := aes.NewCipher(cek)
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	out := append(salt, binary.BigEndian.AppendUint32(nil, 4096)...)
	out = append(out, byte(len(ownPublic)))
	out = append(out, ownPublic...)
	return gcm.Seal(out, nonce, append(plain, 2), nil), nil
}

// ---- iPhone (APNs) ----

// APNs sends to iPhones, with a key of the owner's Apple developer account.
type APNs struct {
	key    crypto.Signer
	keyID  string
	teamID string
	topic  string

	mu    sync.Mutex
	token string
	made  time.Time
}

// NewAPNs reads apns.p8 and apns.json ({"key_id": "...", "team_id": "..."}) in dir. Without them it returns nil.
func NewAPNs(dir string) (*APNs, error) {
	pemText, err := os.ReadFile(filepath.Join(dir, "apns.p8"))
	if errors.Is(err, os.ErrNotExist) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	data, err := os.ReadFile(filepath.Join(dir, "apns.json"))
	if err != nil {
		return nil, err
	}
	var cfg struct {
		KeyID  string `json:"key_id"`
		TeamID string `json:"team_id"`
		Topic  string `json:"topic"`
	}
	if err := json.Unmarshal(data, &cfg); err != nil {
		return nil, err
	}
	if cfg.Topic == "" {
		cfg.Topic = "io.github.vandmollevej.photopack"
	}
	key, err := readKey(pemText)
	if err != nil {
		return nil, err
	}
	return &APNs{key: key, keyID: cfg.KeyID, teamID: cfg.TeamID, topic: cfg.Topic}, nil
}

// bearer gives the token of the server; Apple wants the same one for a while.
func (a *APNs) bearer() (string, error) {
	a.mu.Lock()
	defer a.mu.Unlock()
	if a.token != "" && time.Since(a.made) < 40*time.Minute {
		return a.token, nil
	}
	now := time.Now()
	token, err := signJWT(a.key, map[string]any{"alg": "ES256", "kid": a.keyID}, map[string]any{"iss": a.teamID, "iat": now.Unix()})
	if err != nil {
		return "", err
	}
	a.token, a.made = token, now
	return token, nil
}

// Send implements Sender.
func (a *APNs) Send(ctx context.Context, d store.NotifyDevice, m Message) error {
	host := "https://api.push.apple.com"
	if d.Sandbox {
		host = "https://api.sandbox.push.apple.com"
	}
	body, err := json.Marshal(map[string]any{
		"aps":       map[string]any{"alert": map[string]string{"title": m.Title, "body": m.Body}, "sound": "default"},
		"folder_id": m.FolderID, "path": m.Path,
	})
	if err != nil {
		return err
	}
	token, err := a.bearer()
	if err != nil {
		return err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, host+"/3/device/"+url.PathEscape(d.Token), bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("authorization", "bearer "+token)
	req.Header.Set("apns-topic", a.topic)
	req.Header.Set("apns-push-type", "alert")
	status, answer, err := send(req)
	switch {
	case err != nil:
		return err
	case status == http.StatusGone || bytes.Contains(answer, []byte("BadDeviceToken")):
		return ErrGone
	case status >= 300:
		return fmt.Errorf("Apple answered %d %s", status, answer)
	}
	return nil
}

// ---- Android (Firebase Cloud Messaging) ----

// FCMApp is what the Android app needs to ask Firebase for its token. None of it is secret.
type FCMApp struct {
	ProjectID string `json:"project_id"`
	AppID     string `json:"app_id"`
	APIKey    string `json:"api_key"`
	SenderID  string `json:"sender_id"`
}

// FCM sends to Android phones, with a service account of the owner's Firebase project.
type FCM struct {
	// App is given to the Android app.
	App   FCMApp
	key   crypto.Signer
	email string

	mu      sync.Mutex
	token   string
	expires time.Time
}

// NewFCM reads firebase.json (the key of the service account) and firebase-app.json in dir. Without them it returns nil.
func NewFCM(dir string) (*FCM, error) {
	data, err := os.ReadFile(filepath.Join(dir, "firebase.json"))
	if errors.Is(err, os.ErrNotExist) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	var account struct {
		PrivateKey  string `json:"private_key"`
		ClientEmail string `json:"client_email"`
	}
	if err := json.Unmarshal(data, &account); err != nil {
		return nil, err
	}
	f := &FCM{email: account.ClientEmail}
	if f.key, err = readKey([]byte(account.PrivateKey)); err != nil {
		return nil, err
	}
	app, err := os.ReadFile(filepath.Join(dir, "firebase-app.json"))
	if err != nil {
		return nil, err
	}
	if err := json.Unmarshal(app, &f.App); err != nil {
		return nil, err
	}
	return f, nil
}

func (f *FCM) bearer(ctx context.Context) (string, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.token != "" && time.Now().Before(f.expires) {
		return f.token, nil
	}
	const tokenURL = "https://oauth2.googleapis.com/token"
	now := time.Now()
	assertion, err := signJWT(f.key, map[string]any{"alg": "RS256", "typ": "JWT"}, map[string]any{
		"iss": f.email, "scope": "https://www.googleapis.com/auth/firebase.messaging", "aud": tokenURL,
		"iat": now.Unix(), "exp": now.Add(time.Hour).Unix(),
	})
	if err != nil {
		return "", err
	}
	form := url.Values{"grant_type": {"urn:ietf:params:oauth:grant-type:jwt-bearer"}, "assertion": {assertion}}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, tokenURL, strings.NewReader(form.Encode()))
	if err != nil {
		return "", err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	status, answer, err := send(req)
	if err != nil {
		return "", err
	}
	var got struct {
		AccessToken string `json:"access_token"`
		ExpiresIn   int    `json:"expires_in"`
	}
	if status != http.StatusOK || json.Unmarshal(answer, &got) != nil || got.AccessToken == "" {
		return "", fmt.Errorf("Google answered %d", status)
	}
	f.token, f.expires = got.AccessToken, now.Add(time.Duration(got.ExpiresIn-60)*time.Second)
	return f.token, nil
}

// Send implements Sender.
func (f *FCM) Send(ctx context.Context, d store.NotifyDevice, m Message) error {
	token, err := f.bearer(ctx)
	if err != nil {
		return err
	}
	body, err := json.Marshal(map[string]any{"message": map[string]any{
		"token":        d.Token,
		"notification": map[string]string{"title": m.Title, "body": m.Body},
		"data":         map[string]string{"folder_id": m.FolderID, "path": m.Path},
	}})
	if err != nil {
		return err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost,
		"https://fcm.googleapis.com/v1/projects/"+url.PathEscape(f.App.ProjectID)+"/messages:send", bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("Content-Type", "application/json")
	status, answer, err := send(req)
	switch {
	case err != nil:
		return err
	case status == http.StatusNotFound || bytes.Contains(answer, []byte("UNREGISTERED")):
		return ErrGone
	case status >= 300:
		return fmt.Errorf("Google answered %d", status)
	}
	return nil
}
