# Myra

**A native macOS library and player for the movies and series on your own media servers.**

Point Myra at an h5ai, Apache or nginx folder listing. It indexes the videos, groups them into movies and series, helps you choose something, and plays it. You can also download titles and watch them without the source.

[Download the latest version](https://github.com/mehedee/myra/releases/latest) · Current release: **5.4.0 (build 25)** · [What's new](docs/release-notes-5.4.0.md) · [Changelog](CHANGELOG.md)

![The Movies page with one row of filters, sorting, cover size and a grid of titles](docs/screenshots/movies.png)

## Install

You need an Apple silicon Mac with macOS 14 or later.

1. Download **Myra.dmg** from [Releases](https://github.com/mehedee/myra/releases/latest) and drag Myra into Applications.
2. Open Myra. It is not notarized by Apple, so macOS may stop it the first time. Close the warning, then choose **Open Anyway** in System Settings → Privacy & Security.
3. Add your first folder in **Settings → Library → Add a Provider**.

Some features need something extra:

| For | You need |
| --- | --- |
| Downloads | aria2: `brew install aria2` |
| Posters, descriptions, running times and trailers | A free TMDB API Read Access Token |
| IMDb and Rotten Tomatoes ratings | An OMDb API key |
| Subtitle search inside Myra | An OpenSubtitles account and API key |
| On-device AI | macOS 26 or later with Apple Intelligence turned on |
| Cloud AI | Your own OpenAI or Claude API key |

Playback is built in, so you do not need VLC.

Myra checks for updates once a day while it is open. You can turn this off in **Settings → General**, or use **Check for Updates…** in the Myra menu. Updates are signed, and Myra asks before it installs one.

## Screenshots

These use a demo library, not a personal one. Myra draws the coloured covers when a title has no artwork. The player picture shows the controls without video.

### Home

![Home with the title to resume, the Tonight time line, category tiles and Recently Added](docs/screenshots/home-wide.png)

### A long series

![A series page with a season menu showing Season 1 of 22, an episode strip and the episode list](docs/screenshots/series-page.png)

<details>
<summary>Player</summary>

![The player with its controls and the Episodes panel, including an episode that is not in the library](docs/screenshots/player-panel.png)

</details>

<details>
<summary>Pick for Me</summary>

![Pick for Me showing one title with its reasons, Resume, Suggest Another, Details, Not Tonight and Close](docs/screenshots/pick-suggestion.png)

</details>

<details>
<summary>Ask Myra</summary>

![Ask Myra with a short summary of one title and suggested tags](docs/screenshots/myra-ai-workspace-result.png)

</details>

## Choose something to watch

- **Home** starts with one next action: resume, the next episode, or a good pick for now.
- **Tonight** lays out what fits into your evening. Drag the finish time, choose a mood, or shuffle. It needs running times, so it offers **Update Metadata** when none are known.
- **Pick for Me** suggests one title and says why. **Suggest Another** moves on without repeating, and **Not Tonight** hides a title for 18 hours.
- **Recommendations** include Top Picks, Because you watched, your genres and Short on Time. Teach them with Not for Me, I Like This and Love This! They are ranked on your Mac, without AI.
- **Movies** and **TV Series** have one row of filters: category, genre, language, year, quality, source, Hide watched, and more such as rating and running time.
- **Customise Home** hides, pins and reorders sections and categories.

## Keep track of your library

- Watchlist, collections, smart collections, private notes and watch progress.
- Series pages show progress by season and mark episodes that are not in your library.
- When a title has several files, Myra plays the highest resolution, then the smallest file. You can choose another or remember a quality for one title.
- **Needs Attention** lists unmatched titles, wrong matches, missing posters and duplicates. **Correct Match** fixes a title without renaming files.
- **Insights** shows your viewing hours and most watched titles.
- **Manage Library** searches and filters your folders, sets schedules for several at once, and leaves folders out of the library.
- Search tolerates typos and changed word order. It starts at three characters.

## Play

- Resume, chapters, speed, audio and subtitle tracks, timing offsets, aspect ratio, crop, deinterlacing, repeat and Picture in Picture.
- Autoplay for the next episode, with an optional countdown, and optional skipping of intros and credits that you have marked.
- Subtitles from the video, from files beside a download, from your own SRT, ASS, VTT or SUB file, or from OpenSubtitles when you search.
- Choose the skip length, when a title counts as watched, and the size, colour and background of subtitles.
- Trailers play inside Myra in YouTube's player. Myra looks one up only when you press Trailer.

## Download

- Choose files or whole folders. Myra keeps the folder structure, and aria2 resumes partial files.
- Pause, resume, retry, cancel and set speed limits.
- Optionally download new episodes of series you follow, within hours you set.
- Downloads pause when free space falls below a limit you choose. When all finish, Myra can show the folder in Finder or put the Mac to sleep.
- Titles are saved in `~/Downloads/Myra` unless you choose another folder.

## Send to a TV

- **Settings > Library > Send to TV** sends your library to Myra on an Android TV at home. Pair once with the 6-digit code on the TV, then press **Send to TV** whenever you want it updated.
- It needs the [Myra TV for Sony](https://github.com/mehedee/myra/releases/tag/tv-sony-v1.0.0) build. The TV and the Mac must be on the same network, with Myra open on the TV.
- The library goes straight from the Mac to the TV. It is encrypted with a key that only the two share. Pair on a network you trust.

## Use it with macOS

- A Continue Watching widget in three sizes.
- Siri and Shortcuts: "Play Dune in Myra", a numbered episode, or "Continue watching in Myra".
- Optional menu bar item, Spotlight results, Dock badge and notifications.
- Liquid Glass on macOS 26 or later, and a frosted look on macOS 14 and 15. You choose how much shows through, or turn it off.
- Light and dark themes, three text sizes, accent colours, and the Aperture, Spotlight and Ribbon M icons.

## Keyboard shortcuts

| Keys | Action |
| --- | --- |
| ⌘K | Open Quickly: find a title, page or action |
| ⌘F | Find |
| ⇧⌘P | Pick for Me |
| ⌘D | Suggest Another, in Pick for Me |
| ⇧⌘K | Ask Myra |
| ⌘[ and ⌘] | Back and Forward, or previous and next episode in the player |
| ⌘N | Add a source |
| ⌘R | Refresh the library |
| Tab, then Return or Space | Move to a poster and open it |
| B | Add the selected poster to the Watchlist, or remove it |
| Space | Play or pause |
| ← and → | Skip 10 seconds, or the length you chose. Hold ⌥ for 3 seconds or ⇧ for 60. |
| ↑ and ↓ | Volume |
| Esc | Close the panel, then full screen, then the player |

## Ask Myra

Ask for something to watch, a short summary, a comparison, a themed collection or a plan for the evening. Myra can also explain a pick, recap an episode from its imported subtitles, translate a description and suggest fixes for file names.

- AI runs only when you ask. Startup and indexing never use it.
- Apple's on-device model is the default. OpenAI and Claude are optional and may charge your account. You can also turn AI off.
- Suggested titles must exist in your library. Changes wait for you to press **Apply**, and offer Undo.
- AI answers can be wrong or incomplete. A recap may contain spoilers.

## Add your folders

1. In **Settings → Library**, choose **Add a Provider** and enter the address of a folder or portal page.
2. Choose **Discover**. Myra lists the linked folders by server. Select a whole server, or expand it and choose folders.
3. Review the selection and choose **Verify and save**. Myra checks every folder before it saves any.

Myra reads ordinary HTML folder links. Folders that need JavaScript or a login form do not work, and addresses must not contain a password. Myra does not get around a server's network restrictions.

After that, only folders that are due are checked, on a daily, weekly or manual schedule. You can keep using Myra during a scan. If a server is unavailable, its titles stay in your library, so a listed title may not always be playable.

## Your data and privacy

- Your library, history and settings stay in `~/Library/Application Support/com.mehedee.Myra/`. API keys are stored in the Keychain; add or remove them in **Settings → Accounts**.
- Myra backs up your watched state and preferences daily while it is open. Restore, keep or delete backups in **Settings → Data**, where you can also clear the index, artwork and watch history.
- Exports leave out API keys. They can include source addresses and viewing history, so keep them private.
- TMDB, OMDb and OpenSubtitles receive title details, never your media addresses.
- Cloud AI receives a short list of title details, never media addresses. Sharing history or subtitles needs separate permission.
- Quit Myra before you go back to an older version, and keep a copy of the folder above. An older version may not read a newer library index.

## Other platforms

- **Android TV:** Myra TV is in preview. Look for the releases that start with [Myra TV](https://github.com/mehedee/myra/releases).
- **Windows and Linux:** the source is on the [`desktop-windows-linux`](https://github.com/mehedee/myra/tree/desktop-windows-linux) branch.

## Build from source

Use the `master` branch and Xcode 27.

```sh
zsh Scripts/prepare-vlc.sh
xcodebuild -project Myra.xcodeproj -scheme Myra -destination 'platform=macOS' build
```

`zsh Scripts/verify-update.sh` formats and checks the code, runs the tests, and builds `dist/Myra.dmg`. Tests use separate data and never call paid AI. To prepare a release, follow [Release updates](docs/updates.md).

## Credits and licenses

- Playback uses [VLCKit](https://code.videolan.org/videolan/VLCKit) 3.7.3 (LGPL 2.1). Its license is included in the app.
- Updates use [Sparkle](https://sparkle-project.org), and folder pages are read with [SwiftSoup](https://github.com/scinfu/SwiftSoup).
- This product uses the TMDB API but is not endorsed or certified by TMDB. TMDB and OMDb data is for personal, noncommercial use.
