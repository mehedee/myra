namespace Myra.Core.Tests;

/// Insights aggregation over fixed watch-history fixtures (ported from InsightsTests.swift). The clock and
/// time zone are fixed, so the expected numbers do not depend on the day the tests run.
public class InsightsTests
{
    private static DateTimeOffset Date(int year, int month, int day) => new(year, month, day, 12, 0, 0, TimeSpan.Zero);

    private static readonly DateTimeOffset Now = Date(2026, 10, 30);
    private static readonly HashSet<string> Watched = ["series|harbour|2024", "movie|marked|2024"];

    private static EntertainmentVersion Version(string file, DateTimeOffset? played, double progress = 0, double duration = 0) =>
        QualityFixture.Version(file) with { LastPlayed = played, ProgressSeconds = progress, Duration = duration };

    private static EntertainmentTitle Title(
        string id, string name, EntertainmentKind kind = EntertainmentKind.Movie, string? genre = null, int? runtime = null,
        params EntertainmentVersion[] versions) =>
        new(id, name, "2024", kind, versions)
        {
            Metadata = genre is null && runtime is null ? null : new EntertainmentMetadata
            {
                ProviderId = 1, Title = name, Genres = genre is null ? [] : [genre], Language = "en", RuntimeMinutes = runtime,
            },
        };

    private static List<InsightsSample> Samples() => InsightsHistory.Samples(
    [
        Title("series|harbour|2024", "Harbour Watch", EntertainmentKind.Series, "Drama", versions:
        [
            Version("harbour-e1.mkv", Date(2026, 10, 30), 2400, 3000), Version("harbour-e2.mkv", Date(2026, 10, 29), 3000, 2800),
        ]),
        Title("movie|sintel|2024", "Sintel", genre: "Animation", versions: Version("sintel.mkv", Date(2026, 3, 14), 900)),
        Title("movie|opened|2024", "Opened Only", genre: "Comedy", versions: Version("opened.mkv", Date(2026, 10, 5))),
        Title("movie|oldfilm|2024", "Old Film", genre: "Anime", versions: Version("oldfilm.mkv", Date(2025, 6, 1), 6000, 6000)),
        Title("movie|marked|2024", "Marked Movie", runtime: 100),
    ], Watched);

    private static InsightsSummary Summary(InsightsPeriod period) =>
        InsightsSummary.Make(Samples(), Watched, period, Now, TimeZoneInfo.Utc);

    [Fact]
    public void SamplesCapProgressAtDurationAndAddUndatedWatchedTitles()
    {
        var samples = Samples();
        Assert.Equal(2800, samples.Single(s => s.TitleName == "Harbour Watch" && s.PlayedAt == Date(2026, 10, 29)).Seconds);
        var undated = Assert.Single(samples, s => s.PlayedAt is null);
        Assert.Equal("Marked Movie", undated.TitleName);
        Assert.Equal(6000, undated.Seconds);
    }

    [Fact]
    public void ThisYearTotalsUseOnlyPlaybackInsideThePeriod()
    {
        var summary = Summary(InsightsPeriod.ThisYear);
        Assert.Equal("2026", summary.PeriodLabel);
        Assert.Equal(6100.0 / 3600, summary.HoursWatched, 4);
        Assert.Equal(1, summary.TitlesFinished);
        Assert.Equal(["Harbour Watch", "Sintel"], summary.MostWatched.Select(t => t.Name));
        Assert.Equal(5200.0 / 3600, summary.MostWatched[0].Hours, 4);
        Assert.Equal(12, summary.HoursByMonth.Count);
        Assert.Equal(5200.0 / 3600, summary.HoursByMonth[9], 4);
        Assert.Equal(900.0 / 3600, summary.HoursByMonth[2], 4);
        Assert.Equal("Drama", summary.TopGenre!.Name);
        Assert.Equal(5200.0 / 6100, summary.TopGenre.Share, 4);
    }

    [Fact]
    public void LastYearAndAllTimeCoverDifferentHistory()
    {
        var last = Summary(InsightsPeriod.LastYear);
        Assert.Equal("2025", last.PeriodLabel);
        Assert.Equal(6000.0 / 3600, last.HoursWatched, 4);
        Assert.Equal(0, last.TitlesFinished);
        Assert.Equal("Anime", last.TopGenre!.Name);
        Assert.Equal(6000.0 / 3600, last.HoursByMonth[5], 4);

        var all = Summary(InsightsPeriod.AllTime);
        Assert.Equal("All time", all.PeriodLabel);
        Assert.Equal(18100.0 / 3600, all.HoursWatched, 4);
        Assert.Equal(2, all.TitlesFinished);
        Assert.Empty(all.HoursByMonth);
        Assert.Equal("Anime", all.TopGenre!.Name);
    }

    [Fact]
    public void CurrentStreakCountsBackFromTodayOrYesterday()
    {
        var today = new DateOnly(2026, 10, 30);
        Assert.Equal(2, InsightsSummary.CurrentStreak(new HashSet<DateOnly> { today, today.AddDays(-1), today.AddDays(-3) }, today));
        Assert.Equal(2, InsightsSummary.CurrentStreak(new HashSet<DateOnly> { today.AddDays(-1), today.AddDays(-2) }, today));
        Assert.Equal(0, InsightsSummary.CurrentStreak(new HashSet<DateOnly> { today.AddDays(-3) }, today));
        Assert.Equal(2, Summary(InsightsPeriod.ThisYear).CurrentStreakDays);
        Assert.Equal(2, Summary(InsightsPeriod.LastYear).CurrentStreakDays);
    }

    [Fact]
    public void EmptyHistoryHasNoGenre()
    {
        var summary = InsightsSummary.Make([], new HashSet<string>(), InsightsPeriod.AllTime, Now, TimeZoneInfo.Utc);
        Assert.False(summary.HasHistory);
        Assert.Equal(0, summary.HoursWatched);
        Assert.Null(summary.TopGenre);
        Assert.Empty(summary.MostWatched);
        Assert.Equal("Myra Insights, All time\nNo watch history yet.", summary.ShareText());
    }

    [Fact]
    public void ShareTextIsPlainTextWithNoLinks()
    {
        var text = Summary(InsightsPeriod.ThisYear).ShareText();
        Assert.StartsWith("Myra Insights, 2026\n", text);
        Assert.Contains("Hours watched: 1.7", text);
        Assert.Contains("Titles finished: 1", text);
        Assert.Contains("Current watch streak: 2 days", text);
        Assert.Contains("Top genre: Drama (85%)", text);
        Assert.Contains("1. Harbour Watch, 1.4 h", text);
        Assert.DoesNotContain("http", text);
        Assert.Contains("Nothing was uploaded.", text);
    }

    [Fact]
    public void PeriodYearsFollowTheClock()
    {
        Assert.Equal(2026, InsightsSummary.Year(InsightsPeriod.ThisYear, Now, TimeZoneInfo.Utc));
        Assert.Equal(2025, InsightsSummary.Year(InsightsPeriod.LastYear, Now, TimeZoneInfo.Utc));
        Assert.Null(InsightsSummary.Year(InsightsPeriod.AllTime, Now, TimeZoneInfo.Utc));
    }
}
