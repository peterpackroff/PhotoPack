package store

import (
	"context"
	"database/sql"
	"strings"

	"github.com/Vandmollevej/PhotoPack/server/internal/visibility"
)

// keptKeywords in Photo.Keywords says that the file was not read this time: its tags stay as they are in the index.
const keptKeywords = "\x00"

// KeepKeywords marks an item whose file was not read again.
func (p *Photo) KeepKeywords() { p.Keywords = keptKeywords }

// Tags of the photos, as their files have them.
const tagSchema = `
CREATE TABLE IF NOT EXISTS photo_tags(
  photo_id TEXT NOT NULL REFERENCES photos(id) ON DELETE CASCADE,
  tag TEXT NOT NULL COLLATE NOCASE,
  PRIMARY KEY(photo_id, tag)
);
CREATE INDEX IF NOT EXISTS photo_tags_tag ON photo_tags(tag);
-- The icon of a tag, one for everybody, as the tags themselves are. The tag is kept in lower case.
CREATE TABLE IF NOT EXISTS tag_icons(tag TEXT PRIMARY KEY, icon TEXT NOT NULL);
-- The main category of a tag (places, holidays, events or persons), by the tag in lower case.
CREATE TABLE IF NOT EXISTS tag_category(tag TEXT PRIMARY KEY, category TEXT NOT NULL);
-- When a tag was made in PhotoPack, by the tag in lower case. It is only used to sort by.
CREATE TABLE IF NOT EXISTS tag_created(tag TEXT PRIMARY KEY, created_at INTEGER NOT NULL);
-- A tag made on the page of all tags, before any photo has it: the tag in lower case, and its name as it was written.
CREATE TABLE IF NOT EXISTS tag_made(tag TEXT PRIMARY KEY, name TEXT NOT NULL);
-- Where a tag of the category Places is: a circle on the map, by the tag in lower case.
CREATE TABLE IF NOT EXISTS tag_place(tag TEXT PRIMARY KEY, lat REAL NOT NULL, lon REAL NOT NULL, radius REAL NOT NULL, address TEXT NOT NULL DEFAULT '');
`

// migrateTags makes the table of tags and adds the column that says that a file has been read for them. The scanner
// reads every file once again after that.
func migrateTags(db *sql.DB) error {
	if _, err := db.Exec(tagSchema); err != nil {
		return err
	}
	var n int
	if err := db.QueryRow(`SELECT COUNT(*) FROM pragma_table_info('photos') WHERE name = 'tagged'`).Scan(&n); err != nil {
		return err
	}
	if n > 0 {
		return nil
	}
	_, err := db.Exec(`ALTER TABLE photos ADD COLUMN tagged INTEGER NOT NULL DEFAULT 0`)
	return err
}

func setTags(ctx context.Context, tx *sql.Tx, photoID string, tags []string) error {
	if _, err := tx.ExecContext(ctx, `DELETE FROM photo_tags WHERE photo_id = ?`, photoID); err != nil {
		return err
	}
	for _, t := range tags {
		if t == "" {
			continue
		}
		if _, err := tx.ExecContext(ctx, `INSERT OR IGNORE INTO photo_tags(photo_id, tag) VALUES(?, ?)`, photoID, t); err != nil {
			return err
		}
	}
	return nil
}

// TagCount is a tag and how many photos have it.
type TagCount struct {
	Name  string
	Count int
	// First is when the oldest of the photos was taken.
	First int64
}

func marks(n int) string { return strings.TrimSuffix(strings.Repeat("?,", n), ",") }

// Tags lists the tags of the photos in the folders, by name.
func (s *Store) Tags(ctx context.Context, folderIDs []string) ([]TagCount, error) {
	if len(folderIDs) == 0 {
		return nil, nil
	}
	args := make([]any, 0, len(folderIDs))
	for _, id := range folderIDs {
		args = append(args, id)
	}
	hidden, hiddenArgs := visibility.Clause(ctx, "photos.id")
	args = append(args, hiddenArgs...)
	rows, err := s.db.QueryContext(ctx, `SELECT photo_tags.tag, COUNT(*), MIN(photos.taken_at) FROM photo_tags JOIN photos ON photos.id = photo_tags.photo_id
WHERE photos.folder_id IN (`+marks(len(folderIDs))+`)`+hidden+` GROUP BY photo_tags.tag ORDER BY photo_tags.tag`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []TagCount
	for rows.Next() {
		var t TagCount
		if err := rows.Scan(&t.Name, &t.Count, &t.First); err != nil {
			return nil, err
		}
		out = append(out, t)
	}
	return out, rows.Err()
}

// TagsOf returns the tags of the named photos.
func (s *Store) TagsOf(ctx context.Context, ids []string) (map[string][]string, error) {
	out := map[string][]string{}
	for start := 0; start < len(ids); start += 500 {
		part := ids[start:min(start+500, len(ids))]
		args := make([]any, len(part))
		for i, id := range part {
			args[i] = id
		}
		rows, err := s.db.QueryContext(ctx, `SELECT photo_id, tag FROM photo_tags WHERE photo_id IN (`+marks(len(part))+`) ORDER BY tag`, args...)
		if err != nil {
			return nil, err
		}
		for rows.Next() {
			var id, tag string
			if err := rows.Scan(&id, &tag); err != nil {
				rows.Close()
				return nil, err
			}
			out[id] = append(out[id], tag)
		}
		if err := rows.Err(); err != nil {
			rows.Close()
			return nil, err
		}
		rows.Close()
	}
	return out, nil
}

// Tagged returns the photos of the folders that have one of the tags.
func (s *Store) Tagged(ctx context.Context, folderIDs, tags []string) ([]string, error) {
	if len(folderIDs) == 0 || len(tags) == 0 {
		return nil, nil
	}
	args := make([]any, 0, len(folderIDs)+len(tags))
	for _, id := range folderIDs {
		args = append(args, id)
	}
	for _, t := range tags {
		args = append(args, t)
	}
	hidden, hiddenArgs := visibility.Clause(ctx, "photos.id")
	args = append(args, hiddenArgs...)
	rows, err := s.db.QueryContext(ctx, `SELECT DISTINCT photos.id FROM photo_tags JOIN photos ON photos.id = photo_tags.photo_id
WHERE photos.folder_id IN (`+marks(len(folderIDs))+`) AND photo_tags.tag IN (`+marks(len(tags))+`)`+hidden+` ORDER BY photos.id`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			return nil, err
		}
		out = append(out, id)
	}
	return out, rows.Err()
}

// TagCategories returns the category of every tag that has one, by the tag in lower case.
func (s *Store) TagCategories(ctx context.Context) (map[string]string, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT tag, category FROM tag_category`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]string{}
	for rows.Next() {
		var tag, category string
		if err := rows.Scan(&tag, &category); err != nil {
			return nil, err
		}
		out[tag] = category
	}
	return out, rows.Err()
}

// SetTagCategory gives a tag its category; an empty one takes it away.
func (s *Store) SetTagCategory(ctx context.Context, tag, category string) error {
	if category == "" {
		_, err := s.db.ExecContext(ctx, `DELETE FROM tag_category WHERE tag = ?`, strings.ToLower(tag))
		return err
	}
	_, err := s.db.ExecContext(ctx, `INSERT OR REPLACE INTO tag_category(tag, category) VALUES(?, ?)`, strings.ToLower(tag), category)
	return err
}

// TagsCreated returns when the tags made in PhotoPack were made, by the tag in lower case.
func (s *Store) TagsCreated(ctx context.Context) (map[string]int64, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT tag, created_at FROM tag_created`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]int64{}
	for rows.Next() {
		var tag string
		var at int64
		if err := rows.Scan(&tag, &at); err != nil {
			return nil, err
		}
		out[tag] = at
	}
	return out, rows.Err()
}

// SetTagCreated keeps when a tag was made; the first time stays.
func (s *Store) SetTagCreated(ctx context.Context, tag string, at int64) error {
	_, err := s.db.ExecContext(ctx, `INSERT OR IGNORE INTO tag_created(tag, created_at) VALUES(?, ?)`, strings.ToLower(tag), at)
	return err
}

// TagIcons returns the icon of every tag that has one, by the tag in lower case.
func (s *Store) TagIcons(ctx context.Context) (map[string]string, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT tag, icon FROM tag_icons`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]string{}
	for rows.Next() {
		var tag, icon string
		if err := rows.Scan(&tag, &icon); err != nil {
			return nil, err
		}
		out[tag] = icon
	}
	return out, rows.Err()
}

// SetTagIcon gives a tag its icon; an empty icon takes it away.
func (s *Store) SetTagIcon(ctx context.Context, tag, icon string) error {
	if icon == "" {
		_, err := s.db.ExecContext(ctx, `DELETE FROM tag_icons WHERE tag = ?`, strings.ToLower(tag))
		return err
	}
	_, err := s.db.ExecContext(ctx, `INSERT OR REPLACE INTO tag_icons(tag, icon) VALUES(?, ?)`, strings.ToLower(tag), icon)
	return err
}

// CaptionsOf returns the captions of the named photos that have one.
func (s *Store) CaptionsOf(ctx context.Context, ids []string) (map[string]string, error) {
	out := map[string]string{}
	for start := 0; start < len(ids); start += 500 {
		part := ids[start:min(start+500, len(ids))]
		args := make([]any, len(part))
		for i, id := range part {
			args[i] = id
		}
		rows, err := s.db.QueryContext(ctx, `SELECT photo_id, caption FROM photo_caption WHERE photo_id IN (`+marks(len(part))+`)`, args...)
		if err != nil {
			return nil, err
		}
		for rows.Next() {
			var id, caption string
			if err := rows.Scan(&id, &caption); err != nil {
				rows.Close()
				return nil, err
			}
			out[id] = caption
		}
		if err := rows.Err(); err != nil {
			rows.Close()
			return nil, err
		}
		rows.Close()
	}
	return out, nil
}

// SetCaption writes the caption of a photo; an empty one takes it away.
func (s *Store) SetCaption(ctx context.Context, id, caption string) error {
	if caption == "" {
		_, err := s.db.ExecContext(ctx, `DELETE FROM photo_caption WHERE photo_id = ?`, id)
		return err
	}
	_, err := s.db.ExecContext(ctx, `INSERT OR REPLACE INTO photo_caption(photo_id, caption) VALUES(?, ?)`, id, caption)
	return err
}
