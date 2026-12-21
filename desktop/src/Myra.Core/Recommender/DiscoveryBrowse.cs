using System.Globalization;

namespace Myra.Core;

public enum DiscoverySortKey
{
    Recommended,
    Match,
    YourRating,
    TmdbRating,
    RecentlyAdded,
    ReleaseDate,
    Runtime,
    Title,
}

/// AND across facets, OR within one. A null or empty facet is not applied.
public sealed record DiscoveryFilter
{
    public IReadOnlyCollection<EntertainmentKind>? Kinds { get; init; }
    public IReadOnlyCollection<string>? Genres { get; init; }
    /// ISO 639-1 codes.
    public IReadOnlyCollection<string>? Languages { get; init; }
    public int? YearFrom { get; init; }
    public int? YearTo { get; init; }
    /// 2160p, 1080p, 720p or SD.
    public IReadOnlyCollection<string>? Qualities { get; init; }
    public IReadOnlyCollection<string>? Sources { get; init; }
    public int? RuntimeMin { get; init; }
    public int? RuntimeMax { get; init; }
    public double? MinimumRating { get; init; }
    public bool UnwatchedOnly { get; init; }
}

/// The sort and filter vocabulary shared by all Myra editions.
public sealed partial class DiscoveryEngine
{
    private static DateOnly? ReleaseDay(EntertainmentTitle title) =>
        DateOnly.TryParseExact(title.Metadata?.ReleaseDate, "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out var day)
            ? day : null;

    /// The year cards show and the year filter uses: the metadata release year, else the year in the file name.
    public static int? ReleaseYear(EntertainmentTitle title) =>
        ReleaseDay(title)?.Year
        ?? (int.TryParse(title.Year, NumberStyles.None, CultureInfo.InvariantCulture, out var year) ? year : null);

    /// reverse flips only the primary key: missing values stay last and tie-breaks keep their direction.
    public IReadOnlyList<EntertainmentTitle> Sort(IEnumerable<EntertainmentTitle> titles, DiscoverySortKey key, bool reverse = false)
    {
        if (key == DiscoverySortKey.Title)
        {
            var byTitle = reverse
                ? titles.OrderByDescending(TitleKey, StringComparer.Ordinal)
                : titles.OrderBy(TitleKey, StringComparer.Ordinal);
            return byTitle.ThenBy(t => t.Id, StringComparer.Ordinal).ToList();
        }

        // Larger values first, except runtime (shorter first). Null is missing.
        Func<EntertainmentTitle, double?> primary = key switch
        {
            DiscoverySortKey.Recommended => t => PersonalScore(t),
            DiscoverySortKey.Match => t => Match(t),
            DiscoverySortKey.YourRating => t => _ratings.TryGetValue(t.Id, out var stars) ? stars : null,
            DiscoverySortKey.TmdbRating => t => WeightedRating(t),
            DiscoverySortKey.RecentlyAdded => t => t.LatestDiscovered.UtcTicks,
            DiscoverySortKey.ReleaseDate => t => ReleaseDay(t)?.DayNumber,
            _ => t => -EffectiveRuntime(t),
        };
        var sign = reverse ? -1 : 1;
        var ordered = titles.Select(t => (Title: t, Value: primary(t))).ToList()
            .OrderBy(p => p.Value is null ? 1 : 0).ThenByDescending(p => sign * (p.Value ?? 0));
        if (key == DiscoverySortKey.Match) ordered = ordered.ThenByDescending(p => PersonalScore(p.Title));
        if (key == DiscoverySortKey.TmdbRating)
            ordered = ordered.ThenByDescending(p => p.Title.Metadata?.VoteCount ?? 0)
                .ThenBy(p => TitleKey(p.Title), StringComparer.Ordinal).ThenBy(p => p.Title.Id, StringComparer.Ordinal);
        return TieBreak(ordered, p => p.Title).Select(p => p.Title).ToList();
    }

    /// Keeps the input order; sort afterwards.
    public IReadOnlyList<EntertainmentTitle> Filter(IEnumerable<EntertainmentTitle> titles, DiscoveryFilter filter)
    {
        static bool Any<T>(IReadOnlyCollection<T>? facet) => facet is { Count: > 0 };
        var genres = filter.Genres?.Select(GenreKey).ToHashSet();
        return titles.Where(title =>
        {
            var m = title.Metadata;
            if (Any(filter.Kinds) && !filter.Kinds!.Contains(title.Kind)) return false;
            if (Any(filter.Genres) && !FeaturesFor(title).GenreSet.Overlaps(genres!)) return false;
            if (Any(filter.Languages) && (m is null || !filter.Languages!.Contains(m.Language))) return false;
            if (filter.YearFrom is not null || filter.YearTo is not null)
            {
                if (ReleaseYear(title) is not { } year) return false;
                if (year < filter.YearFrom || year > filter.YearTo) return false;
            }
            if (Any(filter.Qualities) && !title.Versions.Any(v => v.QualityLabel is { } label && filter.Qualities!.Contains(label))) return false;
            if (Any(filter.Sources) && !title.Versions.Any(v => filter.Sources!.Contains(v.Media.CategoryName))) return false;
            if (EffectiveRuntime(title) < filter.RuntimeMin || EffectiveRuntime(title) > filter.RuntimeMax) return false;
            if (filter.MinimumRating is { } minimum && (m is null || m.Rating < minimum)) return false;
            return !filter.UnwatchedOnly || !_watched.Contains(title.Id);
        }).ToList();
    }
}
