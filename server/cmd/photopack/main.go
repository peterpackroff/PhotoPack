// Command photopack is the PhotoPack server that runs as a native Synology package.
package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"log"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"sync"
	"syscall"
	"time"

	"github.com/Vandmollevej/PhotoPack/server/internal/config"
	"github.com/Vandmollevej/PhotoPack/server/internal/dsm"
	"github.com/Vandmollevej/PhotoPack/server/internal/facecv"
	"github.com/Vandmollevej/PhotoPack/server/internal/geo"
	"github.com/Vandmollevej/PhotoPack/server/internal/httpapi"
	"github.com/Vandmollevej/PhotoPack/server/internal/indexer"
	"github.com/Vandmollevej/PhotoPack/server/internal/ipplace"
	"github.com/Vandmollevej/PhotoPack/server/internal/metasync"
	"github.com/Vandmollevej/PhotoPack/server/internal/modelfetch"
	"github.com/Vandmollevej/PhotoPack/server/internal/notify"
	"github.com/Vandmollevej/PhotoPack/server/internal/people"
	"github.com/Vandmollevej/PhotoPack/server/internal/rename"
	"github.com/Vandmollevej/PhotoPack/server/internal/scan"
	"github.com/Vandmollevej/PhotoPack/server/internal/shares"
	"github.com/Vandmollevej/PhotoPack/server/internal/store"
	"github.com/Vandmollevej/PhotoPack/server/internal/version"
)

func main() {
	showVersion := flag.Bool("version", false, "print the version and exit")
	flag.Parse()
	if *showVersion {
		fmt.Println(version.Version)
		return
	}

	cfg, err := config.FromEnv(os.Getenv)
	if err != nil {
		log.Fatalf("config: %v", err)
	}
	if err := os.MkdirAll(cfg.DataDir, 0o750); err != nil {
		log.Fatalf("data folder: %v", err)
	}
	// Before a new build touches the databases, they are copied: what users have made must outlive every update.
	for _, name := range []string{"photopack.sqlite", "faces.sqlite"} {
		if err := store.Backup(filepath.Join(cfg.DataDir, name), version.Version); err != nil {
			log.Fatalf("could not copy %s before starting: %v", name, err)
		}
	}
	st, err := store.Open(filepath.Join(cfg.DataDir, "photopack.sqlite"))
	if err != nil {
		log.Fatalf("index: %v", err)
	}
	defer st.Close()

	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()

	// Every attached folder is read now and again at an interval, in the background.
	scanner := scan.New(ctx, st)
	// The country and the city of every position are made on the NAS, from data inside the program (package geo): a
	// position never leaves it.
	if places, err := geo.Default(); err != nil {
		log.Printf("places: off, because the geography data could not be read: %v", err)
	} else {
		scanner.SetPlaces(places, geo.Version)
	}
	// Bulk renaming waits while a folder is being read, and renames new files after a reading.
	renaming, err := rename.New(ctx, st, scanner)
	if err != nil {
		log.Fatalf("renaming: %v", err)
	}
	// Users are told on their phones and in their browsers of new photos in the folders they have chosen.
	notifications := startNotifications(ctx, cfg, st)
	scanner.SetAfter(func(folderID string, added []store.Photo) {
		notifications.Notifier.Added(folderID, added)
		renaming.AfterScan(folderID, added)
	})
	go scanner.Run(cfg.ScanInterval)

	// Who is calling, and what that person may do, is asked of DSM on this NAS (see docs/OPEN-DECISIONS.md). Without DSM's
	// program for it on this machine nobody can log in, and the API answers 503 instead of ever running open.
	share, err := shares.New(st.DB(), shares.Options{GroupsOf: dsm.OSGroups})
	if err != nil {
		log.Fatalf("sharing: %v", err)
	}
	go purgeShares(ctx, share)
	deps := httpapi.Deps{Store: st, Scanner: scanner, Shares: share, Directory: dsm.Directory{}, Rename: renaming, Notifications: notifications}
	if _, err := os.Stat(cfg.AuthCGI); err == nil {
		deps.Auth = dsm.NewAuthenticator(dsm.CGIRunner{Path: cfg.AuthCGI}, dsm.OSGroups, dsm.Options{AdminGroup: cfg.AdminGroup})
		station := dsm.NewFileStation(cfg.DSMURL, st, dsm.FileStationOptions{OwnShare: "/var/packages/PhotoPack/shares/PhotoPack"})
		station.FollowOwn(ctx, st)
		station.MoveBins()
		deps.Access = shares.WithShareRight(station, share)
		deps.Trash = station
		deps.Private = station
		deps.Mailbox = station
		deps.Accounts = station
		deps.Quotas = station
		deps.OwnShare = station.Share()
		log.Printf("DSM login: on (%s, rights from %s)", cfg.AuthCGI, cfg.DSMURL)
	} else {
		log.Printf("DSM login: off, because %s is not on this machine, so the API stays closed", cfg.AuthCGI)
	}

	// The faces in the photos (People). Faces are biometric data: they are kept in a database of their own in the data
	// folder, and nothing leaves the NAS. It is on unless an administrator has switched it off.
	// The two model files are not in the package (it must stay small): the server fetches them by itself, with a check of
	// their SHA-256.
	if svc, job, models, closeFaces := startFaces(ctx, cfg, st); svc != nil {
		defer closeFaces()
		deps.People, deps.Faces, deps.Models = svc, job, models
	}
	// Where the log-ins of the users came from is looked up in a list that lies here.
	deps.Places = ipplace.New(cfg.DataDir)
	go deps.Places.Keep(ctx)
	api := httpapi.New(cfg, deps)
	// What users give their photos is written into the files, also what was given before this was built.
	if cfg.WriteFiles {
		if writer, err := metasync.New(st, deps.People, log.Printf); err != nil {
			log.Printf("metadata: off: %v", err)
		} else {
			go writer.Run(ctx, time.Minute)
		}
	}
	// The thumbnails of the newest photos are made ahead of time, one photo at a time, in the background.
	var warmed sync.WaitGroup
	warmed.Add(1)
	go func() {
		defer warmed.Done()
		api.WarmThumbnails(ctx)
	}()
	go api.TrimThumbnails(ctx)
	// The recycle bin is emptied for the users who have turned a rule on.
	warmed.Add(1)
	go func() {
		defer warmed.Done()
		api.EmptyRecycleBins(ctx)
	}()
	// The files that a search for duplicates has to compare are read in the background.
	warmed.Add(1)
	go func() {
		defer warmed.Done()
		api.FingerprintDuplicates(ctx)
	}()
	srv := &http.Server{
		Addr:              cfg.Addr,
		Handler:           api.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
	}

	go func() {
		log.Printf("PhotoPack %s listening on %s", version.Version, cfg.Addr)
		if err := srv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Fatalf("server: %v", err)
		}
	}()

	<-ctx.Done()
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if err := srv.Shutdown(shutdownCtx); err != nil {
		log.Printf("shutdown: %v", err)
	}
	scanner.Wait() // the scans have been told to stop; the index is closed after they have
	warmed.Wait()  // and so has the making of thumbnails ahead of time
	renaming.Wait()
}

// purgeShares forgets shares that ended more than 90 days ago.
func purgeShares(ctx context.Context, s *shares.Service) {
	tick := time.NewTicker(6 * time.Hour)
	defer tick.Stop()
	for {
		if err := s.Purge(ctx, time.Now().AddDate(0, 0, -90)); err != nil && ctx.Err() == nil {
			log.Printf("sharing: could not remove old shares: %v", err)
		}
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		}
	}
}

// captureDates says when a photo was surely taken, for the days that people were born and died: the date that a person
// gave it, else the date that the camera wrote in the file or its name. What was read from a file is kept while the
// file stays the same.
func captureDates(st *store.Store) people.CaptureDates {
	type key struct {
		id          string
		size, mtime int64
	}
	var read sync.Map // key -> time.Time, zero when the file does not say
	return func(ctx context.Context, photoID string) (time.Time, bool) {
		if t, ok := st.GivenDate(ctx, photoID); ok {
			return t, true
		}
		p, err := st.PhotoByID(ctx, photoID)
		if err != nil {
			return time.Time{}, false
		}
		k := key{p.ID, p.Size, p.ModTime.Unix()}
		if t, ok := read.Load(k); ok {
			return t.(time.Time), !t.(time.Time).IsZero()
		}
		folder, err := st.Folder(ctx, p.FolderID)
		if err != nil {
			return time.Time{}, false
		}
		t, ok := indexer.CaptureDate(folder.RootPath, p.RelPath, p.Media == "video")
		if !ok {
			t = time.Time{}
		}
		read.Store(k, t)
		return t, ok
	}
}

// startFaces opens the database of faces and starts the background job that reads the photos. The job waits for the two
// models: they are in the models folder of the data folder when they have been fetched before; otherwise they are fetched
// at once, with a check of their SHA-256, unless an administrator has switched face recognition off. It returns nil when the database cannot be opened.
func startFaces(ctx context.Context, cfg config.Config, st *store.Store) (*people.Service, *people.Analyzer, *modelfetch.Manager, func()) {
	db, err := people.Open(filepath.Join(cfg.DataDir, "faces.sqlite"))
	if err != nil {
		log.Printf("faces: off, the database could not be opened: %v", err)
		return nil, nil, nil, nil
	}
	svc := people.NewService(db)
	svc.SetCaptureDates(captureDates(st))
	job := people.NewAnalyzer(svc, st, nil, people.AnalyzerOptions{
		Workers:     cfg.FaceWorkers,
		CropDir:     filepath.Join(cfg.DataDir, "faces"),
		LowPriority: people.LowPriority,
		Logf:        log.Printf,
	})
	modelDir := cfg.ModelDir
	if modelDir == "" {
		modelDir = filepath.Join(cfg.DataDir, "models")
	}
	models := modelfetch.New(ctx, modelDir, facecv.ModelFiles(facecv.ModelSource), modelfetch.Options{
		Logf: log.Printf,
		// Called when both files are here and are the files that were meant (also for files that were here already).
		OnReady: func() error {
			engine, err := facecv.Load(modelDir, facecv.Options{})
			if err != nil {
				return err
			}
			job.SetEngine(engine)
			job.Kick()
			return nil
		},
	})
	// Nobody has to do anything: the models are fetched at once when they are not here (the package does not carry them),
	// and again later when that did not work.
	fetch := func() {
		if models.Status().State == modelfetch.Ready {
			return
		}
		if on, err := svc.Enabled(ctx); err == nil && on {
			models.Start()
		}
	}
	fetch()
	go func() {
		tick := time.NewTicker(time.Hour)
		defer tick.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-tick.C:
				fetch()
			}
		}
	}()
	go func() {
		// The links of before are taken away once, before new photos are read.
		if err := svc.ResetLinksOnce(ctx); err != nil && ctx.Err() == nil {
			log.Printf("faces: the old links could not be taken away: %v", err)
		}
		// The stricter limit of 2027-01-02 is held against what the program placed, once.
		if err := svc.RecheckOnce(ctx); err != nil && ctx.Err() == nil {
			log.Printf("faces: the placed faces could not be checked again: %v", err)
		}
		job.Run(ctx)
	}()
	log.Printf("faces: ready (models: %s)", models.Status().State)
	return svc, job, models, func() { db.Close() }
}

// startNotifications makes what tells users of new photos. Browsers need nothing from outside; iPhones and Android
// phones are told only when the owner has put the keys of Apple and Firebase in the folder "push" of the data folder.
func startNotifications(ctx context.Context, cfg config.Config, st *store.Store) *httpapi.Notifications {
	out := &httpapi.Notifications{}
	senders := map[string]notify.Sender{}
	if web, err := notify.NewWebPush(ctx, st); err != nil {
		log.Printf("notifications: browsers are off: %v", err)
	} else {
		senders["web"], out.WebKey = web, web.Public
	}
	dir := filepath.Join(cfg.DataDir, "push")
	if apns, err := notify.NewAPNs(dir); err != nil {
		log.Printf("notifications: iPhones are off: %v", err)
	} else if apns != nil {
		senders["apns"], out.IPhone = apns, true
	}
	if fcm, err := notify.NewFCM(dir); err != nil {
		log.Printf("notifications: Android phones are off: %v", err)
	} else if fcm != nil {
		senders["fcm"], out.Android = fcm, &fcm.App
	}
	out.Notifier = notify.New(ctx, st, senders)
	go out.Notifier.Run(5 * time.Minute)
	return out
}
