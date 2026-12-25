using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Templates;
using Avalonia.Input;
using Avalonia.Layout;
using Avalonia.Media;
using Myra.App.Controls;
using Myra.App.Services;
using Myra.App.Torrents;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core.Torrents;

namespace Myra.App.Pages;

/// The Search tab of the Transfers page (macOS TorrentSearchView): query, indexer chips, filters, sort and
/// results. Nothing is sent to an indexer until the user presses Search, Return or Retry.
public sealed class TorrentSearchView : UserControl
{
    private readonly MainViewModel _main;
    private readonly TransfersViewModel _vm;

    private readonly TextBox _query;
    private readonly Button _search;
    private readonly Button _cancel;
    private readonly ContentControl _indexerHost = new() { Name = "IndexerChips" };
    private readonly ContentControl _filterHost = new();
    private readonly TextBlock _notice = Warning("SearchNotice");
    private readonly StackPanel _progress;
    private readonly TextBlock _progressText = new() { FontSize = 12, Name = "SearchProgressText" };
    private readonly Border _banner;
    private readonly TextBlock _bannerText = new() { FontSize = 12, TextWrapping = TextWrapping.Wrap, Name = "OfflineText" };
    private readonly StackPanel _bannerLines = new() { Spacing = 2, Name = "OfflineLines" };
    private readonly Button _retry;
    private readonly StackPanel _importing;
    private readonly TextBlock _count = new() { FontSize = 12, Name = "ResultCount" };
    private readonly StackPanel _heading;
    private readonly ListBox _results;
    private readonly ContentControl _empty = new() { Name = "SearchEmpty" };
    private readonly TextBlock _disclaimer;

    private string _indexerKey = "";
    private string _resultsKey = "";
    private string _emptyKey = "";

    public TorrentSearchView(MainViewModel main, TransfersViewModel vm)
    {
        _main = main;
        _vm = vm;

        _query = new TextBox { Name = "SearchBox", Classes = { "search" }, Watermark = "Search torrents by title, e.g. Sintel 1080p", Text = vm.SearchQuery };
        Avalonia.Automation.AutomationProperties.SetName(_query, "Search torrents");
        _query.TextChanged += (_, _) =>
        {
            vm.SearchQuery = _query.Text ?? "";
            _search!.IsEnabled = !string.IsNullOrWhiteSpace(_query.Text);
        };
        _query.KeyDown += (_, e) =>
        {
            if (e.Key != Key.Enter) return;
            e.Handled = true;
            vm.StartSearch();
        };
        _search = Act("Search", vm.StartSearch, accent: true, name: "SearchButton");
        _search.IsEnabled = !string.IsNullOrWhiteSpace(vm.SearchQuery);
        _cancel = Act("Cancel", () => vm.Search.Cancel(), name: "CancelSearchButton");
        var bar = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto,Auto"), ColumnSpacing = 8 };
        bar.Children.Add(_query);
        Grid.SetColumn(_cancel, 1);
        bar.Children.Add(_cancel);
        Grid.SetColumn(_search, 2);
        bar.Children.Add(_search);

        _progress = new StackPanel
        {
            Name = "SearchProgress", Orientation = Orientation.Horizontal, Spacing = 8,
            Children = { new ProgressBar { IsIndeterminate = true, Width = 80, Height = 4, VerticalAlignment = VerticalAlignment.Center }, _progressText },
        };

        _retry = Act("Retry", () => _ = vm.Search.RetryFailed(), name: "RetryButton");
        _retry.VerticalAlignment = VerticalAlignment.Top;
        var bannerGrid = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto"), ColumnSpacing = 10 };
        bannerGrid.Children.Add(new StackPanel { Spacing = 6, Children = { _bannerText, _bannerLines } });
        Grid.SetColumn(_retry, 1);
        bannerGrid.Children.Add(_retry);
        _banner = new Border { Name = "OfflineBanner", Child = bannerGrid, Padding = new Thickness(12), CornerRadius = new CornerRadius(10) };
        _banner.Bind(Border.BackgroundProperty, _banner.GetResourceObservable("MyraWarnSoftBrush"));

        _importing = new StackPanel
        {
            Name = "ImportingRow", Orientation = Orientation.Horizontal, Spacing = 8,
            Children =
            {
                new ProgressBar { IsIndeterminate = true, Width = 80, Height = 4, VerticalAlignment = VerticalAlignment.Center },
                new TextBlock { Text = "Fetching torrent metadata…", FontSize = 12, VerticalAlignment = VerticalAlignment.Center },
                Act("Cancel", () => vm.CancelImportCommand.Execute(null), name: "CancelImportButton"),
            },
        };

        _heading = new StackPanel
        {
            Orientation = Orientation.Horizontal, Spacing = 8,
            Children = { new TextBlock { Text = "Results", FontSize = 15, FontWeight = FontWeight.SemiBold }, _count },
        };
        _count.VerticalAlignment = VerticalAlignment.Center;

        _disclaimer = new TextBlock
        {
            Text = "Peers and trackers can see your IP address. Only play or download content you have the right to. Archive and Blender licences are declared by their sources; verify permission there.",
            FontSize = 12, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(26, 8, 26, 12), Classes = { "muted" },
        };

        // A ListBox builds only the rows on screen: ten indexers can return hundreds of results.
        _results = new ListBox
        {
            Name = "SearchResults", Background = Brushes.Transparent, Padding = new Thickness(26, 0),
            ItemTemplate = new FuncDataTemplate<TorrentSearchResult>((result, _) => result is null ? null : Row(result), false),
        };
        ScrollViewer.SetHorizontalScrollBarVisibility(_results, Avalonia.Controls.Primitives.ScrollBarVisibility.Disabled);

        var top = new StackPanel
        {
            Margin = new Thickness(26, 0, 26, 8), Spacing = 10,
            Children = { bar, _indexerHost, _filterHost, _notice, _progress, _banner, _importing, _heading },
        };
        var dock = new DockPanel();
        DockPanel.SetDock(top, Dock.Top);
        DockPanel.SetDock(_disclaimer, Dock.Bottom);
        dock.Children.Add(top);
        dock.Children.Add(_disclaimer);
        dock.Children.Add(new Panel { Children = { _results, _empty } });
        Content = dock;

        _filterHost.Content = Filters();
        Rebuild();
    }

    public void FocusQuery() => _query.Focus();

    public void Rebuild()
    {
        var session = _vm.Search;
        var indexers = _vm.Indexers;
        // A removed indexer has no place in the banner or the count.
        var statuses = session.Statuses.Where(s => indexers.Any(i => i.Id == s.IndexerId)).ToList();
        var searching = session.Phase == TorrentSearchPhase.Searching;
        var failed = statuses.Where(s => s.Failure is not null).ToList();

        var indexerKey = string.Join('|', indexers.Select(i => $"{i.Id}:{i.Name}:{i.Enabled}:{failed.Any(f => f.IndexerId == i.Id)}"));
        if (indexerKey != _indexerKey)
        {
            _indexerKey = indexerKey;
            _indexerHost.Content = IndexerRow(indexers, failed);
        }

        _cancel.IsVisible = searching;
        _notice.Text = session.Notice;
        _notice.IsVisible = session.Notice is not null;

        var waiting = statuses.Count(s => s.Searching);
        _progress.IsVisible = searching;
        _progressText.Text = waiting == 1 ? "Waiting for 1 indexer…" : $"Searching {waiting} indexers…";

        _banner.IsVisible = failed.Count > 0 && indexers.Any(i => i.Enabled);
        _retry.IsEnabled = !searching;
        _bannerText.Text = $"{string.Join(", ", failed.Select(f => f.Name))} did not respond. Showing results from {statuses.Count - failed.Count} of {statuses.Count} indexers.";
        _bannerLines.Children.Clear();
        foreach (var status in failed)
            _bannerLines.Children.Add(new TextBlock { Text = $"{status.Name}: {status.Failure!.Message}", FontSize = 11, TextWrapping = TextWrapping.Wrap });

        _importing.IsVisible = _vm.Importing;

        var anyOn = indexers.Any(i => i.Enabled);
        var shown = anyOn && session.Phase != TorrentSearchPhase.Idle ? _vm.SearchFilter.Apply(session.Collected) : [];
        _heading.IsVisible = shown.Count > 0;
        _count.Text = shown.Count.ToString();
        _disclaimer.IsVisible = shown.Count > 0;
        // Rows are replaced only when the list changes, so a progress update keeps the scroll position.
        var resultsKey = _vm.Importing + "|" + string.Join('\n', shown.Select(r => $"{r.Id}:{r.Seeders}:{r.AlsoFrom.Count}"));
        if (resultsKey != _resultsKey)
        {
            _resultsKey = resultsKey;
            _results.ItemsSource = shown;
        }
        _results.IsVisible = shown.Count > 0;

        var (title, message) = !anyOn ? ("No indexers turned on", "Turn on at least one indexer to search.")
            : session.Phase == TorrentSearchPhase.Idle ? ("Search from inside Myra",
                "Results come only from indexers you turned on. Nothing is sent until you press Search. Choose Play Now to stream, or Download to keep a copy.")
            : shown.Count == 0 && !searching ? ($"No matches for “{session.SearchedQuery}”", "Try fewer words, lower the minimum seeders, or turn on another indexer.")
            : ("", "");
        var reset = anyOn && session.Phase != TorrentSearchPhase.Idle && !_vm.SearchFilter.IsDefault;
        var emptyKey = $"{title}|{reset}";
        if (emptyKey != _emptyKey)
        {
            _emptyKey = emptyKey;
            _empty.Content = title.Length == 0 ? null : Empty(title, message, !anyOn
                ? Act("Open Torrent Settings", OpenSettings, name: "OpenTorrentSettings")
                : reset ? Act("Reset filters", ResetFilters, name: "ResetFilters") : null);
        }
        _empty.IsVisible = title.Length > 0;
    }

    private Control IndexerRow(IReadOnlyList<TorrentIndexer> indexers, IReadOnlyList<IndexerStatus> failed)
    {
        var chips = new ChipBar<Guid>(
            indexers.Select(i => new ChipItem<Guid>(i.Id, i.Name + (failed.Any(f => f.IndexerId == i.Id) ? " · offline" : ""))),
            id => _vm.Indexers.FirstOrDefault(i => i.Id == id)?.Enabled == true,
            id => _vm.ToggleIndexer(id));
        var manage = Act("Manage indexers…", OpenSettings, name: "ManageIndexers");
        var row = new WrapPanel { ItemSpacing = 10, LineSpacing = 6 };
        row.Children.Add(Label("Indexers"));
        row.Children.Add(chips);
        row.Children.Add(manage);
        return row;
    }

    private Control Filters()
    {
        var qualities = new ChipBar<TorrentQuality>(
            Enum.GetValues<TorrentQuality>().Select(q => new ChipItem<TorrentQuality>(q, TorrentQualities.Label(q))),
            q => _vm.SearchFilter.Qualities.Contains(q),
            q =>
            {
                var next = _vm.SearchFilter.Qualities.ToHashSet();
                if (!next.Remove(q)) next.Add(q);
                _vm.SearchFilter = _vm.SearchFilter with { Qualities = next };
                Rebuild();
            });
        var seeders = SettingsSelect.Create("Minimum seeders",
            TorrentSearchFilter.SeederChoices.Select(n => new SettingsOption<int>(n, $"Min seeders · {n}")).ToList(), _vm.SearchFilter.MinimumSeeders, n =>
            {
                _vm.SearchFilter = _vm.SearchFilter with { MinimumSeeders = n };
                Rebuild();
            });
        seeders.Name = "MinimumSeeders";
        var sort = SettingsSelect.Create("Sort results",
            Enum.GetValues<TorrentSearchSort>().Select(s => new SettingsOption<TorrentSearchSort>(s, TorrentSearchFilter.SortTitle(s))).ToList(), _vm.SearchFilter.Sort, s =>
            {
                _vm.SearchFilter = _vm.SearchFilter with { Sort = s };
                Rebuild();
            });
        sort.Name = "SearchSort";
        var row = new WrapPanel { ItemSpacing = 10, LineSpacing = 6 };
        row.Children.Add(Label("Filter"));
        row.Children.Add(qualities);
        row.Children.Add(seeders);
        row.Children.Add(sort);
        return row;
    }

    private void ResetFilters()
    {
        _vm.SearchFilter = new TorrentSearchFilter { Sort = _vm.SearchFilter.Sort };
        _filterHost.Content = Filters();
        Rebuild();
    }

    /// Settings opens on its Torrents tab.
    private void OpenSettings()
    {
        SettingsWindow.NextTab = SettingsTab.Torrents;
        _main.OpenSettingsCommand.Execute(null);
    }

    private Control Row(TorrentSearchResult result)
    {
        List<string> meta = [result.IndexerName + (result.AlsoFrom.Count == 0 ? "" : $" +{result.AlsoFrom.Count}")];
        if (result.Published is { } published) meta.Add(Age(published));
        if (result.Size is { } size) meta.Add(Myra.App.ViewModels.Format.Bytes(size));
        if (result.Seeders is { } seeders) meta.Add($"↑ {seeders}" + (result.Leechers is { } leechers ? $"  ↓ {leechers}" : ""));
        else if (result.License is not null) meta.Add("Open licence");
        if (result.Quality is { } quality) meta.Add(TorrentQualities.Label(quality));

        var text = new StackPanel
        {
            Spacing = 3, VerticalAlignment = VerticalAlignment.Center,
            Children =
            {
                new TextBlock { Text = result.Title, FontWeight = FontWeight.SemiBold, TextWrapping = TextWrapping.Wrap, MaxLines = 2, TextTrimming = TextTrimming.CharacterEllipsis },
                new TextBlock { Text = string.Join(" · ", meta), FontSize = 12, Classes = { "muted" }, TextWrapping = TextWrapping.Wrap },
            },
        };
        var actions = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6, VerticalAlignment = VerticalAlignment.Center };
        void Import() => _ = _vm.ImportDiscoveryAsync(result.ToDiscoveryItem());
        foreach (var button in new[] { Act("Play Now", Import, accent: true), Act("Download", Import) })
        {
            button.IsEnabled = !_vm.Importing;
            actions.Children.Add(button);
        }
        if (result.ShareableMagnet is { } magnet) actions.Children.Add(Icon("IconCopy", "Copy magnet link", () => _ = CopyAsync(magnet)));
        if ((result.ArchiveId is not null || result.License is not null) && result.SourceUrl is { } source)
            actions.Children.Add(Icon("IconLink", "View source", () => ShellLinks.Open(source.AbsoluteUri)));
        var grid = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto"), ColumnSpacing = 12, Margin = new Thickness(0, 4) };
        grid.Children.Add(text);
        Grid.SetColumn(actions, 1);
        grid.Children.Add(actions);
        return grid;
    }

    private async Task CopyAsync(string magnet)
    {
        if (_main.CopyText is null) return;
        await _main.CopyText(magnet);
        _main.ShowToast("Magnet link copied.");
    }

    private static string Age(DateTimeOffset published)
    {
        var days = (DateTime.Today - published.LocalDateTime.Date).Days;
        return days switch
        {
            <= 0 => "today",
            1 => "yesterday",
            < 31 => $"{days} days ago",
            _ => published.LocalDateTime.ToString("d MMM yyyy"),
        };
    }

    private static TextBlock Warning(string name)
    {
        var block = new TextBlock { Name = name, FontSize = 12, TextWrapping = TextWrapping.Wrap };
        block.Bind(TextBlock.ForegroundProperty, block.GetResourceObservable("MyraWarnBrush"));
        return block;
    }

    private static TextBlock Label(string text) =>
        new() { Text = text, FontSize = 12, FontWeight = FontWeight.SemiBold, Width = 66, VerticalAlignment = VerticalAlignment.Center, Height = 18 };

    private static Button Act(string title, Action click, bool accent = false, string? name = null)
    {
        var button = new Button { Content = title, Name = name };
        if (accent) button.Classes.Add("accent");
        button.Click += (_, _) => click();
        return button;
    }

    private static Button Icon(string icon, string title, Action click)
    {
        var button = new Button { Classes = { "iconbtn" }, Content = ShellIcon.Create(icon, 14) };
        ToolTip.SetTip(button, title);
        Avalonia.Automation.AutomationProperties.SetName(button, title);
        button.Click += (_, _) => click();
        return button;
    }

    private static Control Empty(string title, string message, Button? action)
    {
        var panel = new StackPanel { HorizontalAlignment = HorizontalAlignment.Center, Spacing = 6, Margin = new Thickness(26, 30), MaxWidth = 440 };
        panel.Children.Add(new TextBlock { Text = title, FontSize = 15, FontWeight = FontWeight.SemiBold, HorizontalAlignment = HorizontalAlignment.Center, TextWrapping = TextWrapping.Wrap, TextAlignment = TextAlignment.Center });
        panel.Children.Add(new TextBlock { Text = message, Classes = { "muted" }, TextWrapping = TextWrapping.Wrap, TextAlignment = TextAlignment.Center });
        if (action is not null)
        {
            action.HorizontalAlignment = HorizontalAlignment.Center;
            panel.Children.Add(action);
        }
        return panel;
    }
}
