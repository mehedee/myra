using System.Text.Json;
using static Myra.Core.Tests.RecommenderFixtures;

namespace Myra.Core.Tests;

/// The Tonight line, Pick for Me, Home sections and tray words (ported from TonightAndPickTests,
/// PagesHomeTests and SystemIntegrationTests).
public class EveningTests
{
    private static readonly DateTimeOffset Now = new(2026, 10, 5, 19, 9, 0, TimeSpan.Zero);

    private static EntertainmentTitle Film(string name, int? minutes, (double Seconds, double Duration)? resume = null)
    {
        var title = Title(name, runtime: minutes);
        if (resume is not { } progress) return title;
        var version = title.Versions[0] with { ProgressSeconds = progress.Seconds, Duration = progress.Duration, LastPlayed = Now };
        return title with { Versions = [version] };
    }

    private static List<MyraRecommendation> Ranked(params EntertainmentTitle[] titles) =>
        titles.Select(t => new MyraRecommendation(t, 1, [])).ToList();

    [Fact]
    public void ResumeComesFirstAndUsesOnlyWhatIsLeft()
    {
        var resume = Film("Resume", 120, (3600, 7200));
        var plan = TonightPlanner.Plan(resume, Ranked(resume, Film("A", 90), Film("B", 100)), Now, null);
        Assert.Equal(["Resume", "A"], plan.Blocks.Select(b => b.Id));
        Assert.Equal([60, 90], plan.Blocks.Select(b => b.Minutes));
        Assert.True(plan.Blocks[0].IsResume);
        Assert.Equal(Now.AddMinutes(150), plan.Ends);
    }

    [Fact]
    public void FinishTimeIsNeverExceededAndUnknownRuntimesAreCounted()
    {
        var plan = TonightPlanner.Plan(null, Ranked(Film("Long", 130), Film("?", null), Film("Short", 45)), Now, Now.AddMinutes(60));
        Assert.Equal(["Short"], plan.Blocks.Select(b => b.Id));
        Assert.Equal(1, plan.UnknownRuntime);
    }

    [Fact]
    public void NothingFitsNamesTheShortestTitle()
    {
        var plan = TonightPlanner.Plan(null, Ranked(Film("Long", 130), Film("Less", 80)), Now, Now.AddMinutes(30));
        Assert.Empty(plan.Blocks);
        Assert.Equal("Less", plan.Blocked?.Id);
    }

    [Fact]
    public void LineHoldsAtMostFourTitles()
    {
        var plan = TonightPlanner.Plan(null, Ranked(Enumerable.Range(1, 6).Select(i => Film($"{i}", 20)).ToArray()), Now, null);
        Assert.Equal(4, plan.Blocks.Count);
        Assert.Equal([0, 20, 40, 60], plan.Blocks.Select(b => b.Start));
    }

    [Fact]
    public void FinishTimesAreQuarterHoursWithinTheLine()
    {
        var times = TonightPlanner.FinishTimes(Now);
        Assert.Equal(new DateTimeOffset(2026, 10, 5, 19, 45, 0, TimeSpan.Zero), times[0]);
        Assert.All(times, t => Assert.InRange((t - Now).TotalMinutes, 30, TonightPlanner.LineMinutes));
        Assert.All(times, t => Assert.Equal(0, t.Minute % 15));
        Assert.Equal(new DateTimeOffset(2026, 10, 5, 19, 30, 0, TimeSpan.Zero), TonightPlanner.HalfHour(Now));
        Assert.Null(TonightPlanner.Snap(Now, TonightPlanner.LineMinutes));
        Assert.Equal(times[0], TonightPlanner.Snap(Now, 0));
    }

    [Fact]
    public void FinishTimesReadAsWallClockTimesAcrossAClockChange()
    {
        // New York moves from 02:00 to 03:00 on 8 March 2026.
        var zone = TimeZoneInfo.FindSystemTimeZoneById("America/New_York");
        var now = new DateTimeOffset(2026, 3, 8, 0, 50, 0, TimeSpan.FromHours(-5));
        var shown = TonightPlanner.FinishTimes(now).Select(t => TonightPlanner.Clock(t, zone)).ToList();
        Assert.Equal("01:30", shown[0]);
        Assert.Contains("03:00", shown);
        Assert.DoesNotContain(shown, t => t.StartsWith("02:", StringComparison.Ordinal));
    }

    [Fact]
    public void NudgingPastTheLastFinishTimeClearsIt()
    {
        var times = TonightPlanner.FinishTimes(Now);
        Assert.Equal(times[^1], TonightPlanner.Nudge(Now, null, -1));
        Assert.Null(TonightPlanner.Nudge(Now, null, 1));
        Assert.Null(TonightPlanner.Nudge(Now, times[^1], 1));
        Assert.Equal(times[1], TonightPlanner.Nudge(Now, times[0], 1));
        Assert.Equal(times[0], TonightPlanner.Nudge(Now, times[0], -1));
    }

    [Fact]
    public void SuggestAnotherShowsEveryMatchBeforeRepeating()
    {
        var session = new PickSession("your library", Ranked(Enumerable.Range(1, 5).Select(i => Film($"{i}", 90)).ToArray()));
        var seen = new List<string> { session.Current!.Id };
        for (var i = 0; i < 4; i++)
        {
            session.SuggestAnother();
            seen.Add(session.Current!.Id);
        }
        Assert.Equal(5, seen.Distinct().Count());
        Assert.False(session.HasWrapped);
        session.SuggestAnother();
        Assert.True(session.HasWrapped);
        Assert.Equal(seen[0], session.Current?.Id);
    }

    [Fact]
    public void NotTonightRemovesTheCurrentPick()
    {
        var session = new PickSession("x", Ranked(Film("A", 1), Film("B", 1)));
        session.DismissCurrent();
        Assert.Equal("B", session.Current?.Id);
        session.DismissCurrent();
        Assert.Null(session.Current);
        Assert.False(session.CanSuggestAnother);
    }

    [Fact]
    public void SectionsKeepTheirDefaultOrderUntilMovedAndSurviveAReload()
    {
        var preferences = new HomeCategoryPreferences();
        Assert.Equal(HomeSection.Movable, preferences.ArrangedSections());
        Assert.DoesNotContain("sectionOrder", JsonSerializer.Serialize(preferences));
        Assert.DoesNotContain("hiddenSections", JsonSerializer.Serialize(preferences));

        preferences.MoveSection("browse", -1);
        preferences.SetSectionHidden("watchlist", true);
        var reloaded = JsonSerializer.Deserialize<HomeCategoryPreferences>(JsonSerializer.Serialize(preferences))!;

        Assert.Equal("browse", reloaded.ArrangedSections()[1].Id);
        Assert.Contains("watchlist", reloaded.HiddenSections);
        Assert.Equal(preferences, reloaded);
        Assert.Equal(preferences, preferences.Clone());
        Assert.NotEqual(preferences, new HomeCategoryPreferences());
    }

    [Fact]
    public void SmallCategoriesBrowseButNeedEightTitlesOrAPinForAShelf()
    {
        var titles = Enumerable.Range(0, 3).Select(i => Title($"French {i}", language: "fr")).ToList();
        var preferences = new HomeCategoryPreferences();
        var browse = HomeShelfBuilder.Browse(titles, preferences);
        Assert.Equal(["other-languages"], browse.Select(c => c.Arranged.Id));
        Assert.Empty(HomeShelfBuilder.Shelves(titles, preferences));
        preferences.SetPinned("other-languages", true);
        Assert.Single(HomeShelfBuilder.Shelves(titles, preferences));
    }

    [Fact]
    public void TrayWords()
    {
        Assert.Equal("Nothing playing", TrayText.Playing(null, false));
        Assert.Equal("Playing · Film", TrayText.Playing("Film.mkv", false));
        Assert.Equal("Paused · Film", TrayText.Playing("Film.mkv", true));
        Assert.Equal($"Indexing · {1200:N0} videos found", TrayText.Indexing(IndexRefreshState.Running, 1200));
        Assert.Equal("Indexing paused", TrayText.Indexing(IndexRefreshState.Paused, 0));
        Assert.Equal("Library up to date", TrayText.Indexing(IndexRefreshState.Completed, 0));
        Assert.Equal("No active downloads", TrayText.Downloads(0, null));
        Assert.Equal("1 download", TrayText.Downloads(1, null));
        Assert.Equal("2 downloads · 3 MB/s", TrayText.Downloads(2, "3 MB"));
        Assert.Equal("Resume Indexing", TrayText.IndexingAction(IndexRefreshState.Paused));
        Assert.False(TrayText.CanToggleIndexing(IndexRefreshState.Idle));
    }

    [Fact]
    public void AutomaticAndTraySwitchesStartOffAndABadWindowFallsBack()
    {
        var settings = new AppSettings();
        Assert.False(settings.AutomaticDownloads);
        Assert.False(settings.TrayIcon);
        Assert.Equal(OffPeakWindow.Standard, settings.OffPeakWindow);
        settings.OffPeakStartMinute = settings.OffPeakEndMinute = 300;
        Assert.Equal(OffPeakWindow.Standard, settings.OffPeakWindow);
        settings.OffPeakEndMinute = 360;
        Assert.Equal(new OffPeakWindow(300, 360), settings.OffPeakWindow);
    }
}
