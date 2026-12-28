package exif

import (
	"bytes"
	"errors"
	"html"
	"regexp"
	"unicode/utf8"
)

// What a user gives a photo in PhotoPack is written into the XMP data of its file, so that it goes with the picture.

// xmpEdit makes a new XMP packet from the one a file has (which may be empty).
type xmpEdit func(old []byte) ([]byte, error)

func (e xmpEdit) or(tags []string) xmpEdit {
	if e != nil {
		return e
	}
	return func(old []byte) ([]byte, error) { return withSubjects(old, tags) }
}

// ReadXMP returns the XMP packet of a JPEG, PNG or HEIC file, or nothing.
func ReadXMP(data []byte) []byte {
	r, size := bytes.NewReader(data), int64(len(data))
	switch {
	case len(data) > 2 && data[0] == 0xFF && data[1] == 0xD8:
		xmp, _ := jpegMetadata(r, size)
		return xmp
	case bytes.HasPrefix(data, []byte(pngMagic)):
		return pngXMP(r, size)
	case len(data) > 12 && string(data[4:8]) == "ftyp":
		return heifXMP(r, size)
	}
	return nil
}

// XMPProperty is one property of an XMP packet. Body is the XML inside its element; with Remove the property is taken out.
type XMPProperty struct {
	Name, Namespace, Body string
	Remove                bool
}

// XMPElement returns the XML inside the property, and whether the packet has it as an element or an attribute.
func XMPElement(xmp []byte, name string) (string, bool) {
	q := regexp.QuoteMeta(name)
	if m := regexp.MustCompile(`(?s)<` + q + `(?:\s[^>]*)?(?:/>|>(.*?)</` + q + `>)`).FindSubmatch(xmp); m != nil {
		return string(m[1]), true
	}
	if m := regexp.MustCompile(`\s` + q + `\s*=\s*(?:"([^"]*)"|'([^']*)')`).FindSubmatch(xmp); m != nil {
		return string(m[1]) + string(m[2]), true
	}
	return "", false
}

// XMPItems returns the items of a list property.
func XMPItems(xmp []byte, name string) []string {
	body, _ := XMPElement(xmp, name)
	var out []string
	for _, li := range subjectItem.FindAllStringSubmatch(body, -1) {
		out = append(out, html.UnescapeString(li[1]))
	}
	return out
}

func editXMP(xmp []byte, props []XMPProperty) ([]byte, error) {
	if len(xmp) == 0 {
		xmp = []byte("<?xpacket begin=\"\ufeff\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n" +
			`<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">` +
			`<rdf:Description rdf:about=""></rdf:Description></rdf:RDF></x:xmpmeta>` +
			"\n<?xpacket end=\"w\"?>")
	}
	if !utf8.Valid(xmp) {
		return nil, ErrDamaged
	}
	out := bytes.Clone(xmp)
	var add bytes.Buffer
	for _, p := range props {
		q := regexp.QuoteMeta(p.Name)
		out = regexp.MustCompile(`(?s)<`+q+`(?:\s[^>]*)?(?:/>|>.*?</`+q+`>)`).ReplaceAll(out, nil)
		out = regexp.MustCompile(`\s`+q+`\s*=\s*(?:"[^"]*"|'[^']*')`).ReplaceAll(out, nil)
		if !p.Remove {
			prefix, _, _ := bytes.Cut([]byte(p.Name), []byte(":"))
			add.WriteString("<" + p.Name + " xmlns:" + string(prefix) + `="` + p.Namespace + `">` + p.Body + "</" + p.Name + ">")
		}
	}
	at := description.FindSubmatchIndex(out)
	if at == nil {
		return nil, ErrDamaged
	}
	var b []byte
	if at[3] > at[2] { // <rdf:Description ... /> is opened up
		b = append(b, out[:at[2]]...)
		b = append(b, '>')
		b = append(b, add.Bytes()...)
		b = append(b, "</rdf:Description>"...)
		return append(b, out[at[1]:]...), nil
	}
	b = append(b, out[:at[1]]...)
	b = append(b, add.Bytes()...)
	return append(b, out[at[1]:]...), nil
}

// SetXMP returns the file with these properties in its XMP data; everything else of the file stays. JPEG, HEIC and PNG
// files are written. The result is read back before it is given.
func SetXMP(data []byte, props []XMPProperty) ([]byte, error) {
	var want []byte
	edit := xmpEdit(func(old []byte) ([]byte, error) {
		var err error
		want, err = editXMP(old, props)
		return want, err
	})
	var out []byte
	var err error
	switch {
	case len(data) > 2 && data[0] == 0xFF && data[1] == 0xD8:
		out, err = jpegWithKeywords(data, nil, false, edit)
	case bytes.HasPrefix(data, []byte(pngMagic)):
		out, err = pngWithKeywords(data, nil, edit)
	case len(data) > 12 && string(data[4:8]) == "ftyp":
		out, err = heifWithKeywords(data, nil, edit)
	default:
		return nil, ErrNotJPEG
	}
	if err != nil {
		return nil, err
	}
	if !bytes.Equal(ReadXMP(out), want) {
		return nil, errors.New("what was written cannot be read back")
	}
	return out, nil
}

// ReplaceDate changes the date in the EXIF data of a JPEG file from one clock time to another. The new one has the same
// length, so nothing else moves. A file without that date is given back as it is.
func ReplaceDate(data []byte, from, to string) []byte {
	parts, err := jpegParts(data)
	if err != nil || len(from) != len(to) {
		return data
	}
	for _, p := range parts {
		if p.marker == 0xE1 && bytes.HasPrefix(data[p.start+4:p.end], []byte("Exif\x00\x00")) {
			out := bytes.Clone(data)
			copy(out[p.start:p.end], bytes.ReplaceAll(data[p.start:p.end], []byte(from), []byte(to)))
			return out
		}
	}
	return data
}
