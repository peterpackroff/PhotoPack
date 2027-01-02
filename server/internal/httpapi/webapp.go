package httpapi

// The web page of the library, which DSM's web server shows at /photopack/web. It is the app in a browser: the same
// folders, rights and API. A browser has to prove itself twice: the DSM login, and a passkey (Face ID, Touch ID,
// Windows Hello or a security key).

import (
	"embed"
	"net/http"
	"strings"
	"sync"

	"github.com/Vandmollevej/PhotoPack/server/internal/geo"
	"github.com/Vandmollevej/PhotoPack/server/web"
)

//go:embed webapp
var webApp embed.FS

//go:embed webapp/i18n.js
var i18nFile string

// i18nJS is put in front of the script of the windows that carry their script in the page. Line endings as the browser
// reads them, so that the hash of the policy fits.
var i18nJS = strings.ReplaceAll(i18nFile, "\r\n", "\n")

// inlineScript is the script of such a window, translated before it runs.
func inlineScript(script string) string {
	return i18nJS + "translatePage();\n" + strings.ReplaceAll(script, "\r\n", "\n")
}

// webAppPolicy lets the page load its own script, style and pictures, and talk to this address only.
const webAppPolicy = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' blob: data:; media-src blob:; " +
	"connect-src 'self'; manifest-src 'self'; worker-src 'self'; form-action 'none'; frame-ancestors 'none'; base-uri 'none'"

func (s *Server) webRoutes(mux *http.ServeMux) {
	file := func(route, name, contentType string) {
		mux.HandleFunc("GET "+route, func(w http.ResponseWriter, _ *http.Request) {
			var data []byte
			var err error
			if name == "logo.png" {
				data, err = web.Static.ReadFile("static/logo.png")
			} else {
				data, err = webApp.ReadFile("webapp/" + name)
			}
			if err != nil {
				writeError(w, http.StatusNotFound, "not found")
				return
			}
			w.Header().Set("Content-Type", contentType)
			policy := webAppPolicy
			if name == "app.js" {
				// Only a worker goes by the policy of its own script: the one that reads HEIC may run WebAssembly.
				policy = strings.Replace(policy, "script-src 'self'", "script-src 'self' 'wasm-unsafe-eval'", 1)
			}
			w.Header().Set("Content-Security-Policy", policy)
			w.Header().Set("Cache-Control", "no-cache")
			_, _ = w.Write(data)
		})
	}
	file("/web", "index.html", "text/html; charset=utf-8")
	file("/web/app.css", "app.css", "text/css; charset=utf-8")
	file("/web/app.js", "app.js", "text/javascript; charset=utf-8")
	file("/web/heif/libheif.js", "heif/libheif.js", "text/javascript; charset=utf-8")
	file("/web/heif/libheif.wasm", "heif/libheif.wasm", "application/wasm")
	file("/web/icons.js", "icons.js", "text/javascript; charset=utf-8")
	file("/web/i18n.js", "i18n.js", "text/javascript; charset=utf-8")
	file("/web/help.json", "help.json", "application/json; charset=utf-8")
	file("/web/sw.js", "sw.js", "text/javascript; charset=utf-8")
	file("/web/manifest.webmanifest", "manifest.webmanifest", "application/manifest+json")
	mux.HandleFunc("GET /web/symbols.txt", serveSymbols)
	mux.HandleFunc("GET /web/world.bin", func(w http.ResponseWriter, _ *http.Request) {
		data, err := geo.Borders()
		if err != nil {
			writeError(w, http.StatusInternalServerError, "could not read the map")
			return
		}
		w.Header().Set("Content-Type", "application/octet-stream")
		w.Header().Set("Cache-Control", "private, max-age=86400")
		_, _ = w.Write(data)
	})
	file("/web/logo.png", "logo.png", "image/png")
	mux.HandleFunc("GET /{$}", func(w http.ResponseWriter, _ *http.Request) {
		// Relative, so it keeps whatever path the web server in front has PhotoPack under.
		w.Header().Set("Location", "web")
		w.WriteHeader(http.StatusFound)
	})
	s.passkeyRoutes(mux)
	s.recycleRoutes(mux)
}

// The symbols that a place can have. They are too big for the package (which must stay under 10 MB), so they are fetched
// once, as the street map is: the app's own file in the public repository.
const symbolsURL = "https://raw.githubusercontent.com/peterpackroff/PhotoPack/main/app/shared/src/commonMain/composeResources/files/symbols.txt"

var symbolFile struct {
	sync.Mutex
	data []byte
}

func serveSymbols(w http.ResponseWriter, r *http.Request) {
	symbolFile.Lock()
	defer symbolFile.Unlock()
	if symbolFile.data == nil {
		symbolFile.data = fetch(r.Context(), http.MethodGet, symbolsURL, nil, nil, 4<<20)
	}
	if symbolFile.data == nil {
		writeError(w, http.StatusBadGateway, "the icons could not be fetched")
		return
	}
	w.Header().Set("Content-Type", "text/plain; charset=utf-8")
	w.Header().Set("Cache-Control", "private, max-age=86400")
	_, _ = w.Write(symbolFile.data)
}
