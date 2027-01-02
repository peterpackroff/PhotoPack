# Status

What exists, what is checked, and what is next. Updated 2026-12-26. The server package has been installed and tried on a real NAS (DSM 7.4, home network only, 2026-12-26), see `NAS-TEST-PLAN.md`. The app has been on a real iPhone only as far as the login (TestFlight build 3 on 2026-12-26: the login worked against DSM).

## Server (`server/`, `spk/`)

| Milestone | State |
|-----------|-------|
| Skeleton, `.spk` build and CI | Done. CI builds `PhotoPack-<version>.spk` on every change |
| API contract `docs/api/openapi.yaml` | Done as a draft, validated |
| Safe file opening (`pathsafe`) | Done, with symlink and `..` tests |
| Access rules (`access`) | Done: the four rights, test fake and a permission matrix for a private folder |
| Photo and Live Photo grouping (`media`) | Done |
| Index in SQLite (`store`) and folder scanner with EXIF dates (`indexer`) | Done, with tests |
| Folder and photo listing (`/api/v1/folders`, `/api/v1/photos`) with permission filtering | Done and tested against the private folder case, also with the DSM login and rights code below |
| EXIF reader (`exif`: date and orientation) and thumbnails (`thumb`: upright, square or original shape, JPEG, PNG, GIF, WebP, TIFF) | Done, with tests |
| `GET /api/v1/photos/{id}/thumbnail`, `/original` (with ranges) and `/live`, checked against the same rights, with kept thumbnails | Done and tested, including a guest asking for the private folder |
| HEIC, RAW and video thumbnails | From the thumbnails DSM has made (`@eaDir`). Without them HEIC is decoded by the server itself; RAW and video have none (that needs ffmpeg). Not tried on the real NAS |
| Attach a folder through the API (administrators only), choose a folder, and read the folders in the background (when attached, on request and every 15 minutes, with unchanged files skipped) | Done, with tests, including that an administrator sees no photos without a grant from DSM |
| How the reading of each folder went (`GET /api/v1/admin/scans`, administrators only), and a folder that PhotoPack may not read is refused with what to do in DSM | Done, with tests. Tried on the real NAS: the first reading of 54,431 photos and videos took about 33 minutes (spinning disks), and nothing showed in the list until it was done. Later readings took 11 to 14 seconds and read no file again |
| Writing a place into the photo files (JPEG only): `POST /api/v1/geotags` with a position and `write_files`, `GET /api/v1/cities` to find a city by name. Only the EXIF segment of the file changes, the file is replaced only after the new one is written and checked, and the undo gives the file back what it had | Done and tested with files made for the tests, in folders that may and may not be written. Not tried on the real NAS: the package user has read access only, so it must be given write access in DSM first. HEIC files are not written |
| Where the photos were taken: the position (GPS) is read from JPEG, HEIC and TIFF files, the country and the city are made from it on the NAS (borders and cities inside the package, nothing is sent out), `GET /api/v1/places` counts the photos by country and place, and `GET /api/v1/photos` takes `country`, `place` and `no_place` and says where each photo is | Done and tested: made-up data, and well-known places against the real data. Not tried on the real NAS: the first reading after the update reads every file again (the version of the index went up). Videos are not read for a position yet |
| Upload from the phone (`PUT /folders/{id}/files`, check of taken names) and deletion to the recycle bin of the shared folder (`POST /photos/delete`) | Built and tested. Not tried on the real NAS: the package user needs write access to the folder, and the recycle bin must be on |
| DSM login check (`authenticate.cgi` with the session of the app), `/api/v1/me`, and the rights from DSM (File Station asked with the user's own session), failing closed | Done and tested against made-up answers from DSM, including the private folder, a DSM that is down and an administrator without a grant. Tried on the real NAS (DSM 7.4, home network, the owner's session): `/me` and the rights check work. Other users, a hidden folder and the failure cases were not tried, see `NAS-TEST-PLAN.md` |
| HTTPS through DSM's own web server (`/photopack/` handed to the server, which now listens only on the NAS itself) | Works on the real NAS, on DSM's HTTPS and HTTP ports, with DSM's own certificate. Open from everywhere since 2026-12-30; not yet tried from outside |
| A reading saves what it finds as it goes, and says how far it has come (`reading: true` on a folder until its first reading is done) | Done, with tests, so photos can be listed while a big folder is read for the first time. Not tried on the NAS: the owner's index is already whole |
| Next for the server | Thumbnails take about a second each the first time (12 MP JPEG), so they should be made ahead of time. The first reading itself could read several files at a time |
| Sharing: links with lifetime, password, one-time download and a page with downloads; shares with users of the same group; the Share right | Built and tested against fakes. Not tried on a real NAS. Links are no longer limited to the home network (2026-12-30), not yet tried from outside |
| People and Face training, the server (R47) | Built and tested with made-up faces (CI also checks the two real models against ONNX Runtime; the package does not carry them, so it stays under 10 MB: the server fetches them, with a checked SHA-256, by itself, tested against a made-up download server). A pure Go runner for the two face models (`internal/onnx`), the face pipeline (`internal/facecv`, compared with OpenCV on public domain portraits on the developer's machine), people, answers and learning (`internal/people`), and the API (`/people`, `/faces`, `/admin/people`). On from the start. Not tried on the NAS: neither the download of the models from GitHub nor the speed of the first pass over a big library are known, see `PEOPLE-AND-FACE-TRAINING-ANALYSIS-AND-DESIGN.md` |
| Recycle bin, Public folder | Not started |

| Batch rename (R54): a window on the NAS at `/photopack/rename` with name fields, find and replace (also regular expressions), preview, new files only or all files, log, undo and its own permission. Only names change: content, metadata and file times stay. Videos and PNG files now get the date they were taken | Built and tested against made-up files. Not tried on a real NAS. Needs write access for the user PhotoPack to the shared folder. The first reading after the update reads every file again |
| Tags for administrators and users with "Manage tags": a window on the NAS at `/photopack/tags` to see the photos of a tag and to merge, rename and delete tags. Written into the files (JPEG, HEIC, PNG), with log and undo | Built and tested against made-up files. Not tried on a real NAS. A written file may get another owner and other access rights |
| Who may do what in PhotoPack: the window in DSM at `/photopack/permissions` with rights for users, groups, single members and guests, the mail server, test mails, and a log of every change with undo for renaming and tags. A shared album is seen only by the members of its group and by those a member has invited (the plus of the album, app and web), not by other administrators | Built and tested with made-up answers from DSM |

## Mobile app (`app/`)

| Milestone | State |
|-----------|-------|
| Gradle project, Android app, XcodeGen project, CI for both | Done. CI builds the Android debug app, the iPhone simulator app and an unsigned iPhone archive, and checks the archive (iPhone only, texts included, icon, the 120 Hz key, export compliance). Never run on a phone, see `DEVICE-TEST-PLAN.md` |
| Shell: three round footer buttons, camera button and burger button, all with Material Symbols icons; the burger menu (a box in the middle with six icon buttons, closing on a touch outside) and the five empty screens it opens | Done as placeholders, see `DESIGN.md`. Five of the six menu items open screens that are still empty (only Log out does something) |
| Theme with the four Mailpack colours | Done, with a test |
| View modes, selection and timeline logic | Done, with tests, used by the photo overview |
| Photo overview with the four views and marking | Done, compiles in CI, not run on a phone. It shows the photos and thumbnails from the server |
| Full screen view, footer editing, setup guide | Next |
| TestFlight workflow (manual) | First upload done on 2026-12-25 (0.1.0, build 2), processed and ready in App Store Connect. Archives without signing, signs ad hoc, and gets its real signature when the archive is exported (no registered iPhone needed). It checks Xcode, the secrets and the app record first, and a second job waits until Apple has processed the build. CI builds and checks the same archive on pull requests. See `TESTFLIGHT.md` |
| Login with a QuickConnect ID or an address, a DSM user name and password, and the code of two-step verification | Built and tested against fakes (made-up DSM and QuickConnect answers). Not tried against a real DSM or on a phone |
| The PhotoPack API in the app: reads who is logged in, the folders and the photos (in pages, shown as they arrive) and the thumbnails (a few at a time, kept up to a size limit), says plainly when the server cannot be reached, and logs in again by itself when DSM has ended the login | Built and tested against fakes (made-up server answers). Not tried against a real server or on a phone |
| Geotags (the burger menu): the list of countries with the number of photos, the photos of a country, a city or no place in a period (a date range picker in the filter, with a cross that takes the days away), marking, and giving photos a place (a city found by its name, or a country), taking it away or resetting it, with undo. A city can be written into the JPEG files of the photos too (the box is on to begin with), and the undo gives the files back what they had | Built and tested against made-up server answers. Not tried on a phone or a NAS. The map of where the photos were taken (the button "Map") is built, drawn by the app in its four colours, with the photos of a pin a tap away. HEIC files are not written, and adding the photos of a place to a folder waits for the album decisions |
| People and Face training screens (R47) | Built and tested against made-up server answers (the download of the face models as a line "n of 39 MB downloaded" and "Try again", the API client, the lists, the questions and the answers, the loader of face pictures). Not tried on a phone or against a real server: what the screens look like is a placeholder, see `DESIGN.md` |
| Upload and sync, removal from the phone, setup at the first login, and the choices under Settings | Built, compiles in CI. Not tried on a phone or against a real NAS |
| HEIC uploaded as JPG (off until chosen, app and web) and a choice of how the date in a file name is written (2026,12,27 by default, 2026-12-27, Danish, American) | Built; tests and the iPhone Kotlin compile run locally in Docker. Not tried on a phone or a NAS |

## Not started

Bulk renaming with log and rollback, writing a place into HEIC files, adding the photos of a place to a folder, widgets, faces in HEIC photos (they cannot be decoded yet). The full list of requirements is kept by the owner; the decisions made without asking are in `OPEN-DECISIONS.md`.

## Security review fixes (2026-12-27)

The 16 findings of the static review are addressed. What changes in behaviour:

- A sub-folder or file that DSM denies a user is not listed, shown or shared (rights are asked per path).
- A link or share shows the sub-folders its owner was last confirmed to read: a new sub-folder appears after the owner has opened the app. Shares made before this change show nothing until then. A link still lasts as chosen (once, or a period).
- A request that only reads may use a right that DSM confirmed up to 10 minutes ago, while DSM is asked again (2027-01-02).
- The app and the web keep the list of photos and read again only the months that have changed (`/photos/months`).
- The server makes the thumbnails of every photo ahead of time and keeps them all (2027-01-02). `PHOTOPACK_THUMBS_AHEAD` and `PHOTOPACK_THUMB_CACHE_MB` can limit it.
- A folder that is empty on two readings in a row, and is still the folder that was attached, is removed from the index.
- Not verified on a real NAS: per-path answers from File Station, and the split TestFlight workflow (it has not been run).
