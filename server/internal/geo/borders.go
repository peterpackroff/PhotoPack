package geo

import (
	"bytes"
	"encoding/binary"
	"sync"
)

// The borders for drawing a map: a count of rings, and for each a count of points and then the longitude and latitude
// of each in hundredths of a degree (all big-endian). Points closer than about five kilometres are left out.
var borders = sync.OnceValues(func() ([]byte, error) {
	d, err := Decode(worldFile)
	if err != nil {
		return nil, err
	}
	const step = Unit / 100 // a hundredth of a degree
	var rings bytes.Buffer
	count := uint32(0)
	for _, c := range d.Countries {
		for _, pts := range c.Rings {
			var kept []int16
			var last Point
			for i, p := range pts {
				if i > 0 && abs(p.Lon-last.Lon) < 5*step && abs(p.Lat-last.Lat) < 5*step {
					continue
				}
				last = p
				kept = append(kept, int16(p.Lon/step), int16(p.Lat/step))
			}
			if len(kept) < 6 {
				continue
			}
			count++
			_ = binary.Write(&rings, binary.BigEndian, uint32(len(kept)/2))
			_ = binary.Write(&rings, binary.BigEndian, kept)
		}
	}
	out := binary.BigEndian.AppendUint32(nil, count)
	return append(out, rings.Bytes()...), nil
})

func abs(v int32) int32 {
	if v < 0 {
		return -v
	}
	return v
}

// Borders returns the borders of the countries for drawing a map.
func Borders() ([]byte, error) { return borders() }
