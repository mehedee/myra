# Sources, Downloaded, Transfers, torrent settings and Updates (macOS 4.0.0 port)

This note describes the pages and hooks that fill the shell described in `shell-and-settings-4.0.md`.

## Pages

| Page | Files | What it shows |
|---|---|---|
| Sources | `Pages/SourcesPage*`, `SourceCard.cs`, `SourceSummaries.cs` | Source cards (name, host, status, titles, media size, age of the last scan), then Browse for the open source: crumbs, count, Fuzzy, scope (This folder / All sources), List or Grid, reload, Download Selected. Global search shows Search Results. The inspector opens over the browser. |
| Downloaded | `Pages/DownloadsPage*`, `Views/OfflineView*` | Two segments. **In Progress**: the aria2 queue and the torrent transfers in one list, then Completed Today and Completed Torrents. **Library**: the Offline Library. The toolbar search (`Offline.Query`) narrows both. The bottom download footer is gone. |
| Transfers | `Pages/TransfersPage*`, `Torrents/TransfersViewModel.cs` | Transfers and Discover tabs, add bar, Now Streaming card, Active list, the one-time consent sheet and the Play / Download choice. |

## Torrent flow

```
link (paste, file, drop, command line, discovery result)
  └─ no consent ─► consent sheet ──Not Now──► nothing stored, nothing fetched
  └─ consent ────► job listed (no networking) ─► Play / Download choice
                      ├─ Play Now  ─► TorrentService.PlayAsync ─► MainViewModel.PlayTorrentAsync ─► existing player
                      └─ Download  ─► TorrentService.DownloadAsync (kept; copied to the download folder when done)
```

* `TransfersViewModel` wraps `AppServices.Torrents`. The service raises `Changed` on a worker thread; the view model
  coalesces that onto the UI thread and raises `Updated`.
* A discovery result needs consent before its `.torrent` file is fetched. The core does not gate that fetch, so the view
  model keeps the item until the user agrees.
* `Torrents/TorrentPlayerAdapter.cs` connects the player through its public events only: `PositionSaved` saves the resume
  point, `PlaybackEnded` starts the next episode, `BackToLibraryRequested` forgets a stream that is not kept.
  Torrent streams are skipped by Home history (`CreatePlayer`).
* Command line: `Myra.exe <magnet or .torrent>` and a drop anywhere in the window open the Transfers flow
  (`MainViewModel.OpenTorrentTarget`). Other targets still play.
* `MainViewModel.OpenTorrentLinkHandler` focuses the add bar; `ImportTorrentFileHandler` opens the file picker.
  `TransfersActiveCount` drives the sidebar badge. `TransfersSearchText` narrows the Active list.

## Downloads popover

`Shell/DownloadsPopover.cs` holds the toolbar ring (`DownloadsRingButton`) and the 340 px popover. Both read
`MainViewModel.DownloadOverview` (`Shell/DownloadOverview.cs`): running aria2 batches (preparing, queued, active, paused)
and unfinished torrents. The ring shows only while something runs.

## Settings

* `SettingsHooks.CreateTorrentSettings` returns a `SettingsRowList` of three groups: Privacy (consent and Review),
  Streaming (cache limit, seeding, upload limit) and Discovery Sources (Torznab). Values save as they change.
* `SettingsHooks.CreateUpdatesSettings` returns a `SettingsRowList` of the rows of the Updates group. Live checks are off
  in this build (`WindowsUpdateService.ChecksEnabled` is false), so Check Now is disabled with a tooltip that says why,
  and the status line says that Myra did not look. With a feed it shows Available, Downloading (bytes), Ready and Error,
  a release notes link, and Install and Relaunch behind a confirmation.
* Both hooks have defaults in `SettingsHooks`, so `App` needs no registration.

## Adapted from macOS

| macOS | Windows and Linux |
|---|---|
| Sheets (`.sheet`) | In-page overlays on the Transfers page; Settings Review is a small dialog window |
| Dashed add bar and add card | Solid add bar; the Add Source card keeps its dashed outline |
| `AppStorage("myraSourceLayout")` | `SourceLayout.txt` in the data folder (list or grid) |
| Return to Player (separate window) | Shown only while the embedded player holds a torrent stream |
| `ByteCountFormatter` | `Format.Bytes` (binary units) in the pages; core error texts keep decimal units |
| Drop on the page (`dropDestination`) | Drop anywhere in the window |
