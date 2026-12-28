// Package duplicates finds items that are the same, by the parameters that a person chooses. It only compares what it
// is given: reading files and checking rights is the caller's job.
package duplicates

import (
	"fmt"
	"image"
	"math"
	"math/bits"
	"path"
	"regexp"
	"slices"
	"strings"

	xdraw "golang.org/x/image/draw"
)

// The parameters that items can be compared by. All that are chosen must agree.
const (
	Content    = "content"    // the same bytes
	Visual     = "visual"     // the pictures look the same, also when resized or saved again
	Taken      = "taken"      // taken in the same second
	Name       = "name"       // the same file name, also with "(2)" or "copy" after it
	Size       = "size"       // the same number of bytes
	Dimensions = "dimensions" // the same width and height
	Position   = "position"   // taken at the same place (about 10 metres)
)

var all = []string{Content, Visual, Taken, Name, Size, Dimensions, Position}

// MaxSimilarity is the largest distance between two picture hashes that can still count as the same picture.
const MaxSimilarity = 7

// Item is one photo or video to compare. A value that is not known is left at its zero value, and the item then matches
// nothing by a parameter that needs it.
type Item struct {
	ID, Path      string // Path is where the file is, for its name
	Media         string // photo, live or video
	Size          int64
	Taken         int64 // Unix seconds; only set when the file itself tells when it was taken
	Width, Height int
	HasPosition   bool
	Lat, Lon      float64
	SHA           string // of the file, and of the video of a Live Photo
	Hash          uint64 // of the picture (see PictureHash)
	HasHash       bool
}

// Rules say what makes items duplicates of each other.
type Rules struct {
	By         []string
	Similarity int // with Visual: how many of the 64 bits of the picture hashes may differ (0 to MaxSimilarity)
}

// Parse reads a comma-separated list of parameters. An empty list means the same content.
func Parse(list string, similarity int) (Rules, error) {
	r := Rules{Similarity: similarity}
	if similarity < 0 || similarity > MaxSimilarity {
		return r, fmt.Errorf("similarity must be 0 to %d", MaxSimilarity)
	}
	for _, part := range strings.Split(list, ",") {
		part = strings.TrimSpace(part)
		switch {
		case part == "":
		case !slices.Contains(all, part):
			return r, fmt.Errorf("match must name %s", strings.Join(all, ", "))
		case !r.Uses(part):
			r.By = append(r.By, part)
		}
	}
	if len(r.By) == 0 {
		r.By = []string{Content}
	}
	return r, nil
}

// Uses says whether a parameter is chosen.
func (r Rules) Uses(p string) bool { return slices.Contains(r.By, p) }

var copySuffix = regexp.MustCompile(`( ?\(\d{1,3}\)| - copy| copy)$`)

func plainName(p string) string {
	name := strings.ToLower(path.Base(p))
	ext := path.Ext(name)
	stem := strings.TrimSuffix(name, ext)
	for {
		next := copySuffix.ReplaceAllString(stem, "")
		if next == stem || next == "" {
			break
		}
		stem = next
	}
	if ext == ".jpeg" {
		ext = ".jpg"
	}
	return stem + ext
}

// key is what two items must share to be compared further. With cheap it leaves out what takes reading the file; the
// size stands in for the content then, as files of different sizes cannot have the same content.
func (r Rules) key(it Item, cheap bool) (string, bool) {
	var b strings.Builder
	for _, p := range all {
		if !r.Uses(p) {
			continue
		}
		switch p {
		case Content:
			switch {
			case it.Size <= 0:
				return "", false
			case cheap:
				fmt.Fprintf(&b, "|c%d", it.Size)
			case it.SHA == "":
				return "", false
			default:
				fmt.Fprintf(&b, "|c%d:%s", it.Size, it.SHA)
			}
		case Visual:
			if it.Media == "video" || (!cheap && !it.HasHash) {
				return "", false
			}
		case Taken:
			if it.Taken == 0 {
				return "", false
			}
			fmt.Fprintf(&b, "|t%d", it.Taken)
		case Name:
			fmt.Fprintf(&b, "|n%q", plainName(it.Path))
		case Size:
			if it.Size <= 0 {
				return "", false
			}
			fmt.Fprintf(&b, "|s%d", it.Size)
		case Dimensions:
			if it.Width <= 0 || it.Height <= 0 {
				return "", false
			}
			fmt.Fprintf(&b, "|d%dx%d", it.Width, it.Height)
		case Position:
			if !it.HasPosition {
				return "", false
			}
			fmt.Fprintf(&b, "|p%d,%d", int64(math.Round(it.Lat*1e4)), int64(math.Round(it.Lon*1e4)))
		}
	}
	return b.String(), true
}

func (r Rules) buckets(items []Item, cheap bool) [][]int {
	at := map[string]int{}
	var out [][]int
	for i, it := range items {
		k, ok := r.key(it, cheap)
		if !ok {
			continue
		}
		n, seen := at[k]
		if !seen {
			n = len(out)
			at[k] = n
			out = append(out, nil)
		}
		out[n] = append(out[n], i)
	}
	return out
}

// Candidates returns the items that could have a duplicate, by what is known without reading any file. Only these need
// their content or picture hashed.
func (r Rules) Candidates(items []Item) []Item {
	var out []Item
	for _, b := range r.buckets(items, true) {
		if len(b) < 2 {
			continue
		}
		for _, i := range b {
			out = append(out, items[i])
		}
	}
	return out
}

// Pair is two items that a person has said are not duplicates, the smaller id first.
type Pair struct{ A, B string }

// PairOf orders two ids.
func PairOf(a, b string) Pair {
	if b < a {
		a, b = b, a
	}
	return Pair{a, b}
}

// Groups returns the sets of two or more items that are duplicates, as indexes into items. Two items are in one group
// when a chain of matches links them; a pair in ignored is no link.
func (r Rules) Groups(items []Item, ignored map[Pair]bool) [][]int {
	parent := make([]int, len(items))
	for i := range parent {
		parent[i] = i
	}
	find := func(i int) int {
		for parent[i] != i {
			parent[i] = parent[parent[i]]
			i = parent[i]
		}
		return i
	}
	link := func(a, b int) {
		ra, rb := find(a), find(b)
		if ra != rb && !ignored[PairOf(items[a].ID, items[b].ID)] {
			parent[rb] = ra
		}
	}
	buckets := r.buckets(items, false)
	for _, b := range buckets {
		switch {
		case len(b) < 2:
		case r.Uses(Visual):
			r.linkSimilar(items, b, link)
		default:
			for x, i := range b {
				for _, j := range b[x+1:] {
					if find(i) != find(j) {
						link(i, j)
					}
				}
			}
		}
	}
	var out [][]int
	for _, b := range buckets {
		at := map[int]int{}
		var groups [][]int
		for _, i := range b {
			root := find(i)
			n, seen := at[root]
			if !seen {
				n = len(groups)
				at[root] = n
				groups = append(groups, nil)
			}
			groups[n] = append(groups[n], i)
		}
		for _, g := range groups {
			if len(g) > 1 {
				out = append(out, g)
			}
		}
	}
	return out
}

// linkSimilar links the pictures of a bucket whose hashes are close. Two hashes that differ in at most 7 bits have at
// least one of their 8 bytes in common, so only those that share a byte need to be compared.
func (r Rules) linkSimilar(items []Item, bucket []int, link func(a, b int)) {
	for shift := 0; shift < 64; shift += 8 {
		var byByte [256][]int
		for _, i := range bucket {
			b := byte(items[i].Hash >> shift)
			for _, j := range byByte[b] {
				if bits.OnesCount64(items[i].Hash^items[j].Hash) <= r.Similarity {
					link(j, i)
				}
			}
			byByte[b] = append(byByte[b], i)
		}
	}
}

// PictureHash is a 64-bit "difference hash" of a picture: it shrinks it to 9 by 8 grey points and notes which are
// brighter than the one to the left. It is false for a picture that is (nearly) one flat shade, which would otherwise
// look the same as every other such picture.
func PictureHash(img image.Image) (uint64, bool) {
	small := image.NewGray(image.Rect(0, 0, 9, 8))
	xdraw.ApproxBiLinear.Scale(small, small.Bounds(), img, img.Bounds(), xdraw.Src, nil)
	lo, hi := uint8(255), uint8(0)
	var h uint64
	for y := 0; y < 8; y++ {
		for x := 0; x < 9; x++ {
			v := small.GrayAt(x, y).Y
			lo, hi = min(lo, v), max(hi, v)
			if x > 0 && v > small.GrayAt(x-1, y).Y {
				h |= 1 << (y*8 + x - 1)
			}
		}
	}
	return h, hi-lo >= 16
}
