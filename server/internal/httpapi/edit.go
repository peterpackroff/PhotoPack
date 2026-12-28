package httpapi

import (
	"bytes"
	"context"
	"errors"
	"image"
	"image/draw"
	"image/jpeg"
	"image/png"
	"io"
	"log"
	"net/http"
	"os"
	"path"

	"github.com/Vandmollevej/PhotoPack/server/internal/access"
	picedit "github.com/Vandmollevej/PhotoPack/server/internal/edit"
	"github.com/Vandmollevej/PhotoPack/server/internal/exif"
	"github.com/Vandmollevej/PhotoPack/server/internal/facecv"
	"github.com/Vandmollevej/PhotoPack/server/internal/filewrite"
	"github.com/Vandmollevej/PhotoPack/server/internal/indexer"
	"github.com/Vandmollevej/PhotoPack/server/internal/pathsafe"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
	"github.com/Vandmollevej/PhotoPack/server/internal/thumb"
)

const (
	editCopy      = "copy"
	editOverwrite = "overwrite"
	maxEditFile   = 64 << 20
)

var errCannotEdit = errors.New("only JPEG and PNG pictures can be edited")

// orientationOf is the EXIF orientation of an open JPEG file; 1 for anything else.
func orientationOf(f *os.File, rel string) int {
	if ext := extOf(rel); ext == ".jpg" || ext == ".jpeg" {
		if info, err := f.Stat(); err == nil {
			if x, ok := exif.Read(f, info.Size()); ok && x.Orientation >= 1 && x.Orientation <= 8 {
				return x.Orientation
			}
		}
	}
	return 1
}

// editPhoto turns, cuts and colours a picture, and saves it as a new file next to the old one or in its place.
func (s *Server) editPhoto(w http.ResponseWriter, r *http.Request, u access.User) {
	var req struct {
		Mode   string    `json:"mode"`
		Rotate int       `json:"rotate"`
		Flip   bool      `json:"flip"`
		Angle  float64   `json:"angle"`
		Crop   *boxJSON  `json:"crop"`
		Color  []float64 `json:"color"`
	}
	if !decodeJSON(w, r, &req) {
		return
	}
	spec := picedit.Spec{Rotate: req.Rotate, Flip: req.Flip, Angle: req.Angle, Color: req.Color}
	if c := req.Crop; c != nil {
		spec.Crop = &picedit.Crop{X: c.X, Y: c.Y, W: c.W, H: c.H}
	}
	if (req.Mode != editCopy && req.Mode != editOverwrite) || spec.Check() != nil {
		writeError(w, http.StatusBadRequest, "the change is not possible")
		return
	}
	p, folder, ok := s.readable(w, r, u)
	if !ok {
		return
	}
	// A new file takes the right to upload; changing the only copy takes the right to delete too.
	needs := []access.Right{access.Upload}
	if req.Mode == editOverwrite {
		needs = append(needs, access.Delete)
	}
	for _, need := range needs {
		switch err := access.Authorize(r.Context(), s.deps.Access, u, access.FolderID(p.FolderID), need); {
		case err == nil:
		case errors.Is(err, access.ErrForbidden), errors.Is(err, access.ErrNotFound):
			writeError(w, http.StatusForbidden, "you may not change the photos of this folder")
			return
		default:
			writeError(w, http.StatusInternalServerError, "could not check the rights")
			return
		}
	}
	if ext := extOf(p.RelPath); p.Media == "video" || (ext != ".jpg" && ext != ".jpeg" && ext != ".png") {
		writeError(w, http.StatusUnsupportedMediaType, errCannotEdit.Error())
		return
	}

	// A request that is cut off must not leave a new file that the index does not know of.
	ctx := context.WithoutCancel(r.Context())
	turn := s.turns(ctx, []string{p.ID})[p.ID]
	s.moveMu.Lock()
	defer s.moveMu.Unlock()
	rel, err := saveEdit(folder, p, spec, turn, req.Mode)
	switch {
	case errors.Is(err, filewrite.ErrNoAccess):
		writeError(w, http.StatusForbidden, filewrite.ErrNoAccess.Error())
		return
	case errors.Is(err, errCannotEdit):
		writeError(w, http.StatusUnsupportedMediaType, errCannotEdit.Error())
		return
	case err != nil:
		log.Printf("edit: could not save a picture: %v", err)
		writeError(w, http.StatusInternalServerError, "could not save the picture")
		return
	}
	saved, err := s.indexEdit(ctx, folder, p, rel)
	if err != nil {
		// The picture is saved: it is found by the next reading of the folder.
		log.Printf("edit: could not index a picture: %v", err)
		writeJSON(w, http.StatusOK, map[string]any{})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"photo_id": saved})
}

// saveEdit makes the new picture and writes it; it returns the path of the file that has it.
func saveEdit(folder store.Folder, p store.Photo, spec picedit.Spec, turn int, mode string) (string, error) {
	f, err := pathsafe.Open(folder.RootPath, p.RelPath)
	if err != nil {
		return "", err
	}
	defer f.Close()
	cfg, format, err := image.DecodeConfig(f)
	if err != nil || (format != "jpeg" && format != "png") || cfg.Width < 1 || cfg.Height < 1 || int64(cfg.Width)*int64(cfg.Height) > 120_000_000 {
		return "", errCannotEdit
	}
	// Turning and cutting hold two pictures at a time.
	defer thumb.Reserve(2 * int64(cfg.Width) * int64(cfg.Height))()

	render := func(old []byte) ([]byte, error) {
		src, _, err := image.Decode(bytes.NewReader(old))
		if err != nil {
			return nil, errCannotEdit
		}
		orientation := 1
		if x, ok := exif.Read(bytes.NewReader(old), int64(len(old))); ok && format == "jpeg" && x.Orientation >= 1 && x.Orientation <= 8 {
			orientation = x.Orientation
		}
		upright := image.NewRGBA(image.Rect(0, 0, src.Bounds().Dx(), src.Bounds().Dy()))
		draw.Draw(upright, upright.Bounds(), src, src.Bounds().Min, draw.Src)
		upright = thumb.Orient(upright, facecv.Turned(orientation, turn))
		out := picedit.Apply(upright, spec, thumb.Orient)
		var buf bytes.Buffer
		if format == "png" {
			err = png.Encode(&buf, out)
			return buf.Bytes(), err
		}
		if err := jpeg.Encode(&buf, out, &jpeg.Options{Quality: 92}); err != nil {
			return nil, err
		}
		return exif.CarryOver(old, buf.Bytes()), nil
	}

	if _, err := f.Seek(0, io.SeekStart); err != nil {
		return "", err
	}
	if mode == editOverwrite {
		return p.RelPath, filewrite.Replace(folder.RootPath, p.RelPath, render)
	}
	old, err := io.ReadAll(io.LimitReader(f, maxEditFile+1))
	if err != nil {
		return "", err
	}
	if len(old) > maxEditFile {
		return "", filewrite.ErrTooBig
	}
	fresh, err := render(old)
	if err != nil {
		return "", err
	}
	return filewrite.NewBeside(folder.RootPath, p.RelPath, fresh, p.ModTime)
}

// indexEdit puts the new picture in the index, with the date and place of the old one.
func (s *Server) indexEdit(ctx context.Context, folder store.Folder, p store.Photo, rel string) (string, error) {
	items, err := indexer.Files(folder.ID, folder.RootPath, []string{rel})
	if err != nil {
		return "", err
	}
	for _, c := range items {
		if path.Clean(c.RelPath) != path.Clean(rel) {
			continue
		}
		replaced := rel == p.RelPath
		if replaced {
			c.ID, c.VideoPath, c.Media = p.ID, p.VideoPath, p.Media
		} else if other, err := s.deps.Store.PhotoByID(ctx, c.ID); err == nil && other.RelPath != c.RelPath {
			// A photo that has been renamed keeps the id of its old name: the new picture must not take it over.
			c.ID = indexer.ID(folder.ID, c.RelPath+"\x00"+p.ID)
		}
		if err := s.deps.Store.SavePhotos(ctx, []store.Photo{c}); err != nil {
			return "", err
		}
		if !replaced {
			if err := s.deps.Store.CopyPhotoState(ctx, p.ID, c.ID); err != nil {
				return "", err
			}
		}
		if err := s.deps.Store.SetTakenAt(ctx, c.ID, p.TakenAt); err != nil {
			return "", err
		}
		if err := s.deps.Store.SetEdited(ctx, c.ID); err != nil {
			return "", err
		}
		if replaced && s.deps.People != nil {
			if err := s.deps.People.Edited(ctx, c.ID); err != nil {
				return "", err
			}
			if s.deps.Faces != nil {
				s.deps.Faces.Kick()
			}
		}
		return c.ID, nil
	}
	return "", errors.New("the new file was not found")
}
