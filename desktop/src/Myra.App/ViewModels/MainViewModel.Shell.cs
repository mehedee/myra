using System.Collections.ObjectModel;
using System.ComponentModel;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Myra.App.Services;
using Myra.App.Chrome;
using Myra.Core;

namespace Myra.App.ViewModels;

/// A toolbar button for the current page. It posts the same <see cref="MyraCommand"/> as its menu item,
/// so it enables and disables with the menu (macOS RootView.pageActions).
public sealed partial class ShellToolbarAction(MainViewModel owner, MyraCommand command, string icon, bool isPrimary = false) : ObservableObject
{
    public MyraCommand Command { get; } = command;
    public string Title { get; } = MyraCommands.Title(command).TrimEnd('…');
    public string Icon { get; } = icon;
    public bool IsPrimary { get; } = isPrimary;
    [ObservableProperty] private bool _isEnabled = true;
    [ObservableProperty] private string _tooltip = MyraCommands.Title(command);

    [RelayCommand] private void Invoke() => owner.Post(Command);
}

// Shell routing, section-aware toolbar, sidebar badges, Filters summary and the sidebar indexing footer.
// Page API for later workers: ShellSection, Section / ShowSection, IsHome..IsTransfers, ToolbarSearchText,
// Post(MyraCommand) and CommandPosted, TransfersActiveCount, OpenTorrentLinkHandler / ImportTorrentFileHandler.
public sealed partial class MainViewModel
{
    // ---------- Command routing ----------

    /// Raised after a command ran, so a page can react to page-owned actions (macOS: the notification).
    public event Action<MyraCommand>? CommandPosted;

    /// Asks the window to focus the toolbar search field (Find).
    public event Action? FocusSearchRequested;

    /// Set in <see cref="InitializeTorrents"/>: Open Torrent Link focuses the Transfers link field and Import Torrent File
    /// opens the file picker. While null, the torrent commands are disabled with a reason.
    public Action? OpenTorrentLinkHandler
    {
        get => _openTorrentLink;
        set
        {
            _openTorrentLink = value;
            UpdateToolbarAvailability();
        }
    }

    public Action? ImportTorrentFileHandler { get; set; }

    /// Running torrent transfers, shown as the Transfers badge. <see cref="TransfersViewModel"/> sets it.
    [ObservableProperty] private int _transfersActiveCount;

    /// The Transfers page's query. It narrows the Active list.
    [ObservableProperty] private string _transfersSearchText = "";

    private Action? _openTorrentLink;

    public MyraCommandContext CommandContext => new()
    {
        IsPlayingMedia = IsPlayerVisible,
        HasActiveDownloads = Batches.Any(b => b.CanPause),
        HasPausedDownloads = Batches.Any(b => b.Status == TransferStatus.Paused),
        HasCompletedDownloads = Batches.Any(b => b.Status == TransferStatus.Completed),
        HasSources = Categories.Count > 0,
        TorrentsAvailable = OpenTorrentLinkHandler is not null,
        CurrentSection = Section,
        HasConfidentMatches = ConfidentMatchCount > 0,
        CanGoBack = Navigator.CanGoBack,
        CanGoForward = Navigator.CanGoForward,
    };

    public MyraCommandAvailability Availability(MyraCommand command) => MyraCommands.Availability(command, CommandContext);

    /// Runs a command when it is available now. Menus, toolbar buttons and shortcuts all come here.
    public void Post(MyraCommand command)
    {
        if (!Availability(command).IsEnabled) return;
        switch (command)
        {
            case MyraCommand.ShowHome: GoToSection(ShellSection.Home); break;
            case MyraCommand.ShowSources: GoToSection(ShellSection.Sources); break;
            case MyraCommand.ShowDownloads: GoToSection(ShellSection.Downloads); break;
            case MyraCommand.ShowTransfers: GoToSection(ShellSection.Transfers); break;
            case MyraCommand.ShowCollections: GoToSection(ShellSection.Collections); break;
            case MyraCommand.ShowAttention: GoToSection(ShellSection.Attention); break;
            case MyraCommand.ShowInsights: GoToSection(ShellSection.Insights); break;
            case MyraCommand.AddSource: AddSourceCommand.Execute(null); break;
            case MyraCommand.OpenTorrentLink:
                GoToSection(ShellSection.Transfers);
                OpenTorrentLinkHandler?.Invoke();
                break;
            case MyraCommand.ImportTorrentFile:
                GoToSection(ShellSection.Transfers);
                ImportTorrentFileHandler?.Invoke();
                break;
            case MyraCommand.RefreshLibrary: RefreshIndexNowCommand.Execute(null); break;
            case MyraCommand.Find: FocusSearchRequested?.Invoke(); break;
            case MyraCommand.PauseAllDownloads:
                foreach (var batch in Batches.Where(b => b.CanPause).ToList()) _ = Downloads.PauseAsync(batch);
                break;
            case MyraCommand.ResumeAllDownloads:
                foreach (var batch in Batches.Where(b => b.Status == TransferStatus.Paused).ToList()) _ = Downloads.ResumeAsync(batch);
                break;
            case MyraCommand.ClearCompletedDownloads: Downloads.ClearCompleted(); break;
            case MyraCommand.PickSomething:
                if (Section is ShellSection.Movies or ShellSection.Series)
                {
                    var page = Section == ShellSection.Movies ? Movies : Series;
                    _ = PickAsync(page.Heading, page.Results, resetFilters: page.ClearFilters);
                    break;
                }
                // Home picks from what it shows: a category page stays open.
                if (Section is not (ShellSection.Home or ShellSection.Personal)) GoToSection(ShellSection.Home);
                _ = Home.PickSomethingCommand.ExecuteAsync(null);
                break;
            case MyraCommand.AskMyra: _ = OpenAiAsync(AiFeature.Assistant); break;
            case MyraCommand.ShowSettings: _ = OpenSettingsAsync(); break;
            case MyraCommand.ShowMovies: GoToSection(ShellSection.Movies); break;
            case MyraCommand.ShowSeries: GoToSection(ShellSection.Series); break;
            case MyraCommand.GoBack: Navigator.Back(); break;
            case MyraCommand.GoForward: Navigator.Forward(); break;
        }
        CommandPosted?.Invoke(command);
    }

    [RelayCommand] private void Run(MyraCommand command) => Post(command);

    // ---------- Toolbar ----------

    public ObservableCollection<ShellToolbarAction> ToolbarActions { get; } = [];
    public bool HasToolbarActions => ToolbarActions.Count > 0;

    /// Pick Something, Myra AI and Filters belong to Home (and its Watchlist view).
    public bool ShowHomeActions => Section is ShellSection.Home or ShellSection.Personal;

    private void InitializeShell()
    {
        foreach (var batch in Store.Batches) batch.PropertyChanged += OnBatchChanged;
        Store.Batches.CollectionChanged += (_, e) =>
        {
            if (e.NewItems is not null)
                foreach (DownloadBatch batch in e.NewItems) batch.PropertyChanged += OnBatchChanged;
            if (e.OldItems is not null)
                foreach (DownloadBatch batch in e.OldItems) batch.PropertyChanged -= OnBatchChanged;
        };
        Home.PropertyChanged += OnHomeChanged;
        Offline.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(OfflineViewModel.Query)) NotifySearch();
        };
        Transfers.Updated += RefreshDownloadOverview;
        RefreshToolbarActions();
        UpdateShellCounts();
    }

    private void OnBatchChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(DownloadBatch.Status)) UpdateShellCounts();
        RefreshDownloadOverview();
    }

    private void OnHomeChanged(object? sender, PropertyChangedEventArgs e)
    {
        switch (e.PropertyName)
        {
            case nameof(HomeViewModel.Query):
                NotifySearch();
                OnPropertyChanged(nameof(ShowAskMyraRow));
                OnPropertyChanged(nameof(AskMyraText));
                break;
            case nameof(HomeViewModel.Genre) or nameof(HomeViewModel.Language) or nameof(HomeViewModel.Year)
                or nameof(HomeViewModel.Source) or nameof(HomeViewModel.Rating) or nameof(HomeViewModel.HideWatched):
                OnPropertyChanged(nameof(ActiveFilterCount));
                OnPropertyChanged(nameof(HasActiveFilters));
                OnPropertyChanged(nameof(FilterSummary));
                OnPropertyChanged(nameof(FilterButtonLabel));
                break;
        }
    }

    private void NotifySearch()
    {
        OnPropertyChanged(nameof(ToolbarSearchText));
        OnPropertyChanged(nameof(HasToolbarSearchText));
    }

    private void RefreshToolbarActions()
    {
        ToolbarActions.Clear();
        switch (Section)
        {
            case ShellSection.Sources:
                ToolbarActions.Add(new(this, MyraCommand.RefreshLibrary, "IconRefresh"));
                ToolbarActions.Add(new(this, MyraCommand.AddSource, "IconPlus", isPrimary: true));
                break;
            case ShellSection.Downloads:
                ToolbarActions.Add(new(this, MyraCommand.PauseAllDownloads, "IconPause"));
                ToolbarActions.Add(new(this, MyraCommand.ClearCompletedDownloads, "IconDelete"));
                break;
            case ShellSection.Transfers:
                ToolbarActions.Add(new(this, MyraCommand.OpenTorrentLink, "IconLink", isPrimary: true));
                break;
            case ShellSection.Collections:
                ToolbarActions.Add(new(this, MyraCommand.NewSmartCollection, "IconPlus", isPrimary: true));
                break;
            case ShellSection.Attention:
                ToolbarActions.Add(new(this, MyraCommand.AcceptConfidentMatches, "IconCheck", isPrimary: true));
                break;
        }
        OnPropertyChanged(nameof(HasToolbarActions));
        UpdateToolbarAvailability();
    }

    private void UpdateToolbarAvailability()
    {
        foreach (var action in ToolbarActions)
        {
            var availability = Availability(action.Command);
            action.IsEnabled = availability.IsEnabled;
            action.Tooltip = availability.Reason ?? MyraCommands.Title(action.Command);
        }
    }

    /// Recomputes the sidebar badges and the toolbar's command availability.
    private void UpdateShellCounts()
    {
        Nav(ShellSection.Sources).Badge = Categories.Count;
        Nav(ShellSection.Downloads).Badge = ShellBadges.Downloads(Batches);
        Nav(ShellSection.Transfers).Badge = TransfersActiveCount;
        UpdateToolbarAvailability();
    }

    private ShellNavItem Nav(ShellSection section) => NavItems.First(n => n.Section == section);

    partial void OnTransfersActiveCountChanged(int value) => UpdateShellCounts();
    partial void OnTransfersSearchTextChanged(string value)
    {
        NotifySearch();
        Transfers?.Refresh();
    }

    // ---------- Search: one field, one context per page ----------

    /// The toolbar search field edits the current page's own query, so each page keeps its search.
    public string ToolbarSearchText
    {
        get => Section switch
        {
            ShellSection.Home or ShellSection.Personal => Home.Query,
            ShellSection.Sources => SearchText,
            ShellSection.Downloads => Offline.Query,
            ShellSection.Collections => CollectionsQuery,
            ShellSection.Attention => AttentionQuery,
            ShellSection.Insights => InsightsQuery,
            ShellSection.Movies => Movies.Query,
            ShellSection.Series => Series.Query,
            _ => TransfersSearchText,
        };
        set
        {
            value ??= "";
            if (value.Length > 0 && value != ToolbarSearchText) LeaveTitleForSearch();
            switch (Section)
            {
                case ShellSection.Home or ShellSection.Personal: Home.Query = value; break;
                case ShellSection.Sources: SearchText = value; break;
                case ShellSection.Downloads: Offline.Query = value; break;
                case ShellSection.Collections: CollectionsQuery = value; break;
                case ShellSection.Attention: AttentionQuery = value; break;
                case ShellSection.Insights: InsightsQuery = value; break;
                case ShellSection.Movies: Movies.Query = value; NotifySearch(); break;
                case ShellSection.Series: Series.Query = value; NotifySearch(); break;
                default: TransfersSearchText = value; break;
            }
        }
    }

    public bool HasToolbarSearchText => ToolbarSearchText.Length > 0;

    /// The placeholder of the toolbar search field on this page (macOS AppSection.searchPrompt).
    public string SearchPrompt => Section switch
    {
        ShellSection.Sources => SearchWatermark,
        ShellSection.Downloads => "Search downloads",
        ShellSection.Transfers => "Search torrents",
        ShellSection.Collections => "Search collections",
        ShellSection.Attention => "Search unmatched files",
        ShellSection.Insights => "Search titles",
        ShellSection.Movies => "Search movies",
        ShellSection.Series => "Search TV series",
        _ => "Search or ask Myra",
    };

    [RelayCommand] private void ClearToolbarSearch() => ToolbarSearchText = "";

    // ---------- Ask Myra from a multi-word Home search ----------

    private int QueryWords => Home.Query.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries).Length;

    /// A search of two or more words offers Ask Myra. Nothing is sent until the user asks in the workspace.
    public bool ShowAskMyraRow => ShowHomeActions && QueryWords >= 2;
    public string AskMyraText => $"Ask Myra: “{Home.Query.Trim()}”";

    [RelayCommand] private Task AskMyraWithQuery() => OpenAiAsync(AiFeature.Assistant, prompt: Home.Query);

    // ---------- Filters popover ----------

    public int ActiveFilterCount =>
        new[] { Home.Genre?.Value, Home.Language?.Value, Home.Year?.Value, Home.Source?.Value }.Count(v => !string.IsNullOrEmpty(v))
        + (Home.Rating is { Value: > 0 } ? 1 : 0) + (Home.HideWatched ? 1 : 0);

    public bool HasActiveFilters => ActiveFilterCount > 0;
    public string FilterButtonLabel => ActiveFilterCount > 0 ? $"Filters · {ActiveFilterCount}" : "Filters";

    /// "Genre: Drama · Year: 2025 · Rating 7+ · Hide watched", or a note when nothing is filtered.
    public string FilterSummary
    {
        get
        {
            var parts = new List<string>();
            if (!string.IsNullOrEmpty(Home.Genre?.Value)) parts.Add("Genre: " + Home.Genre.Value);
            if (!string.IsNullOrEmpty(Home.Language?.Value)) parts.Add("Language: " + Home.Language.Value);
            if (!string.IsNullOrEmpty(Home.Year?.Value)) parts.Add("Year: " + Home.Year.Value);
            if (!string.IsNullOrEmpty(Home.Source?.Value)) parts.Add("Source: " + Home.Source.Value);
            if (Home.Rating is { Value: > 0 } rating) parts.Add($"Rating {(int)rating.Value}+");
            if (Home.HideWatched) parts.Add("Hide watched");
            return parts.Count == 0 ? "No filters applied. Showing everything." : string.Join(" · ", parts);
        }
    }

    // ---------- Appearance ----------

    public bool IsThemeSystem => Store.Settings.Theme == AppThemeMode.System;
    public bool IsThemeLight => Store.Settings.Theme == AppThemeMode.Light;
    public bool IsThemeDark => Store.Settings.Theme == AppThemeMode.Dark;

    [RelayCommand]
    private void SetAppearance(AppThemeMode mode)
    {
        Store.Settings.Theme = mode;
        App.ApplyTheme(mode);
        SaveStore();
        NotifyAppearance();
    }

    private void NotifyAppearance()
    {
        OnPropertyChanged(nameof(ThemeLabel));
        OnPropertyChanged(nameof(ThemeIcon));
        OnPropertyChanged(nameof(IsThemeSystem));
        OnPropertyChanged(nameof(IsThemeLight));
        OnPropertyChanged(nameof(IsThemeDark));
    }

    // ---------- Sidebar footer: indexing status ----------

    private bool EverScanned => _services.IndexRefresh.LastRefresh is not null;

    public string IndexFooterTitle => IndexFooterText.Title(IndexRefreshState, HasSources, EverScanned);
    public string IndexFooterIcon => IndexFooterText.Icon(IndexRefreshState, HasSources, EverScanned);
    public string IndexFooterTitles => IndexFooterText.Titles(Entertainment.Catalogue.Count);

    public string IndexFooterLine =>
        IndexFooterText.Line(IndexRefreshState, IndexProgress, _services.IndexRefresh.LastRefresh, DateTimeOffset.Now);

    public string IndexFooterDetail =>
        IndexFooterText.Detail(IndexRefreshState, HasSources, EverScanned, IndexProgress, IndexFailures.Count);

    /// The refresh error, or the reason the library index could not open.
    public string? IndexFooterError => IndexRefreshError ?? _services.IndexError;
    public bool HasIndexFooterError => IndexFooterError is { Length: > 0 } && !IsIndexing;
    public bool IsIndexFooterWarning => IndexRefreshState is IndexRefreshState.Partial or IndexRefreshState.Failed || HasIndexFooterError;
    public bool ShowIndexManage => !IsIndexing;
    public bool ShowIndexFailures => !IsIndexing && !HasIndexFooterError && HasIndexFailures;

    /// Unavailable folders and files from the last refresh, for the footer's issues list.
    public IReadOnlyList<string> IndexIssueLines => IndexFailedPaths.Count > 0
        ? IndexFailedPaths.Take(20).Select(f => $"{f.CategoryName}: {f.Message}").ToList()
        : IndexFailures.Select(f => $"{f.CategoryName}: {f.FailedFolders} folder(s) — {f.Message}").ToList();

    private void NotifyIndexFooter()
    {
        foreach (var name in new[]
        {
            nameof(IndexFooterTitle), nameof(IndexFooterIcon), nameof(IndexFooterTitles), nameof(IndexFooterLine), nameof(IndexFooterDetail),
            nameof(IndexFooterError), nameof(HasIndexFooterError), nameof(IsIndexFooterWarning), nameof(ShowIndexManage), nameof(ShowIndexFailures),
            nameof(IndexIssueLines),
        })
            OnPropertyChanged(name);
    }

    /// Checks the due folders now (the scheduled refresh, run on request).
    [RelayCommand]
    private void RefreshDueFolders()
    {
        _services.RetryIndex();
        RefreshIndex(manual: true, IndexRefreshMode.Due);
    }
}
