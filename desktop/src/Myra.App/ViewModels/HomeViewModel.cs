using System.Collections.Concurrent;
using System.Collections.ObjectModel;
using System.Globalization;
using Avalonia.Threading;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Myra.App.HomeUi;
using Myra.Core;

namespace Myra.App.ViewModels;

public sealed record FilterChoice(string Label, string Value)
{
    public override string ToString() => Label;
}

public sealed record RatingChoice(string Label, double Value)
{
    public override string ToString() => Label;
}

/// A "Browse" tile: one category, which opens its page.
public sealed record BrowseChip(string Id, string Name, int Count, IReadOnlyList<ArtworkCandidate> Artwork)
{
    public string CountText => Count.ToString("N0", CultureInfo.CurrentCulture);
    public string CountLabel => Count == 1 ? "1 title" : $"{CountText} titles";
    public Avalonia.Media.IBrush Fill => HomeViewModel.TileBrush(Id);
}

/// Home (macOS HomeView, 4.0): Tonight's pick and the mood row, Up Next, automatic category shelves and the
/// classic shelves. Filters and search live in the shell toolbar. The projection, the ranking and the card
/// view models are built off the UI thread, debounced (100 ms for filters and user actions, 500 ms for store
/// changes such as playback progress and enrichment). Only the first 60 cards of a shelf exist until Show all.
/// The UI thread then replaces only the cards whose displayed values changed.
public sealed partial class HomeViewModel : ObservableObject
{
    private readonly MainViewModel _main;
    private CancellationTokenSource? _projection;
    private HomeCatalogueProjection _prepared = new();
    private long _appliedRevision = -1;
    private HomeCatalogueFilter? _appliedFilter;
    private MyraMood? _appliedMood;
    private bool _applying;
    private TonightSession? _tonight;
    private HomeShelfViewModel? _moodShelfModel;
    private EntertainmentPersonalData? _lastPersonal;
    private IReadOnlySet<string> _lastNewEpisodes = new HashSet<string>();
    private long _fastUntil;

    public HomeViewModel(MainViewModel main)
    {
        _main = main;
        _genre = _genres[0];
        _language = _languages[0];
        _year = _years[0];
        _source = _sources[0];
        _rating = RatingChoices[0];
        Tonight = new TonightViewModel(this);
        UpNext = new UpNextViewModel(this);
        Store.Changed += (_, _) => Dispatcher.UIThread.Post(() =>
        {
            OnPropertyChanged(nameof(ErrorMessage));
            OnPropertyChanged(nameof(IsEnriching));
            OnPropertyChanged(nameof(UpdateMetadataLabel));
            RefreshSections();
            ClearUpNextCommand.NotifyCanExecuteChanged();
            UpNext.RefreshClear();
            // Progress is recorded every 10 s and enrichment changes one title at a time: coalesce them.
            // A change the user just made (feedback, watchlist) is projected at once.
            Schedule(Environment.TickCount64 < _fastUntil ? FilterDelay : StoreChangeDelay);
        });
    }

    private EntertainmentStore Store => _main.Entertainment;

    /// Tonight's pick banner and its Another, Why? and feedback actions.
    public TonightViewModel Tonight { get; }

    /// The Up Next row (wide tiles); replaces Continue Watching.
    public UpNextViewModel UpNext { get; }

    /// The mood shelf under the mood row; null until a mood is chosen (or when nothing ranks for it).
    [ObservableProperty] [NotifyPropertyChangedFor(nameof(HasMoodShelf))] private HomeShelfViewModel? _moodShelf;
    public bool HasMoodShelf => MoodShelf is not null;

    /// Discovery v2 rows (Top Picks, Because you watched, genres, Short on Time) for the current filters.
    /// DiscoveryShelves shows them. Kept while a search is shown, like the other rankings.
    [ObservableProperty] private IReadOnlyList<DiscoveryRow> _discoveryRows = [];

    /// The mood chosen in "In the mood for", or null.
    [ObservableProperty] private MyraMood? _selectedMood;

    public IReadOnlyList<MyraMood> Moods => MyraMoods.All;

    /// Automatic category shelves, then the classic shelves, in Home order. Empty shelves are hidden
    /// while searching.
    public ObservableCollection<HomeShelfViewModel> Shelves { get; } = [];
    public ObservableCollection<HomeShelfViewModel> PersonalShelves { get; } = [];

    /// "Browse by" chips, one per visible automatic shelf.
    [ObservableProperty] [NotifyPropertyChangedFor(nameof(HasBrowseChips))] private IReadOnlyList<BrowseChip> _browseChips = [];
    public bool HasBrowseChips => BrowseChips.Count > 0;

    // Choice lists are replaced, never changed in place: a combo box loses its selection when its items reset.
    [ObservableProperty] private IReadOnlyList<FilterChoice> _genres = [AllChoice("genres")];
    [ObservableProperty] private IReadOnlyList<FilterChoice> _languages = [AllChoice("languages")];
    [ObservableProperty] private IReadOnlyList<FilterChoice> _years = [AllChoice("years")];
    [ObservableProperty] private IReadOnlyList<FilterChoice> _sources = [AllChoice("sources")];
    public IReadOnlyList<RatingChoice> RatingChoices { get; } = HomeCatalogueFilter.RatingChoices
        .Select(r => new RatingChoice(r == 0 ? "Any rating" : $"{(int)r}+ / 10", r)).ToList();

    [ObservableProperty] private string _query = "";
    [ObservableProperty] private FilterChoice _genre;
    [ObservableProperty] private FilterChoice _language;
    [ObservableProperty] private FilterChoice _year;
    [ObservableProperty] private FilterChoice _source;
    [ObservableProperty] private RatingChoice _rating;
    [ObservableProperty] private bool _hideWatched;
    [ObservableProperty] private bool _isPreparing;
    [ObservableProperty] private int _titleCount;
    [ObservableProperty] [NotifyPropertyChangedFor(nameof(IsCatalogueEmpty), nameof(HasCatalogue), nameof(ShowTonight))] private bool _hasTitles;
    /// The filters the current projection was built for. Pick only uses a projection that matches the filters on screen.
    private HomeCatalogueFilter? _preparedFilter;

    /// Enabled once the projection for the current filters is ready, even when every title is watched:
    /// the Pick window then offers Reset Home Filters.
    public bool CanPick => IsReady && HasTitles && _preparedFilter == Filter;

    /// True once the first projection has run (Home shows its empty state only after that).
    [ObservableProperty] [NotifyPropertyChangedFor(nameof(IsCatalogueEmpty))] private bool _isReady;

    // Combo boxes bind to indexes: a selected record is lost when a combo box resets its items.
    public int GenreIndex { get => Index(Genres, Genre); set => Pick(Genres, value, c => Genre = c); }
    public int LanguageIndex { get => Index(Languages, Language); set => Pick(Languages, value, c => Language = c); }
    public int YearIndex { get => Index(Years, Year); set => Pick(Years, value, c => Year = c); }
    public int SourceIndex { get => Index(Sources, Source); set => Pick(Sources, value, c => Source = c); }
    public int RatingIndex
    {
        get => Rating is null ? 0 : Math.Max(0, RatingChoices.ToList().IndexOf(Rating));
        set
        {
            if (value >= 0 && value < RatingChoices.Count) Rating = RatingChoices[value];
        }
    }

    private static int Index(IReadOnlyList<FilterChoice> choices, FilterChoice? selected) =>
        selected is null ? 0 : Math.Max(0, choices.ToList().IndexOf(selected));

    private void Pick(IReadOnlyList<FilterChoice> choices, int index, Action<FilterChoice> set)
    {
        if (!_applying && index >= 0 && index < choices.Count) set(choices[index]);
    }

    public bool IsCatalogueEmpty => IsReady && !HasTitles;
    public bool HasCatalogue => HasTitles;
    public string? ErrorMessage => Store.ErrorMessage;
    public bool IsEnriching => Store.IsEnriching;
    public string UpdateMetadataLabel => Store.IsEnriching ? "Updating…" : "Update metadata";
    public string TitleCountText => $"{TitleCount.ToString("N0", CultureInfo.CurrentCulture)} titles";
    public string Attribution => HomeProjection.Attribution;
    public bool HasQuery => Query.Length > 0;
    /// A search is in progress (blank text does not count). Tonight's pick and the mood row make way for results.
    public bool IsSearching => Query.Trim().Length > 0;
    public bool ShowTonight => HasTitles && !IsSearching;
    public bool HasNoSearchResults => HasTitles && _preparedFilter == Filter && Filter.Query.Length > 0 && Filtered.Count == 0;
    private bool CanClearUpNext() => !Store.IsClearingUpNext && Store.CanWrite
        && Store.Catalogue.Any(t => t.ResumeVersion is not null && !Store.Personal.Watched.Contains(t.Id));

    // Combo boxes can briefly clear their selection (null) while their items are replaced; null means "All".
    public HomeCatalogueFilter Filter => new(Query.Trim(), Genre?.Value ?? "", Language?.Value ?? "", Year?.Value ?? "", Source?.Value ?? "",
        Rating?.Value ?? 0, HideWatched);

    /// Titles matching the current filters (the Pick Something pool).
    public IReadOnlyList<EntertainmentTitle> Filtered => _prepared.Filtered;

    private static FilterChoice AllChoice(string plural) => new($"All {plural}", "");

    partial void OnQueryChanged(string value)
    {
        OnPropertyChanged(nameof(HasQuery));
        OnPropertyChanged(nameof(IsSearching));
        OnPropertyChanged(nameof(ShowTonight));
        OnPropertyChanged(nameof(ShowsTonightLine));
        if (value.Trim().Length > 0) Browse = null;
        OnPropertyChanged(nameof(HasNoSearchResults));
        OnPropertyChanged(nameof(CanPick));
        Schedule();
    }

    partial void OnGenreChanged(FilterChoice value) => OnFilterChanged(value, nameof(GenreIndex));
    partial void OnLanguageChanged(FilterChoice value) => OnFilterChanged(value, nameof(LanguageIndex));
    partial void OnYearChanged(FilterChoice value) => OnFilterChanged(value, nameof(YearIndex));
    partial void OnSourceChanged(FilterChoice value) => OnFilterChanged(value, nameof(SourceIndex));
    partial void OnRatingChanged(RatingChoice value) => OnFilterChanged(value, nameof(RatingIndex));

    /// A combo box clears its selection (null) while its items are replaced; that is not a user choice.
    private void OnFilterChanged(object? value, string index)
    {
        OnPropertyChanged(index);
        if (!_applying && value is not null)
        {
            OnPropertyChanged(nameof(CanPick));
            OnPropertyChanged(nameof(HasNoSearchResults));
            Schedule();
        }
    }
    partial void OnHideWatchedChanged(bool value)
    {
        OnPropertyChanged(nameof(CanPick));
        OnPropertyChanged(nameof(HasNoSearchResults));
        Schedule();
    }
    partial void OnTitleCountChanged(int value) => OnPropertyChanged(nameof(TitleCountText));

    partial void OnHasTitlesChanged(bool value) => OnPropertyChanged(nameof(ShowsTonightLine));

    partial void OnSelectedMoodChanged(MyraMood? value)
    {
        // Choosing a mood ranks again for it; clearing it removes the shelf at once.
        if (value is null) MoodShelf = null;
        Schedule();
    }

    private static readonly TimeSpan FilterDelay = TimeSpan.FromMilliseconds(100);
    private static readonly TimeSpan StoreChangeDelay = TimeSpan.FromMilliseconds(500);

    /// FollowedEpisodes.EpisodeId by file name. Parsing is costly and a name always gives the same ID.
    private readonly ConcurrentDictionary<string, string> _episodeIds = new();

    internal string EpisodeId(EntertainmentVersion version)
    {
        if (_episodeIds.Count > 500_000) _episodeIds.Clear();
        return _episodeIds.GetOrAdd(version.Media.Entry.Name, _ => FollowedEpisodes.EpisodeId(version));
    }

    /// Re-projects Home after 100 ms; a newer request cancels an older one.
    public void Schedule() => Schedule(FilterDelay);

    /// The next store change comes from something the user just did: project it quickly.
    private void Expedite() => _fastUntil = Environment.TickCount64 + 1500;

    private sealed record Prepared(
        HomeCatalogueProjection Projection, List<HomeShelfCards> Shelves, List<UpNextTileViewModel> UpNextTiles,
        bool Ranked, TonightSession? Session, HomeShelfCards? MoodCards);

    private void Schedule(TimeSpan delay)
    {
        _projection?.Cancel();
        var cancellation = _projection = new CancellationTokenSource();
        var filter = Filter;
        var mood = SelectedMood;
        var catalogue = Store.Catalogue;
        var personal = Store.Personal;
        var newEpisodes = Store.NewEpisodeIds;
        var revision = Store.ProjectionRevision;
        var expanded = Shelves.Where(s => s.IsExpanded).Select(s => s.Key).ToHashSet();
        // Tonight's pick is ranked again when the filters, the mood or the data changed. While a search is
        // shown the banner is hidden, so nothing is ranked.
        var changed = revision != _appliedRevision || filter != _appliedFilter || mood != _appliedMood;
        var rank = changed && filter.Query.Length == 0;
        // Only the data changed (enrichment, progress): keep the pick the user is looking at.
        var keep = filter == _appliedFilter && mood == _appliedMood ? Tonight.Pick?.Id : null;
        IsPreparing = true;
        _ = Task.Run(async () =>
        {
            await Task.Delay(delay, cancellation.Token);
            var projection = HomeProjection.Prepare(catalogue, personal, filter, cancellation.Token);
            var specs = Specs(projection, personal, newEpisodes);
            var prepared = new List<HomeShelfCards>(specs.Count);
            foreach (var spec in specs)
            {
                cancellation.Token.ThrowIfCancellationRequested();
                var cards = new HomeShelfCards(spec, title => new HomeCardViewModel(this, title, personal, newEpisodes));
                // Create the cards that are shown now; personal shelves are always shown in full.
                cards.Take(spec.Role == HomeShelfRole.Personal || expanded.Contains(cards.Key) ? cards.Count : HomeShelf.VisibleLimit);
                prepared.Add(cards);
            }
            var tiles = UpNextTiles(projection, personal);
            TonightSession? session = null;
            HomeShelfCards? moodCards = null;
            if (rank)
            {
                cancellation.Token.ThrowIfCancellationRequested();
                session = new TonightSession();
                session.Refresh(projection.Filtered, personal, mood, library: catalogue);
                if (keep is not null)
                    for (var i = 0; i < session.Recommendations.Count && session.Pick?.Id != keep; i++) session.Another();
                moodCards = MoodCards(session, personal, newEpisodes);
            }
            return new Prepared(projection, prepared, tiles, rank, session, moodCards);
        }, cancellation.Token).ContinueWith(task =>
        {
            if (cancellation.IsCancellationRequested || !task.IsCompletedSuccessfully) return;
            Dispatcher.UIThread.Post(() =>
            {
                if (cancellation.IsCancellationRequested) return;
                Apply(task.Result, catalogue, personal, newEpisodes, filter, mood, revision);
                IsPreparing = false;
                if (task.Result.Ranked) BuildDiscoveryRows(catalogue, personal, newEpisodes, task.Result.Projection.Filtered, cancellation.Token);
            });
        }, TaskScheduler.Default);
    }

    /// Runs after Home is on screen, so the rows never delay it. A newer projection cancels it.
    private void BuildDiscoveryRows(
        IReadOnlyList<EntertainmentTitle> catalogue, EntertainmentPersonalData personal, IReadOnlySet<string> newEpisodes,
        IReadOnlyList<EntertainmentTitle> filtered, CancellationToken cancellationToken)
    {
        IsRanking = true;
        _ = Task.Run(() =>
        {
            var now = DateTimeOffset.Now;
            var engine = new DiscoveryEngine(catalogue, personal, now, DiscoveryEngine.EpochDay(now));
            var rows = engine.Rows(pool: filtered, cancellationToken: cancellationToken);
            // Watched and hidden titles too: cards, Details and See All only read scores on the UI thread.
            engine.Score(catalogue, cancellationToken);
            var cards = DiscoveryCards(rows, personal, newEpisodes);
            Dispatcher.UIThread.Post(() =>
            {
                if (cancellationToken.IsCancellationRequested) return;
                PublishDiscovery(engine, catalogue, rows, cards);
                IsRanking = false;
            });
        }, cancellationToken);
    }

    /// The recommendation rows are still being ranked.
    public bool IsRanking { get; private set; }

    /// The Home rows in order: automatic category shelves, then Top Rated Movies, Recently Added, Series to
    /// Watch, Latest Releases, Watchlist, New Episodes and the collections (macOS HomeView). Up Next and the
    /// mood shelf are separate.
    private static List<ShelfSpec> Specs(HomeCatalogueProjection projection, EntertainmentPersonalData personal, IReadOnlySet<string> newEpisodes)
    {
        var specs = new List<ShelfSpec>();
        foreach (var shelf in projection.AutomaticShelves)
            specs.Add(new ShelfSpec("automatic|" + shelf.Id, shelf.Name, shelf.Subtitle, "No titles here yet. Try adjusting your filters.",
                shelf.Titles, HomeShelfRole.Automatic, shelf.Id, shelf.Arranged.Category.Count, shelf.Arranged.IsPinned ? "pinned" : "categories"));
        static int Rank(HomeShelfKind kind) => kind switch
        {
            HomeShelfKind.TopRatedMovies => 0,
            HomeShelfKind.RecentlyAdded => 1,
            HomeShelfKind.SeriesToWatch => 2,
            HomeShelfKind.LatestReleases => 3,
            HomeShelfKind.Watchlist => 4,
            HomeShelfKind.NewEpisodes => 5,
            _ => 6,
        };
        foreach (var shelf in HomeProjection.Shelves(projection, personal, newEpisodes).Where(s => s.Kind != HomeShelfKind.ContinueWatching).OrderBy(s => Rank(s.Kind)))
        {
            var role = shelf.Kind is HomeShelfKind.Watchlist or HomeShelfKind.Collection ? HomeShelfRole.Personal : HomeShelfRole.Standard;
            var section = shelf.Kind switch
            {
                HomeShelfKind.TopRatedMovies => "topRated",
                HomeShelfKind.RecentlyAdded => "recent",
                HomeShelfKind.SeriesToWatch => "seriesToWatch",
                HomeShelfKind.LatestReleases => "latest",
                HomeShelfKind.Watchlist => "watchlist",
                HomeShelfKind.NewEpisodes => "newEpisodes",
                _ => "collections",
            };
            specs.Add(new ShelfSpec(shelf.Kind + "|" + (shelf.CollectionId?.ToString() ?? shelf.Name), shelf.Name, shelf.Subtitle, shelf.EmptyMessage,
                shelf.Titles, role, Section: section));
        }
        specs.AddRange(SmartSpecs(projection, personal));
        return specs;
    }

    /// Up Next: unfinished titles that pass the filters, most recently played first, at most 20.
    private List<UpNextTileViewModel> UpNextTiles(HomeCatalogueProjection projection, EntertainmentPersonalData personal)
    {
        var unfinished = projection.Filtered
            .Select(title => (title, resume: title.ResumeVersion))
            .Where(item => item.resume is not null && !personal.Watched.Contains(item.title.Id))
            .OrderByDescending(item => item.resume!.LastPlayed ?? DateTimeOffset.MinValue)
            .Select(item => item.title);
        return Myra.Core.UpNext.Tiles(unfinished, personal.Watched).Select(tile => new UpNextTileViewModel(this, tile)).ToList();
    }

    /// The ranked mood shelf: the suggestions other than the pick on the banner.
    private HomeShelfCards? MoodCards(TonightSession session, EntertainmentPersonalData personal, IReadOnlySet<string> newEpisodes)
    {
        if (session.Mood is not { } mood) return null;
        var titles = session.MoodShelf.Select(r => r.Title).ToList();
        if (titles.Count == 0) return null;
        var spec = new ShelfSpec("mood|" + mood.RawValue(), session.MoodShelfName ?? mood.Title() + " picks", TonightSession.MoodShelfSubtitle,
            "", titles, HomeShelfRole.Mood);
        var cards = new HomeShelfCards(spec, title => new HomeCardViewModel(this, title, personal, newEpisodes));
        cards.Take(cards.Count);
        return cards;
    }

    /// Waits until the latest scheduled projection is on screen (for checks).
    public async Task WaitForProjectionAsync(int timeoutMs = 5000)
    {
        var started = Environment.TickCount64;
        while ((IsPreparing || IsRanking || Line.IsRanking) && Environment.TickCount64 - started < timeoutMs) await Task.Delay(20);
    }

    private void Apply(Prepared prepared, IReadOnlyList<EntertainmentTitle> catalogue, EntertainmentPersonalData personal, IReadOnlySet<string> newEpisodes,
        HomeCatalogueFilter filter, MyraMood? mood, long revision)
    {
        var projection = prepared.Projection;
        _prepared = projection;
        TitleCount = catalogue.Count;
        HasTitles = catalogue.Count > 0;
        // A combo box bound before its items exist shows nothing until its items reset once.
        var first = !IsReady;
        IsReady = true;
        _preparedFilter = filter;
        var (genre, language, year, source) = (filter.Genre, filter.Language, filter.Year, filter.Source);
        _applying = true;
        Genres = Choices(Genres, projection.Genres, "genres", genre, first);
        Languages = Choices(Languages, projection.Languages, "languages", language, first);
        Years = Choices(Years, projection.Years, "years", year, first);
        Sources = Choices(Sources, projection.Sources, "sources", source, first);
        // Re-assert the selections so every combo box shows its choice after its items changed.
        SetSelections(genre, language, year, source);
        _applying = false;
        OnPropertyChanged(nameof(CanPick));
        OnPropertyChanged(nameof(HasNoSearchResults));
        if (revision == _appliedRevision && filter == _appliedFilter && mood == _appliedMood) return;
        _appliedRevision = revision;
        _appliedFilter = filter;
        _appliedMood = mood;
        _lastPersonal = personal;
        _lastNewEpisodes = newEpisodes;
        // Automatic shelves are never shown empty; the others show their message unless a search is on.
        var visible = prepared.Shelves
            .Where(s => s.Count > 0 || (filter.Query.Length == 0 && s.Shelf.Role != HomeShelfRole.Automatic)).ToList();
        // The rows follow the user's section order; hidden sections have none.
        var preferences = Store.HomeCategoryPreferences;
        var order = preferences.ArrangedSections().Select(s => s.Id).ToList();
        Sync(Shelves, visible.Where(s => !preferences.HiddenSections.Contains(s.Shelf.Section))
            .OrderBy(s => order.IndexOf(s.Shelf.Section)).ToList());
        Sync(PersonalShelves, prepared.Shelves.Where(s => s.Shelf.Role == HomeShelfRole.Personal).ToList(), expanded: true);
        var chips = projection.Categories.Where(c => c.Titles.Count > 0)
            .Select(c => new BrowseChip(c.Arranged.Id, c.Name, c.Arranged.Category.Count, ArtworkResolver.PosterCandidates(c.Titles[0]))).ToList();
        if (!BrowseChips.Select(c => (c.Id, c.Count)).SequenceEqual(chips.Select(c => (c.Id, c.Count)))) BrowseChips = chips;
        UpNext.Update(prepared.UpNextTiles);
        UpNext.RefreshClear();
        if (prepared.Ranked)
        {
            _tonight = prepared.Session;
            ShowMoodShelf(prepared.MoodCards);
        }
        var resume = prepared.UpNextTiles.FirstOrDefault()?.Title;
        Tonight.Update(_tonight, resume);
        Line.Update(projection.Filtered, catalogue, personal, resume);
        // A See All page of a Home shelf follows it now; a recommendation page waits for the new ranking.
        if (Browse is { IsDiscovery: false } browse) browse.Refresh();
    }

    private void ShowMoodShelf(HomeShelfCards? cards)
    {
        if (cards is null || SelectedMood is null)
        {
            MoodShelf = null;
            return;
        }
        _moodShelfModel ??= new HomeShelfViewModel(this, "mood");
        _moodShelfModel.Update(cards);
        MoodShelf = _moodShelfModel;
    }

    /// Another: the next suggestion. The mood shelf lists the others, so it changes with the pick.
    internal void ShowAnotherPick()
    {
        if (_tonight is null) return;
        _tonight.Another();
        Tonight.Update(_tonight, Tonight.Resume);
        if (_lastPersonal is not null && MoodCards(_tonight, _lastPersonal, _lastNewEpisodes) is { } cards) ShowMoodShelf(cards);
    }

    private static IReadOnlyList<FilterChoice> Choices(IReadOnlyList<FilterChoice> current, IReadOnlyList<string> values, string plural, string selected, bool force)
    {
        var wanted = values.Where(v => v.Length > 0).Select(v => new FilterChoice(v, v)).Prepend(AllChoice(plural)).ToList();
        // Keep the chosen filter even when no title currently offers it.
        if (selected.Length > 0 && !values.Contains(selected)) wanted.Add(new FilterChoice(selected, selected));
        return !force && current.SequenceEqual(wanted) ? current : wanted;
    }

    private void SetSelections(string genre, string language, string year, string source)
    {
        Genre = Genres.First(c => c.Value == genre);
        Language = Languages.First(c => c.Value == language);
        Year = Years.First(c => c.Value == year);
        Source = Sources.First(c => c.Value == source);
        Rating ??= RatingChoices[0];
        foreach (var name in new[] { nameof(GenreIndex), nameof(LanguageIndex), nameof(YearIndex), nameof(SourceIndex), nameof(RatingIndex) })
            OnPropertyChanged(name);
    }

    private void Sync(ObservableCollection<HomeShelfViewModel> target, List<HomeShelfCards> shelves, bool expanded = false)
    {
        var existing = target.ToDictionary(s => s.Key);
        var wanted = new List<HomeShelfViewModel>();
        foreach (var shelf in shelves)
        {
            if (!existing.TryGetValue(shelf.Key, out var model)) model = new HomeShelfViewModel(this, shelf.Key) { IsExpanded = expanded };
            model.Update(shelf);
            wanted.Add(model);
        }
        if (!target.SequenceEqual(wanted))
        {
            target.Clear();
            foreach (var model in wanted) target.Add(model);
        }
    }

    // ---------- Commands ----------

    [RelayCommand]
    private void Reset()
    {
        Query = "";
        Genre = Genres[0];
        Language = Languages[0];
        Year = Years[0];
        Source = Sources[0];
        Rating = RatingChoices[0];
        HideWatched = false;
    }

    [RelayCommand] private void ClearQuery() => Query = "";

    /// Up Next menu, Clear Up Next…: asks first, then removes unfinished resume entries from every source.
    [RelayCommand(CanExecute = nameof(CanClearUpNext))]
    private async Task ClearUpNextAsync()
    {
        if (_main.Confirm is not { } confirm || !await confirm(
            "Clear Up Next? Remove unfinished resume entries from all sources? "
            + "Your files, watched status, watchlist and collections will not be deleted. Current playback will continue.")) return;
        await Store.ClearUpNextAsync();
    }

    [RelayCommand]
    private async Task PickSomethingAsync()
    {
        if (_main.Windows is null || _preparedFilter is not { } prepared || prepared != Filter) return;
        await PickForCurrentViewAsync(prepared);
    }

    [RelayCommand]
    private async Task UpdateMetadataAsync()
    {
        var task = Store.EnrichAsync();
        OnPropertyChanged(nameof(IsEnriching));
        OnPropertyChanged(nameof(UpdateMetadataLabel));
        try
        {
            await task;
        }
        catch (Exception error)
        {
            _main.ShowToast("Metadata update failed: " + error.Message);
        }
        OnPropertyChanged(nameof(IsEnriching));
        OnPropertyChanged(nameof(UpdateMetadataLabel));
    }

    [RelayCommand]
    private async Task ManageCollectionsAsync()
    {
        if (_main.Windows is { } windows) await windows.ShowCollectionsAsync(new HomeCollectionsViewModel(Store));
    }

    [RelayCommand] private Task ExportImportAsync() => _main.OpenPersonalLibraryAsync();

    /// Myra AI menu: Help Me Choose, Library Assistant, natural-language search, Plan Tonight, Viewing Insights.
    [RelayCommand] private Task OpenAiAsync(AiFeature feature) => _main.OpenAiAsync(feature);

    [RelayCommand] private void ClearError() => Store.ClearError();

    // ---------- Moods and Customise Home ----------

    /// "In the mood for": choosing a mood adds a ranked shelf; choosing it again clears it.
    public void ToggleMood(MyraMood mood) => SelectedMood = SelectedMood == mood ? null : mood;

    /// Raised when the Home view should open the Customise Home sheet.
    public event EventHandler? CustomiseRequested;

    [RelayCommand] private void Customise() => CustomiseRequested?.Invoke(this, EventArgs.Empty);

    public CustomiseHomeViewModel CreateCustomise() => new(Store);

    // ---------- Feedback ----------

    public MyraRecommendationFeedback? Feedback => Store.Personal.RecommendationFeedback;

    /// Session feedback (Not Tonight). The next projection ranks again without the title.
    public void React(MyraReaction reaction, string titleId)
    {
        if (titleId.Length == 0) return;
        Expedite();
        Store.React(reaction, titleId);
        Tonight.RefreshFeedback();
    }

    // ---------- Card actions ----------

    public Task PlayTitleAsync(EntertainmentTitle title) => _main.StartTitleAsync(title);
    public Task ShowDetailsAsync(EntertainmentTitle title) => _main.ShowDetailsAsync(title);

    [RelayCommand] private Task PlayAsync(IHomeTitleItem item) => PlayTitleAsync(item.Title);

    [RelayCommand]
    private void ToggleWatchlist(IHomeTitleItem item)
    {
        Expedite();
        Store.ToggleWatchlist(item.Title.Id);
    }

    [RelayCommand]
    private void ToggleWatched(IHomeTitleItem item)
    {
        Expedite();
        Store.ToggleWatched(item.Title.Id);
    }

    [RelayCommand]
    private void ToggleFollow(IHomeTitleItem item)
    {
        Expedite();
        Store.ToggleFollow(item.Title.Id);
    }

    [RelayCommand] private Task DetailsAsync(IHomeTitleItem item) => ShowDetailsAsync(item.Title);

    public void ToggleCollection(IHomeTitleItem item, Guid collection)
    {
        Expedite();
        Store.ToggleCollection(item.Title.Id, collection);
    }

    public IReadOnlyList<EntertainmentCollection> Collections => Store.Personal.Collections;
    public bool IsWatched(EntertainmentTitle title) => Store.Personal.Watched.Contains(title.Id);
    public bool InWatchlist(EntertainmentTitle title) => Store.Personal.Watchlist.Contains(title.Id);
    public bool IsFollowed(EntertainmentTitle title) => Store.Personal.Followed.Contains(title.Id);
}

public enum HomeShelfRole
{
    /// Top Rated Movies, Recently Added, Series to Watch, Latest Releases, New Episodes.
    Standard,
    /// Watchlist and collections: also shown in full on the Personal page.
    Personal,
    /// An automatic category shelf (English Movies, Anime, ...).
    Automatic,
    /// The ranked mood shelf.
    Mood,
    /// A recommendation row.
    Discovery,
}

/// What one Home row shows. Key is stable, so an expanded row stays expanded across projections.
public sealed record ShelfSpec(
    string Key, string Name, string Subtitle, string EmptyMessage, IReadOnlyList<EntertainmentTitle> Titles, HomeShelfRole Role,
    string? AnchorId = null, int CategoryCount = 0, string Section = "collections");

/// Card view models for one shelf. Thread-safe: the projection creates the visible cards on a worker
/// thread; cards past the visible limit are created only when a view asks for them (Show all).
public sealed class HomeShelfCards(ShelfSpec shelf, Func<EntertainmentTitle, HomeCardViewModel> create)
{
    private readonly HomeCardViewModel?[] _cards = new HomeCardViewModel?[shelf.Titles.Count];
    private readonly Lock _lock = new();

    public ShelfSpec Shelf => shelf;
    public string Key => shelf.Key;
    public int Count => _cards.Length;

    /// The first count cards, created on first request.
    public IReadOnlyList<HomeCardViewModel> Take(int count)
    {
        count = Math.Clamp(count, 0, _cards.Length);
        var cards = new List<HomeCardViewModel>(count);
        lock (_lock)
            for (var i = 0; i < count; i++)
                cards.Add(_cards[i] ??= create(shelf.Titles[i]));
        return cards;
    }
}

/// One Home row. Rows with more than 60 titles show Show all / Show fewer.
public sealed partial class HomeShelfViewModel(HomeViewModel home, string key) : ObservableObject
{
    private HomeShelfCards? _cards;

    public HomeViewModel Home => home;
    public string Key => key;
    /// Every title of the row, including cards not created yet.
    public IReadOnlyList<EntertainmentTitle> Titles => _cards?.Shelf.Titles ?? [];
    public ObservableCollection<HomeCardViewModel> Cards { get; } = [];
    [ObservableProperty] private string _name = "";
    [ObservableProperty] private string _subtitle = "";
    [ObservableProperty] private string _emptyMessage = "";
    [ObservableProperty] private int _count;
    [ObservableProperty] [NotifyPropertyChangedFor(nameof(ShowAllLabel))] private bool _isExpanded;

    public bool IsEmpty => Count == 0;
    public bool HasCards => Count > 0;
    public bool CanExpand => Count > HomeShelf.VisibleLimit;
    public HomeShelfRole Role => _cards?.Shelf.Role ?? HomeShelfRole.Standard;
    /// The HomeSection this row belongs to.
    public string Section => _cards?.Shelf.Section ?? "collections";
    /// The automatic category id ("english-movies"), or null. Browse by scrolls to the row with this id.
    public string? AnchorId => _cards?.Shelf.AnchorId;
    public string ShowAllLabel => IsExpanded ? "Show fewer" : "Show all";

    public void Update(HomeShelfCards cards)
    {
        _cards = cards;
        var shelf = cards.Shelf;
        Name = shelf.Name;
        Subtitle = shelf.Subtitle;
        EmptyMessage = shelf.EmptyMessage;
        Count = cards.Count;
        OnPropertyChanged(nameof(IsEmpty));
        OnPropertyChanged(nameof(HasCards));
        OnPropertyChanged(nameof(CanExpand));
        OnPropertyChanged(nameof(Role));
        OnPropertyChanged(nameof(AnchorId));
        Fill();
    }

    partial void OnIsExpandedChanged(bool value) => Fill();

    [RelayCommand] private void ToggleExpanded() => IsExpanded = !IsExpanded;

    /// Keeps card instances whose displayed values did not change, so their containers and posters
    /// stay as they are; only changed positions are replaced.
    private void Fill()
    {
        if (_cards is null) return;
        var wanted = _cards.Take(IsExpanded ? _cards.Count : HomeShelf.VisibleLimit);
        for (var i = 0; i < wanted.Count; i++)
        {
            if (i >= Cards.Count) Cards.Add(wanted[i]);
            else if (ReferenceEquals(Cards[i], wanted[i])) continue;
            else if (Cards[i].ShowsSameAs(wanted[i])) Cards[i].Title = wanted[i].Title;
            else Cards[i] = wanted[i];
        }
        while (Cards.Count > wanted.Count) Cards.RemoveAt(Cards.Count - 1);
    }
}

/// Slim poster card (macOS MediaCard): poster, title, year and genre, rating and watched marks. Play and
/// Watchlist appear on hover; every other action is in the card menu. Every displayed value is computed
/// once, off the UI thread.
public sealed class HomeCardViewModel : ObservableObject, IHomeTitleItem
{
    private readonly Display _display;

    private sealed record Display(
        string Id, string DisplayName, Uri? PosterUrl, bool IsSeries, string Subtitle, bool HasRating, string RatingText,
        string RatingTip, bool IsWatched, bool InWatchlist, bool HasNewEpisodes, string PlayLabel);

    public HomeCardViewModel(HomeViewModel home, EntertainmentTitle title, EntertainmentPersonalData personal, IReadOnlySet<string> newEpisodes)
    {
        Home = home;
        Title = title;
        var series = title.Kind == EntertainmentKind.Series;
        var rated = title.Metadata is { Rating: > 0 };
        _display = new Display(
            title.Id,
            title.DisplayName,
            title.PosterUrl,
            series,
            string.Join(" · ", new[] { DiscoveryEngine.ReleaseYear(title)?.ToString(CultureInfo.InvariantCulture) ?? (series ? "Series" : "Movie"), title.Metadata?.Genres.FirstOrDefault() }.Where(s => !string.IsNullOrEmpty(s))),
            rated,
            title.Metadata?.Rating.ToString("0.0", CultureInfo.CurrentCulture) ?? "",
            $"TMDB rating from {title.Metadata?.VoteCount ?? 0} votes",
            personal.Watched.Contains(title.Id),
            personal.Watchlist.Contains(title.Id),
            newEpisodes.Count > 0 && title.Versions.Any(v => newEpisodes.Contains(home.EpisodeId(v))),
            title.ResumeVersion is null ? "Play" : "Resume");
    }

    public HomeViewModel Home { get; }

    /// The latest title for actions (Play, Details). A kept card receives the newer title when
    /// nothing it displays changed.
    public EntertainmentTitle Title { get; internal set; }

    public string DisplayName => _display.DisplayName;
    public Uri? PosterUrl => _display.PosterUrl;
    /// The poster, else the generated title card (ArtworkView draws the card when nothing loads).
    public IReadOnlyList<ArtworkCandidate> PosterCandidates => ArtworkResolver.PosterCandidates(Title);
    public bool IsSeries => _display.IsSeries;
    public bool IsMovie => !IsSeries;
    public string Subtitle => _display.Subtitle;
    public bool HasRating => _display.HasRating;
    public string RatingText => "★ " + _display.RatingText;
    public string RatingTip => _display.RatingTip;
    public bool HasMatch => Home.Match(Title) is not null;
    public string MatchText => TitleFacts.MatchText(Home.Match(Title));

    internal void RefreshInsight()
    {
        OnPropertyChanged(nameof(HasMatch));
        OnPropertyChanged(nameof(MatchText));
    }

    public bool IsWatched => _display.IsWatched;
    public bool InWatchlist => _display.InWatchlist;
    public string WatchlistTip => InWatchlist ? "Remove from Watchlist" : "Add to Watchlist";
    public bool HasNewEpisodes => _display.HasNewEpisodes;
    public string PlayLabel => _display.PlayLabel;
    public string DetailsName => DisplayName + " details";

    /// True when both cards show the same title with the same values.
    public bool ShowsSameAs(HomeCardViewModel other) => _display == other._display;
}

/// Personal Collections window and the followed-series notification opt-in.
public sealed partial class HomeCollectionsViewModel : ObservableObject, IDisposable
{
    private readonly EntertainmentStore _store;

    public HomeCollectionsViewModel(EntertainmentStore store)
    {
        _store = store;
        _store.Changed += OnChanged;
        Load();
    }

    public ObservableCollection<HomeCollectionRow> Collections { get; } = [];
    [ObservableProperty] [NotifyCanExecuteChangedFor(nameof(CreateCommand))] private string _newName = "";
    [ObservableProperty] private string? _errorMessage;

    public bool Notifications
    {
        get => _store.Personal.Preferences.Notifications;
        set
        {
            if (value != Notifications) _store.SetNotifications(value);
            OnPropertyChanged();
        }
    }

    public string NotificationHint => OperatingSystem.IsLinux()
        ? "Following a show establishes its current episodes as the baseline. Desktop notifications use notify-send when it is installed."
        : "Following a show establishes its current episodes as the baseline. New episodes appear as a Myra notice.";

    private void OnChanged(object? sender, EventArgs e) => Dispatcher.UIThread.Post(Load);

    private void Load()
    {
        ErrorMessage = _store.ErrorMessage;
        Collections.Clear();
        foreach (var collection in _store.Personal.Collections) Collections.Add(new HomeCollectionRow(this, collection));
        OnPropertyChanged(nameof(Notifications));
    }

    private bool CanCreate() => NewName.Trim().Length > 0;

    [RelayCommand(CanExecute = nameof(CanCreate))]
    private void Create()
    {
        _store.CreateCollection(NewName);
        NewName = "";
    }

    internal void Rename(Guid id, string name) => _store.RenameCollection(id, name);
    internal void Delete(Guid id) => _store.DeleteCollection(id);

    /// Set by the window: asks before deleting.
    public Func<string, Task<bool>>? Confirm { get; set; }

    internal async Task DeleteAsync(HomeCollectionRow row)
    {
        if (Confirm is not null && !await Confirm($"Delete the collection \"{row.Name}\"? Only the collection is removed. Its movies and source files remain available."))
            return;
        Delete(row.Id);
    }

    public void Dispose() => _store.Changed -= OnChanged;
}

public sealed partial class HomeCollectionRow(HomeCollectionsViewModel owner, EntertainmentCollection collection) : ObservableObject
{
    public Guid Id => collection.Id;
    public string Name => collection.Name;
    public string CountText => $"{collection.TitleIds.Count} titles";
    [ObservableProperty] [NotifyPropertyChangedFor(nameof(IsNotRenaming))] private bool _isRenaming;
    [ObservableProperty] private string _renameText = collection.Name;
    public bool IsNotRenaming => !IsRenaming;

    [RelayCommand] private void StartRename() => IsRenaming = true;
    [RelayCommand] private void CancelRename() => IsRenaming = false;

    [RelayCommand]
    private void SaveRename()
    {
        if (RenameText.Trim().Length == 0) return;
        owner.Rename(Id, RenameText);
        IsRenaming = false;
    }

    [RelayCommand] private Task DeleteAsync() => owner.DeleteAsync(this);
}
