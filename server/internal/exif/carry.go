package exif

import (
	"bytes"
	"encoding/binary"
)

// CarryOver gives a newly made JPEG picture what the file it was made from said about it: the EXIF, XMP, IPTC and colour
// profile segments and the comment. The new picture stands upright, so the orientation is set to 1, and the small
// picture inside the EXIF data, which shows the old picture, is let go. A source that is not a JPEG file gives nothing.
func CarryOver(source, made []byte) []byte {
	if len(made) < 2 || made[0] != 0xFF || made[1] != 0xD8 || len(source) < 4 || source[0] != 0xFF || source[1] != 0xD8 {
		return made
	}
	var carried []byte
	for off := 2; off+4 <= len(source) && source[off] == 0xFF; {
		marker := source[off+1]
		if marker == 0xFF {
			off++
			continue
		}
		if marker == 0xD9 || marker == 0xDA {
			break
		}
		length := int(binary.BigEndian.Uint16(source[off+2 : off+4]))
		if length < 2 || off+2+length > len(source) {
			break
		}
		segment := source[off : off+2+length]
		payload := segment[4:]
		switch {
		case marker == 0xE1 && bytes.HasPrefix(payload, []byte("Exif\x00\x00")):
			s := bytes.Clone(segment)
			upright(s[10:])
			carried = append(carried, s...)
		// MPF points at further pictures at the end of the old file.
		case marker == 0xE2 && bytes.HasPrefix(payload, []byte("MPF\x00")):
		case marker == 0xE1 || marker == 0xE2 || marker == 0xED || marker == 0xFE:
			carried = append(carried, segment...)
		}
		off += 2 + length
	}
	out := make([]byte, 0, len(made)+len(carried))
	out = append(out, made[:2]...)
	out = append(out, carried...)
	return append(out, made[2:]...)
}

// upright changes TIFF data in place: the orientation becomes 1 and there is no second directory (the small picture).
func upright(b []byte) {
	if !isTIFFHeader(b) || len(b) < 8 {
		return
	}
	var bo binary.ByteOrder = binary.LittleEndian
	if b[0] == 'M' {
		bo = binary.BigEndian
	}
	at := int(bo.Uint32(b[4:8]))
	if at < 8 || at+2 > len(b) {
		return
	}
	n := int(bo.Uint16(b[at:]))
	end := at + 2 + n*12
	if end+4 > len(b) {
		return
	}
	for e := at + 2; e < end; e += 12 {
		if bo.Uint16(b[e:]) == 0x0112 {
			bo.PutUint16(b[e+8:], 1)
		}
	}
	bo.PutUint32(b[end:], 0)
}

// WithTIFF gives a newly made JPEG picture the EXIF data (TIFF data, as other kinds of file hold it) and the colour
// profile of the picture it was made from. The new picture stands upright. Either may be empty.
func WithTIFF(made, tiff, icc []byte) []byte {
	if len(made) < 2 || made[0] != 0xFF || made[1] != 0xD8 {
		return made
	}
	var added []byte
	segment := func(marker byte, parts ...[]byte) {
		length := 2
		for _, p := range parts {
			length += len(p)
		}
		added = append(added, 0xFF, marker, byte(length>>8), byte(length))
		for _, p := range parts {
			added = append(added, p...)
		}
	}
	if isTIFFHeader(tiff) && len(tiff) <= 0xFFFF-8 {
		t := bytes.Clone(tiff)
		upright(t)
		segment(0xE1, []byte("Exif\x00\x00"), t)
	}
	// A profile that does not fit one segment is cut into numbered pieces.
	const piece = 0xFFFF - 16
	if n := (len(icc) + piece - 1) / piece; n > 0 && n <= 255 {
		for i := range n {
			segment(0xE2, []byte("ICC_PROFILE\x00"), []byte{byte(i + 1), byte(n)}, icc[i*piece:min(len(icc), (i+1)*piece)])
		}
	}
	out := make([]byte, 0, len(made)+len(added))
	out = append(out, made[:2]...)
	out = append(out, added...)
	return append(out, made[2:]...)
}
