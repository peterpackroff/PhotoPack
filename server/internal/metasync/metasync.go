// Package metasync writes what users give their photos in PhotoPack into the metadata of the photo files: the names of
// people (with where their faces are), the place, the caption, the date and the favorite mark. Tags are written into the
// files at once by the API. It runs in the background and also writes what was given before it existed.
package metasync

import (
	"bytes"
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"html"
	"image"
	_ "image/jpeg" // the size of the stored picture
	_ "image/png"
	"math"
	"path"
	"slices"
	"strings"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/exif"
	"github.com/Vandmollevej/PhotoPack/server/internal/filewrite"
	"github.com/Vandmollevej/PhotoPack/server/internal/geo"
	"github.com/Vandmollevej/PhotoPack/server/internal/indexer"
	"github.com/Vandmollevej/PhotoPack/server/internal/people"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

const schema = `CREATE TABLE IF NOT EXISTS meta_written(photo_id TEXT PRIMARY KEY, record TEXT NOT NULL)`

// XMP name spaces.
const (
	nsDC        = "http://purl.org/dc/elements/1.1/"
	nsIptcExt   = "http://iptc.org/std/Iptc4xmpExt/2008-02-29/"
	nsIptcCore  = "http://iptc.org/std/Iptc4xmpCore/1.0/xmlns/"
	nsRegions   = "http://www.metadataworkinggroup.com/schemas/regions/"
	nsPhotoshop = "http://ns.adobe.com/photoshop/1.0/"
	nsEXIF      = "http://ns.adobe.com/exif/1.0/"
	nsXMP       = "http://ns.adobe.com/xap/1.0/"
	nsLightroom = "http://ns.adobe.com/lightroom/1.0/"
)

// record is what a file is to say. It is also kept as what was written, so that only what PhotoPack put there is taken
// out again.
type record struct {
	Names    []string `json:"names,omitempty"`
	Regions  []region `json:"regions,omitempty"`
	Caption  string   `json:"caption,omitempty"`
	Date     int64    `json:"date,omitempty"`
	Favorite bool     `json:"favorite,omitempty"`
	Country  string   `json:"country,omitempty"`
	Place    string   `json:"place,omitempty"`
	Position bool     `json:"position,omitempty"`
	Lat      float64  `json:"lat,omitempty"`
	Lon      float64  `json:"lon,omitempty"`
	// Hierarchy is the tags that have a main category, as Bridge and Lightroom write them: "Holidays|Italy 2025".
	Hierarchy []string `json:"hierarchy,omitempty"`
	batch     string   // of the change of places, for taking it back
}

// region is a face in fractions of the upright picture.
type region struct {
	Name       string
	X, Y, W, H float64
}

// Writer keeps the files up to date.
type Writer struct {
	st     *store.Store
	people *people.Service // nil when the database of faces is not there: names are then left alone
	logf   func(string, ...any)
	failed map[string]failure
	// The category of every tag that has one, by the tag in lower case; read once for every Sync.
	categories map[string]string
}

// The names of the main categories in the files, by the icon that the server keeps them as.
var categoryNames = map[string]string{"location_on": "Places", "beach_access": "Holidays", "celebration": "Events", "person": "People"}

type failure struct {
	record string
	at     time.Time
}

// New prepares the writer.
func New(st *store.Store, svc *people.Service, logf func(string, ...any)) (*Writer, error) {
	if _, err := st.DB().Exec(schema); err != nil {
		return nil, err
	}
	return &Writer{st: st, people: svc, logf: logf, failed: map[string]failure{}}, nil
}

// Run writes what has changed, now and then, until ctx ends.
func (w *Writer) Run(ctx context.Context, every time.Duration) {
	tick := time.NewTicker(every)
	defer tick.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		}
		written, failed, err := w.Sync(ctx)
		if err != nil && ctx.Err() == nil {
			w.logf("metadata: %v", err)
		}
		if written > 0 || failed > 0 {
			w.logf("metadata: written into %d files, %d could not be written (is PhotoPack allowed to write in the folder?)", written, failed)
		}
	}
}

func (w *Writer) ids(ctx context.Context) ([]string, error) {
	rows, err := w.st.DB().QueryContext(ctx, `
SELECT photo_id FROM photo_caption UNION SELECT photo_id FROM photo_date UNION SELECT photo_id FROM photo_favorite
UNION SELECT photo_id FROM geotag_override WHERE kind = 'set' UNION SELECT photo_id FROM meta_written`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			return nil, err
		}
		out = append(out, id)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	if len(w.categories) > 0 {
		tagged, err := w.categorized(ctx)
		if err != nil {
			return nil, err
		}
		out = append(out, tagged...)
	}
	if w.people != nil {
		named, err := w.people.NamedPhotos(ctx)
		if err != nil {
			return nil, err
		}
		out = append(out, named...)
	}
	slices.Sort(out)
	return slices.Compact(out), nil
}

// categorized is the photos that have a tag with a category.
func (w *Writer) categorized(ctx context.Context) ([]string, error) {
	rows, err := w.st.DB().QueryContext(ctx, `SELECT photo_id, tag FROM photo_tags`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []string
	for rows.Next() {
		var id, tag string
		if err := rows.Scan(&id, &tag); err != nil {
			return nil, err
		}
		if w.categories[strings.ToLower(tag)] != "" {
			out = append(out, id)
		}
	}
	return out, rows.Err()
}

// Sync writes every photo whose file does not say what PhotoPack knows. It returns how many files were written and how
// many could not be.
func (w *Writer) Sync(ctx context.Context) (written, failed int, err error) {
	if w.categories, err = w.st.TagCategories(ctx); err != nil {
		return 0, 0, err
	}
	ids, err := w.ids(ctx)
	if err != nil {
		return 0, 0, err
	}
	for _, id := range ids {
		if ctx.Err() != nil {
			return written, failed, ctx.Err()
		}
		p, err := w.st.PhotoByID(ctx, id)
		if errors.Is(err, store.ErrNotFound) {
			continue
		}
		if err != nil {
			return written, failed, err
		}
		switch strings.ToLower(path.Ext(p.RelPath)) {
		case ".jpg", ".jpeg", ".heic", ".heif", ".png":
		default:
			continue // videos and other kinds cannot be written
		}
		var had record
		var last string
		if err := w.st.DB().QueryRowContext(ctx, `SELECT record FROM meta_written WHERE photo_id = ?`, id).Scan(&last); err == nil {
			if err := json.Unmarshal([]byte(last), &had); err != nil {
				return written, failed, err
			}
		} else if !errors.Is(err, sql.ErrNoRows) {
			return written, failed, err
		}
		want, err := w.want(ctx, id, had)
		if err != nil {
			return written, failed, err
		}
		raw, err := json.Marshal(want)
		if err != nil {
			return written, failed, err
		}
		if string(raw) == last || (last == "" && string(raw) == "{}") {
			continue
		}
		// A file that could not be written is tried again after an hour.
		if f, ok := w.failed[id]; ok && f.record == string(raw) && time.Since(f.at) < time.Hour {
			continue
		}
		changed, err := w.write(ctx, p, want, had)
		if err != nil {
			w.failed[id] = failure{string(raw), time.Now()}
			failed++
			continue
		}
		delete(w.failed, id)
		if _, err := w.st.DB().ExecContext(ctx, `INSERT OR REPLACE INTO meta_written(photo_id, record) VALUES(?, ?)`, id, string(raw)); err != nil {
			return written, failed, err
		}
		if changed {
			written++
		}
	}
	return written, failed, nil
}

func (w *Writer) want(ctx context.Context, id string, had record) (record, error) {
	var r record
	db := w.st.DB()
	for query, to := range map[string]any{
		`SELECT caption FROM photo_caption WHERE photo_id = ?`:       &r.Caption,
		`SELECT taken_at FROM photo_date WHERE photo_id = ?`:         &r.Date,
		`SELECT COUNT(*) > 0 FROM photo_favorite WHERE photo_id = ?`: &r.Favorite,
	} {
		if err := db.QueryRowContext(ctx, query, id).Scan(to); err != nil && !errors.Is(err, sql.ErrNoRows) {
			return r, err
		}
	}
	var country, place, batch sql.NullString
	var lat, lon sql.NullFloat64
	err := db.QueryRowContext(ctx, `SELECT country, place, lat, lon, batch_id FROM geotag_override WHERE photo_id = ? AND kind = 'set'`, id).
		Scan(&country, &place, &lat, &lon, &batch)
	if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return r, err
	}
	have, err := w.st.TagsOf(ctx, []string{id})
	if err != nil {
		return r, err
	}
	for _, t := range have[id] {
		if name := categoryNames[w.categories[strings.ToLower(t)]]; name != "" {
			r.Hierarchy = append(r.Hierarchy, name+"|"+t)
		}
	}
	r.Country, r.Place, r.batch = country.String, place.String, batch.String
	if lat.Valid && lon.Valid {
		r.Position, r.Lat, r.Lon = true, lat.Float64, lon.Float64
	}
	if w.people == nil {
		r.Names, r.Regions = had.Names, had.Regions
		return r, nil
	}
	tags, err := w.people.PhotoPeople(ctx, id)
	if err != nil {
		return r, err
	}
	for _, t := range tags {
		if t.Name == "" {
			continue
		}
		r.Names = append(r.Names, t.Name)
		if t.Box.W > 0 && t.Box.H > 0 {
			r.Regions = append(r.Regions, region{t.Name, float64(t.Box.X), float64(t.Box.Y), float64(t.Box.W), float64(t.Box.H)})
		}
	}
	slices.Sort(r.Names)
	r.Names = slices.Compact(r.Names)
	// A name is only taken out of a file when a user has moved it away: when the photo has another name, or somebody
	// else still has this one. When the database knows nothing any more (deleted, switched off), the file keeps it.
	if len(r.Names) == 0 {
		for _, n := range had.Names {
			still, err := w.people.NameExists(ctx, n)
			if err != nil {
				return r, err
			}
			if !still {
				r.Names, r.Regions = had.Names, had.Regions
				break
			}
		}
	}
	return r, nil
}

func (w *Writer) write(ctx context.Context, p store.Photo, want, had record) (bool, error) {
	f, err := w.st.Folder(ctx, p.FolderID)
	if err != nil {
		return false, err
	}
	turn := 0
	if w.people != nil {
		turns, err := w.people.Turns(ctx, []string{p.ID})
		if err != nil {
			return false, err
		}
		turn = turns[p.ID]
	}
	var oldSize, newSize int64
	// The position goes into the EXIF data of a JPEG file too, where most programs look for it. What the file had is kept,
	// so that taking the change of places back gives it back.
	ext := strings.ToLower(path.Ext(p.RelPath))
	if want.Position && (ext == ".jpg" || ext == ".jpeg") && (!had.Position || had.Lat != want.Lat || had.Lon != want.Lon) {
		var saved int
		if err := w.st.DB().QueryRowContext(ctx, `SELECT COUNT(*) FROM geotag_file_backup WHERE batch_id = ? AND photo_id = ?`, want.batch, p.ID).Scan(&saved); err != nil {
			return false, err
		}
		if saved == 0 {
			back, err := filewrite.SetPosition(f.RootPath, p.RelPath, want.Lat, want.Lon)
			if err != nil {
				return false, err
			}
			if err := w.st.SaveFileBackup(ctx, want.batch, store.FileBackup{
				PhotoID: p.ID, HadExif: back.Segment.Present, Segment: back.Segment.Bytes, Latitude: want.Lat, Longitude: want.Lon,
			}); err != nil {
				_ = filewrite.Restore(f.RootPath, p.RelPath, back, want.Lat, want.Lon)
				return false, err
			}
		}
	}
	changed := false
	err = filewrite.Metadata(f.RootPath, p.RelPath, func(old []byte) ([]byte, error) {
		data := old
		if want.Date != 0 {
			if info, ok := exif.Read(bytes.NewReader(old), int64(len(old))); ok && !info.TakenAt.IsZero() {
				data = exif.ReplaceDate(data, info.TakenAt.Format("2006:01:02 15:04:05"), time.Unix(want.Date, 0).UTC().Format("2006:01:02 15:04:05"))
			}
		}
		props := properties(exif.ReadXMP(data), want, had, data, p, turn)
		if len(props) > 0 {
			var err error
			if data, err = exif.SetXMP(data, props); err != nil {
				return nil, err
			}
		}
		changed = !bytes.Equal(data, old)
		oldSize, newSize = int64(len(old)), int64(len(data))
		return data, nil
	})
	if err != nil {
		return false, err
	}
	if w.people != nil {
		if err := w.people.Rewritten(ctx, p.ID, p.Size, newSize); err != nil {
			return false, err
		}
		if err := w.people.Rewritten(ctx, p.ID, oldSize, newSize); err != nil {
			return false, err
		}
	}
	return changed, w.index(ctx, p, f.RootPath)
}

// index reads the written file into the index again; the photo keeps its id.
func (w *Writer) index(ctx context.Context, p store.Photo, root string) error {
	files := []string{p.RelPath}
	if p.VideoPath != "" {
		files = append(files, p.VideoPath)
	}
	read, err := indexer.Files(p.FolderID, root, files)
	if err != nil {
		return err
	}
	for i := range read {
		if read[i].RelPath == p.RelPath {
			read[i].ID = p.ID
			return w.st.SavePhotos(ctx, read[i:i+1])
		}
	}
	return nil
}

func list(kind string, items []string) string {
	var b strings.Builder
	b.WriteString("<rdf:" + kind + ">")
	for _, i := range items {
		b.WriteString("<rdf:li>" + html.EscapeString(i) + "</rdf:li>")
	}
	b.WriteString("</rdf:" + kind + ">")
	return b.String()
}

// coordinate is a latitude or longitude as XMP writes it: degrees and decimal minutes.
func coordinate(v float64, plus, minus string) string {
	ref := plus
	if v < 0 {
		ref, v = minus, -v
	}
	deg := math.Floor(v)
	return fmt.Sprintf("%d,%.6f%s", int(deg), (v-deg)*60, ref)
}

// properties says what to change in the XMP data: what is wanted is set, and what PhotoPack wrote before and is not
// wanted any more is taken out. What others wrote stays.
func properties(xmp []byte, want, had record, data []byte, p store.Photo, turn int) []exif.XMPProperty {
	var out []exif.XMPProperty
	set := func(name, ns, body string, wanted, wrote bool) {
		if wanted {
			out = append(out, exif.XMPProperty{Name: name, Namespace: ns, Body: body})
		} else if wrote {
			out = append(out, exif.XMPProperty{Name: name, Namespace: ns, Remove: true})
		}
	}
	if len(want.Names) > 0 || len(had.Names) > 0 {
		var names []string
		for _, n := range exif.XMPItems(xmp, "Iptc4xmpExt:PersonInImage") {
			if !slices.Contains(had.Names, n) && !slices.Contains(want.Names, n) {
				names = append(names, n)
			}
		}
		names = append(names, want.Names...)
		set("Iptc4xmpExt:PersonInImage", nsIptcExt, list("Bag", names), len(names) > 0, true)
		// Face boxes that another program wrote are left as they are.
		if _, there := exif.XMPElement(xmp, "mwg-rs:Regions"); !there || len(had.Regions) > 0 {
			body := regions(want.Regions, data, p, turn)
			set("mwg-rs:Regions", nsRegions, body, body != "", len(had.Regions) > 0)
		}
	}
	if len(want.Hierarchy) > 0 || len(had.Hierarchy) > 0 {
		var all []string
		for _, h := range exif.XMPItems(xmp, "lr:hierarchicalSubject") {
			if !slices.Contains(had.Hierarchy, h) && !slices.Contains(want.Hierarchy, h) {
				all = append(all, h)
			}
		}
		all = append(all, want.Hierarchy...)
		set("lr:hierarchicalSubject", nsLightroom, list("Bag", all), len(all) > 0, true)
	}
	set("dc:description", nsDC, `<rdf:Alt><rdf:li xml:lang="x-default">`+html.EscapeString(want.Caption)+`</rdf:li></rdf:Alt>`,
		want.Caption != "", had.Caption != "")
	date := time.Unix(want.Date, 0).UTC().Format("2006-01-02T15:04:05")
	set("photoshop:DateCreated", nsPhotoshop, date, want.Date != 0, had.Date != 0)
	set("exif:DateTimeOriginal", nsEXIF, date, want.Date != 0, had.Date != 0)
	set("xmp:Rating", nsXMP, "5", want.Favorite, had.Favorite)
	country := want.Country
	if lookup, err := geo.Default(); err == nil && lookup.Name(want.Country) != "" {
		country = lookup.Name(want.Country)
	}
	set("photoshop:Country", nsPhotoshop, html.EscapeString(country), want.Country != "", had.Country != "")
	set("Iptc4xmpCore:CountryCode", nsIptcCore, html.EscapeString(want.Country), want.Country != "", had.Country != "")
	set("photoshop:City", nsPhotoshop, html.EscapeString(want.Place), want.Place != "", had.Place != "")
	set("exif:GPSLatitude", nsEXIF, coordinate(want.Lat, "N", "S"), want.Position, had.Position)
	set("exif:GPSLongitude", nsEXIF, coordinate(want.Lon, "E", "W"), want.Position, had.Position)
	return out
}

// regions writes the faces as the Metadata Working Group does: boxes by their middle, in fractions of the stored
// picture, which may lie turned turn degrees anticlockwise from upright.
func regions(faces []region, data []byte, p store.Photo, turn int) string {
	if len(faces) == 0 {
		return ""
	}
	width, height := p.Width, p.Height
	if c, _, err := image.DecodeConfig(bytes.NewReader(data)); err == nil {
		width, height = c.Width, c.Height
	}
	var b strings.Builder
	fmt.Fprintf(&b, `<rdf:Description xmlns:stDim="http://ns.adobe.com/xap/1.0/sType/Dimensions#" xmlns:stArea="http://ns.adobe.com/xmp/sType/Area#">`+
		`<mwg-rs:AppliedToDimensions stDim:w="%d" stDim:h="%d" stDim:unit="pixel"/><mwg-rs:RegionList><rdf:Bag>`, width, height)
	for _, f := range faces {
		x, y, w, h := f.X, f.Y, f.W, f.H
		for d := (360 - turn%360) % 360; d > 0; d -= 90 {
			x, y, w, h = 1-y-h, x, h, w
		}
		fmt.Fprintf(&b, `<rdf:li><rdf:Description mwg-rs:Name="%s" mwg-rs:Type="Face"><mwg-rs:Area stArea:x="%.6f" stArea:y="%.6f" stArea:w="%.6f" stArea:h="%.6f" stArea:unit="normalized"/></rdf:Description></rdf:li>`,
			html.EscapeString(f.Name), x+w/2, y+h/2, w, h)
	}
	b.WriteString(`</rdf:Bag></mwg-rs:RegionList></rdf:Description>`)
	return b.String()
}
