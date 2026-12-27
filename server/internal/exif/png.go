package exif

import (
	"encoding/binary"
	"io"
)

const pngMagic = "\x89PNG\r\n\x1a\n"

// pngTIFF returns the TIFF data of the "eXIf" chunk of a PNG.
func pngTIFF(r io.ReaderAt, size int64) ([]byte, bool) {
	off := int64(len(pngMagic))
	for chunks := 0; chunks < 4096 && off+8 <= size; chunks++ {
		var h [8]byte
		if _, err := r.ReadAt(h[:], off); err != nil {
			return nil, false
		}
		length := int64(binary.BigEndian.Uint32(h[:4]))
		switch string(h[4:]) {
		case "eXIf":
			if length < 8 || length > tiffFileLimit || off+8+length > size {
				return nil, false
			}
			buf := make([]byte, length)
			if _, err := io.ReadFull(io.NewSectionReader(r, off+8, length), buf); err != nil {
				return nil, false
			}
			return buf, true
		case "IEND":
			return nil, false
		}
		off += 12 + length // length, type, data and checksum
	}
	return nil, false
}
