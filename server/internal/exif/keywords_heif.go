package exif

import (
	"bytes"
	"encoding/binary"
	"io"
	"slices"
)

// In a HEIC file XMP is an item of type "mime" with the content type application/rdf+xml. Writing it adds the new packet
// in a media data box at the end of the file and points the item there. A file without the item gets one: it is added to
// the list of items (iinf), to their places (iloc) and as a description of the main picture (iref), and since the meta box
// grows by that, every place that lies after it is moved by as much. The picture data is not touched.

const xmpType = "application/rdf+xml"

type box struct {
	typ  string
	body []byte
}

func boxList(b []byte) ([]box, bool) {
	var out []box
	for len(b) > 0 {
		if len(b) < 8 {
			return nil, false
		}
		n := int(binary.BigEndian.Uint32(b[:4]))
		if n < 8 || n > len(b) {
			return nil, false
		}
		out = append(out, box{string(b[4:8]), b[8:n]})
		b = b[n:]
	}
	return out, true
}

func makeBox(typ string, body []byte) []byte {
	out := binary.BigEndian.AppendUint32(nil, uint32(8+len(body)))
	out = append(out, typ...)
	return append(out, body...)
}

type location struct {
	id           uint32
	method, ref  uint16
	base         uint64
	index        []uint64
	offs, length []uint64
}

type locations struct {
	version                        int
	offSize, lenSize, baseSize, ix int
	items                          []location
}

func readLocations(iloc []byte) (locations, bool) {
	var l locations
	c := &cursor{b: iloc}
	l.version = int(c.num(1))
	c.skip(3)
	a, b := c.num(1), c.num(1)
	l.offSize, l.lenSize, l.baseSize = int(a>>4), int(a&15), int(b>>4)
	if l.version >= 1 {
		l.ix = int(b & 15)
	}
	idSize := 2
	if l.version == 2 {
		idSize = 4
	}
	if l.version > 2 || (l.offSize+l.lenSize == 0) {
		return l, false
	}
	count := c.num(idSize)
	for i := uint64(0); i < count && !c.broken; i++ {
		var it location
		it.id = uint32(c.num(idSize))
		if l.version >= 1 {
			it.method = uint16(c.num(2))
		}
		it.ref = uint16(c.num(2))
		it.base = c.num(l.baseSize)
		n := c.num(2)
		if n > maxExtents {
			return l, false
		}
		for j := uint64(0); j < n && !c.broken; j++ {
			it.index = append(it.index, c.num(l.ix))
			it.offs = append(it.offs, c.num(l.offSize))
			it.length = append(it.length, c.num(l.lenSize))
		}
		l.items = append(l.items, it)
	}
	return l, !c.broken
}

func putNum(b []byte, v uint64, n int) []byte {
	for i := n - 1; i >= 0; i-- {
		b = append(b, byte(v>>(8*i)))
	}
	return b
}

func (l locations) bytes() []byte {
	idSize := 2
	if l.version == 2 {
		idSize = 4
	}
	out := []byte{byte(l.version), 0, 0, 0, byte(l.offSize<<4 | l.lenSize), byte(l.baseSize<<4 | l.ix)}
	out = putNum(out, uint64(len(l.items)), idSize)
	for _, it := range l.items {
		out = putNum(out, uint64(it.id), idSize)
		if l.version >= 1 {
			out = putNum(out, uint64(it.method), 2)
		}
		out = putNum(out, uint64(it.ref), 2)
		out = putNum(out, it.base, l.baseSize)
		out = putNum(out, uint64(len(it.offs)), 2)
		for j := range it.offs {
			out = putNum(out, it.index[j], l.ix)
			out = putNum(out, it.offs[j], l.offSize)
			out = putNum(out, it.length[j], l.lenSize)
		}
	}
	return out
}

// xmpItem finds the item that holds XMP, and the highest item number, in the content of the iinf box.
func xmpItem(iinf []byte) (id, highest uint32, found, ok bool) {
	if len(iinf) < 6 {
		return 0, 0, false, false
	}
	at := 6
	if iinf[0] != 0 {
		at = 8
	}
	if at > len(iinf) {
		return 0, 0, false, false
	}
	entries, ok := boxList(iinf[at:])
	if !ok {
		return 0, 0, false, false
	}
	for _, e := range entries {
		c := &cursor{b: e.body}
		v := c.num(1)
		c.skip(3)
		idSize := 2
		if v == 3 {
			idSize = 4
		}
		n := uint32(c.num(idSize))
		highest = max(highest, n)
		if v < 2 {
			continue
		}
		c.skip(2)
		if typ := c.bytes(4); c.broken || string(typ) != "mime" {
			continue
		}
		// The name, then the content type, each ending with a zero byte.
		parts := bytes.SplitN(e.body[c.p:], []byte{0}, 3)
		if len(parts) >= 2 && string(parts[1]) == xmpType {
			id, found = n, true
		}
	}
	return id, highest, found, true
}

// metaOf returns where the meta box of the file is, and its content.
func metaOf(r io.ReaderAt, size int64) (off, length int64, body []byte, ok bool) {
	for boxes := 0; boxes < 64 && off+8 <= size; boxes++ {
		typ, header, n, good := boxAt(r, off, size)
		if !good {
			break
		}
		if typ == "meta" {
			if header != 8 || n-header < 4 || n-header > maxMetaBox {
				break
			}
			body = make([]byte, n-header)
			if _, err := io.ReadFull(io.NewSectionReader(r, off+header, n-header), body); err != nil {
				break
			}
			return off, n, body, true
		}
		off += n
	}
	return 0, 0, nil, false
}

func heifXMP(r io.ReaderAt, size int64) []byte {
	_, _, meta, ok := metaOf(r, size)
	if !ok {
		return nil
	}
	boxes := children(meta[4:])
	id, _, found, ok := xmpItem(boxes["iinf"])
	if !ok || !found {
		return nil
	}
	extents, ok := itemExtents(boxes["iloc"], id)
	if !ok {
		return nil
	}
	var out []byte
	for _, x := range extents {
		if x.length > maxXMP-uint64(len(out)) || x.offset > uint64(size) || x.length > uint64(size)-x.offset {
			return nil
		}
		part := make([]byte, x.length)
		if _, err := io.ReadFull(io.NewSectionReader(r, int64(x.offset), int64(x.length)), part); err != nil {
			return nil
		}
		out = append(out, part...)
	}
	return out
}

func heifWithKeywords(data []byte, all []string, edit xmpEdit) ([]byte, error) {
	size := int64(len(data))
	r := bytes.NewReader(data)
	// Every box at the top must have a plain size, so that one can be added at the end.
	for off := int64(0); off < size; {
		typ, _, n, ok := boxAt(r, off, size)
		if !ok || typ == "moov" || binary.BigEndian.Uint32(data[off:]) == 0 {
			return nil, ErrDamaged
		}
		off += n
	}
	metaAt, metaLen, meta, ok := metaOf(r, size)
	if !ok {
		return nil, ErrDamaged
	}
	list, ok := boxList(meta[4:])
	if !ok {
		return nil, ErrDamaged
	}
	find := func(typ string) int { return slices.IndexFunc(list, func(b box) bool { return b.typ == typ }) }
	iinf, iloc := find("iinf"), find("iloc")
	if iinf < 0 || iloc < 0 {
		return nil, ErrDamaged
	}
	places, ok := readLocations(list[iloc].body)
	if !ok {
		return nil, ErrDamaged
	}
	id, highest, found, ok := xmpItem(list[iinf].body)
	if !ok {
		return nil, ErrDamaged
	}
	packet, err := edit.or(all)(heifXMP(r, size))
	if err != nil {
		return nil, err
	}
	// The sizes of the numbers in iloc must be able to say where the new packet is.
	if places.offSize == 0 {
		places.offSize = 4
	}
	if places.lenSize == 0 {
		places.lenSize = 4
	}

	if !found {
		if highest >= 0xFFFE {
			return nil, ErrDamaged
		}
		id = highest + 1
		entry := []byte{2, 0, 0, 1} // version 2, hidden item
		entry = putNum(entry, uint64(id), 2)
		entry = putNum(entry, 0, 2)
		entry = append(entry, "mime\x00"+xmpType+"\x00"...)
		body := slices.Clone(list[iinf].body)
		if body[0] == 0 {
			binary.BigEndian.PutUint16(body[4:], binary.BigEndian.Uint16(body[4:])+1)
		} else {
			binary.BigEndian.PutUint32(body[4:], binary.BigEndian.Uint32(body[4:])+1)
		}
		list[iinf].body = append(body, makeBox("infe", entry)...)
		places.items = append(places.items, location{id: id, index: []uint64{0}, offs: []uint64{0}, length: []uint64{0}})

		if pitm := find("pitm"); pitm >= 0 && len(list[pitm].body) >= 6 && list[pitm].body[0] == 0 {
			iref := find("iref")
			if iref < 0 {
				list = append(list, box{"iref", []byte{0, 0, 0, 0}})
				iref = len(list) - 1
			}
			if list[iref].body[0] == 0 {
				ref := putNum(nil, uint64(id), 2)
				ref = putNum(ref, 1, 2)
				ref = append(ref, list[pitm].body[4:6]...)
				list[iref].body = append(slices.Clone(list[iref].body), makeBox("cdsc", ref)...)
			}
		}
	}

	build := func() []byte {
		list[iloc].body = places.bytes()
		body := slices.Clone(meta[:4])
		for _, b := range list {
			body = append(body, makeBox(b.typ, b.body)...)
		}
		return makeBox("meta", body)
	}
	target := slices.IndexFunc(places.items, func(l location) bool { return l.id == id })
	if target < 0 {
		return nil, ErrDamaged
	}
	it := &places.items[target]
	it.method, it.ref, it.base = 0, 0, 0
	it.index, it.offs, it.length = []uint64{0}, []uint64{0}, []uint64{uint64(len(packet))}

	grow := int64(len(build())) - metaLen
	end := uint64(metaAt + metaLen)
	for i := range places.items {
		l := &places.items[i]
		if i == target || l.method&15 != 0 || l.ref != 0 {
			continue
		}
		if places.baseSize > 0 && l.base >= end {
			l.base = uint64(int64(l.base) + grow)
			continue
		}
		for j := range l.offs {
			if l.base+l.offs[j] >= end && l.length[j] > 0 {
				l.offs[j] = uint64(int64(l.offs[j]) + grow)
			}
		}
	}
	// The packet is in a box of its own at the end.
	it.offs[0] = uint64(size + grow + 8)
	if places.offSize == 4 && it.offs[0] > 0xFFFFFFFF {
		return nil, ErrTooLarge
	}
	out := append([]byte(nil), data[:metaAt]...)
	out = append(out, build()...)
	out = append(out, data[metaAt+metaLen:]...)
	out = append(out, makeBox("mdat", packet)...)

	// Every other item must still be the same bytes.
	before, ok1 := readLocations(children(meta[4:])["iloc"])
	_, _, newMeta, ok2 := metaOf(bytes.NewReader(out), int64(len(out)))
	if !ok1 || !ok2 {
		return nil, ErrDamaged
	}
	after, ok := readLocations(children(newMeta[4:])["iloc"])
	if !ok {
		return nil, ErrDamaged
	}
	for _, old := range before.items {
		if old.id == id || old.method&15 != 0 || old.ref != 0 {
			continue
		}
		at := slices.IndexFunc(after.items, func(l location) bool { return l.id == old.id })
		if at < 0 || len(after.items[at].offs) != len(old.offs) {
			return nil, ErrDamaged
		}
		moved := after.items[at]
		for j := range old.offs {
			a, b, n := old.base+old.offs[j], moved.base+moved.offs[j], old.length[j]
			if a+n > uint64(len(data)) || b+n > uint64(len(out)) || !bytes.Equal(data[a:a+n], out[b:b+n]) {
				return nil, ErrDamaged
			}
		}
	}
	return out, nil
}
