package exif

import (
	"bytes"
	"encoding/binary"
	"hash/crc32"
	"html"
	"io"
	"regexp"
	"strings"
	"unicode/utf8"
)

// Keywords are the native tags of a picture: the dc:subject list of its XMP data, and in a JPEG file the IPTC keywords
// too. JPEG, HEIC (HEIF, AVIF) and PNG files are read.

const (
	xmpMagic    = "http://ns.adobe.com/xap/1.0/\x00"
	photoshop   = "Photoshop 3.0\x00"
	maxXMP      = 4 << 20
	iptcBlockID = 0x0404
)

var (
	subjectBlock = regexp.MustCompile(`(?s)<dc:subject(?:\s[^>]*)?(?:/>|>(.*?)</dc:subject>)`)
	subjectItem  = regexp.MustCompile(`(?s)<rdf:li(?:\s[^>]*)?>(.*?)</rdf:li>`)
	description  = regexp.MustCompile(`(?s)<rdf:Description(?:\s+[\w:.-]+\s*=\s*(?:"[^"]*"|'[^']*'))*\s*(/?)>`)
)

// ReadKeywords returns the tags of a picture, each once. A file that is not read, or has none, gives nothing.
func ReadKeywords(r io.ReaderAt, size int64) []string {
	var head [12]byte
	n, _ := r.ReadAt(head[:], 0)
	var out []string
	switch {
	case n >= 2 && head[0] == 0xFF && head[1] == 0xD8:
		xmp, iptc := jpegMetadata(r, size)
		out = append(xmpSubjects(xmp), iptcKeywords(iptc)...)
	case n >= 8 && string(head[:8]) == pngMagic:
		out = xmpSubjects(pngXMP(r, size))
	case n >= 12 && string(head[4:8]) == "ftyp":
		out = xmpSubjects(heifXMP(r, size))
	}
	return Unique(out)
}

// Unique returns the tags without empty ones and without repeats (upper and lower case are the same tag).
func Unique(tags []string) []string {
	seen := map[string]bool{}
	var out []string
	for _, t := range tags {
		t = strings.TrimSpace(strings.ReplaceAll(t, "\n", " "))
		if k := strings.ToLower(t); t != "" && !seen[k] {
			seen[k] = true
			out = append(out, t)
		}
	}
	return out
}

func xmpSubjects(xmp []byte) []string {
	var out []string
	for _, block := range subjectBlock.FindAllSubmatch(xmp, -1) {
		for _, li := range subjectItem.FindAllSubmatch(block[1], -1) {
			out = append(out, html.UnescapeString(string(li[1])))
		}
	}
	return out
}

// withSubjects returns the XMP packet with tags as its dc:subject list. Everything else of the packet stays. With no
// packet a new one is made.
func withSubjects(xmp []byte, tags []string) ([]byte, error) {
	var list strings.Builder
	list.WriteString(`<dc:subject xmlns:dc="http://purl.org/dc/elements/1.1/"><rdf:Bag>`)
	for _, t := range tags {
		list.WriteString("<rdf:li>" + html.EscapeString(t) + "</rdf:li>")
	}
	list.WriteString("</rdf:Bag></dc:subject>")
	if len(xmp) == 0 {
		return []byte("<?xpacket begin=\"\ufeff\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n" +
			`<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">` +
			`<rdf:Description rdf:about="">` + list.String() + `</rdf:Description></rdf:RDF></x:xmpmeta>` +
			"\n<?xpacket end=\"w\"?>"), nil
	}
	if !utf8.Valid(xmp) {
		return nil, ErrDamaged
	}
	out := subjectBlock.ReplaceAll(xmp, nil)
	at := description.FindSubmatchIndex(out)
	if at == nil {
		return nil, ErrDamaged
	}
	var b []byte
	if at[3] > at[2] { // <rdf:Description ... /> is opened up
		b = append(b, out[:at[2]]...)
		b = append(b, '>')
		b = append(b, list.String()...)
		b = append(b, "</rdf:Description>"...)
		return append(b, out[at[1]:]...), nil
	}
	b = append(b, out[:at[1]]...)
	b = append(b, list.String()...)
	return append(b, out[at[1]:]...), nil
}

// jpegMetadata returns the XMP packet and the data of the Photoshop segment (which holds IPTC) of a JPEG file.
func jpegMetadata(r io.ReaderAt, size int64) (xmp, ps []byte) {
	off := int64(2)
	for steps := 0; off+4 <= size && steps < maxSegments && off < maxHeader; steps++ {
		var hdr [4]byte
		if _, err := r.ReadAt(hdr[:], off); err != nil || hdr[0] != 0xFF {
			break
		}
		if hdr[1] == 0xFF {
			off++
			continue
		}
		if hdr[1] == 0xD9 || hdr[1] == 0xDA {
			break
		}
		segLen := int64(binary.BigEndian.Uint16(hdr[2:4]))
		if segLen < 2 || off+2+segLen > size {
			break
		}
		if hdr[1] == 0xE1 || hdr[1] == 0xED {
			buf := make([]byte, segLen-2)
			if _, err := io.ReadFull(io.NewSectionReader(r, off+4, segLen-2), buf); err != nil {
				break
			}
			if hdr[1] == 0xE1 && bytes.HasPrefix(buf, []byte(xmpMagic)) {
				xmp = buf[len(xmpMagic):]
			}
			if hdr[1] == 0xED && bytes.HasPrefix(buf, []byte(photoshop)) {
				ps = buf[len(photoshop):]
			}
		}
		off += 2 + segLen
	}
	return xmp, ps
}

type resource struct {
	id   uint16
	name []byte // the Pascal string, with its padding
	data []byte
}

func resources(ps []byte) ([]resource, bool) {
	var out []resource
	for len(ps) > 0 {
		if len(ps) < 12 || string(ps[:4]) != "8BIM" {
			return out, false
		}
		id := binary.BigEndian.Uint16(ps[4:6])
		nameLen := (int(ps[6]) + 2) &^ 1
		if 6+nameLen+4 > len(ps) {
			return out, false
		}
		n := int(binary.BigEndian.Uint32(ps[6+nameLen:]))
		start := 6 + nameLen + 4
		if n < 0 || start+n > len(ps) {
			return out, false
		}
		out = append(out, resource{id, ps[6 : 6+nameLen], ps[start : start+n]})
		ps = ps[min(start+n+n%2, len(ps)):]
	}
	return out, true
}

type dataset struct {
	record, number byte
	data           []byte
}

func datasets(b []byte) []dataset {
	var out []dataset
	for len(b) >= 5 && b[0] == 0x1C {
		n := int(binary.BigEndian.Uint16(b[3:5]))
		if n > 0x7FFF || 5+n > len(b) {
			break
		}
		out = append(out, dataset{b[1], b[2], b[5 : 5+n]})
		b = b[5+n:]
	}
	return out
}

// utf8IPTC says whether the IPTC data declares UTF-8 (dataset 1:90).
func utf8IPTC(sets []dataset) bool {
	for _, d := range sets {
		if d.record == 1 && d.number == 90 {
			return string(d.data) == "\x1b%G"
		}
	}
	return false
}

func iptcKeywords(ps []byte) []string {
	list, _ := resources(ps)
	var out []string
	for _, r := range list {
		if r.id != iptcBlockID {
			continue
		}
		sets := datasets(r.data)
		declared := utf8IPTC(sets)
		for _, d := range sets {
			if d.record != 2 || d.number != 25 {
				continue
			}
			out = append(out, iptcText(d.data, declared))
		}
	}
	return out
}

// iptcText is the text of an IPTC keyword, spelled as Unique spells tags.
func iptcText(data []byte, declared bool) string {
	s := string(data)
	if !declared && !utf8.Valid(data) { // without a declaration it is one byte for each letter
		runes := make([]rune, len(data))
		for i, c := range data {
			runes[i] = rune(c)
		}
		s = string(runes)
	}
	return strings.TrimSpace(strings.ReplaceAll(s, "\n", " "))
}

func pngXMP(r io.ReaderAt, size int64) []byte {
	off := int64(8)
	for chunks := 0; chunks < 1024 && off+12 <= size; chunks++ {
		var h [8]byte
		if _, err := r.ReadAt(h[:], off); err != nil {
			return nil
		}
		n := int64(binary.BigEndian.Uint32(h[:4]))
		if off+12+n > size {
			return nil
		}
		if string(h[4:]) == "iTXt" && n <= maxXMP {
			buf := make([]byte, n)
			if _, err := io.ReadFull(io.NewSectionReader(r, off+8, n), buf); err != nil {
				return nil
			}
			if rest, ok := bytes.CutPrefix(buf, []byte(pngXMPPrefix)); ok {
				return rest
			}
		}
		off += 12 + n
	}
	return nil
}

// pngXMPPrefix is the keyword of the chunk that holds XMP, with no compression, language or translated keyword.
const pngXMPPrefix = "XML:com.adobe.xmp\x00\x00\x00\x00\x00"

func pngChunk(typ string, data []byte) []byte {
	out := binary.BigEndian.AppendUint32(nil, uint32(len(data)))
	out = append(out, typ...)
	out = append(out, data...)
	return binary.BigEndian.AppendUint32(out, crc32.ChecksumIEEE(out[4:]))
}
