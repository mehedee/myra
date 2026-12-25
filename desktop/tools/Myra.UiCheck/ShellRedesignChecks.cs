using Avalonia;
using Avalonia.Automation;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Headless;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Threading;
using Avalonia.VisualTree;
using Myra.App;
using Myra.App.Chrome;
using Myra.App.Controls;
using Myra.App.Services;
using Myra.App.Styles;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;

/// Checks for the macOS 4.0.0 shell and Settings redesign: sidebar groups and routing, toolbar actions,
/// the Filters popover, the sidebar indexing footer, and the six Settings tabs with Save Settings.
/// They need the listing server for the index states, not libVLC or aria2.
internal static class ShellRedesignChecks
{
    private sealed class CountingDialogs : IAppDialogs
    {
        public List<string> Calls { get; } = [];
        public Task ShowSettingsAsync(Window owner) => Record("Settings");
        public Task ShowIndexManagementAsync(Window owner) => Record("IndexManagement");
        public Task ShowPersonalLibraryAsync(Window owner) => Record("PersonalLibrary");
        public Task ShowAboutAsync(Window owner) => Record("About");
        public Task ShowPlaybackPreferencesAsync(Window owner, PlayerViewModel player) => Record("PlaybackPreferences");
        public Task ShowSkipMarkersAsync(Window owner, PlayerViewModel player) => Record("SkipMarkers");
        public Task<bool> ShowCorrectMatchAsync(Window owner, EntertainmentTitle title) => Task.FromResult(false);
        public Task<string?> ShowOnlineSubtitlesAsync(Window owner, GlobalSearchResult media) => Task.FromResult<string?>(null);
        public Task<GlobalSearchResult?> ChooseVersionAsync(Window owner, IReadOnlyList<GlobalSearchResult> versions) => Task.FromResult(versions.FirstOrDefault());

        private Task Record(string name)
        {
            Calls.Add(name);
            return Task.CompletedTask;
        }
    }

    private static T? Named<T>(Visual root, string name) where T : Control =>
        root.GetVisualDescendants().OfType<T>().FirstOrDefault(c => c.Name == name);

    private static string? TextOf(Visual root, string name) => Named<TextBlock>(root, name)?.Text;

    private static void Capture(Window target, string output, string name)
    {
        for (var i = 0; i < 3; i++)
        {
            Dispatcher.UIThread.RunJobs();
            AvaloniaHeadlessPlatform.ForceRenderTimerTick();
        }
        target.CaptureRenderedFrame()?.Save(Path.Combine(output, name));
        Console.WriteLine("saved " + name);
    }

    public static async Task RunAsync(MainWindow window, MainViewModel vm, AppServices services, string root, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var dialogs = new CountingDialogs();
        vm.Dialogs = dialogs;
        vm.SearchText = "";
        vm.Section = ShellSection.Home;
        var sidebar = window.GetVisualDescendants().OfType<ShellSidebar>().First();
        var toolbar = window.GetVisualDescendants().OfType<ShellToolbar>().First();
        await pump(() => false, 200);

        // ---------- Sidebar groups and routing ----------
        var groupsPanel = Named<StackPanel>(sidebar, "NavGroups")!;
        var titles = groupsPanel.Children.OfType<TextBlock>().Select(t => t.Text).ToList();
        var lists = groupsPanel.Children.OfType<ListBox>().ToList();
        var rows = lists.Select(l => l.Items.OfType<ShellNavItem>().Select(i => i.Label).ToList()).ToList();
        check(titles.SequenceEqual(["Watch Now", "Library", "Torrents", "Myra"]), "sidebar groups: " + string.Join(", ", titles));
        check(rows.Count == 4 && rows[0].SequenceEqual(["Home", "Movies", "TV Series", "Collections"]) && rows[1].SequenceEqual(["Sources", "Downloaded", "Needs Attention", "Insights"])
            && rows[2].SequenceEqual(["Transfers"]) && rows[3].SequenceEqual(["Settings"]),
            "sidebar rows: " + string.Join(" | ", rows.Select(r => string.Join(", ", r))));
        check(lists[0].SelectedItem is ShellNavItem { Label: "Home" } && lists.Skip(1).All(l => l.SelectedItem is null), "Home is selected in the sidebar at start");

        var pages = new (ShellSection Section, string Name)[]
        {
            (ShellSection.Home, "HomePageHost"), (ShellSection.Sources, "SourcesPageHost"),
            (ShellSection.Downloads, "DownloadsPageHost"), (ShellSection.Transfers, "TransfersPageHost"),
            (ShellSection.Collections, "CollectionsPageHost"), (ShellSection.Attention, "AttentionPageHost"),
            (ShellSection.Insights, "InsightsPageHost"),
        };
        foreach (var (section, name) in pages)
        {
            var item = vm.NavItems.First(n => n.Section == section);
            lists.First(l => l.Items.Contains(item)).SelectedItem = item;
            await pump(() => false, 60);
            var shown = pages.Where(p => Named<Control>(window, p.Name)!.IsVisible).Select(p => p.Section).ToList();
            check(vm.Section == section && shown.SequenceEqual([section]) && vm.SelectedNav == item,
                $"selecting {item.Label} in the sidebar routes to its page only (page shown: {string.Join(",", shown)})");
            check(lists.Count(l => l.SelectedItem is not null) == 1 && lists.First(l => l.Items.Contains(item)).SelectedItem == item,
                $"{item.Label} is the one selected sidebar row");
            Capture(window, output, $"31-page-{section.ToString().ToLowerInvariant()}.png");
        }
        // Settings opens its window and keeps the page.
        vm.Section = ShellSection.Sources;
        var settingsItem = vm.NavItems.First(n => n.Section is null);
        lists.Last().SelectedItem = settingsItem;
        await pump(() => dialogs.Calls.Contains("Settings"), 1500);
        await pump(() => false, 100);
        check(dialogs.Calls.Contains("Settings") && vm.Section == ShellSection.Sources && vm.SelectedNav?.Section == ShellSection.Sources
            && lists.Last().SelectedItem is null, "Settings in the sidebar opens Settings and keeps the current page selected");
        vm.Section = ShellSection.Personal;
        check(vm.IsPersonal && vm.SelectedNav is null && lists.All(l => l.SelectedItem is null), "Watchlist & Collections is a page without a sidebar row");
        vm.Section = ShellSection.Home;
        await pump(() => false, 60);

        // Badges: Sources counts sources, Downloaded counts waiting or running batches, Transfers is a hook.
        var downloadsItem = vm.NavItems.First(n => n.Section == ShellSection.Downloads);
        var sourcesItem = vm.NavItems.First(n => n.Section == ShellSection.Sources);
        var transfersItem = vm.NavItems.First(n => n.Section == ShellSection.Transfers);
        var priorBatches = services.Store.Batches.ToList();
        services.Store.Batches.Clear();
        check(sourcesItem.Badge == services.Store.Categories.Count && downloadsItem.Badge == 0 && !downloadsItem.HasBadge && transfersItem.Badge == 0,
            "sidebar badges: sources count, no downloads, no transfers");
        var running = new DownloadBatch { Title = "Running", Status = TransferStatus.Active };
        var paused = new DownloadBatch { Title = "Paused", Status = TransferStatus.Paused };
        var done = new DownloadBatch { Title = "Done", Status = TransferStatus.Completed };
        foreach (var batch in new[] { running, paused, done }) services.Store.Batches.Add(batch);
        check(downloadsItem.Badge == 1 && downloadsItem.AutomationName == "Downloaded, 1", "the Downloaded badge counts running batches only: " + downloadsItem.AutomationName);
        paused.Status = TransferStatus.Queued;
        check(downloadsItem.Badge == 2, "a status change updates the Downloaded badge");
        vm.TransfersActiveCount = 3;
        check(transfersItem.Badge == 3 && transfersItem.HasBadge, "TransfersActiveCount drives the Transfers badge (hook for the torrent worker)");
        vm.TransfersActiveCount = 0;

        // ---------- Toolbar ----------
        var searchBox = Named<TextBox>(toolbar, "SearchBox")!;
        var pick = Named<Button>(toolbar, "PickButton")!;
        var ai = Named<Button>(toolbar, "AiButton")!;
        var filters = Named<Button>(toolbar, "FiltersButton")!;
        var more = Named<Button>(toolbar, "MoreButton")!;
        check(searchBox.Watermark == "Search or ask Myra" && pick.IsEffectivelyVisible && ai.IsEffectivelyVisible && filters.IsEffectivelyVisible && more.IsEffectivelyVisible,
            "Home toolbar: Search or ask Myra, Pick, Myra AI, Filters, More");
        var aiFlyout = (MenuFlyout)ai.Flyout!;
        aiFlyout.ShowAt(ai);
        await pump(() => aiFlyout.IsOpen, 2000);
        await pump(() => false, 100);
        var aiItems = aiFlyout.Items.OfType<MenuItem>().ToList();
        check(aiItems.Select(i => i.Header as string).SequenceEqual(["Recommend for Tonight…", "Ask Myra…", "Make a Collection…"]),
            "Myra AI menu: " + string.Join(", ", aiItems.Select(i => i.Header)));
        check(aiItems.All(i => i.Command == vm.OpenAiCommand), "the Myra AI menu items run the existing OpenAi command");
        var opened = new List<AiFeature>();
        var prefills = new List<string>();
        var previousAiWorkspace = vm.ShowAiWorkspace;
        vm.ShowAiWorkspace = workspace =>
        {
            opened.Add(workspace.Feature);
            prefills.Add(workspace.Prompt);
            return Task.FromResult<EntertainmentTitle?>(null);
        };
        foreach (var item in aiItems) item.Command?.Execute(item.CommandParameter);
        aiFlyout.Hide();
        await pump(() => opened.Count == 3, 3000);
        check(opened.SequenceEqual([AiFeature.SmartPick, AiFeature.Assistant, AiFeature.Collection]),
            "Myra AI menu opens Recommend for Tonight, Ask Myra and Make a Collection in the AI workspace: " + string.Join(", ", opened));

        // Search: one field, one query per page.
        vm.ToolbarSearchText = "arrival";
        check(vm.Home.Query == "arrival" && vm.SearchText == "" && searchBox.Text == "arrival", "the Home search edits the Home query");
        vm.Section = ShellSection.Sources;
        vm.IsGlobalScope = true;
        await pump(() => false, 60);
        check(vm.ToolbarSearchText == "" && searchBox.Watermark == "Search all video files (3+ characters)" && !pick.IsEffectivelyVisible && !ai.IsEffectivelyVisible && !filters.IsEffectivelyVisible,
            "Sources keeps its own query and prompt, and hides the Home actions: " + searchBox.Watermark);
        vm.ToolbarSearchText = "dune";
        check(vm.SearchText == "dune", "the Sources search edits the Sources query");
        vm.ToolbarSearchText = "";
        vm.Section = ShellSection.Downloads;
        check(searchBox.Watermark == "Search downloads", "Downloaded search prompt");
        vm.Section = ShellSection.Transfers;
        check(searchBox.Watermark == "Search torrents", "Transfers search prompt");
        vm.Section = ShellSection.Home;
        vm.ToolbarSearchText = "";
        await pump(() => !vm.Home.IsPreparing, 3000);

        // Ask Myra is offered for two or more words and sends nothing.
        vm.ToolbarSearchText = "tense space thriller";
        await pump(() => false, 60);
        var askRow = Named<Border>(window, "AskMyraRow")!;
        check(vm.ShowAskMyraRow && askRow.IsEffectivelyVisible && vm.AskMyraText == "Ask Myra: “tense space thriller”", "a multi-word search offers Ask Myra: " + vm.AskMyraText);
        var before = opened.Count;
        vm.AskMyraWithQueryCommand.Execute(null);
        await pump(() => opened.Count > before, 3000);
        check(opened.Count == before + 1 && opened[^1] == AiFeature.Assistant && prefills[^1] == "tense space thriller" && services.Ai.RequestsToday == 0,
            "Ask Myra opens the assistant with the text prefilled and sends nothing");
        vm.ToolbarSearchText = "arrival";
        check(!vm.ShowAskMyraRow, "a single-word search does not offer Ask Myra");
        vm.ToolbarSearchText = "";
        await pump(() => !vm.Home.IsPreparing, 3000);

        // Section actions and availability.
        string[] Actions(ShellSection section)
        {
            vm.Section = section;
            return vm.ToolbarActions.Select(a => a.Title).ToArray();
        }
        check(Actions(ShellSection.Sources).SequenceEqual(["Refresh Library", "Add Source"]), "Sources toolbar: Refresh Library, Add Source");
        check(vm.ToolbarActions[1].IsEnabled && vm.Availability(MyraCommand.AddSource).IsEnabled, "Add Source is enabled on Sources");
        vm.Section = ShellSection.Home;
        check(!vm.Availability(MyraCommand.AddSource).IsEnabled && vm.Availability(MyraCommand.AddSource).Reason == "Open Sources to add a source.",
            "Add Source is disabled off Sources, with a reason");
        check(Actions(ShellSection.Downloads).SequenceEqual(["Pause All", "Clear Completed"]), "Downloaded toolbar: Pause All, Clear Completed");
        check(vm.ToolbarActions[0].IsEnabled && vm.ToolbarActions[1].IsEnabled, "Pause All and Clear Completed enable with a running and a completed batch");
        vm.ToolbarActions[1].InvokeCommand.Execute(null);
        check(services.Store.Batches.All(b => b.Status != TransferStatus.Completed), "Clear Completed removes the completed batch");
        check(!vm.ToolbarActions[1].IsEnabled && vm.ToolbarActions[1].Tooltip == "No completed downloads to clear.", "Clear Completed disables itself with a reason: " + vm.ToolbarActions[1].Tooltip);
        check(Actions(ShellSection.Transfers).SequenceEqual(["Open Torrent Link"]) && vm.ToolbarActions[0].IsEnabled, "Transfers toolbar: Open Torrent Link, enabled by the torrent hook");
        var torrentHook = vm.OpenTorrentLinkHandler;
        vm.OpenTorrentLinkHandler = null;
        check(!vm.ToolbarActions[0].IsEnabled && vm.Availability(MyraCommand.OpenTorrentLink).Reason is { Length: > 0 }, "Open Torrent Link disables itself with a reason when no handler is set");
        var linked = 0;
        vm.OpenTorrentLinkHandler = () => linked++;
        vm.Section = ShellSection.Home;
        vm.Post(MyraCommand.OpenTorrentLink);
        check(vm.Section == ShellSection.Transfers && linked == 1 && vm.ToolbarActions[0].IsEnabled, "Open Torrent Link goes to Transfers and calls the hook");
        vm.OpenTorrentLinkHandler = torrentHook;
        // Keyboard shortcuts map to the same commands.
        check(MyraCommands.FromShortcut(Key.D2, KeyModifiers.Control) == MyraCommand.ShowSources && MyraCommands.FromShortcut(Key.F, KeyModifiers.Control) == MyraCommand.Find
            && MyraCommands.FromShortcut(Key.R, KeyModifiers.Control) == MyraCommand.RefreshLibrary && MyraCommands.FromShortcut(Key.K, KeyModifiers.Control | KeyModifiers.Shift) == MyraCommand.ClearCompletedDownloads,
            "Windows shortcuts map to the macOS commands");
        vm.Post(MyraCommand.ShowHome);
        var focused = 0;
        vm.FocusSearchRequested += () => focused++;
        vm.Post(MyraCommand.Find);
        check(focused == 1, "Find asks the toolbar to focus the search field");
        // The More menu shows the same availability.
        vm.Section = ShellSection.Home;
        var moreItems = toolbar.BuildMoreItems();
        var addItem = moreItems.First(i => i.Header as string == "Add Source…");
        check(!addItem.IsEnabled && ToolTip.GetTip(addItem) as string == "Open Sources to add a source.", "More menu: Add Source is disabled on Home with its reason");
        vm.Section = ShellSection.Sources;
        check(toolbar.BuildMoreItems().First(i => i.Header as string == "Add Source…").IsEnabled, "More menu: Add Source is enabled on Sources");
        check(moreItems.Any(i => i.Header as string == "Appearance") && moreItems.Any(i => i.Header as string == "Settings…") && moreItems.Any(i => i.Header as string == "About Myra"),
            "More menu lists Appearance, Settings and About");
        vm.Section = ShellSection.Home;
        services.Store.Batches.Clear();
        foreach (var batch in priorBatches) services.Store.Batches.Add(batch);

        // ---------- Filters popover with the active-filter summary ----------
        check(vm.FilterSummary == "No filters applied. Showing everything." && vm.ActiveFilterCount == 0 && vm.FilterButtonLabel == "Filters", "no filters: " + vm.FilterSummary);
        vm.Home.Source = vm.Home.Sources.First(s => s.Value == "Local Media");
        vm.Home.Rating = vm.Home.RatingChoices.First(r => r.Value == 7);
        vm.Home.HideWatched = true;
        await pump(() => !vm.Home.IsPreparing, 3000);
        check(vm.ActiveFilterCount == 3 && vm.FilterSummary == "Source: Local Media · Rating 7+ · Hide watched", "active-filter summary: " + vm.FilterSummary);
        check(Named<TextBlock>(toolbar, "FiltersLabel")!.Text == "Filters · 3", "the Filters button shows the active count");
        var flyout = (Flyout)filters.Flyout!;
        flyout.ShowAt(filters);
        await pump(() => flyout.IsOpen, 2000);
        await pump(() => false, 200);
        var popover = (Control)flyout.Content!;
        var summaryText = popover.GetVisualDescendants().OfType<TextBlock>().FirstOrDefault(t => t.Name == "FilterSummaryText")?.Text;
        var combos = popover.GetVisualDescendants().OfType<ComboBox>().ToList();
        check(flyout.IsOpen && summaryText == vm.FilterSummary && combos.Count == 5, $"the Filters popover shows the summary and five pickers ({combos.Count}): {summaryText}");
        check(combos.Select(c => c.SelectedItem?.ToString()).Contains("Local Media") && popover.GetVisualDescendants().OfType<ToggleSwitch>().Any(t => t.IsChecked == true),
            "the popover pickers show the current filters");
        Capture(window, output, "32-filters-popover.png");
        flyout.Hide();
        await pump(() => !flyout.IsOpen, 2000);
        vm.Home.ResetCommand.Execute(null);
        await pump(() => !vm.Home.IsPreparing, 3000);
        check(vm.ActiveFilterCount == 0 && vm.FilterSummary == "No filters applied. Showing everything.", "Reset clears the filters and the summary");

        await IndexFooterAsync(window, vm, services, root, output, check, pump, sidebar);
        vm.Dialogs = new NullAppDialogs();
        vm.ShowAiWorkspace = previousAiWorkspace;
        vm.Section = ShellSection.Home;
    }

    // ---------- Sidebar footer: indexing status ----------
    private static async Task IndexFooterAsync(MainWindow window, MainViewModel vm, AppServices services, string root, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump, ShellSidebar sidebar)
    {
        // Text for every state.
        var empty = new GlobalSearchProgress();
        var states = new (IndexRefreshState State, bool Sources, bool Scanned, string Title, string Detail)[]
        {
            (IndexRefreshState.Idle, true, false, "Library not yet scanned", "Refresh to index your sources."),
            (IndexRefreshState.Idle, true, true, "Library refreshed", "Your saved library is available."),
            (IndexRefreshState.Idle, false, false, "No library sources", "Add a source to build your library."),
            (IndexRefreshState.Running, true, true, "Indexing library", "0 folders · 0 videos"),
            (IndexRefreshState.Paused, true, true, "Indexing paused", "0 folders · 0 videos"),
            (IndexRefreshState.Cancelled, true, true, "Indexing cancelled", "Saved results retained. Refresh to continue."),
            (IndexRefreshState.Failed, true, true, "Refresh failed", "Saved library retained. Check the source and retry."),
            (IndexRefreshState.Partial, true, true, "Refresh completed with issues", "2 source(s) with issues. Saved results retained."),
            (IndexRefreshState.Completed, true, true, "Library refreshed", "Your saved library is available."),
        };
        foreach (var s in states)
            check(IndexFooterText.Title(s.State, s.Sources, s.Scanned) == s.Title && IndexFooterText.Detail(s.State, s.Sources, s.Scanned, empty, 2) == s.Detail,
                $"footer text for {s.State} (sources {s.Sources}): {IndexFooterText.Title(s.State, s.Sources, s.Scanned)}");
        check(IndexFooterText.Scanned(null, DateTimeOffset.Now) == "Not yet scanned"
            && IndexFooterText.Scanned(DateTimeOffset.Now.AddMinutes(-5), DateTimeOffset.Now) == "Scanned 5 minutes ago"
            && IndexFooterText.Titles(1) == "1 title" && IndexFooterText.Titles(1200) == "1,200 titles", "footer relative time and title count");

        vm.Section = ShellSection.Home;
        await pump(() => false, 100);
        string? Footer(string name) => TextOf(sidebar, name);
        var refresh = Named<Button>(sidebar, "RefreshLibraryButton")!;
        var manage = Named<Button>(sidebar, "ManageIndexButton")!;
        var pause = Named<Button>(sidebar, "IndexPauseButton")!;
        var cancel = Named<Button>(sidebar, "IndexCancelButton")!;
        await vm.IndexTask;
        vm.RefreshIndexNowCommand.Execute(null);
        await vm.IndexTask;
        await pump(() => Footer("IndexFooterTitle") == "Library refreshed", 3000);
        check(Footer("IndexFooterTitle") == "Library refreshed" && Footer("IndexFooterLine")!.StartsWith("Scanned") && refresh.IsEffectivelyVisible && manage.IsEffectivelyVisible
            && !pause.IsEffectivelyVisible && !cancel.IsEffectivelyVisible, "footer after a refresh: " + Footer("IndexFooterTitle") + " / " + Footer("IndexFooterLine"));
        vm.DismissIndexCompletionCommand.Execute(null);
        Capture(window, output, "33-footer-completed.png");

        // Running, then Paused, then Cancelled, with real controller state.
        vm.RefreshIndexNowCommand.Execute(null);
        check(vm.IsIndexing && vm.IndexRefreshState == IndexRefreshState.Running && vm.IndexFooterTitle == "Indexing library", "starting Refresh Library shows Indexing library");
        vm.TogglePauseIndexingCommand.Execute(null);
        await pump(() => Footer("IndexFooterTitle") == "Indexing paused", 3000);
        check(vm.IndexRefreshState == IndexRefreshState.Paused && Footer("IndexFooterTitle") == "Indexing paused" && vm.IsIndexPaused,
            "Pause shows Indexing paused: " + Footer("IndexFooterTitle"));
        check(pause.IsEffectivelyVisible && cancel.IsEffectivelyVisible && !refresh.IsEffectivelyVisible && !manage.IsEffectivelyVisible
            && pause.GetVisualDescendants().OfType<TextBlock>().Any(t => t.Text == "Resume" && t.IsEffectivelyVisible),
            "while paused the footer offers Resume and Cancel only");
        Capture(window, output, "34-footer-paused.png");
        vm.CancelIndexingCommand.Execute(null);
        await vm.IndexTask;
        await pump(() => Footer("IndexFooterTitle") == "Indexing cancelled", 3000);
        check(vm.IndexRefreshState == IndexRefreshState.Cancelled && Footer("IndexFooterTitle") == "Indexing cancelled"
            && Footer("IndexFooterDetail") == "Saved results retained. Refresh to continue." && refresh.IsEffectivelyVisible && !cancel.IsEffectivelyVisible,
            "Cancel shows Indexing cancelled and the saved results note: " + Footer("IndexFooterTitle"));
        Capture(window, output, "35-footer-cancelled.png");

        // Partial: an unreachable source keeps the saved library and lists the issue.
        services.Store.Categories.Add(new Category { Name = "Broken", RootUrlString = PageCheckSupport.ClosedAddress + "nothing/" });
        vm.RefreshIndexNowCommand.Execute(null);
        await vm.IndexTask;
        await pump(() => Footer("IndexFooterTitle") == "Refresh completed with issues", 5000);
        var issues = Named<Button>(sidebar, "IndexIssuesButton")!;
        check(vm.IndexRefreshState == IndexRefreshState.Partial && Footer("IndexFooterTitle") == "Refresh completed with issues" && issues.IsEffectivelyVisible,
            $"an unreachable source shows the partial state and the issues button ({vm.IndexRefreshState}, {Footer("IndexFooterTitle")})");
        check(vm.IndexIssueLines.Any(l => l.Contains("Broken")), "the issues list names the failing source: " + string.Join(" | ", vm.IndexIssueLines));
        Capture(window, output, "36-footer-partial.png");
        services.Store.Categories.RemoveAt(services.Store.Categories.Count - 1);
        vm.RefreshIndexNowCommand.Execute(null);
        await vm.IndexTask;
        await pump(() => Footer("IndexFooterTitle") == "Library refreshed", 5000);
        check(vm.IndexRefreshState == IndexRefreshState.Completed && !issues.IsEffectivelyVisible, "removing the source and refreshing returns to Library refreshed");
        // The refresh buttons use the same immediate command as the toolbar and Ctrl+R.
        check(refresh.Command == vm.RefreshIndexNowCommand && vm.Availability(MyraCommand.RefreshLibrary).IsEnabled, "Refresh Library is the immediate refresh");
        vm.DismissIndexCompletionCommand.Execute(null);
    }

    // ---------- Settings ----------
    public static async Task SettingsAsync(AppServices services, string output, Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var settings = services.Store.Settings;
        var player = services.PlayerState;
        SettingsHooks.CreateAiSettings = _ => new TextBlock { Text = "AI hook control" };
        SettingsHooks.CreateUpdatesSettings = null;
        SettingsHooks.CreateTorrentSettings = null;
        var window = new SettingsWindow(settings, player, services) { Width = 680, Height = 900 };
        window.Show();
        await pump(() => false, 300);

        check(window.Tabs.SequenceEqual([SettingsTab.General, SettingsTab.Library, SettingsTab.Downloads, SettingsTab.Playback, SettingsTab.Discovery, SettingsTab.Torrents, SettingsTab.Data]),
            "Settings has seven tabs in order: " + string.Join(", ", window.Tabs));
        var tabButtons = window.GetVisualDescendants().OfType<RadioButton>().Where(b => b.Name?.StartsWith("Tab_") == true).ToList();
        check(tabButtons.Count == 7 && tabButtons.Select(b => AutomationProperties.GetName(b)).SequenceEqual(["General", "Library", "Downloads", "Playback", "Discovery", "Torrents", "Data"]),
            "the tab strip shows General, Library, Downloads, Playback, Discovery, Torrents, Data");
        var saveButton = Named<Button>(window, "SaveButton")!;
        check(saveButton.Content as string == "Save Settings" && window.GetVisualDescendants().OfType<Button>().Count(b => b.Content as string == "Save Settings") == 1,
            "one shared Save Settings action");

        // Every previous setting is still reachable, grouped by tab.
        var expected = new (SettingsTab Tab, string[] Texts)[]
        {
            (SettingsTab.General, ["Appearance", "Theme", "Accent colour", "Myra icon", "Icon style", "Updates", "Notifications", "Notify me about new episodes of followed series",
                "This product uses the TMDB API but is not endorsed or certified by TMDB.", "About Myra"]),
            (SettingsTab.Library, ["Library index", "Indexing", "Index Management", "Personal Library"]),
            (SettingsTab.Downloads, ["Location", "Save downloads to", "aria2", "Performance", "Simultaneous files", "Connections per file", "Split count", "Retry count", "Speed limit"]),
            (SettingsTab.Playback, ["Player", "Autoplay next episode", "Skip intros and credits", "Default speed", "Audio language", "Subtitle language", "External player",
                "Free-First Subtitles", "Preferred language", "Fallback language", "OpenSubtitles account (optional)", "API key", "Username", "Password"]),
            (SettingsTab.Discovery, ["Home Discovery", "TMDB API Read Access Token", "Saved token", "Metadata", "Media Information (OMDb)", "OMDb API key", "Myra AI", "AI hook control"]),
            (SettingsTab.Torrents, ["Torrents", "Torrent support"]),
        };
        foreach (var (tab, texts) in expected)
        {
            window.SelectTab(tab);
            await pump(() => false, 80);
            var visible = window.GetVisualDescendants().OfType<TextBlock>().Where(t => t.IsEffectivelyVisible).Select(t => t.Text ?? "").ToList();
            var missing = texts.Where(text => !visible.Any(v => v.Contains(text, StringComparison.Ordinal))).ToList();
            check(missing.Count == 0, $"{tab} tab shows: {string.Join(", ", texts)}" + (missing.Count == 0 ? "" : " (missing: " + string.Join(", ", missing) + ")"));
        }
        window.SelectTab(SettingsTab.Downloads);
        await pump(() => false, 80);
        var buttons = window.GetVisualDescendants().OfType<Button>().Where(b => b.IsEffectivelyVisible).ToList();
        check(buttons.Any(b => b.Name == "BrowseDownloads") && buttons.Any(b => b.Name == "BrowseAria2"), "Downloads tab keeps the folder and aria2 Browse buttons");
        window.SelectTab(SettingsTab.Playback);
        await pump(() => false, 80);
        check(window.GetVisualDescendants().OfType<Button>().Any(b => b.Name == "BrowseVlc" && b.IsEffectivelyVisible), "Playback tab keeps the VLC Browse button");
        window.SelectTab(SettingsTab.Discovery);
        await pump(() => false, 80);
        check(window.GetVisualDescendants().OfType<TextBox>().Any(t => t.Watermark == "OMDb API Key (optional)" && t.IsEffectivelyVisible)
            && window.GetVisualDescendants().OfType<TextBox>().Any(t => t.Watermark == "TMDB API Read Access Token" && t.IsEffectivelyVisible),
            "Discovery tab keeps the OMDb and TMDB credential fields");
        check(window.GroupTitles(SettingsTab.Downloads).SequenceEqual(["Location", "Performance", "New episodes"]) && window.GroupTitles(SettingsTab.Playback).First() == "Player",
            "settings are grouped rows: " + string.Join(", ", window.GroupTitles(SettingsTab.Playback)));

        // Placeholders and their hooks.
        window.SelectTab(SettingsTab.General);
        await pump(() => false, 60);
        check(window.GetVisualDescendants().OfType<Button>().Any(b => b.Content as string == "Check Now" && !b.IsEnabled && b.IsEffectivelyVisible), "Updates shows a placeholder with a disabled Check Now");
        window.Close();
        SettingsHooks.CreateUpdatesSettings = _ => new TextBlock { Text = "Updates hook control" };
        SettingsHooks.CreateTorrentSettings = _ => new TextBlock { Text = "Torrents hook control" };
        var hooked = new SettingsWindow(settings, player, services) { Width = 680, Height = 900 };
        hooked.Show();
        await pump(() => false, 200);
        check(hooked.GetVisualDescendants().OfType<TextBlock>().Any(t => t.Text == "Updates hook control" && t.IsEffectivelyVisible), "the Updates hook control appears in General");
        hooked.SelectTab(SettingsTab.Torrents);
        await pump(() => false, 80);
        check(hooked.GetVisualDescendants().OfType<TextBlock>().Any(t => t.Text == "Torrents hook control" && t.IsEffectivelyVisible)
            && !hooked.GetVisualDescendants().OfType<TextBlock>().Any(t => t.Text == "Torrent support"), "the Torrents hook control replaces the placeholder");
        hooked.Close();
        SettingsHooks.CreateUpdatesSettings = null;
        SettingsHooks.CreateTorrentSettings = null;

        // Save Settings writes values, credentials and player preferences.
        window = new SettingsWindow(settings, player, services) { Width = 680, Height = 900 };
        window.Show();
        await pump(() => false, 200);
        ComboBox Select(string name) => window.GetVisualDescendants().OfType<ComboBox>().First(c => AutomationProperties.GetName(c) == name);
        void Choose<T>(string name, T value) where T : notnull =>
            Select(name).SelectedItem = ((IEnumerable<SettingsOption<T>>)Select(name).ItemsSource!).First(o => EqualityComparer<T>.Default.Equals(o.Value, value));
        window.SelectTab(SettingsTab.Downloads);
        Choose("Simultaneous files", 6);
        Choose("Connections per file", 12);
        Choose("Speed limit", "5M");
        window.SelectTab(SettingsTab.Library);
        Choose("Indexing", IndexingMode.LowImpact);
        window.SelectTab(SettingsTab.Playback);
        var autoplay = window.GetVisualDescendants().OfType<ToggleSwitch>().First(t => AutomationProperties.GetName(t) == "Autoplay next episode");
        autoplay.IsChecked = false;
        Choose("Audio language", "hi");
        window.SelectTab(SettingsTab.General);
        Choose("Theme", AppThemeMode.Light);
        window.GetVisualDescendants().OfType<Button>().First(b => b.Name == "AccentBlue").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        check(settings.AccentColor == "Blue" && settings.Theme == AppThemeMode.Light && settings.ConcurrentDownloads == 6 && settings.SpeedLimit == "5M" && settings.IndexingMode == IndexingMode.LowImpact,
            "settings edits apply to the settings object");
        window.SelectTab(SettingsTab.Discovery);
        await pump(() => false, 100);
        window.GetVisualDescendants().OfType<TextBox>().First(t => t.Watermark == "OMDb API Key (optional)").Text = "omdb-save-test";
        var status = Named<TextBlock>(window, "SaveStatus")!;
        var ok = window.Save();
        await pump(() => false, 100);
        var stored = AppStore.Load().Settings;
        check(ok && status.Text == "Settings saved." && stored.ConcurrentDownloads == 6 && stored.ConnectionsPerFile == 12 && stored.SpeedLimit == "5M"
            && stored.IndexingMode == IndexingMode.LowImpact && stored.Theme == AppThemeMode.Light && stored.AccentColor == "Blue",
            "Save Settings writes the settings file: " + status.Text);
        var savedPlayer = PlayerPersonalState.Load();
        check(!savedPlayer.Autoplay && savedPlayer.AudioLanguage == "hi", "Save Settings writes the player preferences");
        check(services.Secrets.Read(SecretNames.OmdbApiKey) == "omdb-save-test", "Save Settings stores a typed credential in the secure store");
        check(services.IndexRefresh.Mode == IndexingMode.LowImpact, "Save Settings applies the indexing mode");
        check(MyraAccentPalette.Parse(settings.AccentColor) == MyraAccent.Blue, "the accent choice parses and applies");

        // Restore the defaults the other checks expect.
        window.Close();
        settings.AccentColor = "";
        settings.Theme = AppThemeMode.System;
        settings.ConcurrentDownloads = 4;
        settings.ConnectionsPerFile = 8;
        settings.SpeedLimit = "0";
        settings.IndexingMode = IndexingMode.Balanced;
        player.Autoplay = true;
        player.AudioLanguage = "en";
        services.Store.Save();
        App.ApplyTheme(AppThemeMode.System);
        MyraAccentPalette.Apply(MyraAccent.Multicolor);

        // Screenshots: each tab in Light and Dark, with the real AI settings control.
        SettingsHooks.CreateAiSettings = s => new AiSettingsView(s);
        foreach (var (mode, suffix) in new[] { (AppThemeMode.Light, "light"), (AppThemeMode.Dark, "dark") })
        {
            App.ApplyTheme(mode);
            var shots = new SettingsWindow(settings, player, services) { Width = 680, Height = 900 };
            shots.Show();
            await pump(() => false, 250);
            foreach (var tab in shots.Tabs)
            {
                shots.SelectTab(tab);
                await pump(() => false, 120);
                Capture(shots, output, $"50-settings-{tab.ToString().ToLowerInvariant()}-{suffix}.png");
            }
            shots.Close();
        }
        App.ApplyTheme(AppThemeMode.System);
        SettingsHooks.CreateAiSettings = null;
    }

    /// Design tokens and the shared components, rendered in Light and Dark.
    public static async Task ComponentsAsync(string output, Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        check(MyraAccentPalette.Color(MyraAccent.Multicolor, dark: false) == Avalonia.Media.Color.Parse("#5B4BDB")
            && MyraAccentPalette.Color(MyraAccent.Multicolor, dark: true) == Avalonia.Media.Color.Parse("#8B7CFF")
            && MyraAccentPalette.Parse("") == MyraAccent.Multicolor && MyraAccentPalette.Parse("nonsense") == MyraAccent.Multicolor
            && Enum.GetValues<MyraAccent>().Length == 9, "the Myra indigo accent and the nine macOS accent choices");
        var fluent = Application.Current!.Styles.OfType<Avalonia.Themes.Fluent.FluentTheme>().First();
        MyraAccentPalette.Apply(MyraAccent.Blue);
        check(fluent.Palettes[Avalonia.Styling.ThemeVariant.Light].Accent == Avalonia.Media.Color.Parse("#007AFF")
            && fluent.Palettes[Avalonia.Styling.ThemeVariant.Dark].Accent == Avalonia.Media.Color.Parse("#0A84FF"), "choosing an accent sets the Fluent accent for Light and Dark");
        MyraAccentPalette.Apply(MyraAccent.Multicolor);

        var chosen = new List<string>();
        var on = new HashSet<string> { "Drama" };
        var chips = new ChipBar<string>([new("Drama", "Drama", true), new("Comedy", "Comedy", true), new("Hide", "Hide watched")], on.Contains,
            id => { if (!on.Remove(id)) on.Add(id); chosen.Add(id); });
        var segmentValue = "Grid";
        var segmented = new SegmentedControl<string>([("Grid", "Grid"), ("List", "List")], segmentValue, v => segmentValue = v);
        var pills = new WrapPanel { ItemSpacing = 8 };
        foreach (var style in Enum.GetValues<StatusPillStyle>()) pills.Children.Add(new StatusPill(style.ToString(), style));
        var card = new RowCard(
        [
            new RowCardItem("a", "Some.Show.S01E01.720p.mkv", Tags: ["mkv"], Meta: ["1.2 GB", "4.1 MB/s"], Status: new StatusPill("Downloading", StatusPillStyle.Live), Progress: 0.42,
                Actions: [new RowCardAction("Pause", "IconPause", () => { }), new RowCardAction("Cancel", "IconStop", () => { })]),
            new RowCardItem("b", "Arrival.Point.2025.1080p.mkv", "IconTv", Meta: ["Completed"], Status: new StatusPill("Done", StatusPillStyle.Ok),
                Actions: [new RowCardAction("Retry", null, () => { }, IsTextButton: true)]),
        ]);
        var picker = new MyraAccentPicker(MyraAccent.Multicolor, _ => { });
        var host = new StackPanel { Margin = new Avalonia.Thickness(24), Spacing = 14, Width = 640 };
        host.Children.Add(new SectionHeader("Section header", 12, "See All", () => { }));
        host.Children.Add(pills);
        host.Children.Add(chips);
        host.Children.Add(segmented);
        host.Children.Add(picker);
        host.Children.Add(card);
        host.Children.Add(new SettingsGroup("Settings group", "A note under the panel.",
            new SettingsToggleRow("Switch row", true, _ => { }, "Detail line"),
            new SettingsRow("Select row", null, SettingsSelect.Create("Select row", SettingsSelect.Numbers([1, 2, 3]), 2, _ => { }))));
        var window = new Window { Width = 700, Height = 900, Content = new ScrollViewer { Content = host } };
        window.Show();
        await pump(() => false, 250);
        var pillClasses = pills.Children.OfType<StatusPill>().Select(p => p.Classes.Contains("statuspill") && (p.Variant == StatusPillStyle.Neutral || p.Classes.Contains(p.Variant.ToString().ToLowerInvariant()))).ToList();
        check(pillClasses.Count == 5 && pillClasses.All(x => x), "StatusPill carries the style class for each of ok, warn, err, live and neutral");
        var chipButtons = chips.GetVisualDescendants().OfType<ToggleButton>().ToList();
        check(chipButtons.Count == 3 && chipButtons[0].IsChecked == true && chipButtons[1].IsChecked == false, "ChipBar shows the selected chip as on");
        chipButtons[1].RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        check(chosen.SequenceEqual(["Comedy"]) && chipButtons[1].IsChecked == true, "clicking a chip toggles it");
        var segments = segmented.GetVisualDescendants().OfType<RadioButton>().ToList();
        segments[1].IsChecked = true;
        check(segmentValue == "List" && segmented.Selection == "List", "SegmentedControl reports the chosen segment");
        check(card.GetVisualDescendants().OfType<ProgressBar>().Count() == 1 && card.GetVisualDescendants().OfType<Button>().Count() == 3, "RowCard shows a progress bar and its actions");
        foreach (var (mode, suffix) in new[] { (AppThemeMode.Light, "light"), (AppThemeMode.Dark, "dark") })
        {
            App.ApplyTheme(mode);
            await pump(() => false, 200);
            Capture(window, output, $"60-components-{suffix}.png");
        }
        App.ApplyTheme(AppThemeMode.System);
        window.Close();
    }

    /// The main window in Light and Dark, with Home and Sources.
    public static async Task MainWindowShotsAsync(MainWindow window, MainViewModel vm, string output, Func<Func<bool>, int, Task> pump)
    {
        foreach (var (mode, suffix) in new[] { (AppThemeMode.Light, "light"), (AppThemeMode.Dark, "dark") })
        {
            App.ApplyTheme(mode);
            MyraAccentPalette.Apply(MyraAccent.Multicolor);
            foreach (var section in new[] { ShellSection.Home, ShellSection.Sources, ShellSection.Downloads, ShellSection.Transfers })
            {
                vm.Section = section;
                await pump(() => false, 250);
                Capture(window, output, $"40-main-{section.ToString().ToLowerInvariant()}-{suffix}.png");
            }
        }
        App.ApplyTheme(AppThemeMode.System);
        vm.Section = ShellSection.Home;
    }
}
