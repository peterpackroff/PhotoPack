package httpapi

// The second step of a login in a browser (WebAuthn). A browser sends the header Sec-Fetch-Site with every request, the
// apps do not. A request from a browser gets to the library only with the cookie that this file hands out after the
// passkey was used. The pages for administration keep their own login.

import (
	"crypto"
	"crypto/ecdsa"
	"crypto/hmac"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"errors"
	"log"
	"net"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

const (
	passCookie    = "pp2"
	passLifetime  = 12 * time.Hour
	passKept      = 30 * 24 * time.Hour // when the user has chosen not to be asked every time
	challengeLife = 5 * time.Minute
	rememberedFor = 400 * 24 * time.Hour // as long as the cookie that a browser is known by
	algES256      = -7
	algRS256      = -257
)

type challenge struct {
	value   string
	expires time.Time
}

func (s *Server) passkeyRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /api/v1/web/passkey", s.withUser(s.passkeyState))
	mux.HandleFunc("POST /api/v1/web/passkey/challenge", s.withUser(s.passkeyChallenge))
	mux.HandleFunc("POST /api/v1/web/passkey/register", s.withUser(s.passkeyRegister))
	mux.HandleFunc("POST /api/v1/web/passkey/verify", s.withUser(s.passkeyVerify))
	mux.HandleFunc("DELETE /api/v1/web/passkey", s.withUser(s.passkeyRemove))
}

// secondStepDone is false for a request from a browser that has not used the passkey.
func (s *Server) secondStepDone(r *http.Request, u access.User) bool {
	if r.Header.Get("Sec-Fetch-Site") == "" {
		return true
	}
	p := r.URL.Path
	if p == "/api/v1/me" || strings.HasPrefix(p, "/api/v1/web/") || strings.HasPrefix(p, "/api/v1/rename") ||
		strings.HasPrefix(p, "/api/v1/admin/") ||
		// The app file takes the login and the personal link; the page on the phone has no way to use the passkey.
		p == "/api/v1/app/android" {
		return true
	}
	// The pages for administration (/tags) show photos too.
	if u.Admin && r.Method == http.MethodGet && (p == "/api/v1/photos" || strings.HasSuffix(p, "/thumbnail")) {
		return true
	}
	return s.passValid(r, u) || s.remembered(r, u)
}

// A browser that the passkey has been used in is remembered: there the login of DSM is enough from then on.
func rememberKey(u access.User, device string) string {
	return "second:" + u.ID + ":" + hashed(device)
}

func (s *Server) remember(r *http.Request, u access.User) {
	c, err := r.Cookie(deviceCookie)
	if err != nil || c.Value == "" {
		return
	}
	if err := s.deps.Store.SetMeta(r.Context(), rememberKey(u, c.Value), s.now().UTC().Format(time.RFC3339)); err != nil {
		log.Printf("a browser could not be remembered: %v", err)
	}
}

func (s *Server) remembered(r *http.Request, u access.User) bool {
	c, err := r.Cookie(deviceCookie)
	if err != nil || c.Value == "" {
		return false
	}
	v, err := s.deps.Store.Meta(r.Context(), rememberKey(u, c.Value))
	if err != nil {
		return false
	}
	when, err := time.Parse(time.RFC3339, v)
	return err == nil && s.now().Sub(when) < rememberedFor
}

// passMAC signs a user, a DSM session and an end time together: the cookie is good for no other login.
func (s *Server) passMAC(r *http.Request, u access.User, expires int64) []byte {
	sid := ""
	if c, err := r.Cookie("id"); err == nil {
		sid = c.Value
	}
	mac := hmac.New(sha256.New, s.passSigningKey())
	for _, part := range []string{u.ID, sid, strconv.FormatInt(expires, 10)} {
		mac.Write([]byte(part))
		mac.Write([]byte{0})
	}
	return mac.Sum(nil)
}

// passSigningKey is made anew when PhotoPack starts: the passkey is then asked for again.
func (s *Server) passSigningKey() []byte {
	s.passMu.Lock()
	defer s.passMu.Unlock()
	if s.passKey == nil {
		key := make([]byte, 32)
		if _, err := rand.Read(key); err != nil {
			panic(err)
		}
		s.passKey = key
	}
	return s.passKey
}

func (s *Server) passValid(r *http.Request, u access.User) bool {
	c, err := r.Cookie(passCookie)
	if err != nil {
		return false
	}
	when, sum, found := strings.Cut(c.Value, ".")
	if !found {
		return false
	}
	expires, err := strconv.ParseInt(when, 10, 64)
	if err != nil || s.now().Unix() > expires {
		return false
	}
	got, err := base64.RawURLEncoding.DecodeString(sum)
	return err == nil && hmac.Equal(got, s.passMAC(r, u, expires))
}

func (s *Server) givePass(w http.ResponseWriter, r *http.Request, u access.User, keep bool) {
	lifetime := passLifetime
	if keep {
		lifetime = passKept
	}
	expires := s.now().Add(lifetime).Unix()
	http.SetCookie(w, &http.Cookie{
		Name: passCookie, Value: strconv.FormatInt(expires, 10) + "." + base64.RawURLEncoding.EncodeToString(s.passMAC(r, u, expires)),
		Path: "/", MaxAge: int(lifetime / time.Second), HttpOnly: true, SameSite: http.SameSiteStrictMode,
		Secure: scheme(r) == "https",
	})
	w.WriteHeader(http.StatusNoContent)
}

func scheme(r *http.Request) string {
	if r.Header.Get("X-Forwarded-Proto") == "http" {
		return "http"
	}
	if r.Header.Get("X-Forwarded-Proto") == "https" || r.TLS != nil {
		return "https"
	}
	return "http"
}

// relyingParty is the name of the address that the browser shows: a passkey belongs to it.
func relyingParty(r *http.Request) string {
	if host, _, err := net.SplitHostPort(r.Host); err == nil {
		return host
	}
	return r.Host
}

func (s *Server) passkeyState(w http.ResponseWriter, r *http.Request, u access.User) {
	keys, err := s.deps.Store.Passkeys(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the passkeys")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"registered": len(keys) > 0, "verified": s.passValid(r, u) || s.remembered(r, u)})
}

func (s *Server) passkeyChallenge(w http.ResponseWriter, r *http.Request, u access.User) {
	keys, err := s.deps.Store.Passkeys(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the passkeys")
		return
	}
	raw := make([]byte, 32)
	if _, err := rand.Read(raw); err != nil {
		writeError(w, http.StatusInternalServerError, "could not make a challenge")
		return
	}
	value := base64.RawURLEncoding.EncodeToString(raw)
	s.passMu.Lock()
	if s.challenges == nil {
		s.challenges = map[string]challenge{}
	}
	s.challenges[u.ID] = challenge{value: value, expires: s.now().Add(challengeLife)}
	s.passMu.Unlock()
	ids := []string{}
	for _, k := range keys {
		ids = append(ids, k.ID)
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"challenge": value, "rp_id": relyingParty(r), "ids": ids, "user_name": u.Name,
		"user_id": base64.RawURLEncoding.EncodeToString([]byte(u.ID)),
	})
}

type assertionJSON struct {
	ID         string `json:"id"`
	ClientData string `json:"client_data"`
	AuthData   string `json:"auth_data"`
	Signature  string `json:"signature"`  // only when a passkey is used
	PublicKey  string `json:"public_key"` // only when a passkey is made
	Algorithm  int    `json:"algorithm"`  // only when a passkey is made
	Keep       bool   `json:"keep"`       // do not ask again for as long as the login is remembered
}

// checkCeremony reads what the browser answered and checks that it is the answer to this server's challenge, made at
// this address, by a person who was recognised (user verification). It takes the challenge: each is good once.
func (s *Server) checkCeremony(r *http.Request, u access.User, kind string) (a assertionJSON, authData, clientData []byte, err error) {
	bad := errors.New("the passkey was not accepted")
	if err := json.NewDecoder(http.MaxBytesReader(nil, r.Body, 1<<16)).Decode(&a); err != nil {
		return a, nil, nil, bad
	}
	clientData, err1 := base64.RawURLEncoding.DecodeString(a.ClientData)
	authData, err2 := base64.RawURLEncoding.DecodeString(a.AuthData)
	if err1 != nil || err2 != nil || len(authData) < 37 || a.ID == "" {
		return a, nil, nil, bad
	}
	var client struct {
		Type      string `json:"type"`
		Challenge string `json:"challenge"`
		Origin    string `json:"origin"`
	}
	if json.Unmarshal(clientData, &client) != nil {
		return a, nil, nil, bad
	}
	s.passMu.Lock()
	want, ok := s.challenges[u.ID]
	delete(s.challenges, u.ID)
	s.passMu.Unlock()
	if !ok || s.now().After(want.expires) || client.Challenge != want.value || client.Type != kind ||
		client.Origin != scheme(r)+"://"+r.Host {
		return a, nil, nil, bad
	}
	rp := sha256.Sum256([]byte(relyingParty(r)))
	const present, verified = 0x01, 0x04
	if !hmac.Equal(rp[:], authData[:32]) || authData[32]&present == 0 || authData[32]&verified == 0 {
		return a, nil, nil, bad
	}
	_ = binary.BigEndian.Uint32(authData[33:37]) // the counter: passkeys that are synced between devices leave it at 0
	return a, authData, clientData, nil
}

func (s *Server) passkeyRegister(w http.ResponseWriter, r *http.Request, u access.User) {
	keys, err := s.deps.Store.Passkeys(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the passkeys")
		return
	}
	// With a passkey in place, the password alone adds no other one.
	if len(keys) > 0 && !s.passValid(r, u) {
		writeError(w, http.StatusForbidden, "use a passkey first")
		return
	}
	a, _, _, err := s.checkCeremony(r, u, "webauthn.create")
	if err != nil {
		writeError(w, http.StatusForbidden, err.Error())
		return
	}
	der, err := base64.RawURLEncoding.DecodeString(a.PublicKey)
	if err != nil || (a.Algorithm != algES256 && a.Algorithm != algRS256) {
		writeError(w, http.StatusBadRequest, "this kind of passkey is not supported")
		return
	}
	if _, err := x509.ParsePKIXPublicKey(der); err != nil {
		writeError(w, http.StatusBadRequest, "this kind of passkey is not supported")
		return
	}
	if err := s.deps.Store.AddPasskey(r.Context(), store.Passkey{ID: a.ID, UserID: u.ID, PublicKey: der, Algorithm: a.Algorithm}); err != nil {
		writeError(w, http.StatusInternalServerError, "could not keep the passkey")
		return
	}
	s.mailOwner(r, u, "PhotoPack: Face ID was set up",
		"Face ID was set up for your account "+u.Name+" in PhotoPack.\n\n"+
			"Time: "+s.now().Format("2 January 2006 15:04 MST")+"\nBrowser: "+clip(r.UserAgent())+"\n\n"+
			"If it was not you, change your password and ask your administrator for help.")
	s.remember(r, u)
	s.givePass(w, r, u, a.Keep)
}

func (s *Server) passkeyVerify(w http.ResponseWriter, r *http.Request, u access.User) {
	keys, err := s.deps.Store.Passkeys(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not read the passkeys")
		return
	}
	a, authData, clientData, err := s.checkCeremony(r, u, "webauthn.get")
	if err != nil {
		writeError(w, http.StatusForbidden, err.Error())
		return
	}
	signature, err := base64.RawURLEncoding.DecodeString(a.Signature)
	if err != nil {
		writeError(w, http.StatusForbidden, "the passkey was not accepted")
		return
	}
	clientSum := sha256.Sum256(clientData)
	signed := sha256.Sum256(append(append([]byte{}, authData...), clientSum[:]...))
	for _, k := range keys {
		if k.ID == a.ID && signatureGood(k, signed[:], signature) {
			s.remember(r, u)
			s.givePass(w, r, u, a.Keep)
			return
		}
	}
	writeError(w, http.StatusForbidden, "the passkey was not accepted")
}

func signatureGood(k store.Passkey, digest, signature []byte) bool {
	key, err := x509.ParsePKIXPublicKey(k.PublicKey)
	if err != nil {
		return false
	}
	switch pub := key.(type) {
	case *ecdsa.PublicKey:
		return k.Algorithm == algES256 && ecdsa.VerifyASN1(pub, digest, signature)
	case *rsa.PublicKey:
		return k.Algorithm == algRS256 && rsa.VerifyPKCS1v15(pub, crypto.SHA256, digest, signature) == nil
	}
	return false
}

// passkeyRemove forgets the passkeys of the user: the next login in a browser makes a new one.
func (s *Server) passkeyRemove(w http.ResponseWriter, r *http.Request, u access.User) {
	if !s.secondStepDone(r, u) || (r.Header.Get("Sec-Fetch-Site") != "" && !s.passValid(r, u)) {
		writeError(w, http.StatusForbidden, "use a passkey first")
		return
	}
	if err := s.deps.Store.RemovePasskeys(r.Context(), u.ID); err != nil {
		writeError(w, http.StatusInternalServerError, "could not remove the passkeys")
		return
	}
	// The browsers are forgotten with the passkeys.
	kept, err := s.deps.Store.MetaPrefix(r.Context(), "second:"+u.ID+":")
	for device := range kept {
		if err == nil {
			err = s.deps.Store.SetMeta(r.Context(), "second:"+u.ID+":"+device, "")
		}
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not forget the browsers")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}
