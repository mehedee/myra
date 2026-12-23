using System.Collections.ObjectModel;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.HomeUi;

public sealed record SortChoice(DiscoverySortKey Key, string Label)
{
    public override string ToString() => Label;
}

public sealed partial class FacetOption(string value, string label, Action changed) : ObservableObject
{
    public string Value => value;
    public string Label => label;
    [ObservableProperty] private bool _isChecked;
    partial void OnIsCheckedChanged(bool value) => changed();
}

/// One multi-select filter.
public sealed class Facet(string name, IReadOnlyList<FacetOption> options)
{
    public string Name => name;
    public IReadOnlyList<FacetOption> Options => options;
    public IReadOnlyList<string> Selected => options.Where(o => o.IsChecked).Select(o => o.Value).ToList();
    public string Label => Selected.Count == 0 ? name : $"{name} ({Selected.Count})";
}

/// The See All grid: the spec's sort keys and filters, applied with Core's Sort and Filter.
public sealed partial class BrowseViewModel : ObservableObject
{
    public const int PageSize = 60;

    private readonly HomeViewModel _home;
    private readonly AppStore _store;
    private readonly string _key;
    private readonly Func<DiscoveryEngine, IReadOnlyList<EntertainmentTitle>> _source;
    private IReadOnlyList<EntertainmentTitle> _titles;
    private CancellationTokenSource? _sorting;
    private DiscoveryEngine _engine;
    private IReadOnlyList<EntertainmentTitle> _results = [];
    private readonly Facet _kinds, _genres, _languages, _qualities, _sources;
    private int _shown = PageSize;
    private bool _loading = true;

    public BrowseViewModel(HomeViewModel home, AppStore store, string key, string heading,
        Func<DiscoveryEngine, IReadOnlyList<EntertainmentTitle>> source, DiscoveryEngine engine)
    {
        _home = home;
        _store = store;
        _key = key;
        _source = source;
        var titles = _titles = source(engine);
        _engine = engine;
        Heading = heading;
        _kinds = Make("Kind", [nameof(EntertainmentKind.Movie), nameof(EntertainmentKind.Series)]);
        _genres = Make("Genre", titles.SelectMany(t => t.Metadata?.Genres ?? []));
        _languages = Make("Language", titles.Select(t => t.Metadata?.Language ?? ""));
        _qualities = Make("Quality", titles.SelectMany(t => t.Versions.Select(v => v.QualityLabel ?? "")));
        _sources = Make("Source", titles.SelectMany(t => t.Versions.Select(v => v.Media.CategoryName)));
        Facets = [_kinds, _genres, _languages, _qualities, _sources];
        _sort = SortChoices[0];
        if (store.Settings.BrowseSorts.GetValueOrDefault(_key) is { } saved
            && Enum.TryParse<DiscoverySortKey>(saved.TrimEnd('-'), out var savedKey))
        {
            _sort = SortChoices.First(c => c.Key == savedKey);
            _isReversed = saved.EndsWith('-');
        }
        _loading = false;
        Apply();
    }

    private Facet Make(string name, IEnumerable<string> values) => new(name,
        values.Where(v => v.Length > 0).Distinct(StringComparer.OrdinalIgnoreCase).Order(StringComparer.CurrentCulture)
            .Select(v => new FacetOption(v, v, OnFilterChanged)).ToList());

    public string Heading { get; }
    internal bool IsDiscovery => _key.StartsWith("discovery:", StringComparison.Ordinal);
    public IReadOnlyList<SortChoice> SortChoices { get; } =
    [
        new(DiscoverySortKey.Recommended, "Recommended"), new(DiscoverySortKey.Match, "Match"),
        new(DiscoverySortKey.YourRating, "Your rating"), new(DiscoverySortKey.TmdbRating, "TMDB rating"),
        new(DiscoverySortKey.RecentlyAdded, "Recently added"), new(DiscoverySortKey.ReleaseDate, "Release date"),
        new(DiscoverySortKey.Runtime, "Runtime"), new(DiscoverySortKey.Title, "A–Z"),
    ];
    public IReadOnlyList<Facet> Facets { get; }
    public IReadOnlyList<double> RatingOptions { get; } = HomeCatalogueFilter.RatingChoices.Select(r => (double)r).ToList();

    [ObservableProperty] private SortChoice _sort;
    [ObservableProperty] [NotifyPropertyChangedFor(nameof(DirectionLabel))] private bool _isReversed;
    [ObservableProperty] private decimal? _yearFrom;
    [ObservableProperty] private decimal? _yearTo;
    [ObservableProperty] private decimal? _runtimeMin;
    [ObservableProperty] private decimal? _runtimeMax;
    [ObservableProperty] private decimal? _minimumRating;
    [ObservableProperty] private bool _unwatchedOnly;

    public ObservableCollection<HomeCardViewModel> Cards { get; } = [];
    public IReadOnlyList<EntertainmentTitle> Results => _results;
    public string CountText => $"{_results.Count:N0} {(_results.Count == 1 ? "title" : "titles")}";
    public bool IsEmpty => _results.Count == 0;
    public bool HasMore => _results.Count > _shown;
    public string DirectionLabel => IsReversed ? "Reversed" : "Default order";

    private DiscoveryFilter Filter => new()
    {
        Kinds = _kinds.Selected.Select(Enum.Parse<EntertainmentKind>).ToList(),
        Genres = _genres.Selected,
        Languages = _languages.Selected,
        Qualities = _qualities.Selected,
        Sources = _sources.Selected,
        YearFrom = (int?)YearFrom,
        YearTo = (int?)YearTo,
        RuntimeMin = (int?)RuntimeMin,
        RuntimeMax = (int?)RuntimeMax,
        MinimumRating = MinimumRating is > 0 ? (double)MinimumRating : null,
        UnwatchedOnly = UnwatchedOnly,
    };

    partial void OnSortChanged(SortChoice value) => OnSortSettingChanged();
    partial void OnIsReversedChanged(bool value) => OnSortSettingChanged();
    partial void OnYearFromChanged(decimal? value) => OnFilterChanged();
    partial void OnYearToChanged(decimal? value) => OnFilterChanged();
    partial void OnRuntimeMinChanged(decimal? value) => OnFilterChanged();
    partial void OnRuntimeMaxChanged(decimal? value) => OnFilterChanged();
    partial void OnMinimumRatingChanged(decimal? value) => OnFilterChanged();
    partial void OnUnwatchedOnlyChanged(bool value) => OnFilterChanged();

    private void OnSortSettingChanged()
    {
        if (_loading || Sort is null) return;
        _store.Settings.BrowseSorts[_key] = Sort.Key + (IsReversed ? "-" : "");
        // The new order first: a slow or failing settings write never holds it back.
        OnFilterChanged();
        SettingsSave = _store.SaveInBackground();
    }

    /// The last write of the remembered sort. It never faults (for checks).
    public Task SettingsSave { get; private set; } = Task.CompletedTask;

    private void OnFilterChanged()
    {
        if (_loading) return;
        _shown = PageSize;
        Apply();
    }

    /// The library, the personal data or the ranking changed: read the titles again and keep the page,
    /// the filters and the sort.
    internal void Refresh(DiscoveryEngine? engine = null)
    {
        _engine = engine ?? _engine;
        _titles = _source(_engine);
        Apply();
    }

    /// Scores are never computed here, on the UI thread. Until they are ready the previous order stays.
    private void Apply()
    {
        if (Sort is null) return;
        Cancel();
        var filtered = _engine.Filter(_titles, Filter);
        var (engine, key, reverse) = (_engine, Sort.Key, IsReversed);
        // More Like This arrives ordered by similarity; that is its recommended order.
        if (_key == "similar" && key == DiscoverySortKey.Recommended)
            Publish(reverse ? filtered.Reverse().ToList() : filtered);
        else if (key is not (DiscoverySortKey.Recommended or DiscoverySortKey.Match) || engine.IsScored(filtered))
            Publish(engine.Sort(filtered, key, reverse));
        else
        {
            var waiting = filtered.ToDictionary(t => t.Id);
            var previous = _results.Select(t => waiting.Remove(t.Id, out var current) ? current : null).OfType<EntertainmentTitle>().ToList();
            Publish([.. previous, .. filtered.Where(t => waiting.ContainsKey(t.Id))]);
            var cancellation = _sorting = new CancellationTokenSource();
            IsSorting = true;
            Sorting = SortAsync(engine, filtered, key, reverse, cancellation.Token);
        }
    }

    /// A newer ranking or order is on the way (for the busy text).
    [ObservableProperty] private bool _isSorting;

    /// The background sort in progress (for checks).
    public Task Sorting { get; private set; } = Task.CompletedTask;

    private async Task SortAsync(
        DiscoveryEngine engine, IReadOnlyList<EntertainmentTitle> titles, DiscoverySortKey key, bool reverse, CancellationToken cancellationToken)
    {
        try
        {
            var sorted = await Task.Run(() =>
            {
                engine.Score(titles, cancellationToken);
                return engine.Sort(titles, key, reverse);
            }, cancellationToken);
            if (cancellationToken.IsCancellationRequested) return;
            IsSorting = false;
            Publish(sorted);
        }
        catch (OperationCanceledException)
        {
        }
    }

    /// Stops a background sort: a newer one replaces it, or the page closed.
    internal void Cancel()
    {
        _sorting?.Cancel();
        _sorting = null;
        IsSorting = false;
    }

    private void Publish(IReadOnlyList<EntertainmentTitle> results)
    {
        _results = results;
        Fill();
        OnPropertyChanged(nameof(CountText));
        OnPropertyChanged(nameof(IsEmpty));
        OnPropertyChanged(nameof(Facets));
        FacetsChanged?.Invoke(this, EventArgs.Empty);
    }

    public event EventHandler? FacetsChanged;

    private void Fill()
    {
        var wanted = _results.Take(_shown).Select(_home.CreateCard).ToList();
        // Cards follow their title, so removing one leaves the others (and the scroll position) in place.
        var ids = wanted.Select(c => c.Title.Id).ToHashSet();
        for (var i = Cards.Count - 1; i >= 0; i--)
            if (!ids.Contains(Cards[i].Title.Id)) Cards.RemoveAt(i);
        for (var i = 0; i < wanted.Count; i++)
        {
            var at = i;
            while (at < Cards.Count && Cards[at].Title.Id != wanted[i].Title.Id) at++;
            if (at < Cards.Count && at != i) Cards.Move(at, i);
            if (at >= Cards.Count) Cards.Insert(i, wanted[i]);
            else if (Cards[i].ShowsSameAs(wanted[i]))
            {
                Cards[i].Title = wanted[i].Title;
                Cards[i].RefreshInsight();
            }
            else Cards[i] = wanted[i];
        }
        while (Cards.Count > wanted.Count) Cards.RemoveAt(Cards.Count - 1);
        OnPropertyChanged(nameof(HasMore));
    }

    [RelayCommand]
    private void ShowMore()
    {
        _shown += PageSize;
        Fill();
    }

    [RelayCommand] private void ToggleDirection() => IsReversed = !IsReversed;

    [RelayCommand]
    private void ClearFilters()
    {
        _loading = true;
        foreach (var option in Facets.SelectMany(f => f.Options)) option.IsChecked = false;
        YearFrom = YearTo = RuntimeMin = RuntimeMax = MinimumRating = null;
        UnwatchedOnly = false;
        _loading = false;
        OnFilterChanged();
    }
}
