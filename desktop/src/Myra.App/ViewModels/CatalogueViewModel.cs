using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using Myra.App.HomeUi;
using Myra.Core;

namespace Myra.App.ViewModels;

public sealed record CatalogueChip(string Id, string Label, int Count);

public sealed record CatalogueSort(DiscoverySortKey Key, string Label)
{
    public override string ToString() => Label;
}

/// One choice of a single-value filter in the More menu.
public sealed record CatalogueChoice(string Label, int? Minimum, int? Maximum);

/// The Movies or TV Series page: one filter row, a sort and a count over every title of one kind. It filters
/// and sorts with the same engine as See All, always on a worker thread.
public sealed partial class CatalogueViewModel : ObservableObject
{
    public const string AllCategories = "all";
    public const string UnknownLanguage = "unknown-language";

    public static readonly IReadOnlyList<CatalogueChoice> RatingChoices =
        [new("Any rating", null, null), new("6 or Higher", 6, null), new("7 or Higher", 7, null), new("7.5 or Higher", null, null), new("8 or Higher", 8, null)];
    public static readonly IReadOnlyList<CatalogueChoice> RuntimeChoices =
        [new("Any runtime", null, null), new("Up to 30 min", null, 30), new("Up to 60 min", null, 60), new("Up to 100 min", null, 100),
         new("Up to 150 min", null, 150), new("Over 150 min", 151, null)];
    public static readonly IReadOnlyList<CatalogueChoice> ReleasedChoices =
        [new("Any year", null, null), new("2020s", 2020, 2029), new("2010s", 2010, 2019), new("2000s", 2000, 2009),
         new("1990s", 1990, 1999), new("Before 1990", null, 1989)];

    private readonly MainViewModel _main;
    private CancellationTokenSource? _loading;
    private Data? _data;
    private bool _quiet;

    private sealed record Data(
        IReadOnlyList<EntertainmentTitle> Library, List<EntertainmentTitle> Titles, DiscoveryEngine Engine,
        Dictionary<string, HashSet<string>> Categories, List<CatalogueChip> Chips,
        List<(string Value, string Label, int Count)>[] Facets);

    public CatalogueViewModel(MainViewModel main, EntertainmentKind kind)
    {
        _main = main;
        Kind = kind;
        _sort = Sorts[0];
        if (main.Store.Settings.BrowseSorts.GetValueOrDefault(SortSetting) is { } saved
            && Enum.TryParse<DiscoverySortKey>(saved.TrimEnd('-'), out var savedKey)
            && Sorts.FirstOrDefault(s => s.Key == savedKey) is { } found)
        {
            _sort = found;
            _isReversed = saved.EndsWith('-');
        }
        Facets = ["Genre", "Language", "Year", "Quality", "Source"];
    }

    public EntertainmentKind Kind { get; }
    /// Where the chosen sort is kept in the settings.
    private string SortSetting => Kind == EntertainmentKind.Movie ? "page:movies" : "page:series";
    public string Heading => Kind == EntertainmentKind.Movie ? "Movies" : "TV Series";
    public IReadOnlyList<CatalogueSort> Sorts { get; } =
    [
        new(DiscoverySortKey.Recommended, "Recommended"), new(DiscoverySortKey.Match, "Best match"),
        new(DiscoverySortKey.TmdbRating, "Top rated"), new(DiscoverySortKey.YourRating, "Your rating"),
        new(DiscoverySortKey.RecentlyAdded, "Recently added"), new(DiscoverySortKey.ReleaseDate, "Newest release"),
        new(DiscoverySortKey.Runtime, "Shortest first"), new(DiscoverySortKey.Title, "A to Z"),
    ];

    /// The names of the multi-select filters, in row order.
    public IReadOnlyList<string> Facets { get; }
    private readonly Dictionary<string, HashSet<string>> _selected = new(StringComparer.Ordinal);

    [ObservableProperty] private string _query = "";
    [ObservableProperty] private string _chip = AllCategories;
    [ObservableProperty] private bool _hideWatched;
    [ObservableProperty] private CatalogueChoice _rating = RatingChoices[0];
    [ObservableProperty] private CatalogueChoice _runtime = RuntimeChoices[0];
    [ObservableProperty] private CatalogueChoice _released = ReleasedChoices[0];
    [ObservableProperty] private CatalogueSort _sort;
    [ObservableProperty] private bool _isReversed;

    public IReadOnlyList<EntertainmentTitle> Results { get; private set; } = [];
    public IReadOnlyList<CatalogueChip> Chips { get; private set; } = [];
    /// Titles of this kind before any filter.
    public int Total { get; private set; }
    /// False until the first read finished.
    public bool IsLoaded { get; private set; }

    public int ActiveCount => (Chip != AllCategories ? 1 : 0) + _selected.Count(s => s.Value.Count > 0) + (HideWatched ? 1 : 0)
        + (MinimumRating is null ? 0 : 1) + (Runtime == RuntimeChoices[0] ? 0 : 1) + (Released == ReleasedChoices[0] ? 0 : 1);
    public bool IsFiltered => ActiveCount > 0 || Query.Trim().Length > 0;
    public string CountText => IsFiltered
        ? $"{Results.Count:N0} of {Total:N0} titles" : $"{Total:N0} {(Total == 1 ? "title" : "titles")}";

    private double? MinimumRating => Rating.Label == "7.5 or Higher" ? 7.5 : Rating.Minimum;

    /// The page redraws: new results, options or filters.
    public event Action? Updated;
    /// The read in progress (for checks).
    public Task Loading { get; private set; } = Task.CompletedTask;

    public IReadOnlyCollection<string> Selected(string facet) => _selected.GetValueOrDefault(facet) ?? [];

    /// The options of one filter with how many titles of this page each covers.
    public IReadOnlyList<(string Value, string Label, int Count)> Options(string facet) =>
        _data?.Facets[Facets.ToList().IndexOf(facet)] ?? [];

    public string FacetLabel(string facet) => Selected(facet).Count switch
    {
        0 => facet,
        1 => $"{facet} · {Options(facet).FirstOrDefault(o => o.Value == Selected(facet).First()).Label ?? Selected(facet).First()}",
        var count => $"{facet} · {count}",
    };

    public void Toggle(string facet, string value, bool on)
    {
        if (!_selected.TryGetValue(facet, out var set)) _selected[facet] = set = new(StringComparer.OrdinalIgnoreCase);
        if (on ? set.Add(value) : set.Remove(value)) Changed();
    }

    public void ClearFilters()
    {
        _quiet = true;
        _selected.Clear();
        Chip = AllCategories;
        HideWatched = false;
        Rating = RatingChoices[0];
        Runtime = RuntimeChoices[0];
        Released = ReleasedChoices[0];
        _quiet = false;
        Changed();
    }

    partial void OnQueryChanged(string value) => Changed();
    partial void OnChipChanged(string value) => Changed();
    partial void OnHideWatchedChanged(bool value) => Changed();
    partial void OnRatingChanged(CatalogueChoice value) => Changed();
    partial void OnRuntimeChanged(CatalogueChoice value) => Changed();
    partial void OnReleasedChanged(CatalogueChoice value) => Changed();
    partial void OnSortChanged(CatalogueSort value) => SortChanged();
    partial void OnIsReversedChanged(bool value) => SortChanged();

    private void SortChanged()
    {
        _main.Store.Settings.BrowseSorts[SortSetting] = Sort.Key + (IsReversed ? "-" : "");
        Changed();
        _ = _main.Store.SaveInBackground();
    }

    private void Changed()
    {
        if (_quiet) return;
        _ = Start();
    }

    /// Reads the library again: it, or what is known about it, changed.
    public Task ReloadAsync()
    {
        _data = null;
        return Start();
    }

    private Task Start() => Loading = LoadAsync();

    private async Task LoadAsync()
    {
        _loading?.Cancel();
        var cancellation = _loading = new CancellationTokenSource();
        var token = cancellation.Token;
        var library = _main.Entertainment.Catalogue;
        var personal = _main.Entertainment.Personal;
        var data = _data;
        var chip = Chip;
        var query = TextFolding.Fold(Query.Trim());
        var selected = _selected.Where(s => s.Value.Count > 0).ToDictionary(s => s.Key, s => s.Value.ToHashSet(StringComparer.OrdinalIgnoreCase));
        var filter = new DiscoveryFilter
        {
            Genres = selected.GetValueOrDefault("Genre"),
            Languages = selected.GetValueOrDefault("Language"),
            Qualities = selected.GetValueOrDefault("Quality"),
            Sources = selected.GetValueOrDefault("Source"),
            YearFrom = Released.Minimum,
            YearTo = Released.Maximum,
            RuntimeMin = Runtime.Minimum,
            RuntimeMax = Runtime.Maximum,
            MinimumRating = MinimumRating,
            UnwatchedOnly = HideWatched,
        };
        var years = selected.GetValueOrDefault("Year");
        var (key, reverse) = (Sort.Key, IsReversed);
        try
        {
            var (read, results) = await Task.Run(() =>
            {
                var read = data ?? Read(library, personal, token);
                IEnumerable<EntertainmentTitle> titles = read.Titles;
                if (chip != AllCategories)
                    titles = titles.Where(t => read.Categories.GetValueOrDefault(chip)?.Contains(t.Id) == true);
                if (query.Length > 0) titles = titles.Where(t => TextFolding.Fold(t.DisplayName).Contains(query, StringComparison.Ordinal));
                if (years is not null)
                    titles = titles.Where(t => DiscoveryEngine.ReleaseYear(t) is { } year && years.Contains(year.ToString(CultureInfo.InvariantCulture)));
                var filtered = read.Engine.Filter(titles, filter);
                token.ThrowIfCancellationRequested();
                if (key is DiscoverySortKey.Recommended or DiscoverySortKey.Match) read.Engine.Score(filtered, token);
                return (read, read.Engine.Sort(filtered, key, reverse));
            }, token);
            if (token.IsCancellationRequested) return;
            _data = read;
            Results = results;
            Chips = read.Chips;
            Total = read.Titles.Count;
            IsLoaded = true;
            Updated?.Invoke();
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested)
        {
        }
    }

    private Data Read(IReadOnlyList<EntertainmentTitle> library, EntertainmentPersonalData personal, CancellationToken token)
    {
        var now = DateTimeOffset.Now;
        var engine = new DiscoveryEngine(library, personal, now, DiscoveryEngine.EpochDay(now));
        var titles = library.Where(t => t.Kind == Kind).ToList();
        var categories = new Dictionary<string, HashSet<string>>(StringComparer.Ordinal);
        HashSet<string> Category(string id) => categories.TryGetValue(id, out var set) ? set : categories[id] = [];
        var genres = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);
        var languages = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);
        var years = new Dictionary<string, int>(StringComparer.Ordinal);
        var qualities = new Dictionary<string, int>(StringComparer.Ordinal);
        var sources = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);
        static void Count(Dictionary<string, int> counts, string value) => counts[value] = counts.GetValueOrDefault(value) + 1;
        for (var index = 0; index < titles.Count; index++)
        {
            if (index % 512 == 0) token.ThrowIfCancellationRequested();
            var title = titles[index];
            var assignment = HomeCategoryClassifier.Classify(title);
            if (assignment.Primary is { } primary) Category(primary.Id()).Add(title.Id);
            foreach (var shelf in assignment.GenreShelves) Category(shelf.Id()).Add(title.Id);
            if (title.Metadata?.Language is not { Length: > 0 }) Category(UnknownLanguage).Add(title.Id);
            else Count(languages, title.Metadata.Language);
            foreach (var genre in (title.Metadata?.Genres ?? []).Distinct(StringComparer.OrdinalIgnoreCase)) Count(genres, genre);
            if (DiscoveryEngine.ReleaseYear(title) is { } year) Count(years, year.ToString(CultureInfo.InvariantCulture));
            foreach (var quality in title.Versions.Select(v => v.QualityLabel).OfType<string>().Distinct()) Count(qualities, quality);
            foreach (var source in title.Versions.Select(v => v.Media.CategoryName).Distinct(StringComparer.OrdinalIgnoreCase)) Count(sources, source);
        }
        var chips = HomeCategoryKinds.All.Where(k => categories.ContainsKey(k.Id()))
            .Select(k => new CatalogueChip(k.Id(), k.DisplayName(), categories[k.Id()].Count)).ToList();
        if (categories.TryGetValue(UnknownLanguage, out var unknown)) chips.Add(new CatalogueChip(UnknownLanguage, "Language unknown", unknown.Count));
        // As on macOS: the options that cover the most titles come first.
        static List<(string, string, int)> Named(Dictionary<string, int> counts, Func<string, string>? name = null) =>
            counts.Select(c => (Value: c.Key, Label: name?.Invoke(c.Key) ?? c.Key, Count: c.Value))
                .OrderByDescending(c => c.Count).ThenBy(c => c.Label, StringComparer.CurrentCulture).ToList();
        return new Data(library, titles, engine, categories, chips,
        [
            Named(genres), Named(languages, LanguageName),
            Named(years),
            Named(qualities, q => q == "2160p" ? "4K" : q), Named(sources),
        ]);
    }

    public static string LanguageName(string code)
    {
        if (code.Length == 0) return "Language unknown";
        try
        {
            var name = CultureInfo.GetCultureInfo(code).EnglishName;
            return name.StartsWith("Unknown", StringComparison.Ordinal) ? code : name;
        }
        catch (CultureNotFoundException)
        {
            return code;
        }
    }
}
