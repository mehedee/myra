using System.Globalization;

namespace Myra.Core;

/// Deterministic, on-device ranking for Tonight's pick and the mood shelves. Port of the macOS
/// MyraRecommender: no network and no AI request. The clock (context.Date) and the novelty seed
/// (context.Seed) are inputs, so the same inputs always give the same order.
///
/// Hard constraints are never traded for score: watched, disliked and dismissed titles, a different
/// kind, language or avoided genre, and an explicit time budget. A title without a known runtime is
/// eligible only when the budget is estimated.
public static class MyraRecommender
{
    public static List<MyraRecommendation> Recommend(
        IReadOnlyList<EntertainmentTitle> titles, EntertainmentPersonalData personal, MyraViewingContext context, int limit = 8)
    {
        var taste = TasteProfile(titles, personal, context);
        var budget = context.EffectiveMinutes;
        var avoidGenres = context.AvoidGenres.Select(g => g.ToLowerInvariant()).ToHashSet();
        var avoided = new HashSet<string>(avoidGenres);
        if (context.Mood is { } moodValue) avoided.UnionWith(moodValue.AvoidedGenres().Select(g => g.ToLowerInvariant()));
        var recentCutoff = context.Date.AddDays(-3);
        var newCutoff = context.Date.AddDays(-14);
        var likedGenres = LikedGenres(titles, context.Liked);
        var results = new List<MyraRecommendation>();

        foreach (var title in titles)
        {
            if (personal.Watched.Contains(title.Id) || context.Disliked.Contains(title.Id) || context.Dismissed.Contains(title.Id)) continue;
            if (context.Kind is { } kind && title.Kind != kind) continue;
            if (context.Languages.Count > 0 && !context.Languages.Contains(title.Metadata?.Language ?? "")) continue;
            var genres = title.Metadata is { } metadata
                ? metadata.Genres.Select(g => g.ToLowerInvariant()).ToHashSet()
                : [];
            if (avoidGenres.Count > 0 && genres.Overlaps(avoidGenres)) continue;
            var runtime = AiContext.Runtime(title);
            if (budget is { } limitMinutes)
            {
                if (limitMinutes.Explicit)
                {
                    if (runtime is not { } known || known > limitMinutes.Minutes) continue;
                }
                else if (runtime is { } known && known > limitMinutes.Minutes)
                {
                    continue;
                }
            }

            var reasons = new List<string>();
            var mood = MoodScore(title, genres, context);
            if (mood >= 0.3 && context.Mood is { } selectedMood) reasons.Add("Fits " + selectedMood.Title().ToLowerInvariant());
            var tasteScore = 0.0;
            string? tasteGenre = null;
            foreach (var genre in genres.Order(StringComparer.Ordinal))
            {
                var value = taste.GetValueOrDefault(genre);
                if (tasteGenre is null || value > tasteScore)
                {
                    tasteScore = value;
                    tasteGenre = genre;
                }
            }
            if (tasteScore > 0.5 && tasteGenre is not null) reasons.Add("You often watch " + tasteGenre);
            var timeFit = 0.5;
            if (runtime is { } minutes)
            {
                if (budget is { } fit)
                {
                    timeFit = 1 - (double)(fit.Minutes - minutes) / Math.Max(fit.Minutes, 1) * 0.6;
                    reasons.Add($"{MyraRecommender.Duration(minutes)} · fits your time");
                }
                else
                {
                    timeFit = 0.7;
                }
            }
            var dayFit = DayPartScore(genres, runtime, context.DayPart);
            var rating = Math.Min(Math.Max((title.Metadata?.Rating ?? 5) / 10, 0), 1);
            if (rating >= 0.8) reasons.Add("Rated " + (rating * 10).ToString("F1", CultureInfo.InvariantCulture));
            var novelty = (double)(Jitter(title.Id, context.Seed) % 1000) / 1000;

            var score = 0.35 * mood + 0.2 * tasteScore + 0.15 * timeFit + 0.1 * dayFit + 0.1 * rating + 0.1 * novelty;
            if (genres.Overlaps(avoided)) score -= 0.5;
            if (LastPlayed(title) is { } played && played > recentCutoff && title.ResumeVersion is null) score -= 0.2;
            if (genres.Overlaps(likedGenres)) score += 0.05;
            if (title.ResumeVersion is not null) reasons.Insert(0, "Continue where you left off");
            if (reasons.Count == 0)
            {
                reasons.Add(title.LatestDiscovered > newCutoff ? "New in your library" : "Unwatched in your library");
                if (rating > 0.6) reasons.Add("Rated " + (rating * 10).ToString("F1", CultureInfo.InvariantCulture));
            }
            results.Add(new MyraRecommendation(title, score, reasons.Take(3).ToList()));
        }
        return results
            .OrderByDescending(r => r.Score).ThenBy(r => r.Id, StringComparer.Ordinal)
            .Take(limit).ToList();
    }

    /// A short line for the Home banner, e.g. "Friday evening · about 2h 40m free".
    public static string Headline(MyraViewingContext context)
    {
        var day = context.LocalDate.ToString("dddd", CultureInfo.CurrentCulture);
        return context.EffectiveMinutes is { } budget
            ? $"{day} {context.DayPart.Title()} · about {Duration(budget.Minutes)} free"
            : $"{day} {context.DayPart.Title()}";
    }

    /// "45m" below an hour, "1h 35m" from an hour (the minutes are not zero padded).
    public static string Duration(int minutes) => MyraFormat.Duration(minutes);

    /// Normalised genre affinity (0...1) from watched titles, playback history and likes.
    public static Dictionary<string, double> TasteProfile(
        IReadOnlyList<EntertainmentTitle> titles, EntertainmentPersonalData personal, MyraViewingContext context)
    {
        var counts = new Dictionary<string, double>();
        foreach (var title in titles)
        {
            var weight = 0.0;
            if (personal.Watched.Contains(title.Id)) weight += 1;
            if (title.Versions.Any(v => v.LastPlayed is not null)) weight += 0.5;
            if (context.Liked.Contains(title.Id)) weight += 2;
            if (context.Disliked.Contains(title.Id)) weight -= 1;
            if (weight == 0 || title.Metadata is null) continue;
            foreach (var genre in title.Metadata.Genres)
            {
                var key = genre.ToLowerInvariant();
                counts[key] = counts.GetValueOrDefault(key) + weight;
            }
        }
        var maximum = counts.Count == 0 ? 0 : counts.Values.Max();
        if (maximum <= 0) return [];
        return counts.ToDictionary(pair => pair.Key, pair => Math.Max(pair.Value, 0) / maximum);
    }

    private static DateTimeOffset? LastPlayed(EntertainmentTitle title)
    {
        DateTimeOffset? latest = null;
        foreach (var version in title.Versions)
            if (version.LastPlayed is { } played && (latest is null || played > latest)) latest = played;
        return latest;
    }

    /// Lower-cased genres of the liked titles, computed once so the per-title check stays O(genres).
    private static HashSet<string> LikedGenres(IReadOnlyList<EntertainmentTitle> titles, IReadOnlySet<string> liked)
    {
        var result = new HashSet<string>();
        if (liked.Count == 0) return result;
        foreach (var title in titles)
            if (liked.Contains(title.Id) && title.Metadata is { } metadata)
                foreach (var genre in metadata.Genres) result.Add(genre.ToLowerInvariant());
        return result;
    }

    private static double MoodScore(EntertainmentTitle title, HashSet<string> genres, MyraViewingContext context)
    {
        if (context.Mood is not { } mood) return 0.5;
        if (mood == MyraMood.Short) return 0.7;
        var preferred = mood.PreferredGenres();
        var genreMatch = preferred.Count == 0 ? 0 : Math.Min((double)genres.Count(preferred.Contains), 2) / 2;
        var tagMatch = 0.0;
        if (context.MoodTags.TryGetValue(title.Id, out var tags))
        {
            var raw = mood.RawValue().ToLowerInvariant();
            var name = mood.Title().ToLowerInvariant();
            if (tags.Any(tag => tag == raw || tag == name)) tagMatch = 1;
        }
        var overview = (title.Metadata?.Overview ?? "").ToLowerInvariant();
        var keywordMatch = mood.Keywords().Any(k => overview.Contains(k, StringComparison.Ordinal)) ? 1.0 : 0;
        return Math.Min(0.6 * genreMatch + 0.3 * tagMatch + 0.2 * keywordMatch, 1);
    }

    private static readonly HashSet<string> HeavyGenres = ["horror", "war", "drama", "thriller"];
    private static readonly HashSet<string> LightGenres = ["comedy", "animation", "family", "documentary"];

    private static double DayPartScore(HashSet<string> genres, int? runtime, MyraDayPart part)
    {
        switch (part)
        {
            case MyraDayPart.Morning:
            case MyraDayPart.Afternoon:
                return !genres.Overlaps(LightGenres) ? (!genres.Overlaps(HeavyGenres) ? 0.5 : 0.3) : 0.9;
            case MyraDayPart.Evening:
                return 0.7;
            default:
                var score = !genres.Overlaps(HeavyGenres) ? 0.6 : 0.8;
                if (runtime > 130) score -= 0.3;
                return score;
        }
    }

    /// Stable FNV-1a hash so ordering is reproducible for a given seed.
    private static ulong Jitter(string id, ulong seed)
    {
        var hash = 0xcbf29ce484222325UL ^ seed;
        foreach (var value in System.Text.Encoding.UTF8.GetBytes(id))
        {
            hash ^= value;
            hash = unchecked(hash * 0x00000100000001b3UL);
        }
        return hash;
    }
}
