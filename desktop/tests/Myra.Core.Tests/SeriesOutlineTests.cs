using Myra.Core;

namespace Myra.Core.Tests;

/// Port of the macOS SeriesOutlineTests.
public class SeriesOutlineTests
{
    private static EntertainmentVersion Version(
        string name, int? season = null, int? episode = null, long? size = null, double seconds = 0,
        double duration = 0, DateTimeOffset? played = null)
    {
        var root = new Uri("http://library.test/");
        var entry = new DirectoryEntry(name, new Uri(root, name), EntryKind.File, size);
        return new EntertainmentVersion(new GlobalSearchResult(Guid.NewGuid(), "Test", root, entry, name, null), DateTimeOffset.MinValue)
        {
            ProgressSeconds = seconds, Duration = duration, LastPlayed = played, Season = season, Episode = episode,
        };
    }

    private static List<EntertainmentVersion> Series(params (int Season, int First, int Last)[] seasons) => seasons
        .SelectMany(s => Enumerable.Range(s.First, s.Last - s.First + 1).Select(e => Version($"S{s.Season}E{e}.mkv", s.Season, e)))
        .ToList();

    [Fact]
    public void TwentyTwoSeasonsStayInOrderWithSpecialsLast()
    {
        var files = Series(Enumerable.Range(1, 22).Select(s => (s, 1, 24)).ToArray());
        files.Add(Version("S0E1.mkv", 0, 1));
        files.Add(Version("Interview.mkv"));
        var outline = new SeriesOutline(files, null);
        Assert.Equal(Enumerable.Range(1, 22), outline.Seasons.Select(s => s.Number));
        Assert.Single(outline.Specials!.Entries);
        Assert.Single(outline.OtherFiles);
    }

    [Fact]
    public void MissingEpisodesAndSeasonsAreShownNotRenumbered()
    {
        var outline = new SeriesOutline([.. Series((1, 1, 2), (3, 1, 1)), Version("S1E5.mkv", 1, 5)], null);
        Assert.Equal([1, 2, 3, 4, 5], outline.SeasonNumbered(1)!.Entries.Select(e => e.Number));
        Assert.Equal(2, outline.SeasonNumbered(1)!.Missing);
        Assert.True(outline.SeasonNumbered(2)!.IsMissing);
    }

    [Fact]
    public void NextSkipsGapsAndCrossesSeasons()
    {
        var outline = new SeriesOutline(
            [.. Series((1, 1, 2), (3, 1, 1)), Version("S1E5.mkv", 1, 5), Version("S0E1.mkv", 0, 1)], null);
        var second = outline.SeasonNumbered(1)!.Entries[1].Versions[0].Id;
        var next = outline.Neighbour(second, 1)!;
        Assert.Equal("S1 E5", next.Code);
        Assert.Equal("S3 E1", outline.Neighbour(next.Versions[0].Id, 1)!.Code);
        Assert.Null(outline.Neighbour(outline.SeasonNumbered(3)!.Entries[0].Versions[0].Id, 1));
        Assert.Null(outline.Neighbour(outline.Specials!.Entries[0].Versions[0].Id, 1));
    }

    [Fact]
    public void AbsoluteNumbersContinueFromThePreviousSeason()
    {
        var outline = new SeriesOutline(Series((1, 1, 61), (2, 62, 77), (21, 892, 1088)), null);
        Assert.Equal(62, outline.SeasonNumbered(2)!.Entries[0].Number);
        Assert.Equal(197, outline.SeasonNumbered(21)!.Entries.Count);
        Assert.Equal("S21 E958", outline.Find("958", 1)!.Code);
    }

    [Fact]
    public void LongSeasonsUseRangesOfTwentyFive()
    {
        var season = new SeriesOutline(Series((1, 1, 57)), null).SeasonNumbered(1)!;
        Assert.Equal(["1–25", "26–50", "51–57"], SeriesOutline.Ranges(season).Select(r => r.Title));
        Assert.Equal(51, SeriesOutline.Entries(season, 2)[0].Number);
        Assert.Equal(1, SeriesOutline.RangeIndex(50, season));
        Assert.Empty(SeriesOutline.Ranges(new SeriesOutline(Series((1, 1, 30)), null).SeasonNumbered(1)!));
    }

    [Fact]
    public void GoToEpisodeUnderstandsCommonForms()
    {
        var outline = new SeriesOutline(Series((1, 1, 13), (14, 1, 22)), null);
        foreach (var text in new[] { "S14E3", "s14 e3", "14x3", "14x03" }) Assert.Equal("S14 E3", outline.Find(text, 1)!.Code);
        Assert.Equal("S14 E9", outline.Find("9", 14)!.Code);
        Assert.Null(outline.Find("S30E1", 1));
        Assert.Null(outline.Find("hello", 1));
    }

    [Fact]
    public void NextUpFollowsTheLastEpisodeWatched()
    {
        var now = DateTimeOffset.UtcNow;
        var finished = new SeriesOutline([Version("1.mkv", 1, 1, seconds: 1200, duration: 1200, played: now), Version("2.mkv", 1, 2)], null);
        Assert.Equal(2, finished.NextUp!.Number);
        var half = new SeriesOutline([Version("1.mkv", 1, 1, seconds: 600, duration: 1200, played: now), Version("2.mkv", 1, 2)], null);
        Assert.Equal(1, half.NextUp!.Number);
        Assert.Equal(10, half.NextUp!.MinutesLeft);
    }

    [Fact]
    public void UnairedEpisodesAreNotMissing()
    {
        var metadata = new EntertainmentMetadata
        {
            ProviderId = 1,
            SeasonCounts = new() { ["1"] = 4 },
            Episodes = new() { ["1|4"] = new() { Name = "Finale", AirDate = "2999-01-01" } },
        };
        var outline = new SeriesOutline(Series((1, 1, 2)), metadata);
        Assert.Equal([1, 2, 3], outline.SeasonNumbered(1)!.Entries.Select(e => e.Number));
    }

    [Fact]
    public void EpisodeDetailsSurviveTheCacheAndOlderRecordsStillDecode()
    {
        var metadata = new EntertainmentMetadata
        {
            ProviderId = 1,
            SeasonCounts = new() { ["1"] = 2 },
            Episodes = new() { ["1|1"] = new() { Name = "Pilot", Minutes = 44, Still = "/a.jpg" } },
        };
        var read = EntertainmentMetadata.Decode(System.Text.Json.JsonSerializer.Serialize(metadata, SwiftJson.Options))!;
        Assert.Equal(2, read.SeasonCounts!["1"]);
        Assert.Equal("https://image.tmdb.org/t/p/w300/a.jpg", read.Episodes!["1|1"].StillUrl!.AbsoluteUri);
        var old = EntertainmentMetadata.Decode("""{"providerID":1,"title":"Old"}""")!;
        Assert.Null(old.SeasonCounts);
        Assert.Null(old.Episodes);
    }
}
