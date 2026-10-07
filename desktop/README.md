# SamBD for Windows and Linux

A Windows and Linux port of SamBD, the h5ai/Apache/nginx directory browser, streamer and
downloader in this repository. The macOS app (repository root) is SwiftUI + VLCKit and runs only on macOS.
This port uses .NET 10, [Avalonia](https://avaloniaui.net/) and [LibVLCSharp](https://code.videolan.org/videolan/LibVLCSharp),
and drives the same [aria2](https://aria2.github.io/) download engine.

## Install on Windows

1. Download `SamBD-win-x64.zip` (build it with `build/package-windows.sh`).
2. Extract it, then run `SamBD.exe`. libVLC and `aria2c.exe` are included; nothing else to install.
3. The build is not code-signed. If SmartScreen appears, choose **More info → Run anyway**.

Windows 10 or 11, 64-bit.

## Install on Linux

1. Install libVLC and aria2 from your distribution:
   - Arch: `sudo pacman -S --needed aria2 libvlc vlc-plugins-base vlc-plugins-video-output vlc-plugin-ffmpeg vlc-plugin-matroska vlc-plugin-pulse`
   - Debian/Ubuntu: `sudo apt install aria2 libvlc5 vlc-plugin-base vlc-plugin-video-output`
2. Build with `build/package-linux.sh`, then extract `SamBD-linux-x64.tar.gz`.
3. Run `./install.sh`. It installs for your user only, adds a `sambd` command and an app-menu entry.
   `./uninstall.sh` removes it.

x86-64. Runs under X11, and under Wayland through XWayland.

## Features

| Area | Status |
|---|---|
| Sources (h5ai, Apache, nginx listings), boundary checks, breadcrumbs, sort by name/date | Ported |
| Current-folder filter and Global search over a persistent SQLite index (24 h auto refresh) | Ported |
| Folder downloads through aria2: hierarchy kept, pause/resume/cancel/retry, resume after restart | Ported |
| Embedded player (libVLC): resume, English audio/subtitle defaults, natural-order auto-next, repeat, speed, subtitle files, fullscreen, keyboard | Ported |
| Open in external VLC, copy link, reveal in Explorer, light/dark theme | Ported |
| `SamBD.exe <url-or-file>` plays a video directly | New |
| Home (shelves, filters, Pick Something), Details, Watchlist/Collections, followed shows | Ported |
| OMDb/TMDB metadata, Correct Match, OpenSubtitles search, release versions and chooser | Ported |
| Index Management (daily/weekly/manual schedules, staged refresh, full rescan), schema v3 index | Ported |
| Offline Library, Personal Library export/import (macOS-compatible JSON), playback preferences, intro/outro markers | Ported |
| API keys | Stored with DPAPI on Windows (Keychain on macOS), 0600 file on Linux |
| Followed-show notifications | In-app toast on Windows, `notify-send` on Linux |
| "Play on Sam Online" (Apple Shortcuts) | Dropped (macOS only) |

## Layout

```
src/SamBD.Core     Platform-neutral logic ported from the Swift sources in ../Sources/SamBD (parsing, search, index, aria2, playback rules)
src/SamBD.App      Avalonia desktop app (windows, view models, libVLC player)
tests/             xUnit tests for SamBD.Core, plus end-to-end media and listing-server scripts
tools/SamBD.UiCheck  Headless end-to-end checks against a live listing server, real aria2 and real libVLC
build/             Windows and Linux packaging, Linux installer, packaged-app smoke test
```

## Update an installed copy (from WSL)

`./build/update-windows.sh [install-dir]` builds the zip, closes SamBD, keeps the old folder as `<install-dir>.previous`, copies the new build in and starts it again.
The first start of 2.0.5 migrates the index to schema v3 and keeps `LibraryIndex.sqlite.v2-backup`; older builds cannot open a v3 index, so restore that backup before rolling back.

## Build

Needs the .NET 10 SDK.

```sh
dotnet test tests/SamBD.Core.Tests     # unit tests
./build/package-windows.sh             # builds dist/SamBD-win-x64.zip (from Linux, macOS or Windows)
./build/package-linux.sh               # builds dist/SamBD-linux-x64.tar.gz
```

On Windows: `powershell -ExecutionPolicy Bypass -File build\package-windows.ps1`.

## Verification

- `tests/SamBD.Core.Tests`: 63 unit tests ported from the Swift test suite, plus Windows filename rules.
- `tools/SamBD.UiCheck`: starts the real app headlessly against `tests/e2e/listing_server.py`
  serving media from `tests/e2e/make_media.py`. It checks browsing, search and indexing, real aria2
  downloads (pause, resume across an aria2 restart, content match), and real libVLC playback
  (auto-next, repeat, English tracks over French defaults, resume, command-line play).
- `build/smoke-windows.ps1`: on a Windows machine, launches the packaged `SamBD.exe` with a video URL,
  checks that the main and player windows open and that the app exits cleanly, and saves a screenshot.

## Data locations

| What | Windows | Linux |
|---|---|---|
| Sources, downloads, settings | `%APPDATA%\SamBD\SamBD.json` | `~/.config/SamBD/SamBD.json` |
| Search index, resume points | `%APPDATA%\SamBD\LibraryIndex.sqlite` | `~/.config/SamBD/LibraryIndex.sqlite` |
| Player preferences | `%APPDATA%\SamBD\PlayerPreferences.json` | `~/.config/SamBD/PlayerPreferences.json` |
| Personal library, folder schedules | `%APPDATA%\SamBD\EntertainmentPersonal.json`, `IndexPolicies.json` | `~/.config/SamBD/` |
| API keys | `%APPDATA%\SamBD\Secrets\` | `~/.config/SamBD/Secrets/` |
| Subtitle cache | `%LOCALAPPDATA%\SamBD\Cache\Subtitles` | `~/.cache/SamBD/Subtitles` |
| Downloads (default) | `Downloads\SamBD` | `~/Downloads/SamBD` |

## Licences

libVLC is LGPL 2.1 and aria2 is GPL 2. Both are shipped unmodified as separate files, and their licence texts are in `licenses\`.
