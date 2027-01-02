# Design sources

Nothing in PhotoPack is invented. Every colour, size and shape comes from one of these sources, or is marked as a placeholder.

## Colours (only these four, light theme only)

| Name | Value | Source |
|------|-------|--------|
| Cream | `#F9F2E6` | Mailpack theme (measured in the Mailpack logo) |
| Royal blue | `#0255C9` | Mailpack theme |
| Brown | `#62200C` | Mailpack theme |
| Edge | `#E0D0C0` | Mailpack theme |

Checked on 2026-12-25 against the Mailpack logo itself (1254 x 1254 pixels, measured on the solid pixels): cream (`#F9F2E6`) and royal blue (`#0255C9`) occur in it exactly, brown (`#62200C`) occurs exactly in a few hundred pixels (the text on the leather band), and the edge colour is within 4.5 (of 441) of a common logo colour. The logo is a shaded picture with more than 100,000 colours, so the four values are the base colours of its parts, not the only colours in it.

## Logo

The logo is the owner's own picture, `assets/logo/photopack-logo.png` (1254 x 1254, transparent background), used unchanged and only scaled:

- The owner wants transparency where the platform allows it. The iPhone dark appearance (`AppIcon-dark.png`) scales the original artwork across the whole 1024 px icon with its alpha intact and no added canvas. The default appearance has to be opaque (Apple refuses an alpha channel there), so it stays flattened on cream (`#F9F2E6`), centred, at 76 % of the icon. No shadow and no effect.
- Android: the adaptive icon keeps the logo inside the 66 dp safe circle of the 108 dp canvas on a transparent background; the legacy launcher PNGs scale the original artwork across their whole canvases with its alpha intact, without an added border.
- Synology package: `PACKAGE_ICON.PNG` (72 px) and `PACKAGE_ICON_256.PNG` (256 px), transparent.
- Login screen: at the top, 96 dp wide (the width of a footer button, the smallest existing size where the lettering can be read).
- Web: `server/web/static/` holds `logo.png`, `favicon.ico` and `apple-touch-icon.png` for the pages the server will serve. The 180 px Apple touch icon scales the original artwork across its whole canvas, with its alpha intact and no added border.
- `scripts/ci/test_icons.py` checks sizes, the missing alpha channel and the cream corner of the iPhone icon.

## Placeholders (to be replaced when the owner decides)

- Icons in the apps: Material Symbols on both platforms (the owner's choice, 2026-12-26), outlined, weight 400, not filled, 24 px. Each is embedded as a vector path in `ui/Symbols.kt`, so nothing is fetched at run time. Which symbol stands for which function is a placeholder choice. Material Symbols are made by Google and licensed under the Apache License 2.0 (<https://github.com/google/material-design-icons>).

## Mobile app placeholders (sizes and shapes were not specified)

The first version of the shell uses simple placeholders. Replace them when the owner decides.

- Footer buttons (Photos, Albums, Delte) and the burger button: round buttons, all 64 dp like the camera button (the owner's choice, 2026-12-27), with only an icon in the middle (Material Symbols, 28 dp) and nothing written on them. 12 dp apart, 16 dp from the screen edge, the burger button on top. Selected: blue with a cream icon. Not selected: cream with an edge-coloured ring and a brown icon. The name of each is only for screen readers (VoiceOver, TalkBack). Icons: `menu` (burger), `photo_library` (Photos), `photo_album` (Albums), `group` (Delte).
- The background of the other round buttons is 25 % see-through; their icons are not (the owner's choice, 2026-12-28).
- Camera button: a round 64 dp button, not see-through, cream with the edge ring, with the blue Material Symbols `photo_camera` (28 dp, the size of the ring it replaces), at the bottom right.
- Burger menu: a box in the middle of the screen, inside the safe area (clear of the status bar and the home indicator), cream with a 1 dp edge-coloured border and square corners, 24 dp padding. It holds the six items as round 64 dp icon buttons (ring, brown 28 dp icon, the size of the camera button) with the name in plain brown text below each, in cells 96 dp wide, 12 dp apart, two in each of three rows: Sharing (`share`), Shared items (`folder_shared`), Geotags (`location_on`), People (`person`), Face training (`face`) and Log out (`logout`). A touch anywhere outside the box, the footer included, closes it, and so does choosing an item. Nothing is dimmed behind it, because no colour or transparency for that has been given. Settings has no place in the box until it exists.
- Screens opened from the burger menu (Sharing, Shared items, Geotags, People, Face training): empty until each is built. Each covers the whole app and shows only a back button and its title, side by side at the top, inside the safe area (clear of the status bar and the home indicator), on cream. The back button is a round 64 dp button like the burger button: an edge-coloured ring with the brown Material Symbols arrow. The title is plain brown text, 20 sp, normal weight, the same on every page and large box, also the title of an album (the owner, 2026-12-29; app only, the web is decided separately). No bar colour, line or shadow.
- App identifier `io.github.vandmollevej.photopack` is a placeholder (see `OPEN-DECISIONS.md`).

## Photo overview placeholders

- Each photo keeps its real shape but draws nothing (the cream ground shows) until its thumbnail has come from the server, and stays blank when the server has none (a video, a format it cannot read); while marking, a blank one is framed in the edge colour (the owner's choice, 2026-12-27). The thumbnail fills the frame (cropped to fit). A marked photo gets a 3 dp blue border.
- The app opens in the Filled view: squares that follow each other with no dates and no gaps (the owner's choice, 2026-12-28; icon `apps`). Only the Squares view has sections; the other views show the photos one after the other. Sections are one per day, with the date at the right as brown text in the platform's normal text size (`bodyLarge`; the title of an open album is `titleLarge`). A short brown line (44 x 2 dp) under the last photo marks the bottom (the owner's choice, 2026-12-27). Three columns, 4 dp between the frames; one column in the detail view.
- The rows fill from the right, and the dates stand at the right, away from the buttons at the left (the owner's choice, 2026-12-27).
- The view button at the top right is a pill with the name of the current view (Filled, Squares, Actual size, Adapted, Detail). No icon design exists yet.
- The plus above the footer buttons is a bare blue "+" without background, as wide and high as a footer button. It has no action yet.
- Holding a finger on a photo marks it. A tap marks or unmarks once something is marked.

## Login screen placeholders

- Fields in this order: the server (a QuickConnect ID or an address), the DSM user name, the password. A fourth field for the code appears only when DSM asks for it. One button below logs in.
- Plain text fields and one button of the platform, in the four colours. The logo stands at the top, centred, above the first field (see Logo). No other picture or element until the owner decides.
- Under the fields, the box "Remember me on this device" (ticked to begin with) is the platform's own checkbox (Material), with the label in the same brown text as the other lines. Ticked it is blue with a cream tick; not ticked it has the edge-coloured frame that an unselected footer button has. It has no colour, size or shape of its own, and it looks the same when it is disabled while the app connects, as the fields do.
- Messages are one plain sentence per case, with no error numbers (a wrong password, a blocked address, a code that is required or wrong, two-step verification that DSM demands but the user has not set up, a server that cannot be found).
- Help (the owner, 2027-01-02; app and web): at the top right of the menu box, on the line of the cross, the Material Symbols question mark (16 dp) and the word "Help" in brown, as large as the heading "Face recognition" but not heavy, no frame. It opens a page with one dropdown of Settings for each subject; the texts are `composeResources/files/help.json`, copied to `webapp/help.json` (a test holds the two equal). A new or changed function is written into Help too.
- Log out is the last of the six round icon buttons in the burger menu box (the `logout` symbol), as a placeholder until Settings exists.
- The login uses the platform's standard text fields with the four colours (a blue frame when a field is in use, the edge colour otherwise, brown text) and one pill-shaped button like the footer buttons. Messages are brown text and nothing else: there is no red.

## Photos from the server placeholders

- While a list is fetched (photos, albums, places, people, faces, the recycle bin, search) there is no load bar: empty fields stand where the content comes, with the same gradient over them as over a picture, and the content takes their place as it arrives (the owner, 2026-12-29). People shows each page of the list as it comes. On the web the fields only show when the answer is not here within 150 ms.
- While a save is on its way every Save button (app and web) says "Saving..." in brown in a 1 dp blue frame on cream and fills with blue from the left, the text cream on the blue. The fill moves evenly to 95 % over the time that this kind of save has taken before on the device (1.7 s the first time), then slower and slower towards 99 %, so it never stands still; the button cannot be pressed again (the owner, 2026-12-29).
- When something goes wrong (the server cannot be reached, PhotoPack is not installed or not running on the NAS, the web server of DSM turns the phone away, the package and the app are of different versions, DSM could not check the login), the Photos tab says what in one plain brown sentence in the middle, and has the pill button "Try again" below it. The sentence is never empty and never looks like a library without photos, and it holds no number or technical word. The same sentence and button are shown while PhotoPack is still reading a folder for the first time (the server says `reading` on the folder): in the middle when no photo has come yet, and above the photos that have, as for any failure after photos.
- When the failure comes after photos have already arrived, they stay, and the same sentence and button are shown above them, to the left of the view button.
- The buttons use the pill of the footer buttons (blue, cream text), as the login button does. Nothing new in colour, size or shape.

## Page of a link placeholders

- The four colours only, the system font, three columns with 4 px between (as the photo overview), pill buttons 44 px high (as the footer buttons), at most 1000 px wide (the large thumbnail). No logo, icons or scripts.
- "Download all" is a banner at the top: the pill button across the whole width, on cream, staying in sight while the page scrolls. It is not there when the link does not allow download. In the app, "Allow download" (on to begin with) is the same check box as "One-time download", above it; the one-time box is only offered when download is allowed.

## Geotags screen placeholders (requirements R61 and R66)

- Map (2026-12-27): a framed pill "Map" (on the map "List") at the top right, opposite the back button. The map is drawn by the app (Web Mercator, borders from the server's data): cream land, edge-coloured water and 1 dp borders, no names. Pins are 44 dp blue circles with the number in cream; a tap lists the photos. Above the list: the text field "Search" and the pills "A–Z" and "Date" (the chosen one blue).

Nothing here is new: every element is one the app already has, used in the same way, and each is a placeholder until the owner decides.

- The screen is the frame of the burger menu's screens (back button and title at the top). Back goes one step up: from the date picker or the place chooser to the photos of a place, from there to the list of places, and from the list out of the screen.
- The list of places: one row per country, in brown text on cream: the name, and below it the number of photos and the dates of the newest and the oldest ("1234 photos · 2019-07-20 – 2019-07-01"); a line in the edge colour under each row. The country with the most photos is first, until an order is chosen in the sort box (the owner, 2026-12-30). The last row is "No place": the photos that have no position, or a position at sea. The map of the places is described above ("Map").
- The photos of a place: the photo overview of the Photos tab, in squares, with the marking of the Photos tab (hold a finger on a photo, then tap). A place tapped on the map is headed by the city most of its photos were taken in (no heading when none of them has one). The filter button at the top right opens the filter of an open album (the views, Added and Captured, the filters), with the days in it: "Start date – End date", or the chosen days with a cross that takes them away and shows every day (the owner, 2026-12-30); app and web. When the country has cities, a framed pill changes the place (every tap goes to the next one: "All places" and then each city; the period stays).
- The period (the owner chose a start date and an end date): the platform's date range picker, one tap for the first day and one for the last (one tap alone is one day), in the four colours (brown text on cream, the chosen days in blue with cream text, the days between in the edge colour). It has no text input mode, because that would need more colours. The names of the months are bold. A cross at the chosen days takes them away and shows every day. Under it the pills "Cancel" and "OK". The web has the same picker, drawn by PhotoPack (the owner, 2026-12-30).
- Below the photos, the pills of the app (blue, cream text): when photos are marked, "Set place", "Remove place" and "Reset place" (back to what the file says). After a change, lines say how many photos were changed, how many photo files were written and how many could not be, and an "Undo" pill takes it back (the files too).
- "Set place": the text field of the login screen to search a city by its name (the cities found as brown lines, the chosen one in blue; "No city found." when there is none), and, while the field is empty, the list of countries in the same way, with the field for the name of a place (optional). A blue line says what is chosen. For a city, a check box (blue when on, edge colour when off, on to begin with, as the owner chose) "Also write the place into the photo files" with a plain line under it that says only JPEG files are changed, and only where PhotoPack may write. The pills "Cancel" and "Save".
- Colours: only the four of the app, and at most two in a block. Sizes: the app's own (16 dp at the edge, 44 dp pills, 40 dp framed pills, 12 dp and 8 dp between things).

## People and Face training placeholders

The owner has said what these two screens are for (requirement R47: people as faces cut out of the photos, a training that shows the faces that nobody has named one at a time) and which icon set to use (Material Symbols). He has not said how they look. Everything below is made from what the app already has, and is a placeholder:

- **People:** the people as round pictures of their faces, three in a row, with the name under each (brown, one line), the named people first. A group of faces that nobody has named is called "Unnamed". There is no "Who is this?" button at the top (the owner removed it, 2026-12-28); in its place a face finder stands at the top right, opposite the back button: the Material Symbol `person` with `question_mark` (80 %) across it, which opens Face training, and while the photos are being read a plain line says how far it has come. The download of the face models is never shown. Only when an administrator has switched face recognition off does the screen say so, in one line. A tap on a person opens the person: the photos of the person as the gallery shows them, with its filter button (line 281), or the faces of the person in four columns, where a tap on a face (it gets the 3 dp blue frame that a marked photo has) offers a blue pill "Not [name]", the quiet pills "Not a person" and "Cancel". A quiet pill "Rename" (96 dp wide, as a footer button) opens the field for a new name with a blue "Save" pill.
- **Face training:** four faces of the group at a time as small circles (76 dp, 3 dp frame, 4 dp apart) in a row that reaches 70 dp up over a large circle (70 % of the width, at most 420 dp). The large circle shows the leftmost face, or the small one that was tapped; the frame of that one is the blue, the others white. Each small circle has a round 32 dp cross (16 dp icon) at its top right that takes the face away, and no other face takes its place. A tap on the large circle opens the whole photo. A name is given to the shown faces only; the program never gives a name to a face by itself (the owner, 2026-12-29); then "Who is this?" and the number of photos. Under that, one blue pill with the name for each person that the group looks like (a tap says yes), each with a round button with the Material Symbol `close` (a tap says no); a field for a name with a blue "Save" pill under it; and two quiet pills, "Skip" and "Not a person" (cream with a frame in the edge colour, as a footer button that is not selected).
- **Swipe faces** (the owner, 2026-12-30; app and web): one large face, right for yes and left for no. The whole field under the question, down to the bottom, can be swiped, not only the face. The answered faces lie at the bottom, "No" at the left and "Yes" at the right (20 sp bold, over the faces just below the word), four across and at most seven rows, fewer where the screen is low, 6 dp apart, each with a 1 dp line outside it, red #F44336 for no and green #4CAF50 for yes. They pile up like balls from the side of the screen: no column is ever more than one higher than the next one. A full pile lets the oldest go. A tap on one brings it up to be swiped again; it stays in the pile with a 3 dp blue frame. At rest a thin blurred strip, about half the height of the screen, stands at each side, red at the left and green at the right. While a face is dragged, the colour of the side it leaves is pulled out by the finger, at most to where the edge of the circle stands at rest, and the colour of the side it is pushed to lies on half the picture and closes round it, over the picture, at 35 %. Both follow the line of the finger up and down; the strips stand still and nothing moves by itself. Once something is swiped, "Undo" stands as plain blue text at the top left over the large face; it brings the latest face up again and takes its answer back.
- **Check faces** (the owner, 2026-12-30; app and web): three faces across, each with a 36 dp cross (18 dp icon). The blue pill "Next" across the bottom saves (the crossed ones as no, the others that were on the screen as yes) and fetches new faces.
- **Reset on both** is the icon `restart_alt` (30 dp, no ring) at the right end of the line "Is this [name]?". On Swipe faces it takes the answered faces off the screen and changes no answer; on Check faces it takes the crosses of this round away. Both pages ask about faces without a name that look like the person; none gets the name before somebody has said yes.
- **No new colour, size, shape or effect:** the four colours of `PhotoPackColors`, the pill of the footer buttons, the frame in the edge colour that waits for a picture, the colours of the fields of the login, and the spaces 4, 12 and 16 dp that are in use. The two new Material Symbols (`question_mark`, `close`) are embedded as vector paths in `ui/PeopleSymbols.kt`, from Google's repository (Apache License 2.0), like those in `ui/Symbols.kt`.
- **Not decided:** the real design of both screens, where the administrator chooses which folders are read for faces (the server has it: `/admin/people`; the app only has the button "Turn on face recognition" for all folders). The question mark in front of the face was removed on 2026-12-29.

## Settings and the pictures kept on the phone (2026-12-27)

- The burger menu box has the gear (Material Symbols `settings`) alone at its bottom right (R65), a button like the others with "Settings" below.
- Settings is the frame of the menu's screens. "Maximum cache size" and "Newest photos kept ready" are each a line of brown text with a framed pill that goes to the next choice on every tap (as on Geotags): 250 MB, 500 MB, 1 GB, 2 GB, 5 GB (500 MB to begin with) and Off, 100, 500, 1000, 3000 (500). Then "Used now: n MB" and the quiet pill "Clear cache". Nothing new in colour, size or shape.
- The pictures kept are the thumbnails of the overview, in the cache folder of the app. Logging out empties it.

## Batch rename window on the NAS (2026-12-27)

- `/photopack/rename`, in the browser, for administrators and whom they name under Permissions. The four colours, the system font, the pill buttons and pill fields of the page of a link; tables with a line in the edge colour. No icons.
- `/photopack/tags`, for administrators and whom they give "Manage tags" under Permissions (in the browser only, not in the app): the same look; the photos of a tag are squares, three in a row, as on the page of a link.

## Plus at the top (2026-12-27)

- The Albums tab has a round 64 dp ring button with the Material Symbols `add` at the top of the left column, above the burger button, also while the tab says "Nothing here yet". It is where a new album is made; nothing makes one yet, so it has no action. On Photos the same button appears there while photos are marked (R44; no action yet).
- The Sharing screen has the same button at the right end of its top row (next to the title). It starts a new share: back to an empty form.

## Marking, opening, camera, sharing list (2026-12-27)

- Nothing is marked to begin with. A tap on a photo opens it (large picture over the whole app, a back button at the top left). Holding a finger on a photo starts marking: every photo then shows a 24 dp circle at its top left (a cream ring; blue with a cream Material Symbols `check` when marked), a tap marks or unmarks, and unmarking the last photo ends the marking. Screens that pick photos (Sharing, Geotags) always show the circles.
- The left column of buttons and the ground round it (its 16 dp padding) take every touch, so none reaches the photos below. The same for the camera button.
- Camera button: on iPhone it opens the system camera with Photo and Video (no other modes to choose); on Android a tap first shows two lines, Photo and Video, in the ordinary menu box. What is taken is kept in the app's own folder `camera` (not the gallery) and uploaded to the folder the phone uploads to; the file is removed from the app when the NAS has it byte for byte, and tried again until then. One plain brown line above the button says if it was saved, if the camera is refused (allow it in the phone's Settings) or cannot be opened; it goes away after 6 seconds. Web: the same round button at the far right of the bottom bar. On a phone it opens the phone's camera and uploads (Android: the same two lines first); on a computer it lets the user pick a file.
- Sharing: the screen lists the shares that exist (the same list as Shared items, only "by me"); the form for a new share shows only after the plus.

## Plus, albums and the left column (2026-12-27)

- **Shared tab:** a big plus in the middle (the size and blue of the camera button, cream plus) with "Del" under it (the owner's word). It opens the form for a new share.

The owner's choices:

- **Boxes** (burger menu and the plus): rounded corners, the screen behind blurred, round icon buttons twice as big as before (128 dp circle, 56 dp icon) with small text below (Material 3 `bodySmall`). The owner will draw his own icons later.
- **Behind every overlay** (the owner, 2026-12-29): the same blur over the whole screen, the left column, the thumbnails and the buttons at the top included, app and web; no darkening. In the app `Modifier.veiled`, and `WindowVeil` for what lies in a window of its own; on the web `.veil`. Share is a large box like the other large ones, with its button inside it, so nothing behind it moves.
- **The button that opened an overlay** (the owner, 2026-12-29, everywhere): it is never blurred, although it lies behind the box. It is sharp and blue with cream on it and a white glow round it (`0 0 24px 8px #FFFFFF`, the owner, 2026-12-30), because it is the chosen one, and a touch on it closes the overlay. In the app `triggering` in the button components and `OverlayTrigger`, drawn by `BoxOverlay`; on the web the copy `#layer>.trigger`. A new kind of button that opens an overlay uses `triggering` too. Where the box reaches over the button, the button stays covered (the owner, 2026-12-30).
- **The room between the parts** (approved by the owner on 2026-12-30; screens «OV-S» and «OV-B» in «PhotoPack skærme.html»). The same in every box, app and web; do not set other spacing in a box:
  - 12 between boxes.
  - 24, as seen, over and under every line and every heading.
  - The lines of a list (44 high, so 12 of the room is in them) follow each other with no room between them.
  - Never a line where the content of a box or a screen starts.
  - The words over a field are no such heading: 8 down to their own field, and 24 to what is before the words and after the field (the owner, 2026-12-29 and 2026-12-30).
  - These are the only rooms, also in Settings and in the setup. In the app they are `Room` (`Label` 8, `Part` 12, `Section` 24) and are given by `Stack` alone; words over a field are always a `FieldGroup`. On the web they are `--label`, `--part` and `--section`, given by the classes `.parts` (the column), `.choice` (words with their field) and `.cmd` (the words). On a page of Settings the rooms are 28 over and 16 under the title of a part, 16 between everything else and 8 from words to their field: `Room.TitleOver`, `TitleUnder` and `Even` in the app, and `.setpage` with its `.part` and `.group` on the web, where words over a field are always set with `titled`. Never `spacedBy`, `gap` or a margin of its own between such parts.
  - A heading is body size, weight 600. Nothing in the app or on the web is bolder than 600.
  - In the app: the content of a box is a `Stack` (`MenuBox.kt`); a list line is marked `rowPart()`; `MenuHeading` is the heading; `BoxDivider()` is the line. On the web: the block at the end of `app.css`.
- **The size of every overlay** (the owner, 2026-12-29): as the Geotags box. In the app `EdgePadding` from each edge of the safe area and down to the bottom or the bar (`BoxOverlay`, `BigBox`); a box opened by a button at the top starts under that button. On the web as `.box`: 24 px from the edges (8 on a phone), at most 1200 px wide. Only a small box beside the button that opened it is narrower.
- **Burger menu** (the owner, 2026-12-27): no circles round the icons (56 dp, names below), three in a row, in a box as wide as the screen less 16 dp on each side. Sharing, Shared items, Geotags, People, Tags (only for those who may change tags) and Recycle bin; then the heading "Face recognition" between two lines, and on a line of their own Face training, Check faces and Swipe faces (the owner, 2026-12-30). At the very bottom Settings is plain brown text to the left, and Log out, weight 600 with the `logout` symbol in front, to the right. On the web Settings, Recycle bin and Log out stay under the initials. It shows in its full height over the whole screen, and everything behind it is blurred, the left column included (the owner, 2026-12-29); the cross or a touch outside closes it.
- **Face training, Check faces, Swipe faces** (the owner, 2026-12-30, app and web): each has the icons of the two others at the top right. Check faces and Swipe faces ask about one person; opened from the menu they first show the people to choose from. The button of Face training is always at the top right of People, and on the page of a person to the left of the button for the view and the filter.
- **Plus on marked photos:** a box with Share (`share`), Add to album (`folder`) and New album (`add`).
- **Pages with an arrow back** (the owner, 2026-12-30): they cover the left column and the camera (on the web the bar at the bottom and the menu button). Where the plus is needed it stands at the top, beside the filter.
- **Plus in an open album** (the owner, 2026-12-30): at the top. With nothing marked it opens the same box as the plus of marked photos, with Upload (when the album may be written to) and Share of the whole album. How the folders of the album are ordered stands at the bottom of its filter box; there is no sorting button. There is no share button at the top of an album.
- **Albums** are the folders below the attached folders. Two columns; each shows four photos of the album with its name in small text below. Moving photos into an album moves the files.
- **Left column** (R46): up to five functions and, always below them, up to five albums; an album never takes the place of a function. Holding a button opens the editor: the functions at the top, then a line with "Albums" in the middle, a search field (the text field of the login) and the albums, which alone scroll; "Done" is at the bottom. The editor keeps 28 dp to the left column, as the column has to the edge; the functions stand three to a row, the third at the right edge (the owner, 2026-12-30; app only, the web has no editor). A tap on one adds it; holding and dragging puts it in a chosen place. While editing (the button editor of See You Cal): the buttons shake (±1.4°, 80 ms each way), each has a 20 dp brown circle with a cream `close` (13 dp) at the top right, and the free places are dashed edge-coloured circles below the buttons, so the column moves up by the free places; the buttons stand together from the top, the functions first, then the albums. While the list of albums is read, or when it could not be read, the editor and its search say so as the Albums tab does, and the last list is kept on the phone and shown at once. A button dragged between two others makes them move apart round a blue dashed circle; dragged on top of one, that one shrinks (to 60 %) inside a blue dashed circle. Dragging out of the column or the cross takes a button away; the last function stays. A column taller than the screen is made smaller to fit.

Placeholders that the owner has not decided: the corner radius is 28 dp (the dialog of Material 3), the blur is 20 dp (Android before version 12 cannot blur and shows the screen sharp), and the sizes inside the editor (72 dp cells, 16 dp between things).

## Upload, setup and its questions (2026-12-27)

- Setup at the first login: a full screen on cream. In the middle, a block of half the screen's height without background: the page number ("1/4", bold) at its top left in the same place on every page, the intro line in bold, and the questions, everything centred (the owner's layout, 2026-12-27). Four pages with one or two questions each. "Set up later" is plain brown text at the bottom left (the owner's choice); the pill "Next" or "Done" is at the bottom right.
- The choices are the checkbox of the login, the number fields of the login, and for one of several the two pills of the footer buttons (blue when chosen, framed when not). The same are under Settings.
- Settings (the owner, 2026-12-30, app and web): nothing unfolds; every point is on a page of its own, and all pages are alike. At the top the language, as a dropdown. Then a row with the thin arrow for each page: Sharing (only when there is a shared album), Upload, View, Storage, Messages and Security. Last, under a line, the dark brown button "Clear photos uploaded from the phone" (app only); it is on the page Storage too, blue. Tags and People are in the menu, with their own settings, and the mail server is only in the PhotoPack window on the server.
- A page of Settings: the arrow back with the title, then parts whose heading stands between two lines, 28 over it and 16 under it, and 16 between what is in a part. Everything is saved at once, so there is no Save. Where a line has exactly two choices, they share one pill (see Choices side by side). What belongs to a tick stands in one brown frame (1, corners 22) under it.
- Upload: where the photos lie and which are sent; Photos and Videos each with their own "with Wi-Fi" and "over mobile data"; Screenshots with a folder of their own and a text before the name that can be changed, with Before and After; File names; what happens when a photo with the same name is there; and Deleting. The web has only what makes sense there.
- Messages: Push messages and E-mail are two parts with a tick for each kind of message. A log-in from a new device is only by mail, and it is always sent: there is no tick for it (2027-01-02).
- Security: Face ID, the devices with a tick for Trusted, "Show photos on trusted devices only", and the latest log-ins with time, device and town. The device it is turned on from is trusted by itself, and the last trusted one cannot be taken away. On other devices nothing is shown but how to trust the device. An administrator can turn it off for a user who has lost the only trusted device. The free list of towns asks for the line "IP Geolocation by DB-IP" with a link.
- The page Storage (the owner, 2026-12-30, app and web): everything about where the photos lie and what takes up room, on one page with nothing to unfold. Each part has its heading between two lines, 28 over it and 16 under it, and 16 between what is in it: Storage (always: that there is no limit, or how big it is, and what is used now), Remove from phone (the app only), Cache and Recycle bin. The buttons are blue pills with the trash can before the words, 44 high and half as wide as the page (wider when the words need it): "Clear photos uploaded from the phone", "Clear cache" and, at the very bottom, "Empty recycle bin", which asks with the warning of the recycle bin. Beside the size of the cache stands about how many photos that is, "(~N photos)": the chosen size divided by what the photos kept now take on average, with two figures; nothing while none is kept. The number in "Used now" is bold. What lies in the recycle bin counts in what is used; its size is chosen there, and the oldest are deleted for good when it is full.
- The recycle bin is the user's own: a real folder, `#recycle`, in the user's own folder on the server. It is opened from the last row of Settings, "Show recycle bin", in the app and on the web page; it is neither in a menu nor among the albums (the owner, 2027-01-02). At its top a wide blue "Empty recycle bin", which warns first, and under it what it takes up, the size in bold. What is deleted in another shared folder lies in the recycle bin of that folder, as DSM has it, and is shown to the user who deleted it together with the rest.
- A taken name: a full screen with the two pictures side by side in frames in the edge colour, date and place under each, "Do the same for all", and the pills "Keep both", "Replace the one on the NAS" and "Skip".
- Deleted on the phone: a full screen with up to twelve of the pictures and the pills "Delete on the NAS too" and "Keep on the NAS".
- Screenshots (requirement R60): one step of the setup, also under Settings, with the checkbox "folder of their own" (on to begin with), the text field of the login for its name ("Screenshots") and the checkbox to move those already on the NAS (on to begin with).
- Nothing new in colour, size, shape or icon. All of it is a placeholder until the owner decides.

## The tag window (the owner, 2026-12-30)

Approved as a sketch. Top: the search field with the sorting button beside it. Under it the four categories (People, Places, Holidays, Events) with their names: light brown (edge), brown when chosen; a touch again takes the choice away. Then the tags with their full names, each as wide as its name, 40 high, 12 apart. Until a sorting is chosen they are packed so that as many as possible are seen; the sorting list (A–Z, Date created, each with an arrow up or down, 16 inside) orders them. The date a tag was made is never shown. A touch on a chosen tag takes it away.

The buttons of a box stand inside it, at the bottom right, with the same room above and below (all boxes).

The category of a tag is written into the files as Bridge and Lightroom do: `lr:hierarchicalSubject` "Holidays|Italy 2025".

## Search, filter and tags (2026-12-27)

The owner's choices:

- Photos has a free row at the top with nothing but the search field, the filter icon inside it (Material Symbols `filter_list`), and beside it the icon that changes the view (the pill with the name of the view is gone). The view icon shows the view: `grid_view` (Squares), `photo` (Actual size), `crop_free` (Adapted), `view_agenda` (Detail).
- The filter chooses People, Places, Albums or Tags. With nothing chosen the search looks among all four. The results are grouped by kind, each under a heading with a line out to each side (as in Settings).
- The plus on marked photos has Tags (`sell`). Tags are written into the files (XMP; IPTC keywords too in a JPEG that has them).

The search field is a pill 44 dp high, as the iPhone's own, on both platforms (the owner's choice, 2026-12-28). In the editor of the left column, the Albums part has the same field with the filter (albums, people, places or tags, any of which can become a shortcut) and the Name and Date sorting of the Albums tab.

Placeholders: the filter box and the tag box are the boxes of the plus; a place or a tag is a brown line with its count and a line in the edge colour under it.

## Proportions of the iPhone's Photos app (2026-12-28)

The owner's choice, replacing the 64 dp of earlier sections: the proportions of the Library of the iPhone's own Photos app, measured on his picture of it (920 px for 402 pt).

Every round button is 58 dp (58 px on the web), as the flashlight and the camera on the iPhone's lock screen (the owner, 2026-12-29; replaces 44 and 48).

- Buttons at the top (back, view, plus of Sharing): 58 dp, icon 26 dp, 16 dp from the edge. Pills stay 44 dp.
- Buttons at the bottom (left column and camera): 58 dp, icon 30 dp, 12 dp apart, 28 dp from the side and from the bottom edge of the screen (on an iPhone over the home indicator, on Android above the navigation buttons).
- The left column is glass: the photos behind a button are blurred (20 dp, Haze library; Android before version 12 cannot blur) under the colour of the button, 25 % see-through. The camera button stays solid. The colours are still the app's own, not the grey of Apple.

## Library order, period and magnifying glass (2026-12-28)

The owner's choice, after the Library of the iPhone's own Photos app:

- Newest photo at the top, older ones below, and the rows fill from the right; the overview opens at the top, in the app and on the web page (the owner, 2026-12-28: unlike the iPhone). This replaces the newest at the bottom right.
- The sorting button has the sorting icon of that picture (three lines, each shorter than the one above: Material Symbols `filter_list`) in PhotoPack's colours, whatever view is shown.
- The top row of Photos is the view button, the pill "Years / Months / All" (58 dp high, the chosen one blue with cream text) and the round magnifying glass (Material Symbols `search`). The glass turns the row into the search field with a `close` button. Years and Months are one section per year or month, with the title the days have.
- In the app the title of a year or a month is 17 sp, normal weight, at the left, with 24 dp above it and 4 dp down to its pictures (the owner, 2026-12-29). A title is never as far from what is above it as from what it heads.

## Sorting box and search page (2026-12-28)

The owner's pictures of the iPhone's own Photos app, in PhotoPack's colours:

- The sorting button opens a box: All Items, Shared with You (opens Shared items) and Media Types (Photos, Live Photos, Videos, Screenshots, and whether screenshots are shown among the others). On the search page it also has People, Places, Albums and Tags. Added, Favourites, Edited, Captured by Me and Not in an Album are not built: the server has nothing for them yet.
- The box of the sorting button has no X (the owner, 2026-12-28): the button or a touch outside it closes it. Years, Months and All are inside it, at its top. «Shared with You» is only in the filter.
- The size of the pictures in a grid is changed with two fingers, on every page that shows photos (the owner, 2026-12-30): one to six side by side in the app; on the web 90 to 400 px, also with a pinch on a trackpad. It begins with the photos per row chosen under Settings, View, and is not kept: another view, period or page begins with that again. There are no View Options, Zoom lines or Aspect Ratio Grid.
- Choices side by side (the owner, 2026-12-30, app and web): one pill 44 high with the edge-colour frame; the chosen one is filled with the edge colour and its words stay brown, never blue. Years / Months / All, Added / Captured, every two-choice line in Settings and By me / With me are this pill. Added and Captured stand on one line, with the arrow of the order after the chosen one.
- The views in the filter box (the owner, 2026-12-30, app and web): the five views as icons 44 round on one line, the chosen one with a brown ring, under Years / Months / All on Photos and at the top inside an album. An open album has the filter button where the view button was. The Filter heading is weight 600, the box has a little shadow, and All Items, wherever it can be chosen, has no icon and is weight 600.
- Opened from the icon at the top, the box is wide (16 dp on each side on the phone) and hangs 8 dp under the icon, so that the two belong together (the owner, 2026-12-29). The same on the web.
- The search is no new window (the owner, 2026-12-28): a box over the blurred photos, shaped like the sorting box and starting at the same height under the top buttons. The close button at its top left, "Recents", under it the search field (magnifying glass at the left, filter inside at the right) with the sort button (two arrows) beside it, the box reaching to the bottom; then the cards Recently Viewed and Recently Shared (116 dp, 16 dp corners, brown fading in behind cream text), the suggestions as 44 dp framed boxes (the city with the most photos, the season of the newest photo, the trips of its year).
- The search box is wide and hangs 8 dp under the search icon, as the sorting box does, and the icon is blue while it is open. The keyboard lies over the box and does not squeeze it (the owner, 2026-12-29). The same on the web.

## The web page of the library (/photopack/web)

The owner approved a mockup on 2026-12-28: the layout of Synology Photos on the web with the four colours and the app's icons and texts. Tabs at the top; a row under them with upload, search, the view button, menu and filter; the initials of the user in a blue circle at the far right, at the same place on every screen (Profile, Settings, Recycle bin, Log out). No word about the NAS in any text. Two-factor login is mandatory: the DSM login and a passkey (Face ID, Touch ID, Windows Hello).

Screens that lie over the page (Geotags, People, Face training, Settings, Recycle bin, search results, shared photos) are boxes like the sorting box of the app: rounded (28 px), cream with the edge-coloured border, the page blurred (20 px) behind, and closed with an X, not a back arrow (the owner, 2026-12-28).

The bottom of every screen of the web page is a cream bar (96 px, edge-coloured line above) kept for buttons, always at the same place, also under maps and photos; boxes open just above it (the owner, 2026-12-28).

The X that closes is at the top left of every box and overlay (the owner, 2026-12-28).

X or back arrow (the owner, 2026-12-29): an X is only for an overlay, that is a box that lies over the page, which shows behind it. A page that fills the whole screen (the large view and the editing of a picture among them) has a back arrow at the top left instead. Geotags and Recycle bin are overlays and keep the X (the owner, 2026-12-29). The cross that removes a thing (on a thumbnail or a person) is not meant by this rule. Applied to the app; the owner decides the web separately.

Editing a picture (the owner, 2026-12-30): one strip of round 44 dp buttons (turn left, turn right, mirror, crop, and one wide button for light and colour). A turned picture shows a 2 dp blue quarter inside the ring of the turn button, one step further for each tap; a mirrored one shows a half ring. The crop frame has straight corners (32 dp arms, 6 dp thick). Light and colour has four sliders (brightness, contrast, colour, cold), which hold for a moment at 0 when dragged across it. Reset stands bottom left, over from Save. Only here there are colours beyond the palette, to show what a slider does: sun #FDD835, rainbow #F44336 #FF9800 #FFEB3B #4CAF50 #2196F3 #9C27B0, cold #2196F3 to warm #FF9800, and white to black for contrast.

Every ordinary box (not the large windows that need more space) starts at the same height, 80 px from the top: the height of the box of the three-dots button in the mockup the owner has seen (the owner, 2026-12-28).

The "Add a location" window has a map and goes all the way to the top (the owner, 2026-12-28).

## Recycle bin and no «NAS» (2026-12-28)

- «Show recycle bin» is the last row of Settings, app and web; the recycle bin is no longer in the burger menu or under the initials (the owner, 2027-01-02).
- It is a box with the X at its top left. It shows only what the user deleted through PhotoPack, and only that can be put back: tap to mark, then «Restore» in the bar at the bottom. The same on the web page.
- No text that a user sees names the NAS, and no other word stands in its place (the owner, 2026-12-28).

## Own places (the owner, 2026-12-28)

Approved by the owner as an HTML sketch; this replaces the earlier look of the Geotags screen where they differ.

- Geotags is a large box over the app (the box of the menus, 28 dp corners, the rest blurred), closed by a cross at the top left or a touch outside it. The strip at the bottom of the box is cream and only for buttons, at the right.
- "New place" (with `add`) is at the bottom right of the list, for users who may make places. Own places stand above the countries with their icon; countries with addresses have a thin arrow (1.5 dp strokes) that folds them, the top one open to begin with; under them the addresses used last by anyone.
- New place: a box with a pill field for the name, a street map with a search field over it, and under the map three round buttons with their names: the icon (`image` until one is chosen), the camera and the gallery (photos on the device, or in PhotoPack). A chosen photo is shown round instead of the icon, in the list and on the map too (the owner, 2026-12-29). The circle lies in the middle of the map; it keeps its size on the screen, and zooming changes its radius, which stands in a tag just over it ("Radius: **150 m**", only the metres bold; the owner, 2026-12-30, instead of the blue knob). "Save" at the bottom right.
- The street map is drawn by the app from vector tiles (OpenStreetMap data from OpenFreeMap, fetched by the NAS): land cream, water and buildings edge, roads brown (6, 4, 2 and 1 dp), the circle royal blue.
- Icon: a box with a search field (the filter of Google's subjects in it, in the box of the sorting icon), all outlined Material Symbols in four columns, a screen high and paged sideways (also for the icon of a tag), "OK" at the bottom right once one is marked. Icons: Material Symbols, Apache License 2.0, in `files/symbols.txt`.
- Permissions are set in DSM ("PhotoPack Permissions", `/photopack/permissions`), not in the app.

The web page has own places as described above for the app: the same list, New place with the street map, the circle and the icons.

## Words over a field, check boxes and the emptying of the recycle bin (2026-12-29)

- The words over a field or a set of choices (a command, such as "Delete when older than") are a little heavier than body text (600), 8 from their own field and clearly further from what is before them, so that they never stand between two (the owner). The heading of a group stays bold between its two lines.
- Fields and the words over them always stand at the left, never in the middle, also a field that is only half as wide as its box (the owner, 2026-12-30).
- A check box has a column of its own, with no text under it, and every check box in the app and on the web page looks the same (the owner).
- Every setting is also in the setup at the first login (the owner).
- Recycle bin, under Settings and on the last page of the setup: three rules (older than 30 / 90 / 180 / 365 days; the oldest when they take up more than 1 / 5 / 10 / 50 GB; the oldest when there are more than 100 / 500 / 1000 / 5000 photos), each off to begin with and free to combine. Each choice is saved at once; one that would delete photos for good now is asked about first. The web page has the same, with lists to choose from.

## Tags and names (the owner, 2026-12-29)

- The page of all tags (the owner, 2026-12-30, app and web): it opens from the menu, with the back arrow. At the top four round buttons filter by main category: Places (`location_on`), Holidays (`beach_access`), Events (`celebration`), People (`person`); the others are filled with the edge colour with a brown icon, the chosen one is brown with a cream icon (the owner, 2026-12-30: only the two browns of the app). Under them, with 24 of room, every tag and every name made in PhotoPack as chips; a tap marks one, blue. While something is marked, the bottom bar has one blue button: Rename (one) or Merge (several). It opens a box in the middle of the screen: the X, the name in a field or the names on top of each other (the blue one stays), the four categories, the blue button and an underlined Delete. With the person category, names made in PhotoPack become one person. A light brown button (edge colour, brown words) under the categories makes a tag of the chosen one: "+ Create new place", "holiday", "event", "person", or "tag" when none is chosen. A place has a location of its own: a tap on it opens its box with the name, the street map, the circle, Save and Delete; holding it marks it. A photo without a location gets that of the place when it gets its tag; other photos keep theirs. The log with Undo stands fast at the bottom of the page, wherever a log is shown, and stays behind the keyboard (the owner, 2026-12-30); Undo gives the files their tags back but does not part persons that were joined.

- Everywhere, in the app and on the web, tags and names are 40 high. Buttons and fields are never that height, so the two are not taken for each other.
- Face training: the names a group looks like stand to the right, two side by side, with the first name only. The person's face (50, white frame) stands out of the blue pill, more above than below; the cross in a cream ring is inside the pill.
- Face training follows one person at a time (the owner, 2026-12-30, app and web): after somebody is named, the faces that look like that person come first, until there are none left. The names suggested are those that the shown faces look like, and a "no" is about the shown faces only. The name field has a cross that empties it, no magnifying glass, and it is emptied as soon as the name is sent.
- Skip, Not a person and Ignore person forever are about the shown faces only; the rest of the group is still asked about (the owner, 2026-12-30, app and web).
- "Ignore person forever" is an underlined text at the bottom and does not ask first.

## Notifications about new photos (the owner, 2026-12-29)

- Approved as a sketch: under Settings a group «Notifications» with the sentence «Notify me when there are new photos in» and the folder tree of the upload, with any number of marks. The same in the app and on the web.
- A marked folder takes the folders below it with it; they show as marked and cannot be unmarked one by one.
- One message per marked folder: its name, and the number of new photos and videos. It waits until nothing more has come for a minute (at most five). Nobody is told of their own uploads. Files copied in from outside are found at the next reading of the folder (every 15 minutes).
- Browsers need nothing. iPhones need `push/apns.p8` and `push/apns.json` in the data folder, Android phones `push/firebase.json` and `push/firebase-app.json`.
### How often, photos that are not shared, and mail (approved as a sketch, 2026-12-29; app and web)

- Under "Push messages": "New photos in a shared album" has a dropdown for how often (At once, Every day, Every 2, 3, 5, 7 or 14 days, Every month; one choice for all folders), then the folders, with no sentence above them.
- "New photos that are not shared": a dropdown for more than 10, 25, 50, 75, 100 or 500 photos and one for how often. The count starts again after each message. It counts what the user has uploaded and not shared to a shared album.
- "Also send by e-mail" and the address (the account's, which may be changed) are shown only when the administrator's mail server works.
- "Mail server" (administrators): server, port, encryption, user name, password, sender and "Send test mail". A field shows its name while it is empty and is kept when it is left; the password is never shown again.
- The arrow of every dropdown is 14 x 8 with lines of 1, down when closed and up when open. The lines of a folder tree are 36 high.
- The page Log (the owner, 2026-12-30, app and web; LS-2, LS-3, LS-5 and LS-6 of the drawings): a row of its own in Settings opens it. From the top: the tick "Keep a log of my changes" with its help under it, "Log size" (a dropdown of half the width: 100, 500, 1000 or All; 100 until chosen), "Latest changes" over a brown frame with the changes, 24 between them and each with its own Undo, and last the blue button "Clear log", of the shape of Clear cache, with the recycle bin before the words. 28 over a heading and 8 under it, 16 between the rest. Clear log asks first, with "Warning" as the heading. A change is told as a sentence that says what was changed ("The tag “A” was renamed to “B” in 5 photos"), never as a count of how far it came; only a change that is going on, was stopped or undone, or that failed for some files has a line about that. It tells of tags, names of files, locations and photos put in the recycle bin (the owner, 2026-12-30); undoing the last takes the photos back from the bin, and Clear log leaves them there. Everyone decides over and sees only their own changes; the administrator's log on the server is not touched. What is deleted from the log cannot be undone. With the tick off, the Log bar at the bottom of the page of tags is not there; with it on, its changes are told with the same sentences.
- The size of the cache has no heading: the dropdown shows what is chosen.

## Web: the setup of the first login, and dropping folders (2026-12-29)

On the web the welcome (language, then the square "Get started" button) and three pages (upload; cache and people; recycle bin) are shown until the setup is done on the web or in the app (`setup_done` of `/api/v1/me`). The pages are full width, with "Set up later" and Next/Done in the bar.
Files and whole folders can be dropped anywhere on the web page; folders become albums.

## Long page titles (the owner, 2026-12-29; app and web)

- The title of a person's page is the person's name, and the name does not stand a second time under it.
- The page of a person opens in the default view of the gallery, without dates, with the filter button of the gallery at the top right; its box hangs under it (the owner, 2026-12-30, app and web). In that box "Persons" is replaced by "Together with", followed by Places, Albums and Tags, all four alike: an icon, a chevron, and a tick for each choice; the names of the chosen ones are blue, and a list with something chosen stands open. They hold only what the photos of that person have. Everybody chosen must be in a photo; of places, albums and tags one of the chosen is enough. With places chosen the photos stand under the names of the places, semibold in the dividing line.
- A title that does not fit on one line goes on two. One that is longer still is written smaller, as small as it takes, without breaking a word.

## Ticks, margins and dropdowns (the owner, 2026-12-29; app and web)

- A tick box is never filled. Chosen is a thick brown tick inside the same thin frame.
- A tap anywhere on the line of a tick box ticks it, never only on the square. In a list of folders the line chooses the folder, and only the arrow unfolds it (the owner, 2026-12-30).
- Text and headings outside a pill start where the straight line of a pill begins (22 from its edge, both sides). Text inside a pill starts there too.
- A tick box stands out at the left edge of the pills, with 12 to its text; the text still ends 22 from the right edge. In a brown frame it keeps 22 in from the frame (the owner, 2026-12-30).
- A dropdown has a thin arrow (14 x 8, lines of 1). Its open list is narrower than the field: its sides stand 22 inside it. The chosen line has a blue line round it. A field for a short value (GB, %) is half the width.
- A narrow box as wide as its text is used only for what a button opens.
- The push messages, under Settings > Messages: the reminder to transfer (every 3 days, only when photos are not backed up), a failed transfer, no connection, new photos in chosen folders, and a recycle bin that is almost full (on, 80 % of 5 GB).

## Thumbnails under an opened photo (the owner, 2026-12-29; app and web)

- Each thumbnail has the height of the strip (64 dp, the chosen one 80 dp) and the width of its own shape: nothing is cut off, also not by the blue frame of the chosen one. The chosen one stays in the middle.
- Settings > View > Photo strip chooses between this (Original, the default) and Cropped: every thumbnail 48 dp wide, the chosen one 60 dp. The two are shown as strips of empty boxes, one above the other, the chosen one with the brown ring; the strips end 22 dp inside the row and fade out over 48 dp at both ends (the owner, 2026-12-30). Kept on the device; only the strip, not the grids.

## Air around words (the owner, 2026-12-29; global rule, app and web)

- The words of a button, pill, chip or box never touch its edge. Every button with text has air at both sides, also when it is only as wide as its words: in the app `.padding(horizontal = TextInset)` (22 dp), on the web the 24 px of `.btn`.
- A button is never given a fixed width that its words may not fit: use `widthIn(min = …)`.
- A new composable that draws a button with text is named `…Pill` or `…Button`; `scripts/ci/test_buttons.py` fails when it has no air at the sides.

## The end of the header (the owner, 2026-12-29; app and web)

- The brown fade and the blur at the top no longer stay full and then stop over 42 dp: they thin out softly, as the header of the iPhone's own Photos app does. Colour, strength (40 %) and blur (20 dp) are unchanged.
- The curve is measured on the owner's picture of the Library in Photos (strength left at dp below the status bar): -12: 98 %, -2: 94 %, 11: 87 %, 25: 74 %, 38: 60 %, 51: 42 %, 65: 27 %, 71: 17 %, 78: 11 %, 85: 5 %, 98: 0. The web page has no status bar and counts from the top of the header.
- The blur at the top is not clamped at the edges of the screen: clamped, the top row of pixels was smeared over the header and it flickered while scrolling.

## Folder visibility (the owner, 2026-12-30; app and web)

A page "View" under Settings and as the second page of the setup: a tick for every folder the user may read (all ticked to begin with). Under them the view that the gallery opens with and the photos per row, with a small sample; what is changed in the gallery itself does not change them. Photos, places, people, tags and albums are listed from the ticked folders only. The setup box keeps 16 from the edge and 16 inside. A check box stands at the first line of its text.

## Apple Watch

The watch app only shows photos (the owner, 2026-12-31; screens AW-1 to AW-5 of the prototype): the start with the pill rows Photos, Favourites and Albums, a grid of two squares across with 4 pt between, one photo on the whole screen with its date (crown or swipe for the next), and before the login a framed sentence. Cream ground and brown text as the app, chosen knowing that the white clock of the watch hardly shows on it. No face recognition and nothing else. It shows the photos also when the app asks for Face ID. No Wear OS app.

- Web, login and second step (2027-01-02): they look as Mailpack's do, with PhotoPack's logo. A new browser must use a passkey once; after that it is remembered for 400 days and the DSM login is enough. "Use Face ID every time you open PhotoPack" is off to begin with, and the box "Remember me on this device" is gone: the browser always remembers.
