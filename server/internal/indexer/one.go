package indexer

import (
	"context"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/media"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
)

// Files reads only the named files (slash-separated, relative to root) as a scan would, and returns their items. A still
// and a .mov with the same name are one Live Photo, as in a whole scan. An upload uses it, so that a new photo shows at
// once without reading the whole folder again.
func Files(folderID, root string, rels []string) ([]store.Photo, error) {
	var out []store.Photo
	handle, err := pathsafe.OpenRoot(root)
	if err != nil {
		return nil, err
	}
	defer handle.Close()
	s := &streamer{handle: handle,
		ctx: context.Background(), folderID: folderID, root: root, opt: Options{All: true, BatchSize: 100, Every: time.Hour},
		ids: map[string]struct{}{}, last: time.Now(), taken: map[string]string{},
		emit: func(batch []store.Photo, _ Progress) error {
			out = append(out, batch...)
			return nil
		},
	}
	if err := s.items(media.Group(rels)); err != nil {
		return nil, err
	}
	if err := s.flush(); err != nil {
		return nil, err
	}
	return out, nil
}
