using System.Globalization;

namespace Myra.Core;

/// Deterministic, on-device ranking for Tonight's pick and the mood shelves. Port of the macOS
/// MyraRecommender with Discovery v2 inputs: no network and no AI request. The clock (context.Date) and
/// the novelty seed (context.Seed) are inputs, so the same inputs always give the same order.
///
/// Hard constraints are never traded for score: watched, disliked and dismissed titles, a different
/// kind, language or avoided genre, and a time budget. A title without a known runtime is judged by
/// DiscoveryEngine.EffectiveRuntime.
public static class MyraRecommender
{
    /// library is the whole catalogue for the taste profile; it defaults to titles.
    public static List<MyraRecommendation> Recommend(
        IReadOnlyList<EntertainmentTitle> titles, EntertainmentPersonalData personal, MyraViewingContext context, int limit = 8,
        IReadOnlyList<EntertainmentTitle>? library = null)
    {
        var engine = new DiscoveryEngine(library ?? titles, personal, context.Date,
            extraLiked: context.Liked, extraDisliked: context.Disliked, extraDismissed: context.Dismissed);
        var budget = context.EffectiveMinutes;
        var avoidGenres = context.AvoidGenres.Select(g => g.ToLowerInvariant()).ToHashSet();
        var avoided = new HashSet<string>(avoidGenres);
        if (context.Mood is { } moodValue) avoided.UnionWith(moodValue.AvoidedGenres().Select(g => g.ToLowerInvariant()));
        var recentCutoff = context.Date.AddDays(-3);
        var newCutoff = context.Date.AddDays(-14);
        var results = new List<MyraRecommendation>();

        foreach (var title in titles)
        {
            if (engine.IsExcluded(title.Id)) continue;
            if (context.Kind is { } kind && title.Kind != kind) continue;
            if (context.Languages.Count > 0 && !context.Languages.Contains(title.Metadata?.Language ?? "")) continue;
            var genres = title.Metadata is { } metadata
                ? metadata.Genres.Select(g => g.Trim().ToLowerInvariant()).ToHashSet()
                : [];
            if (avoidGenres.Count > 0 && genres.Overlaps(avoidGenres)) continue;
            var runtime = DiscoveryEngine.EffectiveRuntime(title);
            var knownRuntime = title.Metadata?.RuntimeMinutes is > 0;
            if (budget is { } limitMinutes && runtime > limitMinutes.Minutes) continue;

            var reasons = new List<string>();
            var mood = MoodScore(title, genres, context);
            if (mood >= 0.3 && context.Mood is { } selectedMood) reasons.Add("Fits " + selectedMood.Title().ToLowerInvariant());
            var tasteScore = Math.Clamp(engine.Taste(title), 0, 1);
            var tasteGenre = genres.OrderByDescending(engine.GenreAffinity).ThenBy(g => g, StringComparer.Ordinal).FirstOrDefault();
            if (tasteGenre is not null && engine.GenreAffinity(tasteGenre) > 0.5) reasons.Add("You often watch " + tasteGenre);
            var timeFit = 0.7;
            if (budget is { } fit)
            {
                timeFit = 1 - (double)(fit.Minutes - runtime) / Math.Max(fit.Minutes, 1) * 0.6;
                if (knownRuntime) reasons.Add($"{Duration(runtime)} · fits your time");
            }
            var dayFit = DayPartScore(genres, runtime, context.DayPart);
            var rating = Math.Min(Math.Max((title.Metadata?.Rating ?? 5) / 10, 0), 1);
            if (rating >= 0.8) reasons.Add("Rated " + (rating * 10).ToString("F1", CultureInfo.InvariantCulture));
            var novelty = context.Jitter ? (double)(DiscoveryEngine.Jitter(title.Id, context.Seed) % 1000) / 1000 : 0;

            var score = 0.35 * mood + 0.20 * tasteScore + 0.15 * timeFit + 0.1 * dayFit + 0.1 * rating + 0.1 * novelty;
            if (genres.Overlaps(avoided)) score -= 0.5;
            var resumable = engine.IsResumable(title.Id);
            if (engine.WasPlayedSince(title.Id, recentCutoff) && !resumable) score -= 0.2;
            if (resumable && title.ResumeVersion is not null) reasons.Insert(0, "Continue where you left off");
            if (reasons.Count == 0)
            {
                reasons.Add(title.LatestDiscovered > newCutoff ? "New in your library" : "Unwatched in your library");
                if (rating > 0.6) reasons.Add("Rated " + (rating * 10).ToString("F1", CultureInfo.InvariantCulture));
            }
            results.Add(new MyraRecommendation(title, score, reasons.Take(3).ToList()));
        }
        return results
            .OrderByDescending(r => r.Score)
            .ThenByDescending(r => DiscoveryEngine.WeightedRating(r.Title))
            .ThenBy(r => DiscoveryEngine.TitleKey(r.Title), StringComparer.Ordinal)
            .ThenBy(r => r.Id, StringComparer.Ordinal)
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
        var names = title.Metadata?.Keywords.Select(k => k.Name.ToLowerInvariant()).ToHashSet() ?? [];
        var keywordMatch = mood.Keywords().Any(k => overview.Contains(k, StringComparison.Ordinal) || names.Contains(k)) ? 1.0 : 0;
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
}
