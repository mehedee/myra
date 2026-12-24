# Myra

**Myra 5.2.0 · build 21** — a personal native macOS entertainment library, player, and downloader. Browse h5ai, Apache, and nginx HTTP directory listings, organise movies and series, and play directly from your sources or completed downloads.

Version 5.0 is a new design: Home opens on your next action, the Tonight line fits titles into your evening, **Pick for Me** has **Suggest Another**, trailers play inside Myra, languages and Anime have their own categories, and series with many seasons stay easy to move through. See the [5.0 release notes](docs/release-notes-5.0.0.md). Version 5.0.1 brings back the missing window buttons.

Version 5.1 adds a Continue Watching widget, Siri and Shortcuts playback ("Play Dune in Myra", or an exact season and episode), player controls that hide in the window, and much lower memory use with large libraries. See the [5.1 release notes](docs/release-notes-5.1.0.md).

## Requirements and installation

- Apple Silicon Mac, macOS 14 or later.
- Apple on-device AI additionally requires macOS 26+, Apple Intelligence enabled, a downloaded model, and a supported language. Unsupported systems retain normal library, search, downloads, and playback.
- Install `aria2` for downloads: `brew install aria2`. Embedded playback includes VLCKit; external VLC is optional.
- Download **Myra.dmg** from [GitHub Releases](https://github.com/mehedee/myra/releases), then drag Myra into Applications.

This personal build is ad-hoc signed, not notarized. Finder may require **Open** on first launch. Keep the previous application for rollback. Version 3.0.1 uses Myra throughout its project, module, bundle identifier and storage. For an existing installation, close the app and use the explicit profile migration below before first launch. Keep the original profile for rollback; never run both applications against the same data.

## Screenshots

These are rendered from Myra's own views with an isolated demo library, not a personal one. Titles, ratings and AI answers are sample data. The coloured covers are what Myra draws for a title that has no artwork yet; with a TMDB token or artwork on your source, real posters and stills appear. The player picture shows the controls without video.

### Home

![Myra Home with the Now plate, the Tonight time line, category tiles and Recently Added](docs/screenshots/home-wide.png)

### Movies and categories

![The Movies page with English, Hindi, Anime and Other Languages chips, filters, sort and cover size](docs/screenshots/movies.png)

### A series with many seasons

![A series page with a fixed summary, a season menu showing Season 1 of 22, an episode strip and the episode list](docs/screenshots/series-page.png)

<details>
<summary>Pick for Me — with Suggest Another</summary>

![Pick for Me showing one title with its reasons, Play, Suggest Another, Details, Not Tonight and Close](docs/screenshots/pick-suggestion.png)

</details>

<details>
<summary>Player — one panel for episodes, subtitles, audio and picture</summary>

![The player with its controls and the floating Episodes panel, including an episode that is not in the library](docs/screenshots/player-panel.png)

</details>

<details>
<summary>Search</summary>

![Myra Home searching for Dune](docs/screenshots/home-search-matches.png)

</details>

<details>
<summary>Ask Myra — answers grounded in your catalogue</summary>

![The Ask Myra workspace with a sample short summary, Play and Add to Watchlist](docs/screenshots/myra-ai-workspace-result.png)

</details>

<details>
<summary>Downloads — play without the source</summary>

![Downloaded titles with their versions and a missing-file warning](docs/screenshots/offline-library.png)

</details>

## Home and personal library

- **Now** shows one next action: resume the last unfinished title, the next episode, or a good pick for this moment, with the time left and the time it ends.
- **Tonight** draws the evening as a line of time. Blocks are as wide as the time they need; drag **Finish by** to set a limit, choose a mood, shuffle, or switch to a plain list. Titles need a known running time. Ranking happens on your Mac from mood, time of day, history and feedback; no AI request is made.
- **Pick for Me** (⇧⌘P) suggests one title from the page you are on, with reasons. **Suggest Another** (⌘D) moves to the next without repeating; **Not Tonight** hides a title for about 18 hours. Nothing plays until you press Play.
- **Categories** such as English Movies, Hindi Movies, Anime, Other Languages, Kids and Family and TV Series appear from the first matching title. They come from TMDB, then your folder names, then file names. **Customise Home** hides, pins and reorders categories and sections.
- **Movies** and **TV Series** pages offer category chips, genre, language, year, quality and source filters, sorting and cover size.
- **Title pages** open in the window. Back (⌘[) and Forward (⌘]) keep the scroll position and filters of the page underneath.
- **Series pages** keep the summary still while only the episodes scroll. A season menu shows progress for each season, the episode strip jumps to any episode, and gaps are marked "Not in your library".
- **Releases**: Myra plays the highest resolution, then the smallest file at that resolution. Choose another release on the title page, or remember a quality for one title. Resume always continues the exact file.
- **Trailers** play over the window in YouTube's embedded player, with no cookies kept. Myra looks one up only when you press Trailer, which needs a TMDB token. If the owner does not allow embedding, Myra offers to open the browser.
- **Open Quickly** (⌘K) finds titles, categories, pages and actions.
- Continue Watching, New Episodes, Recommended, Recently Added, Watchlist, smart and personal collections, ratings and private notes. Clear Continue Watching asks first and does not delete media or change watched state.
- Correct Match resolves ambiguous names, years, types, and optional TMDB IDs without renaming files.
- Optional TMDB Read Access Token provides posters, descriptions, ratings, genres, dates, and runtimes. Metadata updates run in bounded batches of 50. Ambiguous matches need review. Home uses cached metadata offline.
- Personal JSON export/import includes collections, watchlist, watched/followed status, history, corrections, sources, playback preferences, and markers, with preview, merge/replacement, and pre-import backups. Secrets and security bookmarks are excluded; credential-bearing sources and downloaded paths may require reconnecting.
- Followed-show notifications are optional and require macOS permission.

Availability reflects the saved index; it does not guarantee that a source is reachable from the current network. Myra uses the TMDB API but is not endorsed or certified by TMDB.

## Release updates

Settings and the Myra menu include **Check for Updates…**. Daily background checks
can be enabled or disabled in Settings. There is one release stream, with no channel
selector. Sparkle verifies signed feeds and archives before extraction and asks before
installation/relaunch. Personal data and download locations are preserved.
The first updater-enabled release must be installed manually; live checks require
the signed appcast to be published. See [update preparation and recovery](docs/updates.md).

## Myra AI

Open **Ask Myra** (⇧⌘K) from the header, Open Quickly or a title's Details. All generation is explicit and cancellable; startup and indexing never run AI automatically.

| Feature | What it does |
| --- | --- |
| Smart Pick | Suggests indexed titles for your mood and explicit constraints; optional metadata/runtime is not required |
| Natural-language Search | Converts requests into local catalogue filters and grounded suggestions |
| Why This Pick | Explains a selected title using catalogue facts and your request |
| Short Summary | Creates a concise, spoiler-conscious summary of cached descriptions |
| Collection Suggestions | Proposes a themed collection for review before saving |
| More Like This | Finds related indexed titles using metadata |
| Compare Titles | Compares selected titles using available facts |
| Plan Tonight | Fits known runtimes into a minute budget; series suggestions select a concrete episode |
| Preference Feedback | Saves explicit likes/dislikes after review |
| Mood Tags | Suggests interpretive labels from descriptions |
| Library Assistant | Answers questions about the catalogue and consented local history |
| Library Actions | Proposes watchlist, watched, collection, search, or playback actions |
| Filename / Grouping Suggestions | Proposes catalogue corrections from selected filenames; physical files remain unchanged |
| Episode Recap | Uses imported subtitle text for a selected completed episode only; may contain spoilers |
| Translate Description | Translates cached descriptions into the selected language |
| Viewing Insights | Describes locally calculated played/watched patterns |

**Providers:** Apple on-device is the default. OpenAI and Claude use your own API keys and selected model. Disabled mode keeps ordinary features available. Settings provides model discovery, connection checks, per-feature toggles, response language, feedback, daily generation limits, output limits, and estimated usage. Connection checks list models; they do not test generation. Cloud providers may charge your account. Model compatibility and account limits vary.

**Privacy and actions:** Cloud use is opt-in, with separate permissions for history and imported subtitles. Model requests contain a bounded shortlist of title metadata and temporary aliases, never source media URLs. Local path/link/address text is redacted. Keys are stored in device-local Keychain entries and excluded from exports. OpenAI requests disable response storage. AI text is treated as untrusted data: unknown title IDs and invalid/over-budget plans are rejected. Supported personal changes require Apply and offer Undo while the relevant state remains unchanged; playback still requires a user action. No arbitrary tools, filesystem operations, or SQL are exposed to models.

A search/pick/plan may use two model generations (intent extraction and results); both count against the daily limit. Small session caches prevent repeated identical requests. Apple has a smaller context/output budget; lengthy context may require shortening. Responses can be incomplete or inaccurate; unknown facts are reported rather than invented. Recaps summarise a bounded subtitle excerpt, not an entire episode transcript. Cloud generation has not been validated against paid live accounts by the offline suite.

## Search and indexing

- Global search is the default, with **Fuzzy** enabled and an exact-mode toggle.
- Three-character minimum, local typo tolerance, reordered tokens, Unicode normalization, filenames and matched metadata aliases, deterministic ordering, and 500-result pages.
- SQLite precomputed search grams bound candidate retrieval; broad queries return the highest-ranked candidates from a bounded set.
- Home opens from the saved index while refreshes scan changes. Valid video records are written to the main index in 500-record chunks while scanning continues. A file or directory failure is reported without stopping other work; prior rows covered by failed paths are retained. Stale-row reconciliation runs only after traversal completes, while cancellation keeps committed chunks and skips reconciliation. Database/storage failures still stop the refresh.
- Per-source/folder schedules and manual selective refresh, cached listing validators where supported, force rescans, cancellation, progress, and unavailable-source guidance.
- The library status at the bottom of the sidebar opens indexing options. Low Impact indexing reduces concurrency and UI update churn.
- Separate personal history survives rebuilding the index. Schema 4 adds search documents and backs up an older database before migration.

Settings (⌘,) has tabs for General, Library, Downloads, Playback, AI, Torrents, Data and Advanced.

## Experimental torrent discovery and playback

- Search curated open movies, Internet Archive items with declared open licenses, or user-configured Torznab sources. Searches run on request; Torznab API keys are stored in the Mac's Keychain.
- Import a `.torrent` file or add a magnet link, select video files, and stream through embedded VLC while managing transfers, cache limits, and seeding preferences.
- Torrent networking stays off until enabled for the current session. Peers and trackers can see your IP address. Verify source rights and only use content you are permitted to access.
- Saved transfers restart paused. The automated suite uses isolated fixtures; it does not validate public swarms or provider availability.

## Playback and subtitles

- Bundled VLC playback with seek/resume, Previous/Next, pause/stop, volume/mute capped at 100%, speed, audio/subtitle tracks, offsets, chapters, aspect/crop, deinterlace, and repeat.
- The seek bar is cut at chapters and shows the time left and the finish time. One panel holds Episodes, Subtitles, Audio, Picture, Chapters, Markers and Playback. It floats over the video, or can be docked beside it.
- Previous and Next episode (⌘[ and ⌘] in the player); auto-next follows natural episode/file order. The last item returns to Library; repeat retains the current item.
- Native fullscreen hides chrome and shows controls on interaction. Space toggles playback; arrows seek/adjust volume; Escape closes the panel, then full screen, then the player. Browser position and window chrome restore on return.
- English track defaults, saved language preferences, manual track overrides, intro/outro markers, optional automatic skipping, and alternate-version recovery.
- Offline Library checks completed downloads and plays local files, retaining missing records with reconnection guidance.
- Free-first subtitles: embedded tracks, nearby downloaded sidecars, owned cache, or manual SRT/ASS/SSA/VTT import. Browser search opens OpenSubtitles.org for manual discovery.
- Optional OpenSubtitles API search uses your own key/account and actual account allowance. Search/download only happens explicitly. No paid plan is required by Myra, but provider limits apply. The legacy REST API remains on OpenSubtitles.com; the `.org` browser fallback does not claim a supported free `.org` API.
- Subtitle API requests use title/year/episode, never the source URL. Downloads are user-selected, bounded, validated, and restricted to allowed HTTPS provider hosts. Owned cache expires after 30 days and is capped at 100 MB.

## Appearance and downloads

- Native translucent headers and System/Light/Dark app appearance.
- Four user-selectable icon families: **Signature, Cinema, Orbit, Minimal**, each with Light, Dark, and Glass variants or Follow System.
- A real layered primary icon supports modern system appearances. Runtime selection changes the Dock icon and persists; Finder retains the signed primary icon. Myra never rewrites the installed signed bundle.
- Recursive download selection preserves directory hierarchy and delegates to aria2. Existing completed files are preserved; matching partial downloads resume.
- Pause/Resume, Cancel, Delete, Retry, Reveal, aggregate progress, and expandable file activity. Cancel/Delete records preserve partial files; permanent removal requires confirmation.
- Copy links, external VLC, and “Play on Sam Online” Shortcut actions remain available.

## Build and verify

macOS development and builds use the **master** branch, `Myra.xcodeproj` / `Myra` scheme, Swift 6 and Xcode 27 (or a compatible SDK including Foundation Models and Icon Composer). The **desktop-windows-linux** branch preserves the .NET 10 / Avalonia / LibVLCSharp desktop application in `desktop/`; its platform-specific features and packaging are documented there. The branches have separate clean initial histories.

```sh
zsh Scripts/prepare-vlc.sh
xcodebuild -project Myra.xcodeproj -scheme Myra -destination 'platform=macOS' build
zsh Scripts/verify-update.sh
```

Verification formats/lints Swift, tests the package, builds Release, creates `dist/Myra.dmg`, verifies its signature and disk image, and prints a SHA-256 checksum. Builds run in the foreground. `MYRA_NATIVE_WINDOW_TESTS=1` enables real window/fullscreen tests. With ffmpeg, synthetic playback fixtures are generated; serve `.build/verification/workflow` locally and set `MYRA_WORKFLOW_MEDIA_ROOT` to enable streaming workflow checks. Tests use isolated stores and mock AI providers, not paid cloud inference. Optional live metadata/subtitle and large benchmarks are explicitly gated.

Before a release, run `zsh Scripts/check-upgrade-launch.sh <previous Myra.app> <new Myra.app>`. It installs one version over the other in an isolated profile and checks that Myra still opens one window.

`zsh Scripts/build-dmg.sh` builds the DMG independently and preserves `dist/Myra.previous.dmg`. Original icon sources are in `Resources/MyraIcons`; `Scripts/generate-myra-icons.py` regenerates native icon exports.

## Storage, safety, and rollback

Myra stores data under `~/Library/Application Support/com.mehedee.Myra/`: `Myra.store`, `LibraryIndex.sqlite`, `EntertainmentPersonal.json` and `DiscoveryPersonal.json` (Discovery v2 thumbs, kept apart so an earlier version can still open the profile; liked and disliked in the profile stay in step, and `EntertainmentPersonal.json.pre-discovery-v2.bak` is the copy saved before the first thumb). The default download destination is `~/Downloads/Myra`; explicit existing destinations are preserved by migration. API keys remain in Keychain. AI settings use `myra.ai.settings`; icon preferences use separate Myra defaults.

Directory traversal stays inside the configured scheme/host/port/path. Download destinations are sanitized and checked before aria2 receives them. Network restrictions on media sources still apply; Myra does not tunnel or spoof source access.

For an existing profile, the optional one-time utility accepts the previous bundle identifier and application name explicitly:

```sh
swift Scripts/migrate-profile.swift PREVIOUS_BUNDLE_IDENTIFIER PREVIOUS_APP_NAME
```

The utility requires the app to be closed. It copies the profile (including SQLite journal files), renames the primary store, copies preferences and Keychain services without displaying credentials, and retains originals. It refuses to overwrite an existing Myra profile or follow symbolic links. Keychain may request local permission. Credentials already present in Myra are preserved; denied access requires rerunning or entering keys in Settings. Configured download paths and personal records are retained. Profile backups contain private source and playback information: keep them private. Desktop provides its own parameterized profile-copy utility.

Before downgrading, quit Myra and retain backups of the stores. An older app cannot read schema 4: restore its matching pre-migration index backup, or rebuild that disposable cache. Preserve the personal JSON and original source/download store. Do not run old and new app instances concurrently.

VLCKit 3.7.3 is pinned and checksum-checked. Its LGPL 2.1 notice is included in the app, with source at [VideoLAN](https://code.videolan.org/videolan/VLCKit). SwiftSoup remains the directory parser. Optional OMDb information uses its applicable personal/noncommercial terms.

See [release changelog](CHANGELOG.md), [Myra 3.0 implementation contract](docs/Myra-3.0-implementation.md), and [V2 implementation contract](docs/V2-implementation.md).


## Adding a directory provider

In Settings → Library, choose **Add a Provider**. Enter an HTTP or HTTPS directory or portal URL without credentials or query parameters. Choose **Discover**. The first page supplies directory links grouped by server. Expand a folder to load its children. Search filters the folders already loaded. A server checkbox applies to its listed links, including their descendants.

Review the selected folders and exclusions, then choose **Verify and save**. Myra validates every chosen root before saving the new sources in one batch. If another scan is active, turn off immediate indexing or wait for it to finish. Use Sources to manage the saved directories. Exclusions apply to library indexing. They do not restrict direct browsing.

Discovery requires HTML folder links. JavaScript-only directories and login forms are unsupported. Discovery reads up to 12 MiB per page. Additional hosts are contacted on explicit folder expansion or verification. The crawler skips excluded paths before adding child folders to the work queue, including when reusing cached listings.
