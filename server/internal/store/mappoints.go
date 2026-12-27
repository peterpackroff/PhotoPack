package store

import (
	"context"

	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
)

// Area is a box on the earth, in degrees, with its edges included.
type Area struct{ South, West, North, East float64 }

// MapPoint is the photos that were taken close together: how many, their mean position and the box around them.
type MapPoint struct {
	Count               int
	Latitude, Longitude float64
	Area                Area
}

// MapPoints groups the positions of the photos of the given folders in cells of a fiftieth of a degree (about two
// kilometres), which is as fine as a map of the world needs.
func (s *Store) MapPoints(ctx context.Context, folderIDs []string) ([]MapPoint, error) {
	if len(folderIDs) == 0 {
		return nil, nil
	}
	args := make([]any, 0, len(folderIDs))
	for _, id := range folderIDs {
		args = append(args, id)
	}
	hidden, hiddenArgs := visibility.Clause(ctx, "photos.id")
	args = append(args, hiddenArgs...)
	rows, err := s.db.QueryContext(ctx, `SELECT COUNT(*), AVG(photo_place.lat), AVG(photo_place.lon),
MIN(photo_place.lat), MIN(photo_place.lon), MAX(photo_place.lat), MAX(photo_place.lon)
FROM photos JOIN photo_place ON photo_place.photo_id = photos.id
WHERE photos.folder_id IN (`+placeholders(len(folderIDs))+`) AND photo_place.lat IS NOT NULL AND photo_place.lon IS NOT NULL`+hidden+`
GROUP BY CAST((photo_place.lat + 90) * 50 AS INTEGER), CAST((photo_place.lon + 180) * 50 AS INTEGER)
ORDER BY 1 DESC`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []MapPoint
	for rows.Next() {
		var p MapPoint
		if err := rows.Scan(&p.Count, &p.Latitude, &p.Longitude, &p.Area.South, &p.Area.West, &p.Area.North, &p.Area.East); err != nil {
			return nil, err
		}
		out = append(out, p)
	}
	return out, rows.Err()
}
