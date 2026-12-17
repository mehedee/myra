# Myra TV architecture

Myra TV is the Google TV edition of Myra. It reads the same h5ai, Apache and nginx
directory sources as Myra for macOS, groups files into the same titles, and continues the
same personal data (history, watchlist, watched, ratings, notes) imported from a Mac
export.

Target device: Haier 50P7 Pro (Google TV, 2 GB RAM, 4K panel, UI rendered at 1080p).
Every decision below favours low memory and smooth D-pad focus on that class of device.

## Modules

```
android-tv/
├─ core/    Pure Kotlin (JVM). No Android imports. Unit-tested on the JVM.
├─ player/  Android library. Media3 player screen, VLC hand-off, Watch Next.
├─ data/    Android library. Room, indexer, TMDB, setup server, archive import.
└─ app/     Android TV application. Compose for TV screens and navigation.
```

Dependencies: `app → data → core`, `app → player`. `player` does not depend on `core` or
`data`; `app` maps catalogue types to `player.PlaybackRequest`.

Package root: `com.mehedee.myra.tv`. Application ID: `com.mehedee.myra.tv`.

## Ownership of shared files

The lead owns `settings.gradle.kts`, the root `build.gradle.kts`, `gradle/libs.versions.toml`,
`gradle.properties` and these documents. A worker that needs a new dependency or a version
change makes the smallest edit, and names it in its report.

## core: parity with Myra for macOS

`core` ports these Swift sources from `Sources/Myra` on `master`. The Swift code is the
specification. Port behaviour exactly, including edge cases.

| Kotlin area | Swift source |
| --- | --- |
| Directory listing parser, URL boundary, media types, sort | `DirectoryService.swift`, `Models.swift` (`MediaFileType`, `DirectoryEntrySorter`) |
| `MediaIdentity` file-name parsing | `MediaMetadata.swift` (`MediaIdentity`) |
| Series folders and episode numbers | `Series/SeriesFolder.swift`, `Series/SeriesOutline.swift` |
| Grouping into titles, title IDs, sort keys, quality tokens | `EntertainmentModels.swift` (`EntertainmentGrouping`, `EntertainmentVersion`) |
| Best release choice | `PlaybackResolver.swift`, `Titles/TitlePlayback.swift` |
| Facets and filters | `HomeCatalogueEngine.swift` (`TitleFacetDerivation`, `HomeFilterEngine`) |
| Home categories | `HomeCategories/*.swift` |
| Fuzzy search | `FuzzySearch.swift` |
| Picks, moods, feedback | `MyraRecommender.swift`, `Home/PickSession.swift`, `Home/TonightPlanner.swift` |
| Export archive (schema 1) | `EntertainmentStore.swift` (`EntertainmentArchive`), `EntertainmentModels.swift` (`EntertainmentPersonalData`) |

Rules that must not drift:
- A title ID is the grouping key, for example `movie|dune|2021`, `series|the bear|`,
  `folder|<parent URL>|<name>` or `file|<URL>`. Watchlist, watched, ratings, notes,
  feedback and `titleQualities` are keyed by title ID.
- Playback history is keyed by the file URL string (`EntertainmentVersion.id`).
- Name normalisation folds case and diacritics with the POSIX locale and trims whitespace.
- Swift `Date` in the archive is encoded with Foundation's default strategy (seconds since
  2001-01-01) unless the Swift encoder sets another strategy. Check the encoder and match it.

Parity tests port the cases in `Tests/MyraTests` (SeriesFolder, CatalogueEngine,
FuzzySearch, MyraRecommender, DirectoryService) as JUnit tests.

## data

- Room database `myra.db`. Tables: sources, files, titles, versions, metadata, history,
  personal (key-value JSON blobs for sets and maps), home snapshot.
- A source's Home library is `sources.library`; null derives it from the name and address
  (`core` `SourceLibraries`).
- While the Myra player or VLC plays (`PlaybackGate`), indexing, TMDB lookups and catalogue
  rebuilds wait. A refresh never waits inside its worker: it saves at a folder boundary and
  returns `Result.retry()` with a linear backoff. A rescan keeps only the files of a folder's
  last listing, so a row that left it is removed even when the scan that saw it go stopped.
- Indexer: WorkManager unique work per source. At most 2 concurrent HTTP requests per run.
  Parse listings as a stream. Commit in batches of 500. Continue past failed folders and
  record source health. Only a completed scan removes stale rows.
- Catalogue reads are paged (`PagingSource`) or limited queries. Never hold the full
  catalogue in memory in the UI process.
- TMDB: bearer read token stored with `EncryptedSharedPreferences` (or Keystore-wrapped
  DataStore). Lookups are cached in Room; a failed lookup is cached with a retry time.
  Image URLs: `https://image.tmdb.org/t/p/w342` posters, `w1280` backdrops.
- Setup server: a small HTTP server on the TV (NanoHTTPD or Ktor CIO), bound to the LAN
  address, running only while the Setup screen is open, protected by a 6-digit code shown
  on screen. It serves one page to paste the TMDB token, add sources and upload a Myra
  export JSON. Uploads over 50 MB are refused.
- Import: replace or merge. A replace first writes a backup of the current personal data.

## player

- `PlaybackRequest(url, title, subtitle?, startPositionMs, durationHintMs?, httpHeaders,
  externalSubtitleUrls, introRange?, chapterMarks, nextUp?, creditsStartMs?, versions)` and a
  `PlaybackResult(url, positionMs, durationMs, completed, playedNext)` callback. `onResult` can
  fire more than once per URL; the latest value wins. Switching version means the app starts a
  new request with the chosen URL and position.
- Media3 ExoPlayer with hardware decoding, tunnelled playback where the device supports
  it, `VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS` frame-rate matching, and audio
  passthrough where the TV reports support.
- VLC hand-off: package `org.videolan.vlc`. Intent `ACTION_VIEW` on the URL with
  `video/*`, extras `title`, `position` (ms), `subtitles_location`, and read the result
  extras `extra_position` and `extra_duration`. Used when the user chooses VLC, or
  automatically when Media3 reports an unsupported track format or decoder failure.
  Verify the extras on the device.
- Watch Next: `androidx.tvprovider` `WatchNextProgram` entries for in-progress titles and
  next episodes. Remove an entry when a title is finished.

## Memory and performance budget

| Item | Budget |
| --- | --- |
| Coil memory cache | 15% of the app heap |
| Poster decode | card size (about 200 x 300 px), `RGB_565` |
| Backdrop decode | at most 1280 px wide |
| Blur | none; gradient scrims instead |
| HTTP concurrency, indexer | 2 |
| Catalogue in UI memory | paged; no full list |
| APK | no native libraries; R8 and resource shrinking on release |
| Startup | baseline profile; Home from the saved snapshot first |

Measure on the device: cold and warm start time, jank during fast D-pad scrolling
(`adb shell dumpsys gfxinfo`), and peak PSS (`adb shell dumpsys meminfo`).
