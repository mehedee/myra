namespace Myra.Core;

/// Builds automatic Home shelves from the library index after each refresh. The builder is pure: it reads
/// titles and optional OMDb records and performs no network calls.
public static class HomeCategoryBuilder
{
    /// Shelves that meet HomeCategoryRules.MinimumTitleCount, in the default order.
    /// Titles in each shelf are sorted by rating (highest first), then name, then id.
    public static List<HomeCategory> Categories(IReadOnlyList<EntertainmentTitle> titles, IReadOnlyDictionary<string, MovieMetadata>? movies = null,
        int minimum = HomeCategoryRules.MinimumTitleCount)
    {
        var buckets = new Dictionary<HomeCategoryKind, List<int>>();
        for (var index = 0; index < titles.Count; index++)
        {
            var title = titles[index];
            MovieMetadata? movie = null;
            movies?.TryGetValue(title.Id, out movie);
            var assignment = HomeCategoryClassifier.Classify(title, movie);
            if (assignment.Primary is { } primary) Add(buckets, primary, index);
            foreach (var shelf in assignment.GenreShelves) Add(buckets, shelf, index);
        }
        var result = new List<HomeCategory>();
        foreach (var kind in HomeCategoryKinds.All)
        {
            if (!buckets.TryGetValue(kind, out var indices) || indices.Count < Math.Max(1, minimum)) continue;
            var keyed = indices.Select(index => new SortKey(titles[index])).ToList();
            keyed.Sort();
            result.Add(new HomeCategory(kind, keyed.Select(key => key.Id).ToList()));
        }
        return result;
    }

    /// The shelves the Home screen should show, after the user's preferences are applied.
    /// Hidden shelves are included with IsHidden set, so a settings screen can restore them.
    public static List<ArrangedHomeCategory> Arranged(
        IReadOnlyList<EntertainmentTitle> titles, HomeCategoryPreferences preferences, IReadOnlyDictionary<string, MovieMetadata>? movies = null) =>
        preferences.Arrange(Categories(titles, movies));

    private static void Add(Dictionary<HomeCategoryKind, List<int>> buckets, HomeCategoryKind kind, int index)
    {
        if (!buckets.TryGetValue(kind, out var list)) buckets[kind] = list = [];
        list.Add(index);
    }

    /// Sort key for a title on a shelf: rating descending, then name, then id.
    private readonly struct SortKey : IComparable<SortKey>
    {
        private readonly double _rating;
        private readonly string _folded;
        private readonly string _name;
        public string Id { get; }

        public SortKey(EntertainmentTitle title)
        {
            _rating = title.Metadata?.Rating ?? 0;
            _name = title.DisplayName;
            _folded = _name.ToLowerInvariant();
            Id = title.Id;
        }

        public int CompareTo(SortKey other)
        {
            if (_rating != other._rating) return _rating > other._rating ? -1 : 1;
            var folded = string.CompareOrdinal(_folded, other._folded);
            if (folded != 0) return folded;
            var name = string.CompareOrdinal(_name, other._name);
            return name != 0 ? name : string.CompareOrdinal(Id, other.Id);
        }
    }
}

public static class HomeShelfBuilder
{
    /// Shelves for Home. Hidden shelves are dropped and pinned shelves stay at the front. Titles come from
    /// the (filtered) list, in shelf order. Build from the filtered titles, so shelves respect Home filters.
    /// A category without a pin needs MinimumTitleCount titles for its own shelf.
    public static List<HomeAutomaticShelf> Shelves(
        IReadOnlyList<EntertainmentTitle> titles, HomeCategoryPreferences preferences, IReadOnlyDictionary<string, MovieMetadata>? movies = null) =>
        Browse(titles, preferences, movies).Where(HasShelf).ToList();

    public static bool HasShelf(HomeAutomaticShelf category) =>
        category.Arranged.IsPinned || category.Titles.Count >= HomeCategoryRules.MinimumTitleCount;

    /// Every category with at least one of these titles that is not hidden, in the user's arrangement.
    /// One result serves the Browse tiles and the shelves, so both are built once.
    public static List<HomeAutomaticShelf> Browse(
        IReadOnlyList<EntertainmentTitle> titles, HomeCategoryPreferences preferences, IReadOnlyDictionary<string, MovieMetadata>? movies = null)
    {
        var byId = new Dictionary<string, EntertainmentTitle>(titles.Count);
        foreach (var title in titles) byId.TryAdd(title.Id, title);
        return preferences.Arrange(HomeCategoryBuilder.Categories(titles, movies, HomeCategoryRules.MinimumBrowseCount))
            .Where(arranged => !arranged.IsHidden)
            .Select(arranged => new HomeAutomaticShelf(
                arranged, arranged.Category.TitleIds.Select(id => byId.GetValueOrDefault(id)).OfType<EntertainmentTitle>().ToList()))
            .ToList();
    }
}
