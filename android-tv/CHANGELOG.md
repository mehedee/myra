# Myra TV changelog

## Sony 1.0.0

A separate, lighter app for one Android 12 Sony TV. It installs beside the public Myra TV and starts again at 1.0.0.

- The library comes from Myra for Mac, over the home network, and stays on disk. The TV no longer reads whole servers or looks titles up.
- Home, Channels, Search and Settings as tabs. Each of your servers' libraries is a channel.
- Check one folder or one series for new files from the TV. Nothing is refreshed by itself.
- A light check, at most every 6 hours, only asks whether the servers answer.
- English is the first choice for audio and subtitles, and can be changed.
- The player has a VLC-like bar: tracks, previous, 10 seconds back and forward, play, next, picture and more.
- Removed for memory: recommendations, Tonight, franchises, Insights, collections, TMDB lookups, phone setup and the in-app updater.

## 0.6.0

Myra TV gets the look of Myra for Mac, and Movies and Series now suggest what to watch.

- A new look: planes of colour from the artwork, wide titles, neutral dark colours and clean posters, as on the Mac.
- Movies and Series open on one suggestion with a reason: Play, Suggest another or Details. Rows of picks and genre tiles follow. There are no filter rows any more; All movies and All series are one step further.
- One Filter and sort button on every grid: category, genre, language (also unknown), year, quality, library, source and more, with counts that follow the other filters. Filters no longer stay on by themselves.
- Tonight: Home lays the evening out on a time line and shows when each title ends. Set a finish time or a mood, shuffle, or show it as a list.
- Calmer title and series pages: three controls each, the rest under More. Thumbs and stars share one Rate panel.
- Genres, ratings and posters for well-known titles arrive in minutes, from TMDB's public lists. Nothing about your library is sent.
- Settings, Favourite genres: pick the genres you want, and they come first on Home, on Movies and in Tonight. A mood picked for the evening still wins. Real thrillers go before comedies and dramas that TMDB also calls thrillers, and cards name your favourite genre.
- Fixed: a film that was opened for a minute counted as taste, and "You often watch" named a genre after one film. A film now counts from a fifth of its length, and "often" needs three titles.
- Collections: make, rename and delete your own, and add a title from its menu or page. Smart collections fill themselves by rules and can show on Home.
- Needs Attention lists titles without a match, with a wrong match, without a poster, or saved twice.
- Insights shows your hours, streak, top genre and most watched titles.
- Settings are in groups. Clear Continue Watching there, or remove one title from its menu; files, watched marks, watchlist and collections stay.
- Merging a backup keeps cleared titles cleared. Replacing with a backup brings everything back.

## 0.5.0

Follow, notes, a quality for each title, automatic refresh, and more player choices.

- A series page has Follow, Watchlist and More. Follow puts new episodes of the series on Home; what is there when you follow does not count as new, and opening the series marks its episodes as seen. Hold OK on a series card to follow it too.
- Write, change or delete a private note on the title page (under More for a series).
- "Always play in" sets the resolution a film or a series plays in: under Versions for a film, under More for a series.
- Sources are read again by themselves, daily by default, while Myra is open and never during a film. Settings, Sources, Automatic refresh: Daily, Weekly or Manual only.
- Settings, Player: Autoplay next episode, Skip intros and credits by itself, and Default speed. A Mac export brings and carries these. A speed picked in the player now stays for the next episodes.
- The player has a Picture and skip button: Fit, Fill or Stretch, and where the intro and the credits are, for one episode or for the whole series.
- Fixed: a TMDB token that TMDB refuses was shown as "Saved" and every lookup stopped without a word, so titles had no artwork, genres, languages or ratings. Settings now says so, and the setup page does not save such a token. The short API Key works as well as the long token.
- Fixed: intro and credits times from a Mac export were never found, because the Mac files them by name and the TV looked for the address.
- Merging a Mac export keeps the player choices of this TV.

Home and Movies use the same categories as Myra for Mac, in place of one row per server library.

- Home has a Browse row with a tile for each category: English Movies, Anime, Other Languages, TV Series, Documentaries, and Kids and Family. A tile opens a page with every title of the category, how titles join it, and Pin to Home.
- A category with 8 titles or more also has a row on Home. One that you pin has a row whatever its size.
- Hindi Movies and Korean Series stay off Home, as before. Pin one, or show it in Customise Home, to put it there. The World page is unchanged.
- The order of Home follows the Mac: Continue Watching, Tonight's pick, Browse, New Episodes, recommendations, New on your servers, Franchises, Watchlist, Top rated, IMDb Top 250, Latest Releases, collections, then the categories. An order, pin or hidden category from a Mac export applies here too.
- The rows for each server and the seven fixed genre rows are gone from Home. The server libraries are under Filters, Library in Movies and Series.
- Movies and Series start with category chips and their counts. "Language unknown" lists the films that nothing gives a language.
- A film from a source such as "Sam English Movies" counts as English before TMDB knows it.

## 0.4.0

Discovery: rows that find something to watch on your servers, thumbs, ratings, credits and trailers.

- Home shows Top Picks, up to 3 "Because you watched" rows, up to 5 rows for the genres you watch most and Short on Time, after Continue Watching. Each card shows a match percentage. A row with fewer than 4 titles is hidden, and a title appears in one row only. Everything is ranked on this TV; nothing is sent anywhere.
- Thumbs: Not for me, Like and Love. Your earlier likes, dislikes and star ratings count as thumbs; they are never rewritten.
- The hero shows the tagline, plot, match, rating and age rating, with Play, Trailer and thumbs. On the hero, Right from Play moves to Trailer. A focused card shows its info after 600 ms.
- Title and series pages show cast, creators, ratings and More Like This. Trailers open in the YouTube app, or in the browser when it is missing.
- See All has 8 sorts and filters that combine. The Year sort is now Release date.
- "Did you like it?" appears after you finish a title.
- A title with an unknown runtime counts as 110 min (film) or 45 min (episode) instead of being left out of time-based picks. A dismissed pick stays hidden until the later of 18 hours or the next 05:00.
- After the update, details are fetched again from TMDB in the background, in batches.
- Thumbs are kept in a separate `myra-discovery.db`, so an older version still opens your data.

## 0.3.1

Franchises: Marvel, DC, Harry Potter, Star Wars, the YRF Spy Universe and 70 more film series and universes, on Home and in Movies.

Franchises: films and series that belong together, in one place.

- A "Franchises" row on Home after "New on your servers" (move or hide it in Customise Home) and a Franchises tab in Movies, with region chips, Universes and Film series, "Unwatched only" and a sort by most recent, most titles, release year or name. Movies has the tabs only when at least one franchise exists, hidden ones included, so hiding every franchise never takes away the way back to them. Customise Home lists the Franchises row only when at least one franchise exists.
- A franchise page lists every entry in release order, or in story order when the franchise has one. It shows how many titles on your servers you watched, greys what is not on your servers or not out yet, and "Play next unwatched" skips the missing ones. Cards say how many films the franchise has in all.
- A film's page and a series' page say "Part of <franchise> · #n"; a film's page also shows what comes next.
- The Home row shows no World title (Hindi, South Indian, Bangla, Korean): a franchise whose titles on your servers are mostly World titles stays off Home, and the others count, play and pick "next" from their other titles only. The Franchises tab and a franchise page still list everything.
- Two copies of one film on your servers count once: either copy's TMDB facts put it in a franchise, watching either copy marks it watched, and both copies get the "Part of" link. Shorts that a TMDB collection or the curated list names are never counted as missing films. "Play next unwatched" skips a title you turned down, as the card does.
- Hold OK on a franchise card for Mark all watched or Hide this franchise. Hidden franchises are listed under Filters on the Franchises tab and in Customise Home; OK on one shows it again.
- Franchises come from a curated list and from TMDB collections, and need a TMDB token. The facts are looked up in the background and kept on this device.
- A title or collection that TMDB fails to answer is retried after 1 hour, then 6 hours, 1 day and 7 days, and no longer holds up the others. When TMDB asks Myra to slow down (HTTP 429), Myra waits for its Retry-After time before any TMDB request, and a request is never sent once playback has started. The franchise backfill gets a share of the TMDB requests while new titles are still being looked up. Franchises are no longer worked out again after each play or personal change.

## 0.3.0

A new player: English audio and subtitles first, remembered track choices, quick controls, subtitle styles, sleep timer, Skip buttons and an Info panel. VLC now plays from Myra and keeps your progress.

- Films and episodes play with English audio when the file has an English track, and with English subtitles on when it has English subtitles. A file with no English audio keeps its own audio; a file with no English subtitles shows none. A forced subtitle track is used only when it is the only English one. A track with no language set but titled "English" counts as English.
- Settings keep a preferred audio language (English or the file's own) and a preferred subtitle language (English or off). VLC's intent cannot take a language, so for VLC only the sidecar subtitle in the preferred language is passed on.
- Myra remembers the audio and subtitle track you pick, or subtitles off, for each title. For a series it applies to the next episodes, even when their tracks come in another order. The picks stay on this device and are not part of an export.
- Subtitles have a style: five sizes, white, yellow, light grey or cyan text, no edge, outline or drop shadow, a background from none to 100% in steps of 25, and a height. The first style follows the Android caption settings. The old four sizes keep their look. Settings has a Subtitles page with a live preview over a film frame (English, Bangla or Hindi sample) and the preferred audio and subtitle languages; Left and Right change a value.
- A sleep timer pauses playback when it ends. The menu lists Off, the end of this episode or film, 15, 30 and 60 minutes, and shows when each one stops. The Sleep timer button shows the minutes left. "End of this episode or film" pauses after the item and does not start the next episode.
- When the end of an episode would be the third transition in a row without a key press and 90 minutes have passed, Myra asks "Still watching?" between episodes, in place of the Up Next card, and never in the middle of a scene. "Keep watching" plays the next episode; "Stop here" leaves the player. A key press during the film starts the count again.
- The player has a list of the audio and subtitle tracks with language, codec, channels and the forced and default flags, for the quick menu.
- The player overlay has a seek bar with chapter marks and a time bubble that shows the new time, the jump and the chapter, and five labelled buttons: Audio, Subtitles, Speed, Sleep timer and Info. Down from the film shows them with Audio focused. Audio and Subtitles open one sheet with both lists; it lists "First in the file" and "Remembered for this series", a "Prefer English audio" switch and a "Sync and style" page. The old six-tab options panel is gone; the versions and "Play in VLC" are under Info.
- Cards and the title page show a language badge when a release has two or more audio languages, original language first. The title page says which audio and subtitle language will play: English audio if there is any, and English subtitles whenever they exist. After a release has played, the badge and the title page use the audio languages that the player found in the file (kept on this device, not in an export); before that they read the file name.
- Skip Intro takes focus at once and hides after 8 seconds. OK skips. Play/Pause still pauses. Skip Credits appears only when a marked scene follows the credits (an outro in the Mac export that ends before the film does); the Up Next card waits until that scene. Otherwise the Up Next card shows, with "Watch credits" in place of "Cancel". The Up Next card says which audio and subtitles the next episode plays with.
- The Info button opens a panel at the right: a verdict line, the live numbers that the player can measure (buffer, bit rate, dropped frames, connection speed; any it cannot give is left out), the file details and the best fix as the focused action. Version (a list of releases) and "Play in VLC" are in it.
- Home keeps one backdrop on screen until the next is ready, and drops requests it no longer needs. Titles without a backdrop show a sharp poster over a soft blurred copy.
- The focused card grows 6% upward with a cached focus ring. Spacing above the Movies grid and in Continue Watching rows is tighter.
- "Play in VLC" opens VLC in its own task, so VLC on Google TV no longer restarts its player and stops the film.
- Myra saves where you stopped in VLC by reading VLC's media session. This needs notification access for Myra: Settings → Player → Track progress in VLC. Without it, VLC plays but your saved position stays as it was.
- If the TV has no notification access screen, the Settings row shows the adb command that grants it.
- Myra no longer marks an episode watched from another episode's VLC session or from a session that VLC closed. Watching a minute or more below the saved position in VLC now saves it. Granting notification access after VLC started still tracks the run.

## 0.2.2

VLC plays films from Myra again, resume is safer, and titles show the right language and year.

- After a resume that the Myra player could not honour, watching the film to the end now marks it watched and moves Up Next on. A short saved position, such as 20 seconds, that lands at the start is now noticed too, and the saved position is kept.
- A failed or cancelled VLC run no longer touches your history. It cannot move a title's resume point or another release's.
- If VLC refuses its player screen, Myra tries VLC's start screen once before it reports a problem. "Play from the start" now really starts at 0.
- The World pages and the Language filter use the same language: TMDB first, else the folder or file name. A film in a Hindi, Bangla, South Indian or Korean library stays World. A dual-audio release no longer changes the language of another release of the same film.
- TMDB lookups in the background stop before the next request, also between the seasons of a series, as soon as a film plays or indexing starts.
- Titles that TMDB could not match under the old year and language rules, such as Blade Runner 2049, are looked up again once.
- Below Android 12 a title without a backdrop shows its poster under a dark scrim. On newer versions only the settled poster is blurred, not both pictures of a crossfade.
- A film's language label comes from TMDB first. A "Hindi" in a "[Dual Audio]" or "Hindi+English" name no longer makes an English film Hindi.
- A number in a title, such as Blade Runner 2049, is no longer shown as the year. Myra uses the TMDB date, the year in brackets or the year folder.
- A World tab lists only the libraries its own titles are in, and hides the row when there is one or none.
- The Home hero and the Continue Watching titles are looked up on TMDB first and at once. A title without a backdrop shows its poster, blurred.
- Myra opens VLC's player screen directly and starts from the saved position, or from the start when there is none. Films from an HTTP server that failed in VLC's start screen now play.
- Resuming a film that the Myra player cannot jump into (some large MKV files) no longer starts near 0. Myra opens it in VLC at the saved position when VLC is installed and "switch to VLC" is on. Otherwise it says "This file can't jump to where you left off" and plays from the start.
- A failed or empty result from VLC or the Myra player no longer replaces your saved position. Only a result from real playback can set it lower.

## 0.2.1

Hindi, South Indian, Bangla and Korean titles move to their own World page, and Myra opens faster on slow TVs.

- A new World item in the side rail has a tab for each of Hindi, South Indian, Bangla and Korean. A title belongs there if its server library is one of them, or TMDB gives its language as Hindi, Tamil, Telugu, Malayalam, Kannada, Bengali or Korean.
- Home no longer shows these titles in any row or as Tonight's pick. Continue Watching and Watchlist still show them. Movies, Series and Search still list them.
- Back from a title page keeps your place in the Movies, Series and World grids.

- Myra saves the library it built. The next launch shows Home and Search straight away and rebuilds in the background only if your servers' list changed.
- The first launch after an install or update shows "Building your library…" with its progress, in place of grey cards.
- Building the library reads the database in a few large steps, not one title at a time.

## 0.2.0

Home is reorganised around your own servers, and three remote-control faults are fixed.

Home, top to bottom:

- Continue Watching, New on your servers and Top rated (TMDB 7.5 or more, from at least 500 votes).
- A row for each library: English 1080p, Hindi, Bangla, South Indian, Korean, Animation and IMDb Top 250. Any other source has a row with its own name.
- Rows for Action, Thriller, Comedy, Drama, Science Fiction, Horror and Family.
- Each film or show appears once, in its best release, and unwatched titles come first. Only the same TMDB title is merged.
- "New on your servers" lists titles by when they first appeared. New episodes are in New Episodes.
- Home hides releases below 720p. They stay in Movies, Series and Search.
- Classic films stay on Home. To hide titles from before 2000, use Settings, Home.
- Tonight's pick at the top now stays the same all evening, until 5 am. Press "Not tonight" for another one.
- Titles that exist only in 3D are never suggested, wherever their source is filed.
- Settings, Home, Customise Home arranges, hides and pins the new rows.

Movies and Series:

- New chips choose a library or a genre.
- Sort by Recently added, Rating, Year or Name. Each page remembers your choice.

Fixed:

- Films no longer compete with indexing: it pauses while Myra or VLC plays, and continues afterwards.
- Home rows you arrange on the TV keep the category order and hidden sections from your Mac.
- Back in the player works at the first press, also while a film is loading.
- Left from Play, or from the first item of a row, opens the menu at the first press.

To move a source to another Home row, open Settings, Sources, the source, then Home row.

## 0.1.0

The first Myra TV release for Google TV.

- Browse Home, Movies, Series and your Watchlist, built from your h5ai, Apache or nginx sources.
- Search by remote or voice, and pick something for tonight by mood.
- Play in Myra with subtitle, audio, speed, subtitle sync and Skip Intro controls, or hand off to VLC.
- Resume where you stopped, continue with the next episode, and see Watch Next on the Google TV home screen.
- Keep watched marks, ratings and notes, fix a wrong match, and arrange Home your way.
- Set up from your phone: add sources, save a TMDB token and import a Myra for Mac export.
- Download a backup of the TV's library data to your phone.
- Check for updates in Settings, About. Myra installs a new version when you choose to.
