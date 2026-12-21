using System.Collections.ObjectModel;
using Avalonia.Threading;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Myra.App.HomeUi;
using Myra.Core;

namespace Myra.App.ViewModels;

/// Discovery v2 on Home: recommendation rows, match and reason per title, thumbs and the See All page.
public sealed partial class HomeViewModel
{
    /// Row groups that Customise Home can hide. Stored with the hidden shelf ids.
    public static readonly IReadOnlyList<(string Id, string Name)> DiscoveryGroups =
    [
        ("discovery:topPicks", "Top Picks for You"),
        ("discovery:because", "Because you watched"),
        ("discovery:genre", "Genre rows"),
        ("discovery:shortOnTime", "Short on Time"),
    ];

    private DiscoveryEngine? _engine;
    private IReadOnlyList<EntertainmentTitle> _engineLibrary = [];

    /// The recommendation rows shown on Home, after Up Next.
    public ObservableCollection<HomeShelfViewModel> DiscoveryShelves { get; } = [];

    /// The See All page, or null while Home itself is shown.
    [ObservableProperty] [NotifyPropertyChangedFor(nameof(IsBrowsing), nameof(IsNotBrowsing))] private BrowseViewModel? _browse;
    public bool IsBrowsing => Browse is not null;
    public bool IsNotBrowsing => Browse is null;

    /// The ranking behind match and reason. Only the UI thread uses it after it is published.
    internal DiscoveryEngine Engine
    {
        get
        {
            if (_engine is null)
            {
                _engineLibrary = Store.Catalogue;
                var now = DateTimeOffset.Now;
                _engine = new DiscoveryEngine(_engineLibrary, Store.Personal, now, DiscoveryEngine.EpochDay(now));
            }
            return _engine;
        }
    }

    /// Null until the first ranking is ready, so card bindings never build an engine on the UI thread.
    public int? Match(EntertainmentTitle title) => _engine?.Match(title);
    public string Reason(EntertainmentTitle title) => _engine?.Reason(title) ?? "";
    public MyraThumb? ThumbOf(string titleId) => MyraThumbs.Effective(Store.Personal, titleId);

    public void SetThumb(string titleId, MyraThumb? thumb)
    {
        if (titleId.Length == 0) return;
        Expedite();
        Store.SetThumb(titleId, thumb);
        Tonight.RefreshFeedback();
    }

    public void NotTonight(string titleId) => React(MyraReaction.NotTonight, titleId);

    public void OpenTrailer(EntertainmentTitle title)
    {
        if (title.Metadata?.TrailerUrl is { } url) ShellLinks.Open(url);
    }

    private void PublishDiscovery(
        DiscoveryEngine engine, IReadOnlyList<EntertainmentTitle> library, IReadOnlyList<DiscoveryRow> rows, List<HomeShelfCards> cards)
    {
        _engine = engine;
        _engineLibrary = library;
        DiscoveryRows = rows;
        Sync(DiscoveryShelves, cards, expanded: true);
        foreach (var card in Shelves.Concat(DiscoveryShelves).Concat(PersonalShelves).SelectMany(s => s.Cards)) card.RefreshInsight();
        if (MoodShelf is { } mood)
            foreach (var card in mood.Cards) card.RefreshInsight();
        Tonight.RefreshInsight();
        Browse?.Refresh(engine, library);
    }

    /// The rows that are not hidden, as shelves. Called off the UI thread.
    private List<HomeShelfCards> DiscoveryCards(
        IReadOnlyList<DiscoveryRow> rows, EntertainmentPersonalData personal, IReadOnlySet<string> newEpisodes)
    {
        var hidden = personal.HomeCategories?.Hidden;
        var result = new List<HomeShelfCards>();
        foreach (var row in rows)
        {
            if (hidden?.Contains("discovery:" + row.Id.Split(':')[0]) == true) continue;
            var spec = new ShelfSpec("discovery:" + row.Id, row.Title, "", "", row.Items.Select(i => i.Title).ToList(), HomeShelfRole.Discovery);
            var cards = new HomeShelfCards(spec, title => new HomeCardViewModel(this, title, personal, newEpisodes));
            cards.Take(cards.Count);
            result.Add(cards);
        }
        return result;
    }

    // ---------- See All ----------

    /// Every title behind a row: recommendation rows are not cut to the row length here.
    private IReadOnlyList<EntertainmentTitle> AllTitles(HomeShelfViewModel shelf)
    {
        const string prefix = "discovery:";
        if (!shelf.Key.StartsWith(prefix, StringComparison.Ordinal)) return shelf.Titles;
        var id = shelf.Key[prefix.Length..];
        var engine = Engine;
        var pool = Filtered.Where(t => !engine.IsExcluded(t.Id)).ToList();
        if (id == "topPicks") return pool;
        if (id == "shortOnTime") return pool.Where(t => DiscoveryEngine.EffectiveRuntime(t) <= DiscoveryEngine.ShortOnTimeMinutes).ToList();
        var value = id[(id.IndexOf(':') + 1)..];
        if (id.StartsWith("genre:", StringComparison.Ordinal))
            return engine.Filter(pool, new DiscoveryFilter { Genres = [value] });
        return _engineLibrary.FirstOrDefault(t => t.Id == value) is { } seed
            ? pool.Where(t => t.Id != seed.Id && engine.Similarity(seed, t) >= 0.20).ToList()
            : shelf.Titles;
    }

    [RelayCommand]
    private void SeeAll(HomeShelfViewModel shelf) => OpenBrowse(shelf.Key, shelf.Name, AllTitles(shelf));

    /// More Like This: local similarity, nothing leaves the machine.
    public void ShowSimilar(EntertainmentTitle title) =>
        OpenBrowse("similar", "More Like " + title.DisplayName, Engine.MoreLikeThis(title.Id));

    private void OpenBrowse(string key, string name, IReadOnlyList<EntertainmentTitle> titles)
    {
        _main.Section = ShellSection.Home;
        Browse = new BrowseViewModel(this, _main.Services.Store, key, name, titles, Engine, Store.Personal);
    }

    [RelayCommand] private void CloseBrowse() => Browse = null;

    internal HomeCardViewModel CreateCard(EntertainmentTitle title) => new(this, title, Store.Personal, Store.NewEpisodeIds);
}
