# Myra TV for the Sony TV (Android 12)

Status: approved on 2027-01-02. Built with the changes that the plan lists.
Branch: `tv/sony-android-12`, from 0.6.0 (`f06bc82`).
Preview: `docs/artifacts/myra-tv-home/index.html` in the main checkout (local only).

## Intent

One personal TV, one household. The Mac already reads and matches the whole library, so the TV should not do that work again. The TV opens a finished library from disk, plays films, and keeps its memory free for video.

## What was asked

| Request | Design |
| --- | --- |
| Lightweight background scheduler for updating and monitoring servers | A small job checks whether the 4 servers answer. It never reads folders. See "Server check" |
| Built-in player with VLC-like controls | The existing Media3 player with a VLC-like control bar. See "Player" |
| English default for audio and subtitles | Already the default in 0.6.0. Kept, and protected by tests |
| Refresh one folder at a time | One queue, one connection, one folder. See "Refresh on the TV" |
| Mac can push a fresh library while the app is open | "Send to TV" on the Mac. See "Send from the Mac" |
| First index comes from the Mac | The TV has no full scan at all |
| Keep memory free, store the library on disk | One SQLite file, read a page at a time. See "Library on disk" |
| No daily refresh | The timer is removed. Only a button press or a Mac push changes the library |

"Background scheduler for updating" and "no daily refresh" pull in different directions. This design reads them together as: the background job **monitors**, and only you or the Mac **update**.

## Goals

1. Home is usable without building or loading a list of all titles into memory.
2. The first library arrives from the Mac in one transfer.
3. A failed or interrupted update never damages the library that is already there.
4. Watch history, Watchlist and resume points survive every update.

## Non-goals

- Two-way sync of history between Mac and TV.
- Adding servers on the TV. The 12 folders are built in.
- Franchises, Insights, Collections, Tonight, World, recommendations, TMDB lookups, match fixing and Customise Home.
- The public Myra TV release. This build does not merge back.

## What would make this a failure

- The TV app is closed by Android for using too much memory during a film.
- An update loses a resume point.
- The library is empty or broken after a Wi-Fi drop.

## Evidence

Measured on 2027-01-01 from the Mac library, read-only. Times are from the Mac, not the TV.

| Fact | Value |
| --- | --- |
| Library | 21,239 titles, 193,034 files, 34,260 folders, 12 channels, 4 servers |
| Trial library file | 32 MB on disk, 8.5 MB compressed for sending |
| One page of a channel (40 titles) | 0.1 ms |
| Search by word | 0.2 ms |
| Longest series (1,414 files) | 7.6 ms |

The 8 files that appeared on 27 December show how a small refresh can find new titles:

- All 7 films changed the date of their year folder, including one added to (2022). Comparing dates finds them without reading the other film folders.
- The new *Dexter: Resurrection* episode changed only its season folder. The show's folder still said 31 October. A channel check cannot see it, so a series needs its own check.

0.6.0 was built and measured on the Mac's Java runtime, not on Android:

| Fact about 0.6.0 | Value |
| --- | --- |
| Full title list of 20,000 titles | 11 MB held all the time, 18 MB at the peak of a rebuild |
| One full rebuild of the list (17,000 titles) | about 0.45 s and 520 MB of short-lived allocations |
| Loading the saved list | 41 ms and 28 MB of allocations |

So the list itself is a modest cost. The rebuild after each change is the heavy part. The disk library removes both.

The refresh sample is small. The first two weeks of use will show whether the dates stay reliable.

## Approaches

| Approach | Trade-off | Result |
| --- | --- | --- |
| A. Keep 0.6.0 and fill its database from the Mac | Least new code, and keeps typo-tolerant search. Holds about 11 MB for the title list and rebuilds it after each change | Workable fallback, but not the disk-first library that was asked for |
| B. New disk-backed library under the existing player, design and remote handling | More work in the data layer. Reuses the tested parts that matter | **Recommended** |
| C. New app | Full control. Throws away a working player and remote navigation | Rejected |

For sending, a button in Myra for Mac was chosen over a separate script or a USB file: it has the library open already and can show errors.

## Design

### App identity

- Application ID `com.mehedee.myra.tv.sony`, label "Myra". It installs beside the public app and never replaces it.
- The in-app updater is removed, so a public release cannot overwrite this build. Updates install over USB or network debugging.
- The repository is public, so the APK holds no server address. The channels, with their addresses, come inside the library that the Mac sends first. (Changed after approval: the first draft read them from an untracked build file.)
- The build needs its own signing key, kept outside the repository. You create it.

### Library on disk

Two files with separate jobs:

| File | Holds | Who writes |
| --- | --- | --- |
| `library.db` | Channels, titles, files, folders, search index | Replaced by the Mac; small edits by a TV refresh |
| `myra.db` (existing) | History, Watchlist, watched, track choices, settings | Only the TV, and the first Mac push |

- Titles keep the keys used today (`movie|dune|2021`) and history keeps the file URL, so both survive a replaced library.
- Lists read 40 titles at a time and keep at most 3 pages. Nothing holds the full list.
- SQLite cache: 2 MB. Image memory cache: 10% of the app's memory, emptied when a film starts and when Android asks for memory back. Image disk cache: 100 MB.
- Search uses SQLite's built-in FTS4, which needs no added library. It matches the start of words in any order. **It does not correct typos**, which 0.6.0 does by keeping all names in memory.

Tables: `meta`, `channels`, `folders` (path, modified date, last read, artwork), `titles`, `channel_titles`, `files`, `search`. `meta` holds a format number, build ID, build time and counts. The TV refuses a format it does not know.

### Send from the Mac

1. Myra on the TV announces itself on the home network while it is in front.
2. In Myra for Mac, **Settings → Library → Send to TV** lists the TV.
3. The first time, the TV shows a 6-digit code and you type it on the Mac. Both keep a shared key; the code is not used again.
4. The Mac builds the library file, compresses it and sends it.
5. The TV writes it straight to disk, checks it, then swaps it in.

Rules:

- Every request is signed with the shared key and covers the file's checksum. Five wrong codes lock pairing for 30 seconds, as the setup page does today.
- The code is never sent over the network; each side proves it knows it. Signing stops tampering but does not hide the content: someone already on your home network could read the titles and history being sent. This is accepted for a home network. Passwords and API keys are never sent.
- The receiver runs only while the app is in front. During a film it answers "busy" and the Mac says so.
- Before the swap the TV checks size limits, free space, checksum, format number, SQLite integrity and that all 12 channels exist. Any failure keeps the current library.
- The swap is one rename. The previous file stays until the next good update, and Settings can go back to it.
- Sending the same build twice does nothing. If the connection drops after the swap, the Mac asks the TV which build it has before trying again.
- If the TV read a folder more recently than the Mac did, those rows are carried into the new library.
- The first push also sends history, Watchlist and watched marks. Later pushes send the library only.
- The Mac sends only when you press the button. Automatic sending can come later.

On the Mac this needs two Info.plist entries for local network discovery. It is developed on its own branch from `master`.

### Refresh on the TV

- **Channel → Check for new.** Reads the channel's top folder, compares dates, and opens only folders that are new or changed. It goes as deep as the changes go.
- **Series page → Check for new episodes.** Reads the show's folder and every season folder, because dates above them do not change.
- One folder at a time, over one connection. Each folder is saved before the next is read. You can stop it, and it stops by itself when a film starts.
- A folder that cannot be read keeps its titles. Titles are removed only when their folder was read and they are gone.
- New titles use the same naming rules as the Mac (`core`). They have no TMDB details until the next Mac push.
- A check runs only while the app is open.

### Server check

- WorkManager runs it about every 6 hours, and once when the app opens if the last result is older than 15 minutes.
- One small request to each of the 4 servers, 5 second timeout, no retries. It skips while a film plays.
- It stores up or down and the time. Channels shows a dot, and Settings shows the last answer.
- It never reads folders, changes the library or wakes the TV.

### Player

The Media3 engine, resume, next episode, skip buttons and sleep timer stay. The control bar becomes VLC-like:

- **Bar:** Audio and subtitles, Previous, Back 10 s, Play or Pause, Forward 10 s, Next, Picture, More.
- **More:** speed, jump to time, chapters, sleep timer, subtitle delay and style, file info, open in VLC.
- **Picture:** Fit, Fill, Stretch, 16:9, 4:3.
- **Remote, unchanged:** OK pauses, Left and Right seek, holding seeks faster, Down opens the bar, Back hides it.
- **Language:** English audio, else the original. English subtitles, else none. A track you pick is remembered for that title or series.
- **Audio delay is left out.** Media3 has no simple control for it. Use "Open in VLC" for those files.
- Files the TV cannot decode still open in the VLC app. The library has 3,435 AVI files and about 82,000 HEVC files, so samples of both are tested first. If too many fail, building VLC's engine into the app becomes a separate decision, because it adds a large dependency.

### Screens

Home (resume, Continue Watching, Channels, Watchlist, New), Channels, Search, Settings, Film, Series, Player, and First start, which waits for the Mac. Hindi, South and Korean channels are treated like every other channel.

### What is removed

The full indexer, daily refresh, in-memory catalogue and its cache, TMDB client, recommendation and franchise engines, phone setup page, in-app updater and the screens listed under Non-goals. Each is removed only after its replacement works.

## Error handling

| Case | What happens |
| --- | --- |
| No library yet | First start shows the steps and the TV's name |
| Transfer stops half way | The partial file is deleted; the current library stays |
| Not enough space | Refused before the transfer starts, with the space needed |
| Library file damaged on disk | The previous file opens; otherwise First start. History is not touched |
| Server down | Its channels can still be browsed; Play explains which server is down |
| File gone from the server | "This file is no longer on the server", with Check for new |

## Testing

- **Unit:** file format, each refusal reason, swap and rollback, carried-over folders, date comparison (using the 27 December cases), signing, server check, language defaults.
- **Contract:** one small library file made by the Mac code is read by the TV tests, so the two cannot drift apart.
- **On the Sony TV:** memory in Home and during a film, cold start, a dropped Wi-Fi transfer, and sample H.264, HEVC 10-bit, AVI and AV1 files.

Memory targets, to confirm on the TV: under 150 MB in Home, and no growth after opening 20 titles. These are targets, not measurements.

## Order of work

Each stage ends with something you can try.

1. Build and run 0.6.0 unchanged on the TV. Record memory and sample playback.
2. Identity, built-in channels, `library.db` and the receiver, tested with a file made by a script.
3. Send to TV in Myra for Mac.
4. Home, Channels, Search and Settings on the disk library. Remove the old parts.
5. VLC-like player bar.
6. Check for new, and the server check.

## Risks and rollback

- **Memory on the real TV is unknown** until stage 1.
- **The Mac app changes too.** Stage 3 touches `master`, which has uncommitted work today. It gets its own worktree.
- **Fixes from the public TV app will not merge easily** once old parts are gone.
- **Rollback:** uninstall this app. The public app, the servers and the Mac library are untouched.

## Decisions made for you

Say so if any is wrong:

1. The background job only monitors; it never updates.
2. Search loses typo correction to save memory.
3. History goes from Mac to TV once, on the first push.
4. The Mac sends on a button press, not automatically.
5. VLC-like controls on the current player, not VLC's engine.

## Open, not blocking

- Whether the servers keep subtitle files beside films. Neither app records them today.
- The TV's exact model, memory and processor.
