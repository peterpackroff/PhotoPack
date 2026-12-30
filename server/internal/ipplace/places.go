package ipplace

import (
	"compress/gzip"
	"context"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"net/netip"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

const (
	// The free list of DB-IP (CC BY 4.0), which asks for a link to db-ip.com where a place is shown.
	source   = "https://download.db-ip.com/free/dbip-city-lite-%s.mmdb.gz"
	fileName = "ip-places.mmdb"
	maxSize  = 400 << 20
	// The addresses move slowly between the providers.
	lifetime = 90 * 24 * time.Hour
)

// Places finds the town of an address. The zero value of a file that has not come yet finds nothing.
type Places struct {
	path   string
	source string

	mu   sync.RWMutex
	db   *db
	file *os.File
}

// New uses the file in the folder, when it is there.
func New(dir string) *Places {
	p := &Places{path: filepath.Join(dir, fileName), source: source}
	if err := p.open(); err != nil && !errors.Is(err, os.ErrNotExist) {
		log.Printf("places of log-ins: the file could not be read: %v", err)
	}
	return p
}

func (p *Places) open() error {
	f, err := os.Open(p.path)
	if err != nil {
		return err
	}
	d, err := check(f)
	if err != nil {
		f.Close()
		return err
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.file != nil {
		p.file.Close()
	}
	p.db, p.file = d, f
	return nil
}

func check(f *os.File) (*db, error) {
	info, err := f.Stat()
	if err != nil {
		return nil, err
	}
	return openDB(f, info.Size())
}

// Home says whether an address is on the network that the server itself is on.
func Home(address string) bool {
	ip, err := netip.ParseAddr(address)
	if err != nil {
		return false
	}
	ip = ip.Unmap()
	return ip.IsPrivate() || ip.IsLoopback() || ip.IsLinkLocalUnicast()
}

// Find is the town of an address, or its country as a code when the town is not known, or "".
func (p *Places) Find(address string) string {
	ip, err := netip.ParseAddr(address)
	if err != nil || p == nil || Home(address) {
		return ""
	}
	p.mu.RLock()
	defer p.mu.RUnlock()
	if p.db == nil {
		return ""
	}
	at, err := p.db.find(ip)
	if err != nil || at == nil {
		return ""
	}
	// Some towns come with their district, as "Aarhus (Aarhus N)".
	if name, _, _ := strings.Cut(english(at["city"]), " ("); name != "" {
		return name
	}
	country, _ := at["country"].(map[string]any)
	code, _ := country["iso_code"].(string)
	return code
}

func english(v any) string {
	m, _ := v.(map[string]any)
	names, _ := m["names"].(map[string]any)
	name, _ := names["en"].(string)
	return name
}

// Keep fetches the list when it is missing or old, until ctx ends. Nothing is sent but the wish for a public file.
func (p *Places) Keep(ctx context.Context) {
	tick := time.NewTicker(12 * time.Hour)
	defer tick.Stop()
	for {
		if info, err := os.Stat(p.path); err != nil || time.Since(info.ModTime()) > lifetime {
			if err := p.fetch(ctx, time.Now()); err != nil && ctx.Err() == nil {
				log.Printf("places of log-ins: the list could not be fetched: %v", err)
			}
		}
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		}
	}
}

// fetch gets the list of this month, or of the month before when it has not come yet.
func (p *Places) fetch(ctx context.Context, now time.Time) error {
	first := time.Date(now.Year(), now.Month(), 1, 0, 0, 0, 0, time.UTC)
	err := p.fetchFrom(ctx, fmt.Sprintf(p.source, first.Format("2006-01")))
	if err != nil && ctx.Err() == nil {
		err = p.fetchFrom(ctx, fmt.Sprintf(p.source, first.AddDate(0, -1, 0).Format("2006-01")))
	}
	return err
}

func (p *Places) fetchFrom(ctx context.Context, address string) error {
	ctx, cancel := context.WithTimeout(ctx, time.Hour)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, address, nil)
	if err != nil {
		return err
	}
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		return err
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		return fmt.Errorf("answer %d", res.StatusCode)
	}
	plain, err := gzip.NewReader(res.Body)
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(p.path), 0o755); err != nil {
		return err
	}
	tmp, err := os.CreateTemp(filepath.Dir(p.path), fileName+".*")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	n, err := io.Copy(tmp, io.LimitReader(plain, maxSize+1))
	if err == nil && n > maxSize {
		err = errors.New("the file is too big")
	}
	if err == nil {
		_, err = check(tmp)
	}
	if closed := tmp.Close(); err == nil {
		err = closed
	}
	if err != nil {
		return err
	}
	if err := os.Rename(tmp.Name(), p.path); err != nil {
		return err
	}
	return p.open()
}
