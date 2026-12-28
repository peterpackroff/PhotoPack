package exif

import (
	"bytes"
	"image"
	"image/jpeg"
	"image/png"
	"slices"
	"testing"
)

func check(t *testing.T, data []byte) []byte {
	t.Helper()
	out, err := AddKeywords(data, []string{"Ferie", "Søen & <mor>"})
	if err != nil {
		t.Fatal(err)
	}
	out, err = AddKeywords(out, []string{"ferie", "Jul"})
	if err != nil {
		t.Fatal(err)
	}
	got := ReadKeywords(bytes.NewReader(out), int64(len(out)))
	if want := []string{"Ferie", "Søen & <mor>", "Jul"}; !slices.Equal(got, want) {
		t.Fatalf("tags %q", got)
	}
	// Exactly these tags: the others go, and none at all is possible.
	for _, set := range [][]string{{"jul", "Vinter"}, {}} {
		changed, err := SetKeywords(out, set)
		if err != nil {
			t.Fatal(err)
		}
		if got := ReadKeywords(bytes.NewReader(changed), int64(len(changed))); !SameKeywords(got, set) {
			t.Fatalf("tags %q, not %q", got, set)
		}
	}
	return out
}

func TestKeywordsJPEG(t *testing.T) {
	var b bytes.Buffer
	if err := jpeg.Encode(&b, image.NewRGBA(image.Rect(0, 0, 4, 4)), nil); err != nil {
		t.Fatal(err)
	}
	if _, err := jpeg.Decode(bytes.NewReader(check(t, b.Bytes()))); err != nil {
		t.Fatal(err)
	}
}

func TestKeywordsPNG(t *testing.T) {
	var b bytes.Buffer
	if err := png.Encode(&b, image.NewRGBA(image.Rect(0, 0, 4, 4))); err != nil {
		t.Fatal(err)
	}
	if _, err := png.Decode(bytes.NewReader(check(t, b.Bytes()))); err != nil {
		t.Fatal(err)
	}
}

// A HEIC file with one picture item, whose data lies after the meta box.
func TestKeywordsHEIC(t *testing.T) {
	ftyp := makeBox("ftyp", []byte("heic\x00\x00\x00\x00mif1heic"))
	picture := []byte("the data of the picture")
	meta := func(at int) []byte {
		infe := makeBox("infe", []byte("\x02\x00\x00\x00\x00\x01\x00\x00hvc1\x00"))
		iloc := locations{offSize: 4, lenSize: 4, items: []location{{id: 1, index: []uint64{0}, offs: []uint64{uint64(at)}, length: []uint64{uint64(len(picture))}}}}
		body := []byte{0, 0, 0, 0}
		body = append(body, makeBox("pitm", []byte{0, 0, 0, 0, 0, 1})...)
		body = append(body, makeBox("iinf", append([]byte{0, 0, 0, 0, 0, 1}, infe...))...)
		body = append(body, makeBox("iloc", iloc.bytes())...)
		return makeBox("meta", body)
	}
	at := len(ftyp) + len(meta(0)) + 8
	data := slices.Concat(ftyp, meta(at), makeBox("mdat", picture))
	out := check(t, data)
	_, _, body, ok := metaOf(bytes.NewReader(out), int64(len(out)))
	if !ok {
		t.Fatal("no meta box")
	}
	ext, ok := itemExtents(children(body[4:])["iloc"], 1)
	if !ok || !bytes.Equal(out[ext[0].offset:ext[0].offset+ext[0].length], picture) {
		t.Fatal("the picture moved")
	}
}

// A keyword that is taken out goes from the IPTC data too, or it would be read again.
func TestSetKeywordsTakesThemOutOfIPTC(t *testing.T) {
	var b bytes.Buffer
	if err := jpeg.Encode(&b, image.NewRGBA(image.Rect(0, 0, 4, 4)), nil); err != nil {
		t.Fatal(err)
	}
	iptc := []byte("\x1c\x02\x19\x00\x03old\x1c\x02\x19\x00\x04stay\x1c\x02\x78\x00\x07caption")
	ps := append([]byte("8BIM\x04\x04\x00\x00\x00\x00\x00"), byte(len(iptc)))
	ps = append(ps, iptc...)
	if len(iptc)%2 != 0 {
		ps = append(ps, 0)
	}
	seg, err := segment(0xED, photoshop, ps)
	if err != nil {
		t.Fatal(err)
	}
	data := slices.Concat(b.Bytes()[:2], seg, b.Bytes()[2:])
	out, err := SetKeywords(data, []string{"stay", "new"})
	if err != nil {
		t.Fatal(err)
	}
	if got := ReadKeywords(bytes.NewReader(out), int64(len(out))); !SameKeywords(got, []string{"stay", "new"}) {
		t.Fatalf("tags %q", got)
	}
	if bytes.Contains(out, []byte("\x00\x03old")) || !bytes.Contains(out, []byte("caption")) {
		t.Fatal("the IPTC data is not what it should be")
	}
}
