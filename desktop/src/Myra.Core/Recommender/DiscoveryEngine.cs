using System.Collections.Concurrent;
using System.Globalization;

namespace Myra.Core;

public sealed record DiscoveryItem(EntertainmentTitle Title, int Match, string Reason)
{
    public string Id => Title.Id;
}

public sealed record DiscoveryRow(string Id, string Title, IReadOnlyList<DiscoveryItem> Items);

/// Discovery v2: the taste profile, personal score, match %, similarity and rows, computed on this
/// computer from one snapshot of the library and personal data. Build a new engine when either changes.
/// Sums keep the order of the shared spec, so every platform gets the same doubles.
/// Scores are cached and thread-safe: a worker can score while the UI thread reads cached values.
public sealed partial class DiscoveryEngine
{
    public const int RowLength = 20;
    public const int MinimumRowItems = 4;
    public const int MaximumGenreRows = 5;
    public const int ShortOnTimeMinutes = 100;

    private sealed record Features(string[] Genres, string[] Keywords, string[] Cast, string[] Directors)
    {
        public static readonly Features None = new([], [], [], []);
        public readonly HashSet<string> GenreSet = [.. Genres];
        public readonly HashSet<string> KeywordSet = [.. Keywords];
        public readonly HashSet<string> CastSet = [.. Cast];
        public readonly HashSet<string> DirectorSet = [.. Directors];
        public HashSet<string>[] Sets => [GenreSet, KeywordSet, CastSet, DirectorSet];
    }

    /// Positive titles by shared feature, and by the TMDB IDs their recommendation lists name. A title with
    /// none of these in common has similarity 0, so only the listed ones need a comparison.
    private sealed class PositiveIndex(int count)
    {
        public readonly Dictionary<string, List<int>>[] Features = [new(), new(), new(), new()];
        public readonly Dictionary<(EntertainmentKind, int), List<int>> Recommends = new();
        public readonly int[] Shared = new int[count * 4];
        public readonly bool[] Bonus = new bool[count];
        public readonly bool[] Seen = new bool[count];
        public readonly List<int> Touched = [];
    }

    private sealed record Playback(double Seconds, double Duration, DateTimeOffset Updated)
    {
        public bool IsCompleted => Duration > 0 && Seconds / Duration >= 0.9;
    }

    private readonly IReadOnlyList<EntertainmentTitle> _library;
    private readonly DateTimeOffset _now;
    private readonly ulong? _jitterSeed;
    private readonly Dictionary<string, EntertainmentTitle> _byId = new(StringComparer.Ordinal);
    private readonly Dictionary<string, Features> _features = new(StringComparer.Ordinal);
    private readonly Dictionary<string, MyraThumb> _thumbs = new(StringComparer.Ordinal);
    private readonly Dictionary<string, Playback> _latest = new(StringComparer.Ordinal);
    private readonly HashSet<string> _watched;
    private readonly HashSet<string> _dismissed;
    private readonly string[] _positive;
    private readonly Dictionary<string, double> _genreAffinity;
    private readonly Dictionary<string, double> _keywordAffinity;
    private readonly Dictionary<string, double> _castAffinity;
    private readonly Dictionary<string, double> _directorAffinity;
    private readonly ConcurrentDictionary<string, double> _scores = new(StringComparer.Ordinal);
    private readonly Dictionary<string, double> _ratings;
    private readonly ConcurrentDictionary<string, (EntertainmentTitle? Title, double Value)> _closest = new(StringComparer.Ordinal);
    private readonly ConcurrentDictionary<string, string> _reasons = new(StringComparer.Ordinal);
    /// Guards the similarity scratch buffers.
    private readonly Lock _closestLock = new();
    private PositiveIndex? _index;

    /// jitterSeed null turns jitter off. The extra sets are session feedback from a viewing context;
    /// an explicit thumb wins over them.
    public DiscoveryEngine(
        IReadOnlyList<EntertainmentTitle> library, EntertainmentPersonalData personal, DateTimeOffset now, ulong? jitterSeed = null,
        IReadOnlySet<string>? extraLiked = null, IReadOnlySet<string>? extraDisliked = null, IReadOnlySet<string>? extraDismissed = null)
    {
        _library = library;
        _now = now;
        _jitterSeed = jitterSeed;
        _ratings = personal.Ratings ?? [];
        _dismissed = personal.RecommendationFeedback?.ActiveDismissals(now) ?? [];
        if (extraDismissed is not null) _dismissed.UnionWith(extraDismissed);
        _watched = [.. personal.Watched];
        foreach (var title in library)
        {
            if (!_byId.TryAdd(title.Id, title)) continue;
            _features[title.Id] = FeaturesOf(title);
            var thumb = MyraThumbs.Parse(personal.Thumbs?.GetValueOrDefault(title.Id))
                ?? (extraLiked?.Contains(title.Id) == true ? MyraThumb.Up : extraDisliked?.Contains(title.Id) == true ? MyraThumb.Down : (MyraThumb?)null)
                ?? MyraThumbs.Effective(personal, title.Id);
            if (thumb is { } value) _thumbs[title.Id] = value;
            if (LatestPlayback(title, personal) is { } latest)
            {
                _latest[title.Id] = latest;
                if (latest.IsCompleted) _watched.Add(title.Id);
            }
        }
        _positive = _byId.Keys
            .Where(id => (_watched.Contains(id) || Thumb(id) is MyraThumb.Up or MyraThumb.Love) && Thumb(id) != MyraThumb.Down)
            .Order(StringComparer.Ordinal).ToArray();

        _genreAffinity = Affinities(f => f.Genres);
        _keywordAffinity = Affinities(f => f.Keywords);
        _castAffinity = Affinities(f => f.Cast);
        _directorAffinity = Affinities(f => f.Directors);
    }

    // ---------- Personal state ----------

    private static Playback? LatestPlayback(EntertainmentTitle title, EntertainmentPersonalData personal)
    {
        Playback? latest = null;
        foreach (var version in title.Versions)
        {
            var record = personal.History.TryGetValue(version.Id, out var saved)
                ? new Playback(saved.Seconds, saved.Duration, saved.Updated)
                : version.LastPlayed is { } played ? new Playback(version.ProgressSeconds, version.Duration, played) : null;
            if (record is { Seconds: > 0 } && (latest is null || record.Updated > latest.Updated)) latest = record;
        }
        return latest;
    }

    public MyraThumb? Thumb(string titleId) => _thumbs.TryGetValue(titleId, out var thumb) ? thumb : null;
    public IReadOnlyDictionary<string, MyraThumb> EffectiveThumbs => _thumbs;
    public IReadOnlySet<string> ActiveDismissals => _dismissed;
    /// Marked watched, or the latest playback passed 90%.
    public IReadOnlySet<string> EffectiveWatched => _watched;

    /// Excluded titles never appear in rows or mood picks.
    public bool IsExcluded(string titleId) => _watched.Contains(titleId) || Thumb(titleId) == MyraThumb.Down || _dismissed.Contains(titleId);

    public bool WasPlayedSince(string titleId, DateTimeOffset cutoff) => _latest.TryGetValue(titleId, out var latest) && latest.Updated > cutoff;

    public bool IsResumable(string titleId) => _latest.TryGetValue(titleId, out var latest) && !latest.IsCompleted;

    // ---------- Titles ----------

    /// Metadata runtime, else an estimate (110 minutes for a film, 45 per episode).
    public static int EffectiveRuntime(EntertainmentTitle title) =>
        title.Metadata?.RuntimeMinutes is { } minutes and > 0 ? minutes : title.Kind == EntertainmentKind.Movie ? 110 : 45;

    public static double WeightedRating(EntertainmentTitle title) => HomeProjection.WeightedRating(title);

    public static string TitleKey(EntertainmentTitle title) => title.DisplayName.ToLowerInvariant();

    private static string GenreKey(string genre) => genre.Trim().ToLowerInvariant();

    private static Features FeaturesOf(EntertainmentTitle title)
    {
        if (title.Metadata is not { } m) return Features.None;
        return new Features(
            m.Genres.Select(GenreKey).Distinct().ToArray(),
            m.Keywords.Select(k => k.Id.ToString(CultureInfo.InvariantCulture)).Distinct().ToArray(),
            m.Cast.Take(8).Select(c => c.Id.ToString(CultureInfo.InvariantCulture)).Distinct().ToArray(),
            m.Directors.Select(d => d.Id.ToString(CultureInfo.InvariantCulture)).Distinct().ToArray());
    }

    private Features FeaturesFor(EntertainmentTitle title) =>
        _features.TryGetValue(title.Id, out var features) ? features : FeaturesOf(title);

    // ---------- Taste profile ----------

    private Dictionary<string, double> Affinities(Func<Features, string[]> family)
    {
        var raw = new Dictionary<string, double>(StringComparer.Ordinal);
        foreach (var title in _library)
        {
            var id = title.Id;
            var weight = 0.0;
            if (_watched.Contains(id)) weight += 1;
            if (_latest.ContainsKey(id)) weight += 0.5;
            weight += Thumb(id) switch { MyraThumb.Love => 3.0, MyraThumb.Up => 2.0, MyraThumb.Down => -2.0, _ => 0.0 };
            if (weight == 0) continue;
            foreach (var feature in family(_features[id])) raw[feature] = raw.GetValueOrDefault(feature) + weight;
        }
        var maximum = raw.Count == 0 ? 0 : raw.Values.Max(Math.Abs);
        return maximum == 0 ? [] : raw.ToDictionary(p => p.Key, p => p.Value / maximum, StringComparer.Ordinal);
    }

    /// "family:feature" → affinity, from -1 to 1.
    public IReadOnlyDictionary<string, double> TasteProfile => new[]
        {
            (Name: "genre", Values: _genreAffinity), (Name: "keyword", Values: _keywordAffinity),
            (Name: "cast", Values: _castAffinity), (Name: "director", Values: _directorAffinity),
        }
        .SelectMany(f => f.Values.Select(p => (Key: f.Name + ":" + p.Key, p.Value)))
        .ToDictionary(p => p.Key, p => p.Value, StringComparer.Ordinal);

    public double GenreAffinity(string genre) => _genreAffinity.GetValueOrDefault(GenreKey(genre));

    private static double FamilyAffinity(string[] features, Dictionary<string, double> affinity)
    {
        var count = Math.Min(3, features.Length);
        if (count == 0) return 0;
        var sum = 0.0;
        foreach (var value in features.Select(f => affinity.GetValueOrDefault(f)).OrderDescending().Take(count)) sum += value;
        return sum / count;
    }

    public double Taste(EntertainmentTitle title)
    {
        var f = FeaturesFor(title);
        var sum = 0.45 * FamilyAffinity(f.Genres, _genreAffinity);
        sum += 0.25 * FamilyAffinity(f.Keywords, _keywordAffinity);
        sum += 0.15 * FamilyAffinity(f.Cast, _castAffinity);
        sum += 0.15 * FamilyAffinity(f.Directors, _directorAffinity);
        return sum;
    }

    // ---------- Similarity ----------

    private static int Shared(HashSet<string> a, HashSet<string> b)
    {
        var (small, large) = a.Count <= b.Count ? (a, b) : (b, a);
        var count = 0;
        foreach (var value in small)
            if (large.Contains(value)) count++;
        return count;
    }

    private static double Jaccard(int shared, int a, int b) => a + b - shared == 0 ? 0 : (double)shared / (a + b - shared);

    private static double Overlap(int shared, int a, int b) => a == 0 || b == 0 ? 0 : (double)shared / Math.Min(a, b);

    /// The weighted sum, in the order of the shared spec.
    private static double Combine(Features x, Features y, int genres, int keywords, int cast, int directors, bool bonus)
    {
        var sum = 0.35 * Jaccard(genres, x.GenreSet.Count, y.GenreSet.Count);
        sum += 0.30 * Jaccard(keywords, x.KeywordSet.Count, y.KeywordSet.Count);
        sum += 0.15 * Overlap(cast, x.CastSet.Count, y.CastSet.Count);
        sum += 0.10 * Overlap(directors, x.DirectorSet.Count, y.DirectorSet.Count);
        if (bonus) sum += 0.10;
        return Math.Min(sum, 1);
    }

    /// 0 to 1. Not symmetric: the bonus reads a's TMDB recommendation and similar lists.
    public double Similarity(EntertainmentTitle a, EntertainmentTitle b)
    {
        if (a.Id == b.Id) return 1;
        Features x = FeaturesFor(a), y = FeaturesFor(b);
        var bonus = a.Metadata is { } first && b.Metadata is { } second && a.Kind == b.Kind
            && (first.TmdbRecommendationIds.Contains(second.ProviderId) || first.TmdbSimilarIds.Contains(second.ProviderId));
        return Combine(x, y, Shared(x.GenreSet, y.GenreSet), Shared(x.KeywordSet, y.KeywordSet),
            Shared(x.CastSet, y.CastSet), Shared(x.DirectorSet, y.DirectorSet), bonus);
    }

    private PositiveIndex BuildIndex()
    {
        var index = new PositiveIndex(_positive.Length);
        static void Add<TKey>(Dictionary<TKey, List<int>> map, TKey key, int position) where TKey : notnull
        {
            if (!map.TryGetValue(key, out var list)) map[key] = list = [];
            list.Add(position);
        }
        for (var p = 0; p < _positive.Length; p++)
        {
            var title = _byId[_positive[p]];
            var sets = _features[title.Id].Sets;
            for (var family = 0; family < sets.Length; family++)
                foreach (var feature in sets[family]) Add(index.Features[family], feature, p);
            if (title.Metadata is { } m)
                foreach (var id in m.TmdbRecommendationIds.Concat(m.TmdbSimilarIds).Distinct())
                    Add(index.Recommends, (title.Kind, id), p);
        }
        return index;
    }

    /// The most similar positive title (ties: smaller ID) and its similarity. Computed once per title.
    internal (EntertainmentTitle? Title, double Value) ClosestPositive(EntertainmentTitle title, CancellationToken cancellationToken = default)
    {
        if (_closest.TryGetValue(title.Id, out var cached)) return cached;
        lock (_closestLock) return FindClosestPositive(title, cancellationToken);
    }

    private (EntertainmentTitle? Title, double Value) FindClosestPositive(EntertainmentTitle title, CancellationToken cancellationToken)
    {
        if (_closest.TryGetValue(title.Id, out var cached)) return cached;
        cancellationToken.ThrowIfCancellationRequested();
        var index = _index ??= BuildIndex();
        var features = FeaturesFor(title);
        var sets = features.Sets;
        var best = -1;
        var value = 0.0;
        try
        {
            void Touch(int p)
            {
                cancellationToken.ThrowIfCancellationRequested();
                if (index.Seen[p]) return;
                index.Seen[p] = true;
                index.Touched.Add(p);
            }
            for (var family = 0; family < sets.Length; family++)
                foreach (var feature in sets[family])
                    if (index.Features[family].TryGetValue(feature, out var sharing))
                        foreach (var p in sharing)
                        {
                            Touch(p);
                            index.Shared[p * 4 + family]++;
                        }
            if (title.Metadata is { } m && index.Recommends.TryGetValue((title.Kind, m.ProviderId), out var recommending))
                foreach (var p in recommending)
                {
                    Touch(p);
                    index.Bonus[p] = true;
                }
            foreach (var p in index.Touched)
            {
                cancellationToken.ThrowIfCancellationRequested();
                var id = _positive[p];
                if (id == title.Id) continue;
                var shared = index.Shared.AsSpan(p * 4, 4);
                var similarity = Combine(_features[id], features, shared[0], shared[1], shared[2], shared[3], index.Bonus[p]);
                // _positive is in ID order, so the smaller position is the smaller ID.
                if (similarity > value || (similarity == value && best >= 0 && p < best)) (best, value) = (p, similarity);
            }
        }
        finally
        {
            foreach (var p in index.Touched)
            {
                index.Shared.AsSpan(p * 4, 4).Clear();
                index.Bonus[p] = index.Seen[p] = false;
            }
            index.Touched.Clear();
        }
        return _closest[title.Id] = (best < 0 ? null : _byId[_positive[best]], value);
    }

    /// The same answer from a full scan; tests compare the two.
    internal (EntertainmentTitle? Title, double Value) ClosestPositiveByScan(EntertainmentTitle title)
    {
        EntertainmentTitle? best = null;
        var value = 0.0;
        foreach (var id in _positive)
        {
            if (id == title.Id) continue;
            var similarity = Similarity(_byId[id], title);
            if (similarity > value) (best, value) = (_byId[id], similarity);
        }
        return (best, value);
    }

    // ---------- Score and match ----------

    public double PersonalScore(EntertainmentTitle title) => PersonalScore(title, default);

    private double PersonalScore(EntertainmentTitle title, CancellationToken cancellationToken)
    {
        if (_scores.TryGetValue(title.Id, out var cached)) return cached;
        var recency = Math.Clamp(1 - (_now - title.LatestDiscovered).TotalSeconds / 86400 / 180, 0, 1);
        var score = 0.40 * ((Taste(title) + 1) / 2);
        score += 0.30 * ClosestPositive(title, cancellationToken).Value;
        score += 0.20 * (WeightedRating(title) / 10);
        score += 0.10 * recency;
        if (_jitterSeed is { } seed) score += 0.05 * ((double)(Jitter(title.Id, seed) % 1000) / 1000);
        return _scores[title.Id] = score;
    }

    /// 50 to 99, shown as "95% match".
    public int Match(EntertainmentTitle title) =>
        (int)Math.Floor(50 + 49 * Math.Clamp((PersonalScore(title) - 0.25) / 0.5, 0, 1) + 0.5);

    /// Computes the scores that are not cached yet. Meant for a worker thread.
    public void Score(IEnumerable<EntertainmentTitle> titles, CancellationToken cancellationToken = default)
    {
        foreach (var title in titles)
        {
            cancellationToken.ThrowIfCancellationRequested();
            PersonalScore(title, cancellationToken);
        }
    }

    public bool IsScored(IEnumerable<EntertainmentTitle> titles) => titles.All(t => _scores.ContainsKey(t.Id));

    /// The match % when the title is already scored, else null. Never computes.
    public int? CachedMatch(EntertainmentTitle title) => _scores.ContainsKey(title.Id) ? Match(title) : null;

    /// The card reason when the title is already scored, else null.
    public string? CachedReason(EntertainmentTitle title) => _scores.ContainsKey(title.Id) ? Reason(title) : null;

    /// Stable FNV-1a hash so ordering is reproducible for a given seed.
    public static ulong Jitter(string id, ulong seed)
    {
        var hash = 0xcbf29ce484222325UL ^ seed;
        foreach (var value in System.Text.Encoding.UTF8.GetBytes(id))
        {
            hash ^= value;
            hash = unchecked(hash * 0x00000100000001b3UL);
        }
        return hash;
    }

    /// The jitter seed for a local evening: days since 1970-01-01.
    public static ulong EpochDay(DateTimeOffset local)
    {
        // An evening ends at 05:00 by the wall clock, as on Android.
        var day = DateOnly.FromDateTime(local.DateTime).DayNumber - (local.Hour < 5 ? 1 : 0);
        return (ulong)Math.Max(0, day - new DateOnly(1970, 1, 1).DayNumber);
    }

    // ---------- Rows ----------

    /// Appends the standard tie-break: weighted rating, title, ID.
    private static IOrderedEnumerable<T> TieBreak<T>(IOrderedEnumerable<T> ordered, Func<T, EntertainmentTitle> title) => ordered
        .ThenByDescending(x => WeightedRating(title(x))).ThenBy(x => TitleKey(title(x)), StringComparer.Ordinal)
        .ThenBy(x => title(x).Id, StringComparer.Ordinal);

    private IEnumerable<EntertainmentTitle> ByScore(IEnumerable<EntertainmentTitle> titles) =>
        TieBreak(titles.OrderByDescending(PersonalScore), t => t);

    private IEnumerable<EntertainmentTitle> BySimilarity(EntertainmentTitle reference, IEnumerable<EntertainmentTitle> titles, double minimum) =>
        TieBreak(titles.Where(t => t.Id != reference.Id)
                .Select(t => (Title: t, Value: Similarity(reference, t))).Where(p => p.Value >= minimum).ToList()
                .OrderByDescending(p => p.Value), p => p.Title)
            .Select(p => p.Title);

    /// Up to three watched or loved titles, most recently played first.
    public IReadOnlyList<string> Seeds() => _byId.Keys
        .Where(id => Thumb(id) != MyraThumb.Down && (_watched.Contains(id) || Thumb(id) == MyraThumb.Love))
        .OrderByDescending(id => _latest.TryGetValue(id, out var latest) ? latest.Updated : DateTimeOffset.MinValue)
        .ThenBy(id => id, StringComparer.Ordinal)
        .Take(3).ToList();

    /// Top Picks, up to three "Because you watched" rows, up to five genre rows and Short on Time.
    /// No title appears twice. pool limits the candidates (for example to the Home filters); the taste
    /// profile always uses the whole library.
    public IReadOnlyList<DiscoveryRow> Rows(
        int rowLength = RowLength, int minimumItems = MinimumRowItems, IReadOnlyList<EntertainmentTitle>? pool = null,
        CancellationToken cancellationToken = default)
    {
        var available = (pool ?? _library).Where(t => !IsExcluded(t.Id)).ToList();
        // Scoring is the slow part on a large library, so it can be cancelled title by title.
        foreach (var title in available) PersonalScore(title, cancellationToken);
        var used = new HashSet<string>(StringComparer.Ordinal);
        var rows = new List<DiscoveryRow>();

        bool Emit(string id, string name, IEnumerable<EntertainmentTitle> ordered)
        {
            cancellationToken.ThrowIfCancellationRequested();
            var picked = ordered.Where(t => !used.Contains(t.Id)).Take(rowLength).ToList();
            if (picked.Count < minimumItems) return false;
            used.UnionWith(picked.Select(t => t.Id));
            rows.Add(new DiscoveryRow(id, name, picked.Select(t => new DiscoveryItem(t, Match(t), Reason(t))).ToList()));
            return true;
        }

        Emit("topPicks", "Top Picks for You", ByScore(available));
        foreach (var id in Seeds())
        {
            var seed = _byId[id];
            var verb = Thumb(id) == MyraThumb.Love ? "loved" : "watched";
            Emit("because:" + id, $"Because you {verb} {seed.DisplayName}", BySimilarity(seed, available, 0.20));
        }
        var shown = 0;
        foreach (var (genre, _) in _genreAffinity.Where(p => p.Value > 0)
                     .OrderByDescending(p => p.Value).ThenBy(p => p.Key, StringComparer.Ordinal))
        {
            if (shown == MaximumGenreRows) break;
            var candidates = ByScore(available.Where(t => FeaturesFor(t).GenreSet.Contains(genre)));
            if (Emit("genre:" + genre, GenreName(genre) + " for You", candidates)) shown++;
        }
        Emit("shortOnTime", "Short on Time", ByScore(available.Where(t => EffectiveRuntime(t) <= ShortOnTimeMinutes)));
        return rows;
    }

    /// The TMDB spelling first found in library order.
    private string GenreName(string key) => _library
        .SelectMany(t => t.Metadata?.Genres ?? []).FirstOrDefault(g => GenreKey(g) == key)?.Trim() ?? key;

    /// The detail page list: similar library titles, watched ones included.
    public IReadOnlyList<EntertainmentTitle> MoreLikeThis(string titleId, int limit = RowLength)
    {
        if (!_byId.TryGetValue(titleId, out var title)) return [];
        var candidates = _library.Where(t => Thumb(t.Id) != MyraThumb.Down && !_dismissed.Contains(t.Id));
        return BySimilarity(title, candidates, 0.10).Take(limit).ToList();
    }

    /// One line for a card.
    public string Reason(EntertainmentTitle title) =>
        _reasons.TryGetValue(title.Id, out var reason) ? reason : _reasons[title.Id] = BuildReason(title);

    private string BuildReason(EntertainmentTitle title)
    {
        var (closest, value) = ClosestPositive(title);
        if (closest is not null && value >= 0.30)
            return $"Because you {(Thumb(closest.Id) is MyraThumb.Up or MyraThumb.Love ? "liked" : "watched")} {closest.DisplayName}";
        var genre = FeaturesFor(title).Genres
            .OrderByDescending(g => _genreAffinity.GetValueOrDefault(g)).ThenBy(g => g, StringComparer.Ordinal).FirstOrDefault();
        if (genre is not null && _genreAffinity.GetValueOrDefault(genre) >= 0.5) return "You often watch " + genre;
        if (title.Metadata is { } m && WeightedRating(title) >= 7.5)
            return "Rated " + (Math.Floor(m.Rating * 10 + 0.5) / 10).ToString("F1", CultureInfo.InvariantCulture) + " on TMDB";
        return _now - title.LatestDiscovered < TimeSpan.FromDays(14) ? "New in your library" : "Unwatched in your library";
    }
}
