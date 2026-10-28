using static Myra.Core.Tests.RecommenderFixtures;

namespace Myra.Core.Tests;

/// Up Next tiles (replaces Continue Watching on Home).
public class UpNextTests
{
    private static readonly DateTimeOffset Now = new(2026, 10, 21, 19, 0, 0, TimeSpan.Zero);

    [Fact]
    public void TilesShowProgressAndTimeLeft()
    {
        var movie = WithPlayback(Title("movie", posterUrl: new Uri("https://image.tmdb.org/t/p/w500/p.jpg")), 1800, 7200, Now);
        var tile = Assert.Single(UpNext.Tiles([movie], new HashSet<string>()));
        Assert.Equal(0.25, tile.Progress);
        Assert.Equal(90, tile.MinutesLeft);
        Assert.Equal("1h 30m left", tile.TimeLeftText);
        Assert.Equal("1h 30m left", tile.Subtitle);
        Assert.Null(tile.EpisodeLabel);
        Assert.Equal([ArtworkCandidate.Image(ArtworkOrigin.TmdbPoster, new Uri("https://image.tmdb.org/t/p/w500/p.jpg"))], tile.Artwork);
    }

    [Fact]
    public void EpisodesShowSeasonAndEpisode()
    {
        var episode = WithPlayback(Title("show", kind: EntertainmentKind.Series), 600, 2700, Now);
        episode = episode with { Versions = [episode.Versions[0] with { Season = 1, Episode = 2 }] };
        var tile = Assert.Single(UpNext.Tiles([episode], new HashSet<string>()));
        Assert.Equal("S1, E2", tile.EpisodeLabel);
        Assert.Equal("S1, E2 · 35m left", tile.Subtitle);
        Assert.Equal(Now, tile.LastPlayed);
        Assert.Equal([ArtworkCandidate.TitleCard], ArtworkResolver.PosterCandidates(tile.Title with { Metadata = null }));
    }

    [Fact]
    public void UnknownDurationHidesProgressAndFallsBackToTheYear()
    {
        var unknown = WithPlayback(Title("unknown"), 600, 0, Now);
        var tile = Assert.Single(UpNext.Tiles([unknown], new HashSet<string>()));
        Assert.Null(tile.Progress);
        Assert.Null(tile.MinutesLeft);
        Assert.Null(tile.TimeLeftText);
        Assert.Equal("2020", tile.Subtitle);
    }

    [Fact]
    public void OnlyUnfinishedUnwatchedTitlesAppearInOrderWithALimit()
    {
        var titles = new List<EntertainmentTitle>
        {
            WithPlayback(Title("a"), 600, 6000, Now),
            WithPlayback(Title("finished"), 6000, 6000, Now),
            WithPlayback(Title("watched"), 600, 6000, Now),
            Title("never"),
            WithPlayback(Title("tooEarly"), 3, 6000, Now),
            WithPlayback(Title("b"), 600, 6000, Now),
        };
        Assert.Equal(["a", "b"], UpNext.Tiles(titles, new HashSet<string> { "watched" }).Select(t => t.Id));
        Assert.Equal(["a"], UpNext.Tiles(titles, new HashSet<string> { "watched" }, limit: 1).Select(t => t.Id));
        var many = Enumerable.Range(0, 30).Select(i => WithPlayback(Title($"t{i}"), 600, 6000, Now)).ToList();
        Assert.Equal(UpNext.VisibleLimit, UpNext.Tiles(many, new HashSet<string>()).Count);
    }

    [Fact]
    public void HomeShelfIsNamedUpNextAndStillUsesTheClearBehaviour()
    {
        var projection = HomeProjection.Prepare([WithPlayback(Title("a"), 600, 6000, Now)], new EntertainmentPersonalData(), new HomeCatalogueFilter());
        var shelf = HomeProjection.Shelves(projection, new EntertainmentPersonalData(), new HashSet<string>())[0];
        Assert.Equal(HomeShelfKind.ContinueWatching, shelf.Kind);
        Assert.Equal("Up Next", shelf.Name);
        Assert.Equal("Clear Up Next…", UpNext.ClearMenuLabel);
    }

    [Fact]
    public async Task ClearUpNextUsesTheConfirmedClearBehaviour()
    {
        using var fixture = new StoreFixture();
        var version = EntertainmentTests.Version("Unfinished.2020.mkv");
        fixture.SetCatalogue(EntertainmentGrouping.Group([version]));
        fixture.Store.RecordPlayback(version.Media, 30, 100);
        Assert.NotEmpty(UpNext.Tiles(fixture.Store.Catalogue, fixture.Store.Personal.Watched));
        Assert.True(await fixture.Store.ClearUpNextAsync());
        Assert.False(fixture.Store.IsClearingUpNext);
        Assert.Empty(UpNext.Tiles(fixture.Store.Catalogue, fixture.Store.Personal.Watched));
        Assert.Empty(fixture.Store.Personal.History);
    }
}
