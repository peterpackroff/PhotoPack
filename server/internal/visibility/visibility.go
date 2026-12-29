// Package visibility carries, with a request, the sub-folders of attached folders that the caller may not see. Every
// query of the index that answers a caller adds Clause, so that what lies in such a sub-folder does not exist for them.
package visibility

import (
	"context"
	"encoding/json"
	"strings"
)

// Hidden is, by folder id, the sub-folders that may not be seen: slash-separated, relative to the attached folder.
type Hidden map[string][]string

type key struct{}

// With puts the hidden sub-folders in the context.
func With(ctx context.Context, h Hidden) context.Context { return context.WithValue(ctx, key{}, h) }

// From returns the hidden sub-folders of the context, or nil.
func From(ctx context.Context) Hidden {
	h, _ := ctx.Value(key{}).(Hidden)
	return h
}

type onlyKey struct{}

// Only narrows the queries of the context to these photos; an empty list leaves none.
func Only(ctx context.Context, photoIDs []string) context.Context {
	list, _ := json.Marshal(append([]string{}, photoIDs...))
	return context.WithValue(ctx, onlyKey{}, string(list))
}

// DirSQL is the SQL expression of the folder that an item lies in, with a "/" after it ("" at the top).
const DirSQL = `rtrim(rel_path, replace(rel_path, '/', ''))`

// Clause is an SQL condition (starting with " AND ") on the column that holds a photo id, and its arguments. It is empty
// when nothing is hidden. Only the files that lie directly in a hidden folder are excluded: each folder has its own
// rights in DSM, so each one that may not be seen is in the list.
func Clause(ctx context.Context, idColumn string) (string, []any) {
	h := From(ctx)
	var parts []string
	var args []any
	for folder, dirs := range h {
		if len(dirs) == 0 {
			continue
		}
		parts = append(parts, `(folder_id = ? AND `+DirSQL+` IN (`+strings.TrimSuffix(strings.Repeat("?,", len(dirs)), ",")+`))`)
		args = append(args, folder)
		for _, d := range dirs {
			args = append(args, d+"/")
		}
	}
	clause := ""
	if len(parts) > 0 {
		clause = ` AND ` + idColumn + ` NOT IN (SELECT id FROM photos WHERE ` + strings.Join(parts, " OR ") + `)`
	}
	if only, ok := ctx.Value(onlyKey{}).(string); ok {
		clause += ` AND ` + idColumn + ` IN (SELECT value FROM json_each(?))`
		args = append(args, only)
	}
	return clause, args
}
