# Myra TV changelog

## Unreleased

- Cards and the title page show a language badge when a release has two or more audio languages, original language first. The title page says which audio and subtitle language will play: English audio if there is any, and English subtitles whenever they exist.
- Skip Intro takes focus at once and hides after 8 seconds. OK skips. Play/Pause still pauses. Skip Credits appears only when a marked scene follows the credits. Otherwise the Up Next card shows, with "Watch credits" in place of "Cancel".
- New Info panel (Down, then OK on Info): a verdict line, live numbers, the file details and the best fix as the focused action. Version and "Play in VLC" moved here from the options panel.
- Home keeps one backdrop on screen until the next is ready, and drops requests it no longer needs. Titles without a backdrop show a sharp poster over a soft blurred copy.
- The focused card grows 6% upward with a cached focus ring. Spacing above the Movies grid and in Continue Watching rows is tighter.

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
