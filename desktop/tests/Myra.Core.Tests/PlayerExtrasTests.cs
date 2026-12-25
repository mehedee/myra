using System.Globalization;
using System.Text.Json;

namespace Myra.Core.Tests;

/// Ported from the Swift PlayerPlaybackExtrasTests and the player parts of the 5.0 layout tests.
public class PlayerExtrasTests
{
    [Fact]
    public void SubtitleSyncClampsStepsAndLabelsInMilliseconds()
    {
        Assert.Equal(PlayerSubtitleSync.LimitMilliseconds, PlayerSubtitleSync.Clamped(40_000));
        Assert.Equal(-PlayerSubtitleSync.LimitMilliseconds, PlayerSubtitleSync.Clamped(-40_000));
        Assert.Equal(-100, PlayerSubtitleSync.Adjusted(0, -100));
        Assert.Equal(PlayerSubtitleSync.LimitMilliseconds, PlayerSubtitleSync.Adjusted(29_950, 100));
        Assert.Equal(250_000, PlayerSubtitleSync.Microseconds(250));
        Assert.Equal("+250 ms", PlayerSubtitleSync.Label(250));
        Assert.Equal("−100 ms", PlayerSubtitleSync.Label(-100));
        Assert.Equal("0 ms", PlayerSubtitleSync.Label(0));
    }

    [Fact]
    public void SubtitleOffsetIsSharedByEpisodesAndVersionsOfOneTitle()
    {
        var first = PlayerSubtitleSync.TitleKey("Show.S01E01.1080p.WEB-DL.mkv");
        Assert.Equal(first, PlayerSubtitleSync.TitleKey("Show.S01E02.720p.mkv"));
        Assert.Equal(PlayerSubtitleSync.TitleKey("Movie.2025.1080p.mkv"), PlayerSubtitleSync.TitleKey("Movie.2025.2160p.BluRay.mkv"));
        Assert.NotEqual(first, PlayerSubtitleSync.TitleKey("Other.S01E01.1080p.mkv"));
    }

    [Fact]
    public void RememberedSubtitleOffsetPersistsAndClearsAtZero()
    {
        using var temp = new TemporaryDirectory();
        var path = Path.Combine(temp.Path, "PlayerPreferences.json");
        var state = new PlayerPersonalState();
        var key = PlayerSubtitleSync.TitleKey("Show.S01E01.mkv");
        Assert.Equal(0, PlayerSubtitleSync.Stored(key, state));

        PlayerSubtitleSync.Remember(250, key, state);
        state.Save(path);
        Assert.Equal(250, PlayerSubtitleSync.Stored(key, PlayerPersonalState.Load(path)));
        Assert.Equal(250, PlayerSubtitleSync.Stored(key, state.Clone()));

        PlayerSubtitleSync.Remember(0, key, state);
        Assert.Null(state.SubtitleSync);
        state.Save(path);
        // An older Myra reads the file as before.
        Assert.DoesNotContain("SubtitleSync", File.ReadAllText(path));
    }

    [Fact]
    public void ArchiveCarriesSubtitleTimingAndStillReadsOlderFiles()
    {
        var state = new PlayerPersonalState { SubtitleSync = new() { ["show|||"] = -300 } };
        Assert.Equal(-300, ArchivePlayerState.From(state).SubtitleSync!["show|||"]);
        Assert.Null(JsonSerializer.Deserialize<ArchivePlayerState>("""{"Speed":1}""")!.SubtitleSync);
    }

    [Fact]
    public void IntroChapterOffersSkipOnlyInsideTheOpeningWindow()
    {
        PlayerChapter[] chapters = [new(0, "Intro", 0, 90)];
        Assert.Equal(new PlayerSkipRange(0, 90), PlayerIntroSkip.Range(chapters, 10, 1_400));
        Assert.Null(PlayerIntroSkip.Range(chapters, 90, 1_400));
        Assert.Null(PlayerIntroSkip.Range(chapters, 151, 1_400));
    }

    [Fact]
    public void OpeningChapterWithoutDurationEndsAtTheNextChapter()
    {
        PlayerChapter[] chapters = [new(0, "Opening", 20), new(1, "Act 1", 110)];
        Assert.Equal(new PlayerSkipRange(20, 110), PlayerIntroSkip.Range(chapters, 30, 1_400));
        Assert.Null(PlayerIntroSkip.Range(chapters, 5, 1_400));
    }

    [Fact]
    public void ChaptersWithoutIntroNamesLateIntrosAndImpossibleRangesGiveNoSkip()
    {
        Assert.Null(PlayerIntroSkip.Range([new(0, "Cold Open", 0, 60), new(1, "Chapter 2", 60, 60)], 10, 1_400));
        Assert.Null(PlayerIntroSkip.Range([new(0, "Intro", 200, 60)], 205, 1_400));
        Assert.Null(PlayerIntroSkip.Range([new(0, "Intro")], 5, 1_400));
        PlayerChapter[] overrun = [new(0, "Intro", 0, 300)];
        Assert.Null(PlayerIntroSkip.Range(overrun, 5, 200));
        Assert.Null(PlayerIntroSkip.Range(overrun, double.NaN, 1_400));
        Assert.Null(PlayerIntroSkip.Range(overrun, 5, 0));
        Assert.True(PlayerIntroSkip.IsIntroName("INTRO"));
        Assert.True(PlayerIntroSkip.IsIntroName("Opening Credits"));
        Assert.False(PlayerIntroSkip.IsIntroName("Outro"));
        Assert.False(PlayerIntroSkip.IsIntroName("Credits"));
    }

    [Fact]
    public void ChapterBreaksAndSteps()
    {
        PlayerChapter[] chapters = [new(0, "A", 0), new(1, "B", 25), new(2, "C", 50)];
        Assert.Equal([0.25, 0.5], PlayerChapters.Breaks(chapters, 100));
        Assert.Empty(PlayerChapters.Breaks([chapters[0]], 100));
        Assert.Empty(PlayerChapters.Breaks(chapters, 0));
        Assert.Empty(PlayerChapters.Breaks(Enumerable.Range(0, 61).Select(i => new PlayerChapter(i, "", i)).ToList(), 100));
        Assert.Equal(1, PlayerChapters.Step(chapters, 10, 1)!.Id);
        Assert.Null(PlayerChapters.Step(chapters, 60, 1));
        Assert.Equal(1, PlayerChapters.Step(chapters, 40, -1)!.Id);
        Assert.Equal(0, PlayerChapters.Step(chapters, 26, -1)!.Id);
        Assert.Equal(0, PlayerChapters.Step(chapters, 1, -1)!.Id);
        Assert.Null(PlayerChapters.Step([], 1, -1));
    }

    [Fact]
    public void FinishTimeFollowsSpeedAndPosition()
    {
        var now = new DateTime(2026, 1, 1, 22, 0, 0);
        var culture = CultureInfo.InvariantCulture;
        Assert.Equal("ends at 22:40", PlayerFinishTime.Label(600, 3_000, 1, now, culture));
        Assert.Equal("ends at 22:20", PlayerFinishTime.Label(600, 3_000, 2, now, culture));
        Assert.Equal("ends at 22:10", PlayerFinishTime.Label(2_400, 3_000, 1, now, culture));
        Assert.Equal("", PlayerFinishTime.Label(0, 0, 1, now, culture));
        Assert.Equal("", PlayerFinishTime.Label(double.NaN, 100, 1, now, culture));
    }

    [Fact]
    public void PictureInPictureStaysOnScreenAndSaysWhenItCannotStayOnTop()
    {
        var area = new ScreenBox(0, 40, 1920, 1040);
        Assert.Equal((1440, 766), PictureInPictureRules.Clamp(new(1800, 1000, 480, 314), area));
        Assert.Equal((0, 40), PictureInPictureRules.Clamp(new(-50, -50, 480, 314), area));
        Assert.Equal((100, 100), PictureInPictureRules.Clamp(new(100, 100, 480, 314), area));
        Assert.Equal((0, 40), PictureInPictureRules.Clamp(new(10, 100, 4000, 3000), area));
        Assert.Null(PictureInPictureRules.TopmostNotice(false, "wayland-0", "wayland", false));
        Assert.Null(PictureInPictureRules.TopmostNotice(true, null, "x11", true));
        Assert.Contains("Wayland", PictureInPictureRules.TopmostNotice(true, "wayland-0", null, true));
        Assert.Contains("Wayland", PictureInPictureRules.TopmostNotice(true, null, "Wayland", true));
        Assert.Contains("window manager", PictureInPictureRules.TopmostNotice(true, "", null, false));
    }

    [Fact]
    public void TrailerChoiceAndAllowedHosts()
    {
        TrailerCandidate[] videos =
        [
            new("aaaaaaaa", "Vimeo", "Trailer", true), new("bad key!", "YouTube", "Trailer", true), new("teaser_key", "YouTube", "Teaser", true),
            new("fan_trailer", "YouTube", "Trailer"), new("official-1", "YouTube", "Trailer", true),
        ];
        Assert.Equal("official-1", TrailerCandidate.BestKey(videos));
        Assert.Equal("fan_trailer", TrailerCandidate.BestKey(videos[..4]));
        Assert.Equal("teaser_key", TrailerCandidate.BestKey(videos[..3]));
        Assert.Null(TrailerCandidate.BestKey(videos[..2]));

        Assert.True(TrailerLinks.IsAllowed("https://www.youtube.com/watch?v=abcdefgh"));
        Assert.True(TrailerLinks.IsAllowed("https://youtu.be/abcdefgh"));
        foreach (var refused in new[]
        {
            "http://www.youtube.com/watch?v=abcdefgh", "https://youtube.com.example.net/watch?v=a", "https://example.test/watch",
            "https://user@www.youtube.com/watch", "https://www.youtube.com:8443/watch", "file:///etc/passwd", null, "",
        })
            Assert.False(TrailerLinks.IsAllowed(refused), refused);
        Assert.True(TrailerLinks.IsAllowed(TrailerLinks.SearchUrl("A & B", "2020")));
        Assert.EndsWith("search_query=A%20%26%20B%20trailer", TrailerLinks.SearchUrl("A & B", null));
    }
}

/// The on-demand trailer lookup against an in-process TMDB fixture.
public class TrailerLookupTests
{
    private static EntertainmentTitle Film() => EntertainmentGrouping.Group([Version("Fixture.2020.mkv")]).Single();

    private static EntertainmentVersion Version(string name)
    {
        var root = new Uri("https://example.test/media/");
        var media = new GlobalSearchResult(Guid.NewGuid(), "Movies", root, new DirectoryEntry(name, new Uri(root, name), EntryKind.File), name, null);
        return new EntertainmentVersion(media, DateTimeOffset.UnixEpoch);
    }

    private static FakeHttpHandler Tmdb(string videos = """{"results":[{"site":"YouTube","key":"official-1","type":"Trailer","official":true}]}""") => new(request =>
        Task.FromResult(FakeHttpHandler.Text(200, request.RequestUri!.AbsolutePath switch
        {
            "/3/search/movie" => """{"results":[{"id":7,"title":"Fixture","release_date":"2020-02-03"}]}""",
            "/3/movie/7" => """{"id":7,"title":"Fixture","videos":""" + videos + "}",
            "/3/movie/7/videos" => videos,
            _ => "{}",
        })));

    private static InMemorySecretStore Token()
    {
        var secrets = new InMemorySecretStore();
        secrets.Save(SecretNames.TmdbReadToken, "token");
        return secrets;
    }

    [Fact]
    public async Task WithoutATokenNothingIsRequested()
    {
        var handler = Tmdb();
        using var fixture = new StoreFixture(discovery: new DiscoveryService(handler.Client(), TimeSpan.Zero));
        fixture.SetCatalogue([Film()]);
        var id = fixture.Store.Catalogue.Single().Id;
        var error = await Assert.ThrowsAsync<DiscoveryException>(() => fixture.Store.FindTrailerAsync(id));
        Assert.Equal(DiscoveryErrorKind.MissingToken, error.Kind);
        Assert.Empty(handler.Requests);
    }

    [Fact]
    public async Task AnUnmatchedTitleIsLookedUpOnceAndHistoryIsUntouched()
    {
        var handler = Tmdb();
        using var fixture = new StoreFixture(Token(), new DiscoveryService(handler.Client(), TimeSpan.Zero));
        fixture.SetCatalogue([Film()]);
        var id = fixture.Store.Catalogue.Single().Id;

        Assert.Equal("https://www.youtube.com/watch?v=official-1", await fixture.Store.FindTrailerAsync(id));
        var requests = handler.Requests.Count;
        Assert.Equal("https://www.youtube.com/watch?v=official-1", await fixture.Store.FindTrailerAsync(id));
        Assert.Equal(requests, handler.Requests.Count);
        Assert.Empty(fixture.Store.Personal.History);
        Assert.Empty(fixture.Store.Personal.Watched);
    }

    [Fact]
    public async Task AMatchedTitleWithoutAKeyNeedsOneSmallRequest()
    {
        var empty = true;
        var handler = new FakeHttpHandler(request => Task.FromResult(FakeHttpHandler.Text(200, request.RequestUri!.AbsolutePath switch
        {
            "/3/search/movie" => """{"results":[{"id":7,"title":"Fixture","release_date":"2020-02-03"}]}""",
            "/3/movie/7/videos" => """{"results":[{"site":"YouTube","key":"later_key","type":"Trailer"}]}""",
            _ => empty ? """{"id":7,"title":"Fixture"}""" : "{}",
        })));
        using var fixture = new StoreFixture(Token(), new DiscoveryService(handler.Client(), TimeSpan.Zero));
        fixture.SetCatalogue([Film()]);
        var id = fixture.Store.Catalogue.Single().Id;
        Assert.Null(await fixture.Store.FindTrailerAsync(id));
        var before = handler.Requests.Count;

        Assert.Equal("https://www.youtube.com/watch?v=later_key", await fixture.Store.FindTrailerAsync(id));
        Assert.Equal("/3/movie/7/videos", handler.Requests.Skip(before).Single().Url.AbsolutePath);
    }
}
