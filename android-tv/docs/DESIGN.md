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
5. **Nothing surprising on the network.** The TV talks to your servers, your Mac and the picture addresses
   the Mac sent. It looks nothing up.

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
| `menu` | `#191A1C` | panels |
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

Spacing: 4, 8, 12, 16, 24, 32, 48 dp. Content starts at 48 dp; 16 dp between posters, 32 dp between rows. Corner radius: cards and buttons 10 dp, chips 999 dp, panels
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
| Long OK | context menu (Watchlist, Mark watched, Play in VLC) |
| Back | close menu, leave the page, go to the tabs; from the tabs of Home, ask to exit |
| Play/Pause | play the focused title from a card; toggle in the player |
| Mic / Search | open Search with voice |

## Pages

Home, Channels, Search and Settings are tabs along the top. Up from the top of a page reaches them, and Down
returns to the page. The approved design, with its reasons, is in
`docs/superpowers/specs/2027-01-01-tv-sony-android-12-design.md`; `app/screenshots` shows every screen.
