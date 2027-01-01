# Changelog

## 5.4.0 (build 25) — 2027-01-02

- Add Send to TV in Settings > Library. Pair with Myra on an Android TV by a 6-digit code, then send the library over the home network when you press the button.
- The first send also takes your Watchlist, watched marks and playback positions. After that the TV keeps its own.
- A send continues when you close Settings, survives a short loss of Wi-Fi, and can be cancelled. The TV keeps its library when a send fails.
- macOS asks once for access to the local network. Nothing is sent without a press.

## 5.3.2 (build 24) — 2026-12-27

- Needs Attention clears a title once you accept or correct its match, and a duplicate once you choose which quality to keep. Choices saved in earlier versions count too.
- Unmatched lists only titles where a TMDB lookup found no match, not every title still waiting for a lookup.
- Accept looks up that title straight away, and Fetch Poster fetches the title you chose. Both say what happened.
- Accept All Confident saves at most about 5,000 files each time and says how many titles are left. A save that fails is reported, not shown as accepted.
- Offer a choice for duplicates with no quality in their file names.
- Keep the watchlist, rating, notes and collections of a title whose match you change in Needs Attention.
- Regroup large libraries in seconds after many corrections, where it could take minutes.

## 5.3.1 (build 23) — 2026-12-26

- Rebuild Settings as eight tabs: General, Appearance, Library, Playback, Downloads, Accounts, AI and Data. The highlight moves like droplets of glass, and the page slides in the direction of the tab you choose.
- Add Liquid Glass to the Myra window, Settings, Manage Library and the player controls. Choose Off, Frosted or Liquid Glass and how much shows through. macOS 14 and 15 show Frosted. Saved choices carry over. Reduce Transparency and Increase Contrast turn it off, and simpler effects are used on battery and during video.
- Make the window one flat sheet. Hide the sidebar completely or keep its icons.
- Put every service key in one Accounts tab. Keys already in the Keychain are used where they are.
- Replace Index Management with a Manage Library window: search and filter folders, act on several at once, test, edit or remove a source, and leave folders out of the library.
- Keep or delete single backups, delete those older than 7 days, or delete all. Clear the index, artwork or watch history, and reset settings. Each asks first and leaves files on disk and servers alone.
- New playback options: skip length, continue, ask or start again, when a title counts as watched, a countdown before the next episode, and subtitle size, colour and background.
- New download options: pause when free space is low (10 GB unless you change it), and what to do when all downloads finish. Sleep gives a 60 second warning.
- Also new: open at login, start page, a question before quitting during a download, poster size on every page, quality, rating and watched badges, a schedule for new folders and pausing indexing during video.
- After a return to 5.3.0, that version does not know which backups you chose to keep and may remove them.

## 5.3.0 (build 22) — 2026-12-25

- Use far less CPU during playback. Playback time now redraws only the seek bar, time labels and skip button, not the library behind the video.
- Scroll posters more smoothly and hold less memory. A covered Home lets go of its rows, bookmark buttons exist only when shown, and pictures leave memory when playback starts.
- Count every fast forward and rewind press. Quick presses now add up instead of returning to the same spot.
- Stop writing hundreds of megabytes of temporary files each time a large library reloads. The catalogue is now read in index order instead of being sorted again.
- Reload the catalogue during a scan only when files changed, and at most every 15 seconds. It used to reload after every 500 files. The folder list is kept in memory only while Index Management is open, and that sheet no longer searches every folder for each row.
- Reach posters with Tab, open them with Return or Space, and press B to add or remove the Watchlist bookmark.
- Put all Movies and TV Series filters in one row, with categories in a menu and one watched filter instead of two.
- Offer Update Metadata inside the Tonight box when no running times are known.
- Show thumbs and rating once on series pages, indexing progress only in the sidebar, and the page name and total once. The player's Stop button is gone; Back does the same.
- Choose a text size in Settings → Appearance. Faint text has more contrast, the seek bar is easier to grab and has a handle, and See All links and sheet titles match everywhere.
- Say Paused, not Buffering, after a skip while paused.
- Remove torrent search, streaming and transfers, with the Transfers page, Torrents settings, magnet link and .torrent file handling, and the bundled engine. Existing data in the profile's `Torrents` folder is left untouched, and any saved Torznab API keys stay in the Keychain until you delete them in Keychain Access.

## 5.2.0 (build 21) — 2026-12-24

- Discover directory links in Settings → Library → Add a Provider. Select linked servers, browse subfolders, review exclusions and optionally index the new sources immediately.
- Save verified sources together, preserve directory exclusions in library exports and skip excluded paths during indexing.

- Add Discovery v2, the shared recommendation spec in `docs/discovery-v2/` (also used by Android TV and the desktop app). Home shows Top Picks, "Because you watched", genre rows and Short on Time. Each card shows a match percentage and a reason.
- Add thumbs: Not for Me, I Like This and Love This!. Earlier likes, dislikes and star ratings are read as thumbs; they are never rewritten.
- Show the tagline, US certification, directors or creators, cast, TMDB rating and cached IMDb and Rotten Tomatoes ratings, thumbs and More Like This on title pages.
- See All has eight sorts with a reverse button, plus More Filters for unwatched, rating, runtime and release decade.
- Ask "Did you like it?" when the player closes after 70% or more of a title.
- Thumbs are saved in `DiscoveryPersonal.json`. A copy of `EntertainmentPersonal.json` is saved once as `EntertainmentPersonal.json.pre-discovery-v2.bak` before the first thumb, so an earlier version still opens the profile after a rollback.

## 5.1.2 (build 20) — 2026-12-24

- Put the movie synopsis beside its poster and group playback controls above a compact source summary. Choose alternate files with Change.

## 5.1.1 (build 19) — 2026-12-16

- Open the main window after an update. macOS names a saved window after the Swift types inside it; 5.1.0 changed those types, so macOS could not restore the window saved by an earlier version and Myra started without one. Myra now ignores saved window state and gives its window a fixed name.
- Add `Scripts/check-upgrade-launch.sh`, which installs one version over another in an isolated profile and checks that exactly one window opens.

## 5.1.0 (build 18) — 2026-12-16

- Add a sandboxed WidgetKit extension with Continue Watching in three sizes. The app writes a small snapshot without addresses, paths or credentials; a setting turns it off and deletes the snapshot.
- Play titles and exact episodes from Siri and Shortcuts, with on-device matching, questions when several titles match and clear answers when something is missing. Existing shortcuts keep working.
- Stop keeping old generations of the catalogue in memory: unchanged titles share storage between reloads, saved progress makes one change, and rows are read in batches. Needs Attention builds only the rows on screen.
- Hide the player header, controls and window buttons after two seconds in the window too. The options panel always floats; the docked mode is removed.
- Zoom and restore the window with a double-click on any header, following the system setting.
- Fade between sections, open title pages from the clicked poster, and respect Reduce Motion everywhere.
- Open `myra://` and magnet links in the existing window.
- Sign the app from the inside out in `Scripts/sign-app.sh`, which refuses a widget without its sandbox.

## 5.0.1 (build 17) — 2026-12-16

- Show the Close, Minimise and Zoom buttons again. Hiding the window toolbar also hid the title bar that holds them; 4.1.0 had the same fault.
- Add a test that opens the app's real scene and checks that the buttons are visible and clickable, including after fullscreen playback chrome is restored.

## 5.0.0 (build 16) — 2026-12-16

- Redesign the app around one next action: a full-width Now plate on Home, the Tonight time line with a draggable finish time, category tiles, and Recommended and Recently Added rows. Customise Home orders, hides and pins sections and categories.
- Add Suggest Another (⌘D) to Pick for Me. It ranks locally, respects the page's filters, and does not repeat a title until every match was shown.
- Play trailers inside Myra in a private web view (YouTube's embedded player). Missing tokens, missing trailers, embedding limits and network failures each have their own message. Trailers never touch playback history.
- Show a category from its first title, and add Other Languages. Movies and TV Series get their own pages with category chips.
- Replace title sheets with pages, and add window-wide Back and Forward that keep scroll position and filters.
- Rebuild the series page for long shows: a fixed summary, a season menu with progress, an episode strip, missing-episode gaps and season folders such as "S05" or "Season 5".
- Choose releases by resolution, then by the smallest known size, then by name. Saved choices and exact-file Resume are unchanged.
- Rebuild the player chrome with a chapter-cut seek bar, the finish time and one floating or docked panel with seven tabs. Escape closes the panel, then full screen, then the player.
- Add Open Quickly (⌘K), a grouped sidebar and a library status popover. Ask Myra moves to ⇧⌘K.
- Prepare smart-collection facts in parallel. On a generated library of 78,000 titles and 200,000 files the first shelf is ready in about 2.5 seconds.
- `Scripts/verify-update.sh` reads the expected version from the Xcode project.

## 4.1.0 (build 15) and 4.0.0

See [the 4.1 release notes](docs/release-notes-4.1.0.md): Watchlist, safety backups, automatic downloads, system integration, Insights, the compact catalogue database and torrent search.

## 3.0.4 (build 12) — 2026-10-26

- Redesign Home in the style of Apple's media apps: search ("Search or ask Myra") and Pick Something, Myra AI, Filters and More move into the window toolbar; filters open in a popover with an active-filter summary and Clear Filters; the sidebar is grouped into Watch Now, Library (Sources, Downloaded), Torrents (Transfers) and Myra (Settings).
- Show Tonight's pick as a wide backdrop banner that always gives a reason, and replace Continue Watching with an Up Next row of 16:9 tiles with progress and time left (Clear Up Next is in the row's menu).
- Slim the title cards: poster, title, year and rating, with Play and Watchlist on hover and the full action list in the ⋯ and right-click menus.
- Merge the Myra AI menu into Recommend for Tonight, Ask Myra and Make a Collection. A multi-word search offers "Ask Myra", which opens the assistant with that text; nothing is sent until you ask.
- Add a Tonight's pick banner to Home with Play/Resume, Another, and Why?, ranked locally from mood, time of day, time budget, viewing history, feedback and rating. No AI request is made.
- Add an "In the mood for" chip row with eight mood presets and a ranked mood shelf that respects current Home filters.
- Add More Like This, Less Like This, and Not Tonight feedback to the banner and card menus. Feedback is stored as optional personal data, so earlier profiles still load; import-merge combines it.
- Never suggest watched, disliked or dismissed titles, and never exceed an explicit time budget.

## 3.0.3 (build 11) — 2026-10-16

- Group Settings into six visible, named tabs while preserving the shared save behavior.
- Continue indexing after individual file/folder failures and commit each 500 valid video records to the main database; incomplete scopes are retained and only completed scans reconcile stale rows.
- Add experimental opt-in torrent discovery and transfers, including safe video selection, embedded VLC streaming, per-session networking consent, cache controls, and paused restart recovery.
- Point Sparkle and release-feed links at the canonical Myra GitHub repository.

## 3.0.2 (build 10) — 2026-10-10

- Add confirmed Continue Watching clearing across personal history, SQLite and Home cache; preserve finished/watched records and active playback.
- Hide empty Home shelves while searching and show a no-results message without resetting other filters.
- Integrate pinned Sparkle 2.10.0 for single-stream updates, daily background checks, manual Settings/menu checks, notes, progress and confirmed installation/relaunch.
- Require signed feeds and archive verification before extraction; disable unattended installs, unsigned-feed fallback and system profiling.
- Add local-only release-feed preparation using a Myra-scoped Keychain signing key. Nothing is published by build/preparation scripts.
- Retain ad-hoc distribution and document first-install, update hosting and recovery limitations.

## 3.0.1 (build 9) — 2026-10-07

- Fix sparse-library and mood-based AI picks: empty/default model filters no longer exclude titles, mood queries rank suggestions, and only request-backed constraints filter results.
- Keep explicit search constraints strict. Unknown runtimes remain eligible for picks; timed plans require a known runtime and show a specific budget/metadata message.
- Fix the first Pick window receiving an empty selection, prevent stale Home projections, and add Reset Home Filters when no unwatched title matches.
- Use Myra throughout source, namespaces, projects, schemes, tests, identifiers, scripts, documentation and both maintained platform branches.
- Add explicit, non-destructive profile migration with original data and credentials retained for rollback.
- Establish clean initial histories: `master` for macOS and `desktop-windows-linux` for the preserved desktop port. Archived history and previous release are kept outside the maintained repository.


## 3.0.0 (build 8) — 2026-10-07

- Introduce the Myra app name and AI workspace.
- Add all 16 on-demand AI experiences: picks, natural-language search, explanations, summaries, collection suggestions, similarity, comparisons, timed plans, preferences, mood tags, assistant, reviewed actions, grouping suggestions, completed-episode subtitle recaps, translations, and viewing insights.
- Add Apple on-device, OpenAI, Claude, and Disabled providers; model/settings UI, Keychain keys, separate cloud/history/subtitle permissions, cancellation, daily limits, caches, and estimated usage.
- Validate AI suggestions against indexed titles, reject unknown IDs and over-budget plans, select concrete episode versions, and preview/undo supported personal actions.
- Add local fuzzy Global search with exact toggle, Unicode normalization, typo/token tolerance, metadata aliases, bounded ranked retrieval, pagination, and backed-up schema-4 migration.
- Add four icon families with Light/Dark/Glass variants, a layered system icon, and a persistent runtime Dock selector.
- Add free-first nearby/cache/manual subtitles, explicit optional provider search, and OpenSubtitles.org browser fallback.
- Refresh the complete README, release build scripts, and native/fixture regression coverage.

### Compatibility

macOS 14+ remains the playback/library baseline; Apple AI needs macOS 26+ and available Apple Intelligence. Cloud generation requires a compatible model and the user's API account. Runtime icons affect Dock; Finder uses the primary signed icon. Personal distribution is ad-hoc signed, not notarized. Restore the pre-migration index backup or rebuild it when downgrading.

## 2.0.5 (build 7)

- Move Pick Something into a dedicated detail window with Another Pick and playback actions.
- Retain incremental/selective refresh with the existing index available during scans, per-folder scheduling, and streamlined card menus.

Earlier feature delivery and verification are documented in `docs/V2-implementation.md` as historical verification notes.
