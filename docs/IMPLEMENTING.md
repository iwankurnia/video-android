# Building Video

Personal Android video player, fifth app in the family with Weather 2, Gallery, Files and Music.
Package `com.iwankurnia.video`, minSdk 31, target 37, Kotlin + Compose (Material 3 Expressive).

**The design canvas is the source of truth:** https://claude.ai/artifact/WfdJQxzWQVFFvPbAvLsxBe
(Design canvas "Video app", Dark and Light pages). A local copy of every board's HTML source is in
`docs/design/` (one `.dc.html` per screen, `video.css` holds the shared look; `Light*` and `Scheme*`
files only wrap the dark source). Read the boards for your screens before building them; copy their
layout, words and behaviour. Where the canvas and this file disagree, the canvas wins on look, this
file wins on code structure.

## Product rules (Iwan's decisions, 2026-11-30)

- **Every video on the phone**, VLC style: camera clips included (a setting can leave them to
  Gallery). Not a film/TV library: no posters, no metadata lookups.
- Sources: phone (internal, SD, USB via MediaStore), his NAS shares (SMB/SFTP/WebDAV, logins read
  from the Files app), DLNA/UPnP media servers on the Wi-Fi, and live streams from M3U lists and
  links he adds himself. No accounts, no cloud, no Google services, no channel directories.
- Internet only for: his NAS, DLNA, his stream lists, and keyless subtitle search (Podnapisi), which
  sends only the search text. User-Agent everywhere: `Playback.USER_AGENT`.
- Files and Gallery are NOT changed to hand videos over; Video stands alone. No vault in Video.
- v1 has everything on the canvas: gestures + resume, subtitles and tracks (style, sync offset),
  PiP, sound-only background playback, sleep timer, speed 0.25-4x, repeat incl. A-B, frame step,
  save a frame, DLNA cast, NAS/DLNA downloads, the Continue watching widget.
- UI copy in British English, sentence case, no exclamation marks, words from the canvas.

## Look (same family as Files, Gallery and Music; copy their behaviour exactly)

- Colours from the system (Material You + dark/light): `VideoTheme` in `core/ui/Theme.kt`. Always
  pair a container colour with its own "on" colour and give icon buttons an explicit content colour
  (Iwan's phone uses a monochrome-like scheme; every screen must read in it).
- **The player is always dark** (black behind the video, light chrome), in Light mode too; only its
  accent follows the wallpaper. Its sheets are dark too.
- Phone's own font (`SystemFonts`), already in the typography.
- **Page titles**: `ScreenTitle(title, subtitle)` from `core/ui/Components.kt`: content starts at 35 %
  of the window height. Tab pages (Videos, Folders, Network, Streams) put Search and Settings as
  round buttons LEVEL WITH THE TITLE (bottom-aligned, right). Sub-pages put Back and actions in a top
  row ABOVE the title; that row moves with the title.
- **Parallax** (`core/ui/Parallax.kt`): `Modifier.parallaxTitle(listState, key)` on the header block
  (top row + title together): 70 % scroll speed, gone after 60 % of its height.
- Every button is a full pill or a circle: `PILL_HEIGHT` 52 dp, bars 64 dp. Grouped rows:
  `Group { item { ListRow(...) } }`. Chips (filters) are 40 dp `ChoicePill`.
- **Centred pills**: a pill grouping tabs or actions sits in the TRUE screen centre (full-width Box,
  pill at `Alignment.Center`); a lone round button hangs on an edge (`CenterStart/CenterEnd`).
- Tab pages end with `VideoDock(nav, MainTab.X)` (`core/ui/Dock.kt`): tabs pill + the sound-only mini
  player; lists leave `DockPadding` (or `DockPaddingWithMini` while `Playback.nowPlaying` is sound-only).
- Thumbnails: `VideoThumb(item | uri, seed)` (`core/ui/VideoThumb.kt`): a frame for content:// and
  file://, a palette gradient otherwise. Duration badge, "New" and the progress bar as on the canvas.
- Bottom sheets (Video menu, Folder menu, Add to Streams): navigation `dialog<Route>` destinations
  showing a real `ModalBottomSheet` over the page underneath, like Files' audio sheet.

## Code structure

| Where | What | Owner |
|---|---|---|
| `core/model/Models.kt` | `LocalVideo`, `PlayItem`, `PlayRequest`, `ResumePoint`, `SourceKind` | shared |
| `core/data/VideoDb.kt` | SQLite (plain SQL, no Room) + `Positions` (resume, Continue watching, watched) | shared |
| `core/data/Settings.kt` | `AppSettings` + `SettingsStore` (DataStore) | shared |
| `core/player/Playback.kt` | `Playback` (launcher, DataSource factory, nowPlaying, mini-player hooks) and `Hooks` (downloads, subtitles, cast) | shared |
| `core/ui/*` | theme, components, parallax, dock, thumbnails, formatting | shared |
| `nav/Routes.kt` | every route of the main activity | shared |
| `feature/library/` | MediaStore videos, Welcome, Videos, Folders, Folder, Folder menu, Search, Select, Video menu, Details, Settings | library |
| `feature/player/` | PlayerActivity (landscape + upright), gestures, lock, Subtitles and audio, Player menu, subtitle search sheet, PiP, PlaybackService (sound only, notification), sleep, resume saving | player |
| `feature/network/` | Files shares client, nas:// DataSource, SMB/SFTP/WebDAV + DLNA browsing, Network, NAS folder, Files-missing state, downloads (DownloadService, Downloaded page, `Hooks.downloads`) | network |
| `feature/streams/` | M3U/M3U8 + XMLTV parsing, lists store, Streams, Add to Streams, list refresh/edit/remove, logos | streams |
| `feature/extras/` | DLNA cast (`Hooks.cast`, "Play on" screen + remote), Podnapisi subtitle search (`Hooks.subtitles`), Continue watching widget | extras |

Each track registers its screens in its own `<Track>Graph.kt` (library, network, streams) and does
start-up wiring in its `<Track>Module.install(app)` (called from `VideoApp`). **Stay inside your
package.** Shared files: additive changes only (new functions, new settings fields, a new table via
a `VideoDb.VERSION` bump with an upgrade step, a new string) and list every such change in your final
report. The manifest already declares PlayerActivity, PlaybackService, DownloadService and
ContinueWidgetProvider (stubs in your package: replace them).

### Contracts between tracks

- **Play anything** with `Playback.play(context, items, start)` / `Playback.play(context, PlayRequest)`.
  Every source builds `PlayItem`s: `key` is the stable resume id ("ms:<MediaStore id>",
  "nas:<locationId>/<path>", "dlna:<udn>/<objectId>", "ch:<listId>/<n>", "dl:<key>"), `uri` the
  thing to open. Live channels: `isLive = true`, the whole channel list as the request (so Previous
  / Next channel work), `subtitle` = list name.
- **nas://<locationId>/<path>**: the network track installs `Playback.dataSourceFactory`, which
  opens nas:// with seeking and hands every other scheme to `Playback.defaultFactory`.
- **Resume**: the player calls `Positions.save(item, pos, dur)` every 5 s and on pause/stop; lists
  read `Positions.continueWatching()` / `Positions.forKeys(keys)` and refresh on `Positions.changes`.
- **Mini player**: the player publishes `Playback.publish(NowPlaying(...))` (soundOnly = true while
  the app is left with sound on) and sets `Playback.togglePause` and `Playback.reopen`.
- **Downloads**: network sets `Hooks.downloads`; the player menu ("Download for offline"), the NAS
  folder and Video menu call it. A downloaded copy plays from `localCopy(key)`.
- **Subtitle search**: extras sets `Hooks.subtitles`; the player draws the search sheet and calls it.
- **Cast**: extras sets `Hooks.cast`; the player's Cast button shows `cast.screen(...)` full size.
- **Thumbnails**: add Coil components through `Thumbs.extraComponents` in your Module.install.
- **Details from the player**: start MainActivity with extra `info` = PlayItem JSON; the library
  track handles it (navigate to `InfoRoute`). Add that handling in MainActivity (shared, additive).

## Network shares from Files

Files shares its saved locations through a signature-protected provider: full contract in
`docs/SHARES_PROVIDER.md`. Authority `com.iwankurnia.files.shares`, permission
`com.iwankurnia.files.permission.SHARES` (in the manifest with the `<queries>`). Files 1.0.13+
allows Video with its own switch, Settings → Network and PC → "Let Video use your network shares"
(on by default). Switched off: `query` throws IllegalStateException("Video's access to your network
shares is turned off in Files: Settings → Network and PC."), `info` returns enabled=false and
count=0, and switching fires notifyChange on `locations`. Older Files refuses Video: show the calm
Files-off state (with "Update Files"), never a crash. Music's client is the reference:
`../music-android/app/src/main/java/com/iwankurnia/music/feature/sources/{shares,nas}` (copy and
adapt; it already handles pinned WebDAV certificates and SFTP host keys, secrets in memory only).
Music's DLNA code (`feature/extras/Upnp.kt`, `CastServer.kt`, `DlnaOutput.kt`, `Cast*.kt`) is the
reference for SSDP discovery, SOAP control and serving files to a renderer.

## Build and test

    tools/gw.sh :app:compileDebugKotlin          # at most two builds at once across worktrees
    tools/gw.sh :app:testDebugUnitTest

Redirect output to a file and read it; never pipe Gradle, never run it in the background. Unit-test
pure logic (parsers, rules, sorting, maths) under `app/src/test/java/com/iwankurnia/video/feature/<track>/`.
The emulator is used by the main session at the end, not by the tracks. Commits are allowed on
this project (Iwan's go-ahead for the Video build): conventional commit messages on your own
`track/<name>` branch; do not push, do not merge; the main session merges.
