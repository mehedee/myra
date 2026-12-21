# Home (macOS 3.0.4 redesign and 4.0.0 polish)

Home is `Pages/HomePage` hosting `Views/HomeView`. Search, Pick, Myra AI and Filters live in the shell toolbar.
The old Home header (`HomeView.ShowHeader`, `HeaderPanel`) is gone.

## Layout (top to bottom)

1. **Tonight's pick** (`Home/TonightBanner`): 380 px banner, blurred backdrop, tagline, plot, match, certification and a reason.
   Buttons: Play or Resume, Trailer (with a trailer key), thumbs, More Info, Another, Not Tonight, Why?, ⋯. Hidden while searching.
2. **In the mood for**: eight `ChipBar` chips. A chosen mood adds a ranked "{Mood} picks" shelf. Choose it again to clear.
3. **Up Next** (`Home/UpNextRow`): 260 px 16:9 tiles with progress and time left. The ⋯ menu has Clear Up Next… (confirms first).
   The recommendation rows follow (Top Picks, Because you watched, genres, Short on Time). Customise Home shows or hides each group;
   they cannot be reordered. Every row has See All (`Home/BrowseView`: sort and filters).
4. **Browse by** chips (scroll to a shelf) and **Customise Home…**.
5. Automatic category shelves, then Top Rated Movies, Recently Added, Series to Watch, Latest Releases, Watchlist,
   New Episodes and the collections. Empty shelves are hidden while searching.

## Code map

| Piece | File |
|---|---|
| Ranking, mood shelf, Up Next, shelves, projection | `ViewModels/HomeViewModel.cs` (all heavy work off the UI thread, cards kept when unchanged) |
| Banner state | `Home/TonightViewModel.cs` |
| Up Next | `Home/UpNextViewModel.cs`, `Home/UpNextRow.axaml` |
| Customise Home | `Home/CustomiseHomeViewModel.cs`, `Home/CustomiseHomeWindow.axaml` |
| Card, tile and banner menus | `Home/HomeMenus.cs` |
| Discovery rows, match, thumbs, See All | `ViewModels/HomeViewModel.Discovery.cs`, `Home/BrowseViewModel.cs` |
| Poster card and its preview popup | `Home/PosterCard.axaml`, `Home/PreviewCard.axaml` |
| Artwork with fallback | `Home/ArtworkView.cs`, `Home/TitleCardView.cs` |
| Styles (loaded by the Home views only) | `Home/HomeStyles.axaml` |
| Checks | `tools/Myra.UiCheck/HomeChecks.cs` (`MYRA_HOME_ONLY=1` runs only these) |

## Artwork

`ArtworkView` tries the candidates in order. TMDB/OMDb art and local files go through `ArtworkLoader` (HTTPS metadata hosts,
disk cache). Art served by the user's own source server is refused by `ArtworkLoader`, so it goes through `ShellImage`.
When nothing loads, the generated title card (`TitleCardPalette`) stays visible.

## Adapted from macOS

| macOS | Windows and Linux |
|---|---|
| Drag to reorder in Customise Home | Move up and Move down buttons (the order is stored the same way) |
| Filter chip row in Home | Shell Filters popover |
| Menu items with SF Symbols | Check marks for More Like This and Less Like This |
| Hover play on posters | Hover bar with Play, Watchlist and ⋯, plus a preview after 400 ms; both also on keyboard focus |
| Ask Myra row (3+ words) | Shell row, 2+ words (unchanged) |
| Browse by row hidden never | Label hidden when no chips; Customise Home… stays |
