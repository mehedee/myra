using System.Globalization;

namespace Myra.Core;

/// The period the Insights page summarises.
public enum InsightsPeriod
{
    ThisYear,
    LastYear,
    AllTime,
}

/// One playback fact: a version's last recorded play and how far it got.
/// PlayedAt is null for a title marked watched with no playback record.
public sealed record InsightsSample(
    string TitleId, string TitleName, EntertainmentKind Kind, IReadOnlyList<string> Genres, DateTimeOffset? PlayedAt, double Seconds);

public sealed record InsightsTitleTotal(string Id, string Name, EntertainmentKind Kind, double Hours);

/// Share is this genre's part of the hours that have genre data, from 0 to 1.
public sealed record InsightsGenre(string Name, double Share);

/// What the Insights page shows for one period. Built only from the profile's watch history and the
/// stored metadata; nothing is fetched.
public sealed record InsightsSummary
{
    public InsightsPeriod Period { get; init; }
    /// "2026" for a year period, "All time" otherwise.
    public string PeriodLabel { get; init; } = "";
    public double HoursWatched { get; init; }
    /// Titles marked watched that have playback inside the period.
    public int TitlesFinished { get; init; }
    /// Consecutive days with playback, ending today or yesterday. Not affected by the period.
    public int CurrentStreakDays { get; init; }
    public InsightsGenre? TopGenre { get; init; }
    public IReadOnlyList<InsightsTitleTotal> MostWatched { get; init; } = [];
    /// Hours per calendar month, January first, for a year period. Empty for all time.
    public IReadOnlyList<double> HoursByMonth { get; init; } = [];
    public bool HasHistory { get; init; }

    public static string PeriodTitle(InsightsPeriod period) => period switch
    {
        InsightsPeriod.ThisYear => "This year",
        InsightsPeriod.LastYear => "Last year",
        _ => "All time",
    };

    /// The calendar year a year period covers. Null for all time.
    public static int? Year(InsightsPeriod period, DateTimeOffset now, TimeZoneInfo zone)
    {
        var current = TimeZoneInfo.ConvertTime(now, zone).Year;
        return period switch { InsightsPeriod.ThisYear => current, InsightsPeriod.LastYear => current - 1, _ => null };
    }

    /// Pure: the same samples, date and time zone always give the same result.
    public static InsightsSummary Make(
        IReadOnlyList<InsightsSample> samples, IReadOnlySet<string> watched, InsightsPeriod period, DateTimeOffset now, TimeZoneInfo zone)
    {
        var year = Year(period, now, zone);
        DateTimeOffset Local(DateTimeOffset value) => TimeZoneInfo.ConvertTime(value, zone);
        var inPeriod = year is null
            ? samples
            : samples.Where(s => s.PlayedAt is { } played && Local(played).Year == year).ToList();

        var mostWatched = inPeriod.Where(s => s.Seconds > 0)
            .GroupBy(s => s.TitleId, StringComparer.Ordinal)
            .Select(g => new InsightsTitleTotal(g.Key, g.First().TitleName, g.First().Kind, g.Sum(s => s.Seconds) / 3600))
            .OrderByDescending(t => t.Hours)
            .ThenBy(t => t.Name, NaturalStringComparer.Instance)
            .ThenBy(t => t.Id, StringComparer.Ordinal)
            .Take(5)
            .ToList();

        // Each title counts toward its first genre only, so the shares add up to 100 percent.
        var genres = inPeriod.Where(s => s.Seconds > 0 && s.Genres.Count > 0)
            .GroupBy(s => s.Genres[0], StringComparer.Ordinal)
            .Select(g => (Name: g.Key, Seconds: g.Sum(s => s.Seconds)))
            .ToList();
        var total = genres.Sum(g => g.Seconds);
        var topGenre = genres.Count == 0
            ? null
            : genres.OrderByDescending(g => g.Seconds).ThenBy(g => g.Name, StringComparer.Ordinal)
                .Select(g => new InsightsGenre(g.Name, g.Seconds / total)).First();

        double[] months = [];
        if (year is not null)
        {
            months = new double[12];
            foreach (var sample in inPeriod)
                if (sample.PlayedAt is { } played) months[Local(played).Month - 1] += sample.Seconds / 3600;
        }

        var playDays = samples.Where(s => s.PlayedAt is not null)
            .Select(s => DateOnly.FromDateTime(Local(s.PlayedAt!.Value).DateTime)).ToHashSet();
        return new InsightsSummary
        {
            Period = period,
            PeriodLabel = year?.ToString(CultureInfo.InvariantCulture) ?? "All time",
            HoursWatched = inPeriod.Sum(s => s.Seconds) / 3600,
            TitlesFinished = inPeriod.Select(s => s.TitleId).Distinct().Count(watched.Contains),
            CurrentStreakDays = CurrentStreak(playDays, DateOnly.FromDateTime(Local(now).DateTime)),
            TopGenre = topGenre,
            MostWatched = mostWatched,
            HoursByMonth = months,
            HasHistory = samples.Count > 0,
        };
    }

    /// Counts back from today, or from yesterday when today has no playback yet, one day at a time.
    public static int CurrentStreak(IReadOnlySet<DateOnly> playDays, DateOnly today)
    {
        var day = playDays.Contains(today) ? today : today.AddDays(-1);
        var count = 0;
        while (playDays.Contains(day))
        {
            count++;
            day = day.AddDays(-1);
        }
        return count;
    }

    /// The plain-text summary for the clipboard. Contains no links and nothing is sent anywhere.
    public string ShareText()
    {
        var lines = new List<string> { $"Myra Insights, {PeriodLabel}" };
        if (!HasHistory)
        {
            lines.Add("No watch history yet.");
            return string.Join('\n', lines);
        }
        static string One(double value) => value.ToString("0.0", CultureInfo.InvariantCulture);
        lines.Add($"Hours watched: {One(HoursWatched)}");
        lines.Add($"Titles finished: {TitlesFinished}");
        lines.Add($"Current watch streak: {CurrentStreakDays} {(CurrentStreakDays == 1 ? "day" : "days")}");
        lines.Add(TopGenre is { } genre
            ? $"Top genre: {genre.Name} ({(int)Math.Round(genre.Share * 100, MidpointRounding.AwayFromZero)}%)"
            : "Top genre: no genre data yet");
        if (MostWatched.Count > 0)
        {
            lines.Add("");
            lines.Add("Most watched:");
            lines.AddRange(MostWatched.Select((t, i) => $"{i + 1}. {t.Name}, {One(t.Hours)} h"));
        }
        lines.Add("");
        lines.Add("Computed on this computer from watch history. Nothing was uploaded.");
        return string.Join('\n', lines);
    }
}

public static class InsightsHistory
{
    /// Each version with a recorded play gives one sample at its last play, with the position it reached.
    /// A title marked watched that has no playback record gives one undated sample, using the movie
    /// runtime when metadata has it.
    public static List<InsightsSample> Samples(IReadOnlyList<EntertainmentTitle> catalogue, IReadOnlySet<string> watched)
    {
        var samples = new List<InsightsSample>();
        var played = new HashSet<string>(StringComparer.Ordinal);
        foreach (var title in catalogue)
        {
            var genres = title.Metadata?.Genres ?? [];
            foreach (var version in title.Versions)
            {
                if (version.LastPlayed is not { } at) continue;
                var reached = version.Duration > 0 ? Math.Min(version.ProgressSeconds, version.Duration) : version.ProgressSeconds;
                samples.Add(new InsightsSample(title.Id, title.DisplayName, title.Kind, genres, at, Math.Max(0, reached)));
                played.Add(title.Id);
            }
        }
        foreach (var title in catalogue)
        {
            if (!watched.Contains(title.Id) || played.Contains(title.Id)) continue;
            var minutes = title.Kind == EntertainmentKind.Movie ? title.Metadata?.RuntimeMinutes ?? 0 : 0;
            samples.Add(new InsightsSample(
                title.Id, title.DisplayName, title.Kind, title.Metadata?.Genres ?? [], null, Math.Max(0, minutes) * 60d));
        }
        return samples;
    }
}
