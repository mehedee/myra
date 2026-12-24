# Myra TV design spec

Myra TV is viewed from a sofa, three metres away, with a D-pad remote. The goal is a calm,
cinematic screen where the next thing to watch is always one or two presses away.

## Principles

1. **One obvious next action.** Home opens on a "Now" hero with Resume or Play focused.
2. **Focus is never lost.** Exactly one element is focused. It is always visible. Back
   returns to the element that was focused before.
3. **Artwork leads, text supports.** Posters and backdrops carry the screen; text is short.
4. **Fast beats fancy.** No live blur, no heavy shadows, no animation longer than 250 ms
   anywhere. Respect the system "Remove animations" setting.
5. **Nothing surprising on the network.** Metadata lookups need a TMDB token the user gave;
   no AI or paid requests.

## Canvas

- Design at 960 x 540 dp (1080p TV at 320 dpi). Assets are tested at 1080p and 4K output.
- Overscan safe area: 48 dp left and right, 27 dp top and bottom. No text or focusable
  element outside it. Backdrops may bleed to the edges.

## Tokens

The TV follows the Mac app: flat colour from each title's own picture, one diagonal, and two typefaces.

Colours (dark only, `ui/theme/Theme.kt`):

| Token | Value | Use |
| --- | --- | --- |
| `bg` | `#121314` | screen background, ink on white |
| `menu` | `#191A1C` | panels, the open rail |
| `surface` / `surfaceRaised` | white at 6 % / 11 % | rows and keys / buttons and chips |
| `text` / `text2` / `text3` | `#F4F4F3` / `#ACADB0` / `#8B8C91` | text on the background |
| on a plane | white, and white at 86 % | text on a hero (`Quiet`) |
| `line` / `track` | white at 8 % / 28 % | borders / the rest of a progress bar |
| `accent` | `#8B7CFF` | what is selected, and progress. Never focus |
| `focusRing` | `#FFFFFF` | 2.5 dp ring with a 2.5 dp gap |
| `success` / `warning` / `danger` | `#30D158` / `#FFD60A` / `#FF453A` | status only |

**The plane.** A hero is one flat colour with the picture at its right, in 56 % of the width, cut on one
diagonal of 78 dp over 318 dp. There is no gradient over the picture and no blur. The colour is the hue with
the most weight in a 64 px copy of the picture, at a saturation of 0.42 to 0.72 and a brightness of 0.40 (0.32
for yellow and green). Until it is known, and for a title without a picture, the hue comes from the title.
`PlaneColour` makes a plane a little darker where white text on a button (white at 16 %) would fall below
4.5:1; `PlaneColourTest` checks every hue. Without a backdrop the poster stands there, sharp and cropped.
The generated cover of a title without a poster is the same colour with one lighter diagonal and its name.

Type. **Mona Sans** (wide, bold) sets page titles, hero titles, generated covers and tiles, and nothing else.
**Inter** sets the rest. Both hold Latin only; Android draws every other script. Sentence case everywhere: no
letter-spaced capitals.

| Style | Size / weight | Use |
| --- | --- | --- |
| Display | 38 sp / Mona Sans | hero title. Steps down to 28 and 21 sp when a title does not fit two lines |
| Headline | 28 sp / Mona Sans | page titles, the title of a focused card |
| Cover | 15 sp / Mona Sans | generated covers and tiles |
| Title | 17 sp / Bold | row titles |
| Menu | 15 sp / Regular | menus, the plain line over a hero's title |
| Body, Label, Action | 14 sp / Regular, Regular, SemiBold | synopsis, facts, buttons |
| Caption, Detail | 13 sp / Regular | what stands under a card |

Spacing: 4, 8, 12, 16, 24, 32, 48 dp. Content starts at 104 dp beside the rail and at 56 dp on the pages of one
title; 16 dp between posters, 32 dp between rows. Corner radius: cards and buttons 10 dp, chips 999 dp, panels
16 dp. Buttons are 38 dp high, and 42 dp on a plane.

Posters carry no badges but a small tick when watched. In a row only the focused poster shows its name; in a
grid every poster has its name and year.

Motion (nothing longer than 250 ms):
- Focus: a white ring in 120 ms; posters rise by 6 %. No shadow.
- Plane and picture change together 250 ms after focus settles on a card, in 200 ms.
- Page change: fade 200 ms. Rows never animate their own position on focus beyond the pivot.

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

- Left rail, collapsed (icons, white at 62 %, the current one white), expanded 240 dp (icons + labels) when it has focus.
  Items: Search, Home, Movies, Series, World, Watchlist, Collections, Settings. Myra logo at top.
- The collapsed rail has no ground of its own, so a hero's plane runs under it; rows end at its edge. The
  open rail is a solid panel. Content does not reflow when it expands.

## Screens

### Home
1. **Hero** (318 dp): the title's plane and picture. A plain line ("Pick up where you left off", "A good one
   for tonight"), the title, one facts line, one reason or the progress, then three buttons: **Resume /
   Play** (focused on entry), **Details**, **More** (the card menu: Watchlist, thumbs, Trailer, Not
   tonight), and "2h 04m, ends 10:22 PM". The hero shows the best "next action": in-progress episode or film
   first, then Tonight's pick. The pick holds until 5 am while it still qualifies (720p or better,
   unwatched, not 3D only, not turned down; with a TMDB token also a backdrop and a rating of
   7.0 or more). Without a hero, focus starts on the first row and Back returns there.
2. Rows, in Customise Home order: Continue Watching (16:9 tiles with progress and "32 min
   left"), Tonight, Browse (a tile per category, then All titles), New Episodes, Recommended,
   New on your servers, Franchises, Watchlist, Top rated, IMDb Top 250, Latest Releases,
   collections, then a row per category of 8 titles or more. Categories are the Mac's
   (`HomeCategoryClassifier`), never the server a title came from. Hindi Movies and Korean Series
   show only when pinned. Each title (the same id or TMDB match) shows once, in its best release.
   "Recommended for You" (Top Picks, Because you watched, genre rows, Short on Time) follows
   Continue Watching unless the viewer set an order; a suggested genre row replaces the fixed one,
   and rows end with See All. A card that keeps focus for 600 ms shows its details.
   **Tonight** is a line of four hours from now, "Tonight, done by 11:42 PM". A block is as wide as its title
   takes, at most four of them, and 88 dp high: picture, name, length and end time, or picture, name and end
   time under 200 dp. What is half watched comes first. Under it stand the half hours and the controls: Finish
   by, mood, Shuffle, Pick for Me, and a plain list in place of the line. Down lands on the blocks, then on the
   controls. OK opens the title, Play plays it, long OK has Not tonight. When nothing fits, the line names the
   shortest title and when it would end. It moves on every minute, and no other row is touched. World titles,
   3D-only titles and titles without a known length are never on it. The switch in Customise Home is "Tonight's pick".
3. When focus moves into the rows, the hero shrinks to 212 dp, and its plane, picture and
   text follow the focused card.

### Movies and Series

They answer "what should I watch?" in one glance. There are no chips, tabs or filters on them.

1. The hero has one suggestion of that kind: a plain line, the title, star, year, genre and match, one reason, and
   when it ends. Buttons: **Play** (focus on entry), **Suggest another**, **Details**. Suggest another swaps in
   place and keeps its focus. No title returns before all were shown. Long OK opens the title's menu.
2. Rows of at most 20 posters with See All: Top picks for you, Because you watched (two at most), Highly rated,
   New on your servers, Short (films), Hidden gems, four genres. A title is in one row only. A row under 6 is left out.
3. "Browse by genre" stands under the first row. Its first tile is All movies or All series.
4. Franchises is the last row of Movies, from 6 franchises on. Its last tile opens the Franchises page.

World titles are not suggested here; All movies and the genre pages list them. The page is ranked once per evening.
What the viewer watches or turns down leaves it, and the rest keeps its place.

### Grid pages

All movies, All series, All titles, a genre, a category, See All and World are the same page: one line, then 6 columns
of posters from 92 dp down. The line has the title, "1,284 of 26,950 · Science Fiction, 2020s", and one button,
"Filter and sort · 2". World has its language tabs in place of the title. Focus starts on the first poster.

The button opens a side panel with Sort, each facet, Hide watched and Clear all. A facet opens a list with counts and
check marks; OK toggles and the focus stays. Counts follow the other filters. What the page is about (its genre, say)
is not a filter and cannot be taken off. A new page starts without filters; Back from a title page keeps them. The sort
of All movies and All series is remembered.

### Title page
A plane with the title, facts, reason, franchise link, tagline and synopsis, then Resume/Play, Trailer and
Watchlist, and when it ends. Under it a second row of three: **Rate** (it shows the rating; thumbs and stars are in
one panel), **Versions** (when more than one release), **More** (Mark watched, note, Play in VLC, Fix match). Then
languages, director and cast. Below: Next in the franchise and More Like This.

### Series page
A low plane with title, facts and synopsis. Season line with **Follow**, **Watchlist** and **More**
(Trailer, rating, note, quality, Fix match, each with its state), season tabs (S1, S2 ...
with a small progress ring). Episode list: 16:9 still or numbered tile, "E5 · The Bear", runtime, progress,
watched tick. Missing episodes appear as dim placeholders ("E6 missing"). Other Files appear at the end.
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

Minimum text 12 sp at 3 m is the floor; body text is 14 sp. Contrast at least 4.5:1 for
text on planes. Every focusable element has a content description.
