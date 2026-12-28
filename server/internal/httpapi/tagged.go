package httpapi

import (
	"image"
	"net/http"
	"os"
	"path/filepath"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	"github.com/Vandmollevej/PhotoPack/server/internal/facecv"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"github.com/Vandmollevej/PhotoPack/server/internal/people"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
	"github.com/Vandmollevej/PhotoPack/server/internal/thumb"
)

type boxJSON struct {
	X float64 `json:"x"`
	Y float64 `json:"y"`
	W float64 `json:"w"`
	H float64 `json:"h"`
}

type photoTagJSON struct {
	FaceID   string  `json:"face_id"`
	PersonID string  `json:"person_id,omitempty"`
	Name     string  `json:"name,omitempty"`
	Box      boxJSON `json:"box"` // fractions of the upright picture; all zero means the photo as a whole
	Manual   bool    `json:"manual"`
}

func toPhotoTagJSON(t people.Tag) photoTagJSON {
	return photoTagJSON{FaceID: t.FaceID, PersonID: t.PersonID, Name: t.Name, Manual: t.Manual,
		Box: boxJSON{t.Box.X, t.Box.Y, t.Box.W, t.Box.H}}
}

// photoPeople lists who is in a photo.
func (s *Server) photoPeople(w http.ResponseWriter, r *http.Request, u access.User, _ []string) {
	p, _, ok := s.readable(w, r, u)
	if !ok {
		return
	}
	tags, err := s.deps.People.PhotoPeople(r.Context(), p.ID)
	if err != nil {
		peopleError(w, err)
		return
	}
	out := make([]photoTagJSON, len(tags))
	for i, t := range tags {
		out[i] = toPhotoTagJSON(t)
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": out})
}

// addPhotoPerson puts a person on a photo, or on one of the faces in it.
func (s *Server) addPhotoPerson(w http.ResponseWriter, r *http.Request, u access.User, readable []string) {
	var req struct {
		Name   string   `json:"name"`
		FaceID string   `json:"face_id"`
		Box    *boxJSON `json:"box"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	if b := req.Box; b != nil && !(b.X >= 0 && b.Y >= 0 && b.W > 0 && b.H > 0 && b.X+b.W <= 1.001 && b.Y+b.H <= 1.001) {
		writeError(w, http.StatusBadRequest, "box must lie inside the picture")
		return
	}
	p, folder, ok := s.readable(w, r, u)
	if !ok {
		return
	}
	in := people.TagRequest{PhotoID: p.ID, FolderID: p.FolderID, TakenAt: p.TakenAt, Name: req.Name, FaceID: req.FaceID}
	if req.Box != nil {
		in.Box = &people.Box{X: req.Box.X, Y: req.Box.Y, W: req.Box.W, H: req.Box.H}
	}
	tag, err := s.deps.People.TagPerson(r.Context(), readable, u.ID, in)
	if err != nil {
		peopleError(w, err)
		return
	}
	if req.FaceID == "" {
		s.keepCrop(r, p, folder, tag.FaceID, tag.Box)
	}
	writeJSON(w, http.StatusOK, toPhotoTagJSON(tag))
}

// keepCrop makes the small picture of a face, or of a person that was put on by hand. It is best effort: without it
// there is no picture of this one.
func (s *Server) keepCrop(r *http.Request, p store.Photo, folder store.Folder, faceID string, box people.Box) {
	dir := s.deps.People.CropDir()
	if dir == "" {
		return
	}
	f, err := pathsafe.Open(folder.RootPath, p.RelPath)
	if err != nil {
		return
	}
	defer f.Close()
	cfg, _, err := image.DecodeConfig(f)
	if err != nil || cfg.Width < 1 || cfg.Height < 1 || int64(cfg.Width)*int64(cfg.Height) > 120_000_000 {
		return
	}
	defer thumb.Reserve(int64(cfg.Width) * int64(cfg.Height))()
	if _, err := f.Seek(0, 0); err != nil {
		return
	}
	img, _, err := image.Decode(f)
	if err != nil {
		return
	}
	orientation := facecv.Turned(orientationOf(f, p.RelPath), s.turns(r.Context(), []string{p.ID})[p.ID])
	width, height := cfg.Width, cfg.Height
	if orientation >= 5 {
		width, height = height, width
	}
	if box.W == 0 || box.H == 0 {
		box = people.Box{W: 1, H: 1}
	}
	data, err := facecv.CropJPEG(img, orientation, facecv.Face{
		X: float32(box.X * float64(width)), Y: float32(box.Y * float64(height)),
		W: float32(box.W * float64(width)), H: float32(box.H * float64(height)),
	}, 192)
	if err != nil {
		return
	}
	path := people.CropPath(dir, faceID)
	if os.MkdirAll(filepath.Dir(path), 0o750) == nil {
		writeCache(path, data)
	}
}
