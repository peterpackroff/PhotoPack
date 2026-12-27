package exif

import (
	"bytes"
	"encoding/binary"
	"testing"
	"time"
)

func videoBox(typ string, parts ...[]byte) []byte {
	body := bytes.Join(parts, nil)
	out := binary.BigEndian.AppendUint32(nil, uint32(8+len(body)))
	return append(append(out, typ...), body...)
}

func TestVideoDate(t *testing.T) {
	u32 := func(v uint32) []byte { return binary.BigEndian.AppendUint32(nil, v) }
	utc := time.Date(2024, 5, 6, 7, 8, 9, 0, time.UTC)
	mvhd := videoBox("mvhd", u32(0), u32(uint32(utc.Sub(quickTimeEpoch).Seconds())), make([]byte, 92))
	zone := time.FixedZone("test", 2*3600)

	plain := append(videoBox("ftyp", []byte("mp42")), videoBox("moov", mvhd)...)
	got, ok := VideoTakenAt(bytes.NewReader(plain), int64(len(plain)), zone)
	if !ok || !got.Equal(utc.Add(2*time.Hour)) {
		t.Errorf("mvhd: %v %v", got, ok)
	}

	meta := videoBox("meta",
		videoBox("keys", u32(0), u32(1), videoBox("mdta", []byte(appleCreationKey))),
		videoBox("ilst", videoBox("\x00\x00\x00\x01", videoBox("data", u32(1), u32(0), []byte("2023-12-24T18:30:00+0100")))))
	apple := append(videoBox("ftyp", []byte("qt  ")), videoBox("moov", mvhd, meta)...)
	got, ok = VideoTakenAt(bytes.NewReader(apple), int64(len(apple)), zone)
	if want := time.Date(2023, 12, 24, 18, 30, 0, 0, time.UTC); !ok || !got.Equal(want) {
		t.Errorf("apple: %v %v", got, ok)
	}

	if _, ok := VideoTakenAt(bytes.NewReader([]byte("not a video at all")), 18, zone); ok {
		t.Error("a date from nothing")
	}
}
