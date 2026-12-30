// Package ipplace says which town an internet address is in, for the list of log-ins. It looks in a file that lies on
// the server, so that nobody is asked about the addresses of the users.
package ipplace

import (
	"encoding/binary"
	"errors"
	"io"
	"math"
	"net/netip"
)

// db reads a file in the MaxMind DB format (https://maxmind.github.io/MaxMind-DB/) without loading it. The file comes from
// outside: every length is checked before it is used.
type db struct {
	r      io.ReaderAt
	size   int64
	nodes  uint32
	record int // bits
	ipv6   bool
	data   int64 // where the data section starts
}

var errFormat = errors.New("not a file of places")

const (
	metadataMark = "\xab\xcd\xefMaxMind.com"
	maxDepth     = 8
	maxString    = 1 << 10
	maxEntries   = 1 << 6
)

func openDB(r io.ReaderAt, size int64) (*db, error) {
	tail := make([]byte, min(size, 128<<10))
	if _, err := r.ReadAt(tail, size-int64(len(tail))); err != nil && err != io.EOF {
		return nil, err
	}
	at := -1
	for i := len(tail) - len(metadataMark); i >= 0; i-- {
		if string(tail[i:i+len(metadataMark)]) == metadataMark {
			at = i + len(metadataMark)
			break
		}
	}
	if at < 0 {
		return nil, errFormat
	}
	start := size - int64(len(tail)) + int64(at)
	meta := &db{r: r, size: size, data: start}
	v, _, err := meta.value(start, 0)
	if err != nil {
		return nil, err
	}
	fields, _ := v.(map[string]any)
	nodes, _ := fields["node_count"].(uint64)
	record, _ := fields["record_size"].(uint64)
	version, _ := fields["ip_version"].(uint64)
	if nodes == 0 || nodes > math.MaxUint32 || record != 24 && record != 28 && record != 32 || version != 4 && version != 6 {
		return nil, errFormat
	}
	d := &db{r: r, size: size, nodes: uint32(nodes), record: int(record), ipv6: version == 6}
	d.data = int64(nodes)*int64(record)/4 + 16
	if d.data >= size {
		return nil, errFormat
	}
	return d, nil
}

// child reads one of the two records of a node.
func (d *db) child(node uint32, bit byte) (uint32, error) {
	b := make([]byte, d.record/4)
	if _, err := d.r.ReadAt(b, int64(node)*int64(len(b))); err != nil {
		return 0, err
	}
	switch {
	case d.record == 24 && bit == 0:
		return uint32(b[0])<<16 | uint32(b[1])<<8 | uint32(b[2]), nil
	case d.record == 24:
		return uint32(b[3])<<16 | uint32(b[4])<<8 | uint32(b[5]), nil
	case d.record == 28 && bit == 0:
		return uint32(b[3]>>4)<<24 | uint32(b[0])<<16 | uint32(b[1])<<8 | uint32(b[2]), nil
	case d.record == 28:
		return uint32(b[3]&15)<<24 | uint32(b[4])<<16 | uint32(b[5])<<8 | uint32(b[6]), nil
	case bit == 0:
		return binary.BigEndian.Uint32(b), nil
	}
	return binary.BigEndian.Uint32(b[4:]), nil
}

// find returns what the file says of an address, or nil.
func (d *db) find(ip netip.Addr) (map[string]any, error) {
	ip = ip.Unmap()
	bits := ip.AsSlice()
	switch {
	case ip.Is4() && d.ipv6:
		bits = append(make([]byte, 12), bits...)
	case ip.Is6() && !d.ipv6:
		return nil, nil
	}
	node := uint32(0)
	for i := 0; i < len(bits)*8 && node < d.nodes; i++ {
		var err error
		if node, err = d.child(node, bits[i/8]>>(7-i%8)&1); err != nil {
			return nil, err
		}
	}
	if node <= d.nodes {
		return nil, nil
	}
	v, _, err := d.value(d.data+int64(node-d.nodes)-16, 0)
	if err != nil {
		return nil, err
	}
	out, _ := v.(map[string]any)
	return out, nil
}

func (d *db) bytes(at int64, n int) ([]byte, error) {
	if at < 0 || n < 0 || at+int64(n) > d.size {
		return nil, errFormat
	}
	b := make([]byte, n)
	if n == 0 {
		return b, nil
	}
	if _, err := d.r.ReadAt(b, at); err != nil && err != io.EOF {
		return nil, err
	}
	return b, nil
}

func number(b []byte) uint64 {
	var n uint64
	for _, c := range b {
		n = n<<8 | uint64(c)
	}
	return n
}

// value reads the field at a place in the file, and says where the next one starts. Numbers that are not whole are nil.
func (d *db) value(at int64, depth int) (any, int64, error) {
	if depth > maxDepth {
		return nil, 0, errFormat
	}
	head, err := d.bytes(at, 1)
	if err != nil {
		return nil, 0, err
	}
	at++
	kind, size := int(head[0]>>5), int(head[0]&31)
	if kind == 1 { // a pointer
		n := size>>3 + 1
		b, err := d.bytes(at, n)
		if err != nil {
			return nil, 0, err
		}
		to := number(b)
		if n < 4 {
			to |= uint64(size&7) << (8 * n)
			to += []uint64{0, 2048, 526336}[n-1]
		}
		v, _, err := d.value(d.data+int64(to), depth+1)
		return v, at + int64(n), err
	}
	if kind == 0 {
		b, err := d.bytes(at, 1)
		if err != nil {
			return nil, 0, err
		}
		kind, at = int(b[0])+7, at+1
	}
	if size >= 29 {
		n := size - 28
		b, err := d.bytes(at, n)
		if err != nil {
			return nil, 0, err
		}
		size, at = int(number(b))+[]int{29, 285, 65821}[n-1], at+int64(n)
	}
	switch kind {
	case 7: // map
		if size > maxEntries {
			return nil, 0, errFormat
		}
		out := map[string]any{}
		for range size {
			k, next, err := d.value(at, depth+1)
			if err != nil {
				return nil, 0, err
			}
			v, next, err := d.value(next, depth+1)
			if err != nil {
				return nil, 0, err
			}
			name, ok := k.(string)
			if !ok {
				return nil, 0, errFormat
			}
			out[name], at = v, next
		}
		return out, at, nil
	case 11: // array
		if size > maxEntries {
			return nil, 0, errFormat
		}
		var out []any
		for range size {
			v, next, err := d.value(at, depth+1)
			if err != nil {
				return nil, 0, err
			}
			out, at = append(out, v), next
		}
		return out, at, nil
	case 14: // true or false, which is its size
		return size != 0, at, nil
	case 2:
		if size > maxString {
			return nil, 0, errFormat
		}
		b, err := d.bytes(at, size)
		return string(b), at + int64(size), err
	case 5, 6, 9:
		if size > 8 {
			return nil, 0, errFormat
		}
		b, err := d.bytes(at, size)
		if err != nil {
			return nil, 0, err
		}
		return number(b), at + int64(size), nil
	}
	if at+int64(size) > d.size {
		return nil, 0, errFormat
	}
	return nil, at + int64(size), nil
}
