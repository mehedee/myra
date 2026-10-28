# Shell and Settings (macOS 4.0.0 port)

This note is for the workers who fill in Home, Sources, Downloaded, Transfers, the torrent settings and
the updater settings. It lists the extension points the shell provides.

## Layout

```
┌────────────┬────────────────────────────────────────────────────────┐
│ ShellSidebar│ ShellToolbar  [title]  [search] [Pick][Myra AI][Filters][⋯] │
│  Watch Now  ├────────────────────────────────────────────────────────┤
│   Home      │ error bar · Ask Myra row (Home, 2+ words)              │
│  Library    │ the page of the selected section                       │
│   Sources   │   HomePage | SourcesPage | DownloadsPage | TransfersPage│
│   Downloaded│   (Personal = HomePersonalView, no sidebar row)         │
│  Torrents   │                                                        │
│   Transfers │                                                        │
│  Myra       │                                                        │
│   Settings  │                                                        │
│ [index footer]                                                       │
├────────────┴────────────────────────────────────────────────────────┤
│ manual-refresh banner · download footer (aria2 queue)               │
└─────────────────────────────────────────────────────────────────────┘
```

Settings is a sidebar row that opens the Settings window. It never changes the selected page.

## Routing

* `ShellSection { Home, Sources, Downloads, Transfers, Personal }` in `ViewModels/MainViewModel.cs`.
* `MainViewModel.Section` is the page on screen. Set it, or call `ShowSectionCommand`, or `Post(MyraCommand.ShowX)`.
  `IsHome`, `IsSources`, `IsDownloads`, `IsTransfers` and `IsPersonal` are the flags the window binds to.
* `MainViewModel.NavItems` are the sidebar rows (`ShellNavItem`: `Section`, `Label`, `Icon`, `Group`, `Badge`).
  `SelectedNav` follows `Section`. A row with a null `Section` is Settings.
* `Views/MainWindow.axaml` hosts one page control per section, shown by `IsVisible`. All pages stay alive.

### Pages (`desktop/src/Myra.App/Pages/`)

Each page is a `UserControl` whose `DataContext` is the `MainViewModel`. Replace the content of the file.

| Page | Today | Owner next |
|---|---|---|
| `HomePage` | Hosts `Views/HomeView` with its own header hidden (`HomeView.ShowHeader=False`). | Home worker: replace `HomeView`, drop the header. Search, Pick, AI and Filters live in the toolbar. |
| `SourcesPage` | The previous source browser, Global search results and inspector overlay. Named parts: `LibraryArea`, `InspectorPanel`, `EntryList`, `FuzzyToggle`. | Sources worker |
| `DownloadsPage` | Hosts `Views/OfflineView` (Offline Library). The aria2 queue is still the window's bottom download footer. | Downloads worker: move the queue here, remove the footer row in `MainWindow.axaml`. |
| `TransfersPage` | Placeholder text. | Transfers worker |

`PageCommands.On(vm, MyraCommand.X, handler)` lets a page react to a command the shell already approved.

## Toolbar and commands

* `MyraCommand` (namespace `Myra.App.Chrome`, file `Shell/MyraCommands.cs`) is the single command list. The More menu, the toolbar
  buttons and the Ctrl shortcuts all call `MainViewModel.Post(command)`. `Availability(command)` gives the
  enabled state and a reason; a disabled item shows the reason as its tooltip.
* `MainViewModel.ToolbarActions` is the per-page action list (Sources: Refresh Library, Add Source;
  Downloaded: Pause All, Clear Completed; Transfers: Open Torrent Link). Edit `RefreshToolbarActions` in
  `MainViewModel.Shell.cs` to change it. Home uses the dedicated Pick, Myra AI and Filters buttons.
* Search: the toolbar box edits `MainViewModel.ToolbarSearchText`, which is the current page's own query
  (`Home.Query`, `SearchText`, `Offline.Query`, `TransfersSearchText`). Each page keeps its own text.
  Replace the `TransfersSearchText` branch when the Transfers page has a real query.
* Shortcuts: Ctrl+1 to Ctrl+4 pages, Ctrl+N Add Source, Ctrl+L Open Torrent Link, Ctrl+O Import .torrent,
  Ctrl+R Refresh Library, Ctrl+F Find, Ctrl+Shift+K Clear Completed, Ctrl+, Settings.

## Hook points

| Who | Hook | Where |
|---|---|---|
| Torrents worker | `MainViewModel.OpenTorrentLinkHandler`, `ImportTorrentFileHandler` (enable the two torrent commands) | set after creating the view model, for example in `App.OnFrameworkInitializationCompleted` |
| Torrents worker | `MainViewModel.TransfersActiveCount` (sidebar badge) | any thread-safe UI-thread assignment |
| Torrents worker | `SettingsHooks.CreateTorrentSettings = services => Control` | Torrents tab |
| Updater worker | `SettingsHooks.CreateUpdatesSettings = services => Control` | General tab, "Updates" group |
| AI worker | `SettingsHooks.CreateAiSettings` (unchanged) | Discovery tab, "Myra AI" group |
| Any page | `MainViewModel.ShowToast`, `ErrorMessage`, `Post(MyraCommand)` | shell |

A hook returns the rows of its group. Build them with `SettingsRow`, `SettingsToggleRow` and
`SettingsSelect.Create` from `Controls/SettingsRows.cs`.

## Index footer

`ShellSidebar` shows `MainViewModel.IndexFooter*`, built from `IndexRefreshState`, `IndexRefreshSummary`,
`IndexFailedPaths`, `IndexProgress` and `IndexRefreshError` by `IndexFooterText` (`Shell/IndexFooterText.cs`).
While a refresh runs it offers Pause or Resume and Cancel. Otherwise it offers **Refresh Library** (immediate,
all folders, the same command as Ctrl+R and the Sources toolbar) and a **Manage** menu (Refresh Due Folders,
Choose folders, Full rescan, Index Management). Errors and unavailable folders show under the buttons.

## Design system

* `Styles/DesignTokens.axaml`: `MyraWindowBrush`, `MyraContentBrush`, `MyraSidebarBrush`, `MyraFillBrush`,
  `MyraFill2Brush`, `MyraLineBrush`, `MyraText*Brush`, status brushes, radius and spacing values. They resolve
  per theme variant, so Light and Dark follow the system in every window.
* `Styles/MyraAccentPalette.cs`: nine accents; Multicolor is Myra indigo (`#5B4BDB` / `#8B7CFF`). `Apply` sets the
  Fluent accent, so `SystemAccentColor` and `MyraAccentBrush` follow. The choice is `AppSettings.AccentColor`.
* `Styles/Components.axaml`: classes `Border.group/.panel/.sidebar/.toolbar/.line`, `Button.toolbar/.iconbtn`,
  `ToggleButton.chip`, `ProgressBar.slim`, `TextBox.search`, `ComboBox.select`, `Border.statuspill`.
* `Controls/`: `StatusPill`, `SectionHeader`, `SettingsGroup/Row/ToggleRow/Select`, `MyraAccentPicker`,
  `ChipBar<T>`, `SegmentedControl<T>`, `RowCard` with `RowCardItem`, `ShellIcon`.
  `MediaCard` is not ported: Home owns its card design.
* A custom control that derives from `Border` needs `StyleKeyOverride => typeof(Border)` to receive `Border.x` styles.

## Adapted from macOS

| macOS | Windows and Linux |
|---|---|
| SF Symbols | StreamGeometry icons in `App.axaml` (Material Design set) |
| Menu bar | More menu, toolbar and Ctrl shortcuts; playback commands stay with the player's own keys |
| `NotificationCenter` command routing | `MainViewModel.Post` and `CommandPosted` |
| Toolbar search clears on page change | Each page keeps its own query |
| `NavigationSplitView` sidebar | One `ListBox` per group, selection kept in sync in `ShellSidebar` |
| Settings "save automatically" | Values apply as you change them; **Save Settings** also stores typed credentials and writes the files; Close does the same |
| AI tab | Myra AI group in the Discovery tab (the task's six tabs name Discovery) |
| Sparkle updater group | Placeholder with a disabled Check Now |
| Downloads popover and toolbar ring | Built; see [Sources, Downloads and Transfers](sources-downloads-transfers-4.0.md) |
