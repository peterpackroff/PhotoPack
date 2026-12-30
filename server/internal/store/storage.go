package store

import (
	"context"
	"database/sql"
)

// UploadedIn is what a user has uploaded to one folder and what is still there.
type UploadedIn struct {
	Root   string
	Bytes  int64
	Videos []string // of Live Photos: their size is not in Bytes
}

// UploadedBytes adds up the photos that a user has uploaded, by folder.
func (s *Store) UploadedBytes(ctx context.Context, userID string) ([]UploadedIn, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT f.root_path, p.size, p.video_path FROM photo_uploader u
JOIN photos p ON p.id = u.photo_id JOIN folders f ON f.id = p.folder_id WHERE u.user_id = ? ORDER BY f.id`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []UploadedIn
	for rows.Next() {
		var root string
		var size int64
		var video sql.NullString
		if err := rows.Scan(&root, &size, &video); err != nil {
			return nil, err
		}
		if len(out) == 0 || out[len(out)-1].Root != root {
			out = append(out, UploadedIn{Root: root})
		}
		last := &out[len(out)-1]
		last.Bytes += size
		if video.String != "" {
			last.Videos = append(last.Videos, video.String)
		}
	}
	return out, rows.Err()
}
