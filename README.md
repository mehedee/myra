# SamBD

Current development release: **2.0.0 (build 2)**.

SamBD is a personal native macOS downloader for h5ai, Apache, and nginx-style HTTP directory listings. It browses categories, recursively expands selected folders, preserves their hierarchy, and delegates transfers to aria2.

## Requirements

- Apple Silicon Mac running macOS 14 or later
- Xcode 26 or a compatible Swift 6 toolchain
- aria2 installed locally (`brew install aria2`)

## Build

Run `zsh Scripts/prepare-vlc.sh` once to download the pinned, checksum-checked VideoLAN VLCKit 3.7.3 framework. Open `SamBD.xcodeproj`, allow Swift Package Manager to resolve SwiftSoup, then run the `SamBD` scheme. The app intentionally has App Sandbox disabled so it can launch the locally installed `aria2c` executable. VLC is bundled for embedded playback; an installed VLC app is only needed for the separate VLC action.

From Terminal:

```sh
xcodebuild -project SamBD.xcodeproj -scheme SamBD -destination 'platform=macOS' build
xcodebuild -project SamBD.xcodeproj -scheme SamBD -destination 'platform=macOS' test
```

The default download directory is `~/Downloads/SamBD`. Existing completed files are not overwritten; matching partial aria2 downloads are resumed.

## Create a DMG

Run:

```sh
./Scripts/build-dmg.sh
```

The script creates `dist/SamBD.dmg`. Open the DMG and drag SamBD onto its Applications shortcut. The installed app can be launched from Applications, Launchpad, or Spotlight and continues to find Homebrew aria2 at `/opt/homebrew/bin/aria2c`.

The personal build is ad-hoc signed, not Apple-notarized. On another Mac, use Finder's **Open** context-menu action the first time if Gatekeeper asks for confirmation.

## Interface

- The top window toolbar contains the current directory breadcrumbs, search field, and Current/Global toggle; the selected category is not repeated beside the sidebar toggle. Current search filters the open directory by file or folder name.
- File/folder and date headers toggle ascending or descending sorting while keeping folders grouped first.
- Video cards provide **Copy**, external **VLC**, **TV** via the “Play on Sam Online” Shortcut, and embedded **Play**.
- Clicking a video's thumbnail or title opens the right information inspector as an overlay over the browser, without resizing the library content. The overlay is 460 points wide, capped by the available window width. The central heading/search toolbar has horizontal padding. Technical stream details are probed on demand; online information requires an optional OMDb API key saved in Settings/Keychain.
- Online information is shown first, with the plot between IMDb rating and **Play**. Local information follows, including duration and a combined resolution/frame-rate display. Thumbnail action buttons are icon-only, with tooltips and the actual bundled VLC cone; filenames and source details remain visible.
- **Global** search queries a persistent SQLite video index as you type (three-character minimum). Clearing Global search restores the previous browser/filter/inspector state without changing the selected search scope. Matches are paged in groups of 500 with a Load More control.
- Indexing refreshes on launch when any source's last successful refresh is at least 24 hours old. Settings provides a manual refresh with an in-app completion alert. Index progress and unavailable-source details appear above the download queue.
- The embedded VLC player offers seeking, fullscreen, volume/mute, speed, track selection, subtitle-file loading, synchronization offsets, chapters, aspect/crop, deinterlacing, repeat, and resume. English audio/subtitles are selected as tracks become available, including during buffering; manual track choices are preserved. Without English, original/default audio is retained and subtitles are off. Volume is capped at 100% for both the slider and keyboard controls.
- Audio, Video and Subtitles use native macOS menus with stable nested submenus. **Subtitles → Find Online Subtitles…** searches OpenSubtitles.com using the parsed title/year/episode and selected language. Choose a release, then **Download & Use** to load its subtitle into VLC. Settings has an OpenSubtitles API key and optional account sign-in; credentials are saved only in Keychain. Your own API key is required, and provider quota/rate limits apply.
- **Stop** and **Back to Library** return to the preserved browser; Pause stays in playback. A natural finish automatically plays the next video in the same folder, in natural filename order (Episode 2 before Episode 10), including playback started from Global search. The last video returns to Library. Repeat keeps the current video instead, and automatic episode changes preserve fullscreen.
- Fullscreen playback extends video through the native title-bar area, hides app chrome and overlays controls on interaction, hiding them after two seconds of inactivity. Player/seekbar hover tooltips are disabled only in fullscreen; accessibility labels remain available. Normal window chrome and tooltips are restored on exit. Controls remain available while seeking or using menus. The buffering indicator requires an actual two-second playback stall, rather than a stale VLC status. The seekbar has a high-contrast full track and a visible thumb.
- Fullscreen Space toggles playback; Left/Right seek 10 seconds (Option: 3 seconds; Shift: 60 seconds); Up/Down adjust volume; Escape or the fullscreen icon exits fullscreen. Exit requests during the enter animation are queued. These shortcuts work after interacting with transport buttons, while text fields, sheets and native menus retain their own keyboard handling. Back to Library first completes the native fullscreen exit.
- The toolbar appearance button cycles through System, Light, and Dark themes and remembers the choice.
- Native macOS background translucency adapts to both Light and Dark appearances.
- The download bar at the bottom shows aggregate progress. Click it to reveal file-level activity without changing the window size.
- The download footer is hidden when the queue is empty and appears as soon as a download is prepared. Completed/history records keep it visible until cleared or deleted. Transfers continue while the footer is hidden during fullscreen playback.
- Downloads provide visible Pause/Resume, Cancel, Delete, Retry, and Reveal controls. Cancel and Delete preserve partial files; permanent file removal requires separate confirmation.
- Long names remain on one row and expose the complete name when the pointer hovers over them.

## Safety model

Each category is an HTTP or HTTPS root. SamBD rejects links outside that root's scheme, host, port, and path. Local filenames are sanitized and standardized destinations are checked before files are submitted to aria2.

Categories and downloads remain in `~/Library/Application Support/com.mehedee.SamBD/SamBD.store`. The separate `LibraryIndex.sqlite` cache stores indexed paths, metadata, and playback positions. Incomplete scans do not prune old source records. OMDb requests use HTTPS and send title/year or IMDb ID, never the source media URL; the key is not stored in either database. Online metadata is provided by OMDb under CC BY-NC 4.0 for personal noncommercial use.

Online subtitle requests also send title/year/episode, never the media source URL. Downloads are user-selected and restricted to HTTPS OpenSubtitles hosts, with credential-free file requests, bounded response sizes and validated SRT content. Files are stored only under `~/Library/Caches/com.mehedee.SamBD/Subtitles` using app-generated names; provider filenames cannot control local paths. Owned cache files expire after 30 days and are limited to 100 MB. No subtitle schema migration or new third-party dependency is required.

## Verify the media update

Run `zsh Scripts/verify-update.sh` to format/lint touched Swift files, run package tests, build Release, rebuild/verify the DMG, and validate its signature/checksum. When ffmpeg is available, it generates a synthetic video fixture and enables an actual bundled-VLC playback/probe test; otherwise that test is explicitly skipped. Live provider lookup requires your own OMDb/OpenSubtitles keys and is not performed by the offline tests.

Set `SAMBD_NATIVE_WINDOW_TESTS=1` to include actual macOS fullscreen enter/exit through mouse clicks on the player icon, focused-control keyboard routing, and Back-to-Library checks (these briefly display a test window). With ffmpeg available, verification generates `.build/verification/workflow` containing two short episodes and `TrackDefaults.mkv` with French defaults and English alternatives. Serve that directory over local HTTP and set `SAMBD_WORKFLOW_MEDIA_ROOT` to its URL to verify English audio/subtitles, manual track overrides, real VLC auto-next, Pause, Repeat, and the final return to Library. All playback tests use isolated temporary databases, not the personal library index.

The DMG build preserves the preceding image as `dist/SamBD.previous.dmg`. Rolling back the app does not require changing the existing category/download store. The new index is separate and disposable. The bundled dynamic VLC framework's LGPL 2.1 notice is included in the app's Resources/Licenses directory; source is available at https://code.videolan.org/videolan/VLCKit.

## V2 entertainment library

Home opens first and discovers titles only from your configured sources. It includes Continue Watching, vote-weighted Top Rated Movies, Series to Watch, Latest Releases (available episode air dates for shows), Recently Added, Watchlist, followed-series episode indicators and personal collections. Search defaults to Global. The footer refresh button updates the existing SQLite index without changing the open directory.

Add a **TMDB API Read Access Token** in Settings → Home Discovery for posters, ratings, plots, genres and release dates. It is stored in Keychain. Enrichment runs in bounded batches of 50; Update Metadata processes the next batch. Ambiguous matches require Correct Match, with optional TMDB ID. Cached Home metadata remains visible offline; indexed availability does not guarantee a remote source is currently reachable. The app includes TMDB attribution and its official logo in About. This product uses the TMDB API but is not endorsed or certified by TMDB.

Alternate movie/episode releases are grouped. Play presents a version chooser when multiple releases exist, including from Home and directory browsing. Previous/Next navigate distinct titles or episodes in natural folder order rather than replaying another encode. Yearless releases group conservatively within the same folder when explicit quality labels support the match. Correct Match can resolve uncertain filenames.

The player places transport controls at the bottom centre, options on the left and volume on the right. Episodes / Files shows the folder queue. Playback Preferences remembers audio/subtitle languages, speed and autoplay. Intro / Outro Markers supports episode and series ranges, validated against video duration, with optional automatic skipping. Try Another Version offers alternate indexed folder releases when playback fails.

Offline Library groups completed downloads, checks file availability and plays regular local files safely. Missing files remain visible with reconnection guidance. Playing a file does not delete it or modify its contents.

Personal Library → Export / Import provides a portable JSON backup and preview with merge or replacement. Sources, collections, watchlist, watched status, followed shows, history, corrections, playback preferences and markers are included. URL credentials and query strings are removed; credential-bearing sources may need reconnecting. API keys, passwords, aria2 executable overrides and security bookmarks are excluded. Imported download paths are shown for reconnection rather than applied automatically. The app saves a full pre-import backup and a personal-file backup before applying changes.

The additive index schema migration backs up the version-1 index. Personal records are stored separately in `EntertainmentPersonal.json`, and playback preferences/markers in UserDefaults; rebuilding the index does not remove these records. Corrupt personal files are preserved without overwriting. Followed-show notifications are opt-in and subject to macOS authorization.

Implementation and verification contract: [docs/V2-implementation.md](docs/V2-implementation.md).

## Windows and Linux

A separate .NET/Avalonia version for Windows and Linux lives in [`desktop/`](desktop/README.md). It does not change or build the macOS app.
