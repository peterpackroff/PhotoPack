package exif

import (
	"encoding/binary"
	"io"
	"strings"
	"time"
)

// Videos (MOV, MP4, M4V, 3GP) are built from the same boxes as HEIC. The date is in the "moov" box: Apple writes the
// local time with its offset in the metadata key below; every camera writes the time in UTC in "mvhd".

const appleCreationKey = "com.apple.quicktime.creationdate"

// quickTimeEpoch is where the seconds of "mvhd" count from.
var quickTimeEpoch = time.Date(1904, 1, 1, 0, 0, 0, 0, time.UTC)

const maxMoovBox = 16 << 20

// VideoTakenAt is the clock time a video was recorded, read as UTC like the date of a photo. zone is the time zone that
// a time in UTC is turned into (the zone of the NAS). The bool is false when the file does not say.
func VideoTakenAt(r io.ReaderAt, size int64, zone *time.Location) (time.Time, bool) {
	off := int64(0)
	for boxes := 0; boxes < 64 && off+8 <= size; boxes++ {
		typ, header, length, ok := boxAt(r, off, size)
		if !ok {
			return time.Time{}, false
		}
		if typ == "moov" {
			payload := length - header
			if payload <= 0 || payload > maxMoovBox {
				return time.Time{}, false
			}
			moov := make([]byte, payload)
			if _, err := io.ReadFull(io.NewSectionReader(r, off+header, payload), moov); err != nil {
				return time.Time{}, false
			}
			return moovTime(moov, zone)
		}
		off += length
	}
	return time.Time{}, false
}

func moovTime(moov []byte, zone *time.Location) (time.Time, bool) {
	boxes := children(moov)
	if t, ok := appleTime(boxes["meta"]); ok {
		return t, true
	}
	c := &cursor{b: boxes["mvhd"]}
	version := c.num(1)
	c.skip(3)
	n := 4
	if version == 1 {
		n = 8
	}
	seconds := c.num(n)
	// Zero means "not set", and anything before 1970 is a clock that was never set.
	if c.broken || seconds > 1<<33 {
		return time.Time{}, false
	}
	utc := quickTimeEpoch.Add(time.Duration(seconds) * time.Second)
	if utc.Year() < 1971 {
		return time.Time{}, false
	}
	l := utc.In(zone)
	return time.Date(l.Year(), l.Month(), l.Day(), l.Hour(), l.Minute(), l.Second(), 0, time.UTC), true
}

// appleTime reads the creation date from the key and value lists of a QuickTime "meta" box.
func appleTime(meta []byte) (time.Time, bool) {
	// In QuickTime "meta" has no version and flags; in MP4 it has four bytes of them.
	boxes := children(meta)
	if boxes["keys"] == nil && len(meta) > 4 {
		boxes = children(meta[4:])
	}
	keys, list := boxes["keys"], boxes["ilst"]
	if len(keys) < 8 || list == nil {
		return time.Time{}, false
	}
	index := uint32(0)
	rest := keys[8:]
	for i := uint32(1); len(rest) >= 8 && i < 1000; i++ {
		length := int(binary.BigEndian.Uint32(rest[:4]))
		if length < 8 || length > len(rest) {
			break
		}
		if string(rest[8:length]) == appleCreationKey {
			index = i
			break
		}
		rest = rest[length:]
	}
	if index == 0 {
		return time.Time{}, false
	}
	var name [4]byte
	binary.BigEndian.PutUint32(name[:], index)
	data := children(list[:])[string(name[:])]
	value := children(data)["data"]
	if len(value) <= 8 {
		return time.Time{}, false
	}
	s := strings.TrimRight(string(value[8:]), "\x00 ")
	for _, layout := range []string{"2006-01-02T15:04:05-0700", time.RFC3339} {
		if t, err := time.Parse(layout, s); err == nil && t.Year() >= 1971 {
			return time.Date(t.Year(), t.Month(), t.Day(), t.Hour(), t.Minute(), t.Second(), 0, time.UTC), true
		}
	}
	return time.Time{}, false
}
