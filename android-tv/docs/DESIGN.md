# Myra TV design spec

Myra TV is viewed from a sofa, three metres away, with a D-pad remote. The goal is a calm,
cinematic screen where the next thing to watch is always one or two presses away.

## Principles

1. **One obvious next action.** Home opens on a "Now" hero with Resume or Play focused.
2. **Focus is never lost.** Exactly one element is focused. It is always visible. Back
   returns to the element that was focused before.
3. **Artwork leads, text supports.** Posters and backdrops carry the screen; text is short.
4. **Fast beats fancy.** No live blur, no heavy shadows, no animation longer than 250 ms
   except the backdrop crossfade. Respect the system "Remove animations" setting.
5. **Nothing surprising on the network.** Metadata lookups need a TMDB token the user gave;
   no AI or paid requests.

## Canvas

- Design at 960 x 540 dp (1080p TV at 320 dpi). Assets are tested at 1080p and 4K output.
- Overscan safe area: 48 dp left and right, 27 dp top and bottom. No text or focusable
  element outside it. Backdrops may bleed to the edges.

## Tokens

Colours (dark only):

| Token | Value | Use |
| --- | --- | --- |
| `bg` | `#0E0F11` | screen background |
| `surface` | `#17181B` | cards, panels |
| `surfaceRaised` | `#212226` | menus, dialogs, player panel |
| `text` | `#F4F4F3` | primary text (Myra `text`, dark) |
| `text2` | `#ACADB0` | secondary text (Myra `text2`, dark) |
| `text3` | `#8B8C91` | tertiary text (Myra `text3`, dark) |
| `line` | `#FFFFFF` at 8% | dividers |
| `accent` | `#0A84FF` | progress, selected chips, focus ring tint |
| `focusRing` | `#FFFFFF` at 90% | 2 dp ring on focused cards |
| `scrim` | `bg` 0% → 70% → 100% | gradients over backdrops |
| `success` / `warning` / `danger` | `#30D158` / `#FFD60A` / `#FF453A` | status only |

Type (Compose for TV `MaterialTheme.typography`, Inter or the system sans):

| Style | Size / weight | Use |
| --- | --- | --- |
| Display | 40 sp / SemiBold | hero title |
| Headline | 28 sp / SemiBold | page titles |
| Title | 20 sp / Medium | row headers, dialog titles |
| Body | 16 sp / Regular | synopsis (max 3 lines on Home, 6 on title page) |
| Label | 14 sp / Medium | chips, metadata line, buttons |
| Caption | 12 sp / Regular | episode numbers, sizes |

Spacing: 4, 8, 12, 16, 24, 32, 48 dp. Corner radius: cards 10 dp, buttons and chips 999 dp
(pill), panels 16 dp.

Motion:
- Focus: scale 1.0 → 1.08 with a 2 dp white ring, 150 ms, `FastOutSlowIn`. No shadow.
- Backdrop: changes 350 ms after focus settles on a card, crossfade 400 ms.
- Page change: fade 200 ms. Rows never animate their own position on focus beyond the
  standard `TvLazyRow` pivot (focused item kept at 48 dp from the left edge).

## Remote mapping

| Key | Effect |
| --- | --- |
| OK | primary action (Play / open) |
| Long OK | context menu (Watchlist, Mark watched, Versions, Play in VLC, More like this) |
| Back | close menu → leave page → collapse rail; on Home with rail open, ask to exit |
| Play/Pause | play the focused title from a card; toggle in the player |
| Mic / Search | open Search with voice |
| Left from first item in a row | open the rail |

## Navigation shell

- Left rail, collapsed 72 dp (icons), expanded 240 dp (icons + labels) when it has focus.
  Items: Search, Home, Movies, Series, World, Watchlist, Collections, Settings. Myra logo at top.
- The rail floats over content with a `bg`-to-transparent gradient; content does not
  reflow when it expands.

## Screens

### Home
1. **Now hero** (top 60% of the screen): full-bleed backdrop with left and bottom scrims.
   Title, metadata line (year · runtime or "S2 · E5" · rating · quality), 3-line synopsis,
   progress bar when resuming, tagline, match %, certification and reason, buttons:
   **Resume / Play** (focused on entry), **Trailer**, thumbs, **Not Tonight**, **More Info**,
   **Watchlist**. The hero shows the best "next action": in-progress episode or film first,
   then Tonight's pick. The pick holds until 5 am while it still qualifies (720p or better,
   unwatched, not 3D only, not turned down; with a TMDB token also a backdrop and a rating of
   7.0 or more). Without a hero, focus starts on the first row and Back returns there.
2. Rows, in Customise Home order: Continue Watching (16:9 tiles with progress and "32 min
   left"), Tonight's pick moods (chips), Browse (a tile per category), New Episodes, Recommended,
   New on your servers, Franchises, Watchlist, Top rated, IMDb Top 250, Latest Releases,
   collections, then a row per category of 8 titles or more. Categories are the Mac's
   (`HomeCategoryClassifier`), never the server a title came from. Hindi Movies and Korean Series
   show only when pinned. Each title (the same id or TMDB match) shows once, in its best release.
   "Recommended for You" (Top Picks, Because you watched, genre rows, Short on Time) follows
   Continue Watching unless the viewer set an order; a suggested genre row replaces the fixed one,
   and rows end with See All. A card that keeps focus for 600 ms shows its details.
3. When focus moves into the rows, the hero shrinks to a 40% header and the backdrop
   follows the focused card.

### Movies and Series
Header with a title count, Clear filters, Sort (the Discovery v2 keys and Reverse; kept per page) and a filter button, then
a row of category chips with counts and a row of genre chips. The filter button opens a side panel:
Library, Genre, Language, Year, Quality, Source (several values each), Runtime, Minimum rating,
Unwatched only. Grid of posters, 6 per row.

### Title page
Backdrop with scrim. Left column: title, metadata line, genres, synopsis, cast (names),
your rating (stars), private note indicator. Buttons: Resume/Play, Versions (when more than
one release), Trailer, Watchlist, Mark watched, Play in VLC. Below: More Like This row.

### Series page
Fixed summary at top. Season tabs (S1, S2 ... with a small progress ring). Episode list:
16:9 still or numbered tile, "E5 · The Bear", runtime, progress, watched tick. Missing
episodes appear as dim placeholders ("E6 missing"). Other Files appear at the end.
Focus enters on the next unwatched episode.

### Collections
The rail item after Watchlist. Two groups of cards, 3 per row: the viewer's own collections by name,
then smart collections. A card shows up to 3 posters, the name and the count, and "On Home" when pinned.
OK opens the titles in a grid, 6 per row; hold OK for Rename or Edit rules, Pin to Home and Delete.
"Add to collection" is in the menu of every title card, on the title page and under More on a series:
a check marks the collections that hold the title, and the panel stays open. Smart collections use the
Mac's fields and operators (`SmartCollections`), edited in side panels with a live count. Delete asks
first, starts on Keep, and says that no file is deleted. World titles show here, but not in pinned Home rows.

### Needs Attention
Opened from Settings, without the rail. Four groups with their counts on the left: Unmatched, Wrong
match, Missing poster, Duplicates. The focused group shows its titles on the right by name: the title,
what is wrong and the first file name. OK opens Fix match, or the title page for a duplicate; after a
fix the list stays open. A title that TMDB was not asked about yet is not called unmatched: one line
says how many still wait, or that a token is needed. An empty group says "All clear".

### Insights
Opened from Settings, without the rail. One button chooses This year, Last year or All time. Four
facts (hours watched, titles finished, current streak, top genre), hours per month as bars with their
values, and the five most watched titles. The page only reads the history of this TV. Without history
it says what will appear.

### Search
Voice first: the screen opens listening when entered with the mic key. On-screen keyboard
on the left, results grid on the right, updating as you type (fuzzy, typo-tolerant).
Recent searches when empty.

### Player
- Controls hide after 3 s. Show on any key.
- Top: title and episode. Bottom: seek bar with chapter ticks, elapsed, remaining,
  "Ends at 22:41".
- Left/Right: seek 10 s; hold: accelerating scrub with thumbnail-less time bubble.
- Down: options panel (tabs: Audio, Subtitles, Subtitle sync, Quality/version, Speed,
  Player: switch to VLC).
- Skip Intro button appears during a marked intro.
- Up Next card in the last 30 s of an episode (or at end credits chapter) with a
  10 s countdown; OK plays now, Back cancels.
- After the player marks a film or the last episode finished, a "Did you like it?" card shows in
  the lower right corner. It takes no focus: Up moves to it. It leaves after 15 s unless the viewer
  is on it. Marking a title watched by hand never shows it.

### Setup and Settings
- First run: welcome → "Open this address on your phone" with QR code, URL and 6-digit
  code → sources and token arrive → indexing progress → Home.
- Settings has five groups with short headers. Library: Sources (health, refresh), Metadata (token
  status), Needs Attention. Playback: Player (default Myra or VLC, auto-switch to VLC on unsupported
  formats, subtitle size), Subtitles. Home: customise rows. Data: Import from Mac, Back up to phone,
  Export, Insights, Clear Continue Watching. About: version, storage use, updates.
- Clear Continue Watching asks first. It forgets where unfinished titles stopped and says that files,
  watched marks, watchlist and collections stay. "Remove from Continue Watching" in a card's menu does
  the same for one title. A cleared title returns when it is played again.

## States

Every page has: loading skeleton (grey cards, no shimmer animation), empty state with one
action, and error state with Retry. Indexing shows a small status pill in the rail header,
never a blocking dialog.

## Accessibility

Minimum text 12 sp at 3 m is the floor; body text is 16 sp. Contrast at least 4.5:1 for
text over scrims. Every focusable element has a content description.
