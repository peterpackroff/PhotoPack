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
	out, err := writeKeywords(data, all, false)
	if err != nil {
		return nil, err
	}
	got := ReadKeywords(bytes.NewReader(out), int64(len(out)))
	if len(Unique(append(slices.Clone(got), add...))) != len(got) {
		return nil, errors.New("the tags that were written cannot be read back")
	}
	return out, nil
}

// SetKeywords returns the file with exactly these tags: the others that it has are taken out. An empty list takes all of
// them out. The same files are written as by AddKeywords, and the result is read back before it is given.
func SetKeywords(data []byte, tags []string) ([]byte, error) {
	want := Unique(tags)
	if slices.Equal(ReadKeywords(bytes.NewReader(data), int64(len(data))), want) {
		return data, nil
	}
	out, err := writeKeywords(data, want, true)
	if err != nil {
		return nil, err
	}
	got := ReadKeywords(bytes.NewReader(out), int64(len(out)))
	if !SameKeywords(got, want) {
		return nil, errors.New("the tags that were written cannot be read back")
	}
	return out, nil
}

// SameKeywords says whether two lists have the same tags, spelled the same, in any order.
func SameKeywords(a, b []string) bool {
	a, b = slices.Clone(a), slices.Clone(b)
	slices.Sort(a)
	slices.Sort(b)
	return slices.Equal(a, b)
}

// writeKeywords writes all as the tags of the file. With exact the other tags of the IPTC data are taken out.
func writeKeywords(data []byte, all []string, exact bool) ([]byte, error) {
	var out []byte
	var err error
	switch {
	case len(data) > 2 && data[0] == 0xFF && data[1] == 0xD8:
		out, err = jpegWithKeywords(data, all, exact, nil)
	case bytes.HasPrefix(data, []byte(pngMagic)):
		out, err = pngWithKeywords(data, all, nil)
	case len(data) > 12 && string(data[4:8]) == "ftyp":
		out, err = heifWithKeywords(data, all, nil)
	default:
		return nil, ErrNotJPEG
	}
	return out, err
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

func jpegWithKeywords(data []byte, all []string, exact bool, edit xmpEdit) ([]byte, error) {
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
	packet, err := edit.or(all)(old)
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
	if psPart != nil && edit == nil {
		ps, changed := psWithKeywords(data[psPart.start+4+len(photoshop):psPart.end], all, exact)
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

// psWithKeywords adds the tags that are missing to the IPTC keywords, and with exact takes out the ones that are not in all.
// Data that is not understood is left as it is (reading it back then says so, when a tag had to go).
func psWithKeywords(ps []byte, all []string, exact bool) ([]byte, bool) {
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
			if exact {
				kept, removed := withoutKeywords(sets, body, all)
				body, changed = kept, changed || removed
			}
			for _, t := range all {
				same := func(h string) bool { return len(Unique([]string{h, t})) == 1 }
				if exact {
					same = func(h string) bool { return h == t }
				}
				if slices.ContainsFunc(have, same) {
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

// withoutKeywords returns the IPTC data without the keywords that are not in all. Every other byte stays.
func withoutKeywords(sets []dataset, body []byte, all []string) (out []byte, removed bool) {
	declared := utf8IPTC(sets)
	at := 0
	for _, d := range sets {
		n := 5 + len(d.data)
		if d.record == 2 && d.number == 25 && !slices.Contains(all, iptcText(d.data, declared)) {
			removed = true
		} else {
			out = append(out, body[at:at+n]...)
		}
		at += n
	}
	return append(out, body[at:]...), removed
}

func pngWithKeywords(data []byte, all []string, edit xmpEdit) ([]byte, error) {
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
	packet, err := edit.or(all)(old)
	if err != nil {
		return nil, err
	}
	out := append([]byte(nil), data[:start]...)
	out = append(out, pngChunk("iTXt", append([]byte(pngXMPPrefix), packet...))...)
	return append(out, data[end:]...), nil
}
