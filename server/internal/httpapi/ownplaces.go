package httpapi

// The places that people make themselves (a circle on the map with a name and an icon), the address search and the street
// map that are used to make them, and the permissions that an administrator sets in the window at /photopack/permissions.

import (
	"bytes"
	"context"
	"crypto/sha256"
	_ "embed"
	"encoding/base64"
	"encoding/json"
	"io"
	"math"
	"net/http"
	"net/url"
	"os"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/dsm"
	"github.com/Vandmollevej/PhotoPack/server/internal/geo"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

//go:embed permissions.html
var permissionsPageHTML string

//go:embed permissions.js
var permissionsPageJS string

//go:embed permissions.css
var permissionsCSSFile string

// The window follows DSM's own design. Line endings as the browser reads them, so that the hash of the policy fits.
var permissionsPageCSS = strings.ReplaceAll(permissionsCSSFile, "\r\n", "\n")

// cspHash allows exactly this script or style in a page.
func cspHash(s string) string {
	sum := sha256.Sum256([]byte(s))
	return "'sha256-" + base64.StdEncoding.EncodeToString(sum[:]) + "'"
}

var permissionsPolicy = func() string {
	return "default-src 'none'; connect-src 'self'; style-src " + cspHash(permissionsPageCSS) + "; script-src " + cspHash(inlineScript(permissionsPageJS)) +
		"; img-src data:; form-action 'none'; frame-ancestors 'self'; base-uri 'none'"
}()

func (s *Server) ownPlaceRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /api/v1/myplaces", s.withUser(s.ownPlaces))
	mux.HandleFunc("POST /api/v1/myplaces", s.withUser(s.addOwnPlace))
	mux.HandleFunc("GET /api/v1/addresses", s.withUser(s.addresses))
	mux.HandleFunc("GET /api/v1/tiles/{z}/{x}/{y}", s.withUser(s.tile))
	mux.HandleFunc("GET /permissions", func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Content-Security-Policy", permissionsPolicy)
		w.Header().Set("Cache-Control", "no-store")
		_, _ = w.Write([]byte("<!doctype html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n" +
			"<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n<title>PhotoPack - Permissions</title>\n<style>" +
			permissionsPageCSS + "</style>\n</head>\n<body>\n" + permissionsPageHTML + "<script>" + inlineScript(permissionsPageJS) + "</script>\n</body>\n</html>\n"))
	})
	admin := func(h userHandler) http.HandlerFunc {
		return s.withUser(func(w http.ResponseWriter, r *http.Request, u access.User) {
			if requireAdmin(w, u) {
				h(w, r, u)
			}
		})
	}
	mux.HandleFunc("GET /api/v1/admin/permissions", admin(s.permissionList))
	mux.HandleFunc("PUT /api/v1/admin/permissions", admin(s.setPermission))
	mux.HandleFunc("GET /api/v1/admin/activity", admin(s.activityList))
	mux.HandleFunc("GET /api/v1/admin/invite", admin(s.inviteList))
	mux.HandleFunc("GET /api/v1/admin/invite/mails/{mail}", admin(s.inviteMail))
	mux.HandleFunc("PUT /api/v1/admin/invite/texts", admin(s.setMailTexts))
	mux.HandleFunc("GET /mails", s.mailsPage)
	mux.HandleFunc("PUT /api/v1/admin/invite", admin(s.setInvite))
	mux.HandleFunc("POST /api/v1/admin/invite", admin(s.invite))
	mux.HandleFunc("PUT /api/v1/admin/app/android", admin(s.putAndroidApp))
	mux.HandleFunc("GET /api/v1/app/android", s.withUser(s.androidApp))
	mux.HandleFunc("GET /app", s.appPage)
}

// permission returns what the user may do: an administrator may do everything.
func (s *Server) permission(ctx context.Context, u access.User) (store.Permission, error) {
	if u.Admin {
		return store.Permission{UseApp: true, CreatePlaces: true, EditShared: true, CreateTags: true, ManageTags: true, NamePeople: true}, nil
	}
	return s.deps.Store.PermissionOf(ctx, u.ID)
}

// hasNewTag says whether one of the tags is on no photo that the user can see.
func (s *Server) hasNewTag(r *http.Request, u access.User, tags []string) (bool, error) {
	ids, err := s.visibleFolderIDs(r, u)
	if err != nil {
		return false, err
	}
	known, err := s.deps.Store.Tags(r.Context(), ids)
	if err != nil {
		return false, err
	}
	made, err := s.deps.Store.TagsMade(r.Context())
	if err != nil {
		return false, err
	}
	for _, t := range tags {
		found := slices.ContainsFunc(made, func(m string) bool { return strings.EqualFold(m, t) })
		for _, k := range known {
			found = found || strings.EqualFold(k.Name, t)
		}
		if !found {
			return true, nil
		}
	}
	return false, nil
}

type ownPlaceJSON struct {
	ID        string  `json:"id"`
	Name      string  `json:"name"`
	Icon      string  `json:"icon"`
	Latitude  float64 `json:"latitude"`
	Longitude float64 `json:"longitude"`
	Radius    float64 `json:"radius"`
	Count     int     `json:"count"`
	First     string  `json:"first,omitempty"`
	Last      string  `json:"last,omitempty"`
	Picture   string  `json:"picture,omitempty"`
}

type addressJSON struct {
	Address   string  `json:"address"`
	Country   string  `json:"country,omitempty"`
	Latitude  float64 `json:"latitude"`
	Longitude float64 `json:"longitude"`
	// Place is the town the position is in, as the photos taken there say it, and CountryName its country in words.
	Place       string `json:"place,omitempty"`
	CountryName string `json:"country_name,omitempty"`
	// Street is the road of the address without a number; only for the address at a position.
	Street string `json:"street,omitempty"`
}

// locate fills in the country and the town of an address from its position, which is done here and asks nobody.
func (a *addressJSON) locate() {
	lookup, err := geo.Default()
	if err != nil {
		return
	}
	at := lookup.Find(a.Latitude, a.Longitude)
	a.Country, a.Place, a.CountryName = at.Country, at.City, lookup.Name(at.Country)
}

// knownAddresses keeps what Nominatim said about a position, so that a photo that is looked at again asks nobody. It is
// emptied when it is full.
var knownAddresses = struct {
	sync.Mutex
	at map[string]addressJSON
}{at: map[string]addressJSON{}}

const maxKnownAddresses = 5000

func (s *Server) ownPlaces(w http.ResponseWriter, r *http.Request, u access.User) {
	fail := func() { writeError(w, http.StatusInternalServerError, "could not read the places") }
	ids, err := s.visibleFolderIDs(r, u)
	if err != nil {
		fail()
		return
	}
	places, err := s.deps.Store.OwnPlaces(r.Context())
	if err != nil {
		fail()
		return
	}
	recent, err := s.deps.Store.RecentAddresses(r.Context())
	if err != nil {
		fail()
		return
	}
	allowed, err := s.permission(r.Context(), u)
	if err != nil {
		fail()
		return
	}
	out := struct {
		Places    []ownPlaceJSON `json:"places"`
		Addresses []addressJSON  `json:"addresses"`
		CanCreate bool           `json:"can_create"`
	}{Places: []ownPlaceJSON{}, Addresses: []addressJSON{}, CanCreate: allowed.CreatePlaces}
	for _, p := range places {
		n, first, last, err := s.deps.Store.CountOwnPlace(r.Context(), ids, p)
		if err != nil {
			fail()
			return
		}
		j := ownPlaceJSON{ID: p.ID, Name: p.Name, Icon: p.Icon, Latitude: p.Latitude, Longitude: p.Longitude, Radius: p.Radius, Count: n, Picture: p.Picture}
		if n > 0 {
			j.First, j.Last = first.Format(time.RFC3339), last.Format(time.RFC3339)
		}
		out.Places = append(out.Places, j)
	}
	for _, a := range recent {
		out.Addresses = append(out.Addresses, addressJSON{Address: a.Address, Country: a.Country, Latitude: a.Latitude, Longitude: a.Longitude})
	}
	writeJSON(w, http.StatusOK, out)
}

func validPosition(lat, lon float64) bool {
	return !math.IsNaN(lat) && !math.IsNaN(lon) && math.Abs(lat) <= 90 && math.Abs(lon) <= 180
}

// validIcon is the shape of the name of a Material Symbol.
func validIcon(name string) bool {
	return name != "" && len(name) <= 64 && strings.Trim(name, "abcdefghijklmnopqrstuvwxyz0123456789_") == ""
}

// validPicture tells whether the text is a small JPEG in base64.
func validPicture(text string) bool {
	if len(text) > 350_000 {
		return false
	}
	raw, err := base64.StdEncoding.DecodeString(text)
	return err == nil && len(raw) <= 256<<10 && len(raw) > 3 && raw[0] == 0xff && raw[1] == 0xd8 && raw[2] == 0xff
}

func (s *Server) addOwnPlace(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		Name      string  `json:"name"`
		Icon      string  `json:"icon"`
		Latitude  float64 `json:"latitude"`
		Longitude float64 `json:"longitude"`
		Radius    float64 `json:"radius"`
		// Address is the address that was searched for, if one was: it is then shown to everyone among the last used.
		Address string `json:"address"`
		// Picture is a small square JPEG in base64, shown instead of the icon.
		Picture string `json:"picture"`
	}
	if !decodeBigJSON(w, r, &req) {
		return
	}
	allowed, err := s.permission(r.Context(), u)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not check the rights")
		return
	}
	if !allowed.CreatePlaces {
		writeError(w, http.StatusForbidden, "you may not create places")
		return
	}
	name := strings.TrimSpace(req.Name)
	if !validName(name) || !validIcon(req.Icon) || !validPosition(req.Latitude, req.Longitude) || !(req.Radius >= 10 && req.Radius <= 100_000) {
		writeError(w, http.StatusBadRequest, "a place has a name, an icon, a position and a radius of 10 m to 100 km")
		return
	}
	if req.Picture != "" && !validPicture(req.Picture) {
		writeError(w, http.StatusBadRequest, "the picture of a place is a JPEG of at most 256 KB, in base64")
		return
	}
	p, err := s.deps.Store.AddOwnPlace(r.Context(), u.ID, store.OwnPlace{Name: name, Icon: req.Icon, Latitude: req.Latitude, Longitude: req.Longitude, Radius: req.Radius, Picture: req.Picture})
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not save the place")
		return
	}
	if address := strings.TrimSpace(req.Address); address != "" && len(address) <= 300 {
		country := ""
		if lookup, err := geo.Default(); err == nil {
			country = lookup.Find(req.Latitude, req.Longitude).Country
		}
		// The place is made; an address that cannot be noted is no failure of that.
		_ = s.deps.Store.UseAddress(r.Context(), store.Address{Address: address, Country: country, Latitude: req.Latitude, Longitude: req.Longitude})
	}
	writeJSON(w, http.StatusOK, ownPlaceJSON{ID: p.ID, Name: p.Name, Icon: p.Icon, Latitude: p.Latitude, Longitude: p.Longitude, Radius: p.Radius, Picture: p.Picture})
}

var outside = &http.Client{Timeout: 8 * time.Second}

const userAgent = "PhotoPack (https://github.com/peterpackroff/PhotoPack)"

// fetch asks a service outside the NAS and returns at most limit bytes of its answer, or nil when it did not answer well.
func fetch(ctx context.Context, method, address string, body []byte, header map[string]string, limit int64) []byte {
	req, err := http.NewRequestWithContext(ctx, method, address, bytes.NewReader(body))
	if err != nil {
		return nil
	}
	req.Header.Set("User-Agent", userAgent)
	for k, v := range header {
		req.Header.Set(k, v)
	}
	res, err := outside.Do(req)
	if err != nil {
		return nil
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		return nil
	}
	data, err := io.ReadAll(io.LimitReader(res.Body, limit))
	if err != nil {
		return nil
	}
	return data
}

// addresses finds addresses and named places by a text: with Google Places when PHOTOPACK_GOOGLE_PLACES_KEY holds a key,
// else (or when Google does not answer) with OpenStreetMap's Nominatim, which does not allow a search for every letter:
// the app asks when the search is sent. With lat and lon instead of q it answers with the address at that position
// (Nominatim), for the pin that is placed on the map: none or one.
func (s *Server) addresses(w http.ResponseWriter, r *http.Request, _ access.User) {
	if r.URL.Query().Has("lat") {
		s.addressAt(w, r)
		return
	}
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	if len(q) < 2 || len(q) > 120 {
		writeError(w, http.StatusBadRequest, "q must be 2 to 120 characters")
		return
	}
	out, ok := google(r.Context(), q)
	if !ok {
		out, ok = nominatim(r.Context(), q)
	}
	if !ok {
		writeError(w, http.StatusBadGateway, "the address search did not answer")
		return
	}
	// The searches give no country code, and a place is saved with one: it is found from the position, here.
	for i := range out {
		out[i].locate()
	}
	writeJSON(w, http.StatusOK, out)
}

func (s *Server) addressAt(w http.ResponseWriter, r *http.Request) {
	lat, errLat := strconv.ParseFloat(r.URL.Query().Get("lat"), 64)
	lon, errLon := strconv.ParseFloat(r.URL.Query().Get("lon"), 64)
	if errLat != nil || errLon != nil || !validPosition(lat, lon) {
		writeError(w, http.StatusBadRequest, "lat and lon must be a position")
		return
	}
	// Five decimals are about a metre.
	key := strconv.FormatFloat(lat, 'f', 5, 64) + "," + strconv.FormatFloat(lon, 'f', 5, 64)
	knownAddresses.Lock()
	known, ok := knownAddresses.at[key]
	knownAddresses.Unlock()
	if ok {
		known.Latitude, known.Longitude = lat, lon
		writeJSON(w, http.StatusOK, []addressJSON{known})
		return
	}
	data := fetch(r.Context(), http.MethodGet, "https://nominatim.openstreetmap.org/reverse?"+url.Values{
		"lat": {r.URL.Query().Get("lat")}, "lon": {r.URL.Query().Get("lon")}, "format": {"jsonv2"},
	}.Encode(), nil, nil, 1<<20)
	if data == nil {
		writeError(w, http.StatusBadGateway, "the address search did not answer")
		return
	}
	out := []addressJSON{}
	if text := addressText(data); text != "" {
		found := addressJSON{Address: text, Latitude: lat, Longitude: lon, Street: streetOf(data)}
		found.locate()
		knownAddresses.Lock()
		if len(knownAddresses.at) >= maxKnownAddresses {
			clear(knownAddresses.at)
		}
		knownAddresses.at[key] = found
		knownAddresses.Unlock()
		out = append(out, found)
	}
	writeJSON(w, http.StatusOK, out)
}

// streetOf is the road in an answer of Nominatim's reverse search, or nothing when there is none.
func streetOf(data []byte) string {
	var answer struct {
		Address map[string]string `json:"address"`
	}
	if json.Unmarshal(data, &answer) != nil {
		return ""
	}
	return answer.Address["road"]
}

// addressText is the short address of an answer of Nominatim's reverse search ("Street 1, 6200 Town"), its full
// name when it has no street, and nothing when there is no address there (at sea).
func addressText(data []byte) string {
	var answer struct {
		DisplayName string            `json:"display_name"`
		Address     map[string]string `json:"address"`
	}
	if json.Unmarshal(data, &answer) != nil {
		return ""
	}
	a := answer.Address
	street := strings.TrimSpace(a["road"] + " " + a["house_number"])
	town := a["city"]
	for _, key := range []string{"town", "village", "municipality"} {
		if town == "" {
			town = a[key]
		}
	}
	if a["road"] == "" || town == "" {
		return answer.DisplayName
	}
	return street + ", " + strings.TrimSpace(a["postcode"]+" "+town)
}

func google(ctx context.Context, q string) ([]addressJSON, bool) {
	key := os.Getenv("PHOTOPACK_GOOGLE_PLACES_KEY")
	if key == "" {
		return nil, false
	}
	body, err := json.Marshal(map[string]any{"textQuery": q, "maxResultCount": 6})
	if err != nil {
		return nil, false
	}
	data := fetch(ctx, http.MethodPost, "https://places.googleapis.com/v1/places:searchText", body, map[string]string{
		"Content-Type": "application/json", "X-Goog-Api-Key": key,
		"X-Goog-FieldMask": "places.displayName,places.formattedAddress,places.location",
	}, 1<<20)
	var answer struct {
		Places []struct {
			DisplayName      struct{ Text string } `json:"displayName"`
			FormattedAddress string                `json:"formattedAddress"`
			Location         struct{ Latitude, Longitude float64 }
		}
	}
	if data == nil || json.Unmarshal(data, &answer) != nil {
		return nil, false
	}
	out := []addressJSON{}
	for _, p := range answer.Places {
		text := p.FormattedAddress
		if name := p.DisplayName.Text; name != "" && !strings.HasPrefix(text, name) {
			text = name + ", " + text
		}
		out = append(out, addressJSON{Address: text, Latitude: p.Location.Latitude, Longitude: p.Location.Longitude})
	}
	return out, true
}

func nominatim(ctx context.Context, q string) ([]addressJSON, bool) {
	data := fetch(ctx, http.MethodGet, "https://nominatim.openstreetmap.org/search?"+url.Values{
		"q": {q}, "format": {"jsonv2"}, "limit": {"6"}, "addressdetails": {"0"},
	}.Encode(), nil, nil, 1<<20)
	var answer []struct {
		DisplayName string `json:"display_name"`
		Lat, Lon    string
	}
	if data == nil || json.Unmarshal(data, &answer) != nil {
		return nil, false
	}
	out := []addressJSON{}
	for _, a := range answer {
		lat, errLat := strconv.ParseFloat(a.Lat, 64)
		lon, errLon := strconv.ParseFloat(a.Lon, 64)
		if errLat == nil && errLon == nil && validPosition(lat, lon) {
			out = append(out, addressJSON{Address: a.DisplayName, Latitude: lat, Longitude: lon})
		}
	}
	return out, true
}

// maxTiles is how many tiles of the street map are kept in memory (a tile is some tens of kilobytes).
const maxTiles = 256

var tiles = struct {
	sync.Mutex
	template string // where OpenFreeMap has its tiles now; it names a version of the data, which changes
	since    time.Time
	kept     map[string][]byte
}{kept: map[string][]byte{}}

func tileTemplate(ctx context.Context) string {
	tiles.Lock()
	template, fresh := tiles.template, time.Since(tiles.since) < 24*time.Hour
	tiles.Unlock()
	if fresh {
		return template
	}
	var answer struct{ Tiles []string }
	data := fetch(ctx, http.MethodGet, "https://tiles.openfreemap.org/planet", nil, nil, 1<<20)
	if data == nil || json.Unmarshal(data, &answer) != nil || len(answer.Tiles) == 0 || !strings.HasPrefix(answer.Tiles[0], "https://tiles.openfreemap.org/") {
		return template
	}
	tiles.Lock()
	tiles.template, tiles.since = answer.Tiles[0], time.Now()
	tiles.Unlock()
	return answer.Tiles[0]
}

// tile hands the app one vector tile of the street map (OpenStreetMap data from OpenFreeMap), so that the map service sees
// the NAS and not the phone.
func (s *Server) tile(w http.ResponseWriter, r *http.Request, _ access.User) {
	z, errZ := strconv.Atoi(r.PathValue("z"))
	x, errX := strconv.Atoi(r.PathValue("x"))
	y, errY := strconv.Atoi(r.PathValue("y"))
	if errZ != nil || errX != nil || errY != nil || z < 0 || z > 14 || x < 0 || y < 0 || x >= 1<<z || y >= 1<<z {
		writeError(w, http.StatusBadRequest, "that is not a tile")
		return
	}
	key := strconv.Itoa(z) + "/" + strconv.Itoa(x) + "/" + strconv.Itoa(y)
	tiles.Lock()
	data, ok := tiles.kept[key]
	tiles.Unlock()
	if !ok {
		template := tileTemplate(r.Context())
		if template != "" {
			address := strings.NewReplacer("{z}", strconv.Itoa(z), "{x}", strconv.Itoa(x), "{y}", strconv.Itoa(y)).Replace(template)
			data = fetch(r.Context(), http.MethodGet, address, nil, nil, 4<<20)
		}
		if data == nil {
			writeError(w, http.StatusBadGateway, "the map did not answer")
			return
		}
		tiles.Lock()
		if len(tiles.kept) >= maxTiles {
			clear(tiles.kept)
		}
		tiles.kept[key] = data
		tiles.Unlock()
	}
	w.Header().Set("Content-Type", "application/vnd.mapbox-vector-tile")
	w.Header().Set("Cache-Control", "private, max-age=86400")
	_, _ = w.Write(data)
}

type userPermissionJSON struct {
	ID   string `json:"id"`
	Name string `json:"name"`
	// TrustedOnly is the choice of the user to see photos on trusted devices only.
	TrustedOnly bool `json:"trusted_only"`
	store.Permission
}

func (s *Server) permissionList(w http.ResponseWriter, r *http.Request, u access.User) {
	seen, err := s.deps.Store.SeenUsers(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not list the users")
		return
	}
	// Every account of the NAS can be given rights, also before it has used PhotoPack.
	for _, a := range s.accounts(r.Context(), u) {
		id := strings.ToLower(a.Name)
		if !slices.ContainsFunc(seen, func(x store.SeenUser) bool { return x.ID == id }) {
			seen = append(seen, store.SeenUser{ID: id, Name: a.Name})
		}
	}
	out := []userPermissionJSON{}
	for _, u := range seen {
		p, err := s.deps.Store.PermissionOf(r.Context(), u.ID)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not list the users")
			return
		}
		only, err := s.deps.Store.TrustedOnly(r.Context(), u.ID)
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not list the users")
			return
		}
		out = append(out, userPermissionJSON{u.ID, u.Name, only, p})
	}
	writeJSON(w, http.StatusOK, out)
}

func (s *Server) setPermission(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		ID           string `json:"id"`
		UseApp       *bool  `json:"use_app"`
		CreatePlaces *bool  `json:"create_places"`
		EditShared   *bool  `json:"edit_shared"`
		CreateTags   *bool  `json:"create_tags"`
		ManageTags   *bool  `json:"manage_tags"`
		NamePeople   *bool  `json:"name_people"`
		TrustedOnly  *bool  `json:"trusted_only"`
	}
	if !decodeShareJSON(w, r, &req) {
		return
	}
	seen, err := s.deps.Store.SeenUsers(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not save")
		return
	}
	// What is not sent stays as it is.
	p, err := s.deps.Store.PermissionOf(r.Context(), req.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "could not save")
		return
	}
	for _, c := range []struct{ sent, saved *bool }{
		{req.UseApp, &p.UseApp}, {req.CreatePlaces, &p.CreatePlaces}, {req.EditShared, &p.EditShared},
		{req.CreateTags, &p.CreateTags}, {req.ManageTags, &p.ManageTags}, {req.NamePeople, &p.NamePeople},
	} {
		if c.sent != nil {
			*c.saved = *c.sent
		}
	}
	if !slices.ContainsFunc(seen, func(x store.SeenUser) bool { return x.ID == req.ID }) &&
		!slices.ContainsFunc(s.accounts(r.Context(), u), func(a dsm.Account) bool { return strings.ToLower(a.Name) == req.ID }) {
		writeError(w, http.StatusNotFound, "not found")
		return
	}
	// The way back for a user who has lost the only trusted device. Only the user can turn it on.
	if req.TrustedOnly != nil {
		if *req.TrustedOnly {
			writeError(w, http.StatusBadRequest, "only the user can turn this on")
			return
		}
		if err := s.deps.Store.SetTrustedOnly(r.Context(), req.ID, false, ""); err != nil {
			writeError(w, http.StatusInternalServerError, "could not save")
			return
		}
	}
	if err := s.deps.Store.SetPermission(r.Context(), req.ID, p); err != nil {
		writeError(w, http.StatusInternalServerError, "could not save")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}
