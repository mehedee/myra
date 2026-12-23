using static Myra.Core.Tests.RecommenderFixtures;

namespace Myra.Core.Tests;

public class DiscoveryReviewTests
{
    private static DiscoveryEngine Engine(params EntertainmentTitle[] library) =>
        new(library, new EntertainmentPersonalData(), DateTimeOffset.Now);

    [Fact]
    public void TheYearFilterUsesTheMetadataYearElseTheFileNameYear()
    {
        var plain = Title("plain", withMetadata: false) with { Year = "1999" };
        var dated = Title("dated") with { Year = "1999" };
        dated = dated with { Metadata = dated.Metadata! with { ReleaseDate = "2015-06-01" } };
        var undated = Title("undated", withMetadata: false) with { Year = null };
        var engine = Engine(plain, dated, undated);

        IEnumerable<string> From(int from, int to) =>
            engine.Filter([plain, dated, undated], new DiscoveryFilter { YearFrom = from, YearTo = to }).Select(t => t.Id);

        Assert.Equal([plain.Id], From(1999, 1999));
        Assert.Equal([dated.Id], From(2015, 2015));
        Assert.Equal(1999, DiscoveryEngine.ReleaseYear(plain));
        Assert.Null(DiscoveryEngine.ReleaseYear(undated));
    }

    [Fact]
    public void CachedMatchNeverComputesAScore()
    {
        var title = Title("one");
        var engine = Engine(title);

        Assert.Null(engine.CachedMatch(title));
        Assert.Null(engine.CachedReason(title));
        Assert.False(engine.IsScored([title]));

        engine.Score([title]);

        Assert.True(engine.IsScored([title]));
        Assert.Equal(engine.Match(title), engine.CachedMatch(title));
        Assert.Equal(engine.Reason(title), engine.CachedReason(title));
    }

    [Fact]
    public void ScoringStopsWhenCancelled()
    {
        var title = Title("one");
        var engine = Engine(title);

        Assert.Throws<OperationCanceledException>(() => engine.Score([title], new CancellationToken(canceled: true)));
        Assert.False(engine.IsScored([title]));
    }

    [Fact]
    public async Task ABackgroundSaveWritesTheSettings()
    {
        using var temp = new TemporaryDirectory();
        var path = Path.Combine(temp.Path, "Myra.json");
        var store = AppStore.Load(path);
        store.Settings.BrowseSorts["page"] = "Title-";

        await store.SaveInBackground();

        Assert.Equal("Title-", AppStore.Load(path).Settings.BrowseSorts["page"]);
    }

    [Fact]
    public async Task AFailingBackgroundSaveDoesNotThrow()
    {
        using var temp = new TemporaryDirectory();
        // A folder where the file should be makes every write fail.
        var path = Path.Combine(temp.Path, "Myra.json");
        Directory.CreateDirectory(path);
        var store = AppStore.Load(path);

        await store.SaveInBackground();

        Assert.True(Directory.Exists(path));
    }

    [Fact]
    public void PlayedTimeSumsPlaybackAndIgnoresSeeks()
    {
        var played = new PlayedTime();
        for (var second = 0; second <= 10; second++) played.Observe(second, second, playing: true, speed: 1);
        // A seek near the end, reported or not, adds nothing.
        played.Observe(90, 11, playing: true, speed: 1);
        played.Interrupt();
        played.Observe(95, 12, playing: true, speed: 1);
        // Paused time and a seek while paused add nothing.
        played.Observe(95, 13, playing: false, speed: 1);
        played.Observe(20, 60, playing: true, speed: 1);
        played.Observe(22, 61, playing: true, speed: 2);

        Assert.Equal(12, played.Seconds);
        Assert.Equal(0.12, played.Fraction(100), 6);
        Assert.Equal(0, played.Fraction(0));
        played.Reset();
        Assert.Equal(0, played.Seconds);
    }
}
