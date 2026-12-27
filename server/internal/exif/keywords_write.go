package exif

import (
	"bytes"
	"encoding/binary"
	"errors"
	"slices"
	"unicode/utf8"
)

// AddKeywords returns the file with the tags added to the ones it has, written the way the kind of file stores them (XMP;
// and IPTC keywords in a JPEG file that has IPTC data). The picture itself is not touched. JPEG, HEIC and PNG files are
// written; anything else gives ErrNotJPEG. The result is read back before it is given.
func AddKeywords(data []byte, add []string) ([]byte, error) {
	r := bytes.NewReader(data)
	have := ReadKeywords(r, int64(len(data)))
	all := Unique(append(slices.Clone(have), add...))
	if len(all) == len(have) {
		return data, nil
	}
	var out []byte
	var err error
	switch {
	case len(data) > 2 && data[0] == 0xFF && data[1] == 0xD8:
		out, err = jpegWithKeywords(data, all)
	case bytes.HasPrefix(data, []byte(pngMagic)):
		out, err = pngWithKeywords(data, all)
	case len(data) > 12 && string(data[4:8]) == "ftyp":
		out, err = heifWithKeywords(data, all)
	default:
		return nil, ErrNotJPEG
	}
	if err != nil {
		return nil, err
	}
	got := ReadKeywords(bytes.NewReader(out), int64(len(out)))
	if len(Unique(append(slices.Clone(got), add...))) != len(got) {
		return nil, errors.New("the tags that were written cannot be read back")
	}
	return out, nil
}

// jpegPart is a segment of a JPEG file before the picture data.
type jpegPart struct {
	marker     byte
	start, end int
}

func jpegParts(data []byte) ([]jpegPart, error) {
	var out []jpegPart
	off := 2
	for off+4 <= len(data) {
		if data[off] != 0xFF {
			return nil, ErrDamaged
		}
		marker := data[off+1]
		if marker == 0xFF {
			off++
			continue
		}
		if marker == 0xD9 || marker == 0xDA {
			return out, nil
		}
		length := int(binary.BigEndian.Uint16(data[off+2 : off+4]))
		if length < 2 || off+2+length > len(data) {
			return nil, ErrDamaged
		}
		out = append(out, jpegPart{marker, off, off + 2 + length})
		off += 2 + length
	}
	return out, nil
}

func segment(marker byte, magic string, body []byte) ([]byte, error) {
	length := 2 + len(magic) + len(body)
	if length > 0xFFFF {
		return nil, ErrTooLarge
	}
	seg := append([]byte{0xFF, marker, byte(length >> 8), byte(length)}, magic...)
	return append(seg, body...), nil
}

func jpegWithKeywords(data []byte, all []string) ([]byte, error) {
	parts, err := jpegParts(data)
	if err != nil {
		return nil, err
	}
	insertAt := 2
	var xmpPart, psPart *jpegPart
	for i := range parts {
		p := &parts[i]
		body := data[p.start+4 : p.end]
		switch {
		case p.marker == 0xE1 && bytes.HasPrefix(body, []byte(xmpMagic)):
			xmpPart = p
		case p.marker == 0xED && bytes.HasPrefix(body, []byte(photoshop)):
			psPart = p
		case p.marker == 0xE0 || (p.marker == 0xE1 && bytes.HasPrefix(body, []byte("Exif\x00\x00"))):
			insertAt = p.end // XMP goes after JFIF and EXIF
		}
	}
	var old []byte
	if xmpPart != nil {
		old = data[xmpPart.start+4+len(xmpMagic) : xmpPart.end]
	}
	packet, err := withSubjects(old, all)
	if err != nil {
		return nil, err
	}
	xmpSeg, err := segment(0xE1, xmpMagic, packet)
	if err != nil {
		return nil, err
	}
	type cut struct {
		start, end int
		put        []byte
	}
	var cuts []cut
	if xmpPart != nil {
		cuts = append(cuts, cut{xmpPart.start, xmpPart.end, xmpSeg})
	} else {
		cuts = append(cuts, cut{insertAt, insertAt, xmpSeg})
	}
	if psPart != nil {
		ps, changed := psWithKeywords(data[psPart.start+4+len(photoshop):psPart.end], all)
		if changed {
			seg, err := segment(0xED, photoshop, ps)
			if err != nil {
				return nil, err
			}
			cuts = append(cuts, cut{psPart.start, psPart.end, seg})
		}
	}
	slices.SortStableFunc(cuts, func(a, b cut) int { return a.start - b.start })
	var out []byte
	at := 0
	for _, c := range cuts {
		out = append(out, data[at:c.start]...)
		out = append(out, c.put...)
		at = c.end
	}
	return append(out, data[at:]...), nil
}

// psWithKeywords adds the tags that are missing to the IPTC keywords. Data that is not understood is left as it is.
func psWithKeywords(ps []byte, all []string) ([]byte, bool) {
	list, ok := resources(ps)
	if !ok {
		return nil, false
	}
	have := iptcKeywords(ps)
	changed := false
	var out []byte
	for _, r := range list {
		if r.id == iptcBlockID {
			sets := datasets(r.data)
			declared := utf8IPTC(sets)
			body := slices.Clone(r.data)
			for _, t := range all {
				if slices.ContainsFunc(have, func(h string) bool { return len(Unique([]string{h, t})) == 1 }) {
					continue
				}
				// Without a declaration of UTF-8 only plain letters can be added without changing how the rest is read.
				if !declared && utf8.RuneCountInString(t) != len(t) {
					continue
				}
				if len(t) > 64 {
					continue
				}
				body = append(body, 0x1C, 2, 25, 0, byte(len(t)))
				body = append(body, t...)
				changed = true
			}
			r.data = body
		}
		out = append(out, "8BIM"...)
		out = binary.BigEndian.AppendUint16(out, r.id)
		out = append(out, r.name...)
		out = binary.BigEndian.AppendUint32(out, uint32(len(r.data)))
		out = append(out, r.data...)
		if len(r.data)%2 != 0 {
			out = append(out, 0)
		}
	}
	return out, changed
}

func pngWithKeywords(data []byte, all []string) ([]byte, error) {
	off := 8
	start, end := -1, -1
	insertAt := -1
	var old []byte
	for off+12 <= len(data) {
		n := int(binary.BigEndian.Uint32(data[off:]))
		if n < 0 || off+12+n > len(data) {
			return nil, ErrDamaged
		}
		typ, body := string(data[off+4:off+8]), data[off+8:off+8+n]
		if typ == "IHDR" {
			insertAt = off + 12 + n
		}
		if typ == "iTXt" && bytes.HasPrefix(body, []byte("XML:com.adobe.xmp\x00")) {
			rest, ok := bytes.CutPrefix(body, []byte(pngXMPPrefix))
			if !ok {
				return nil, ErrDamaged // compressed XMP is left alone
			}
			old, start, end = rest, off, off+12+n
		}
		off += 12 + n
	}
	if start < 0 {
		start, end = insertAt, insertAt
	}
	if start < 0 {
		return nil, ErrDamaged
	}
	packet, err := withSubjects(old, all)
	if err != nil {
		return nil, err
	}
	out := append([]byte(nil), data[:start]...)
	out = append(out, pngChunk("iTXt", append([]byte(pngXMPPrefix), packet...))...)
	return append(out, data[end:]...), nil
}
