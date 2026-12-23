using System.Text.Json;
using static Myra.Core.Tests.RecommenderFixtures;

namespace Myra.Core.Tests;

/// Discovery v2 metadata, cache freshness and feedback storage, with isolated fixtures only.
public class DiscoveryDataTests
{
    private const string MovieDetails = """
        {"id":7,"title":"Fixture","overview":"o","vote_average":7.5,"vote_count":10,"release_date":"2020-02-03","runtime":101,
         "tagline":"","genres":[{"name":"Drama"}],
         "release_dates":{"results":[{"iso_3166_1":"GB","release_dates":[{"certification":"15","type":3}]},
           {"iso_3166_1":"US","release_dates":[{"certification":"NR","type":1},{"certification":"PG","type":4},{"certification":"","type":3},{"certification":"R","type":3}]}]},
         "keywords":{"keywords":[{"id":1,"name":"heist"},{"id":1,"name":"heist"},{"id":2,"name":"time"}]},
         "credits":{"crew":[{"id":5,"name":"D","job":"Director"},{"id":6,"name":"W","job":"Writer"}],
           "cast":[{"id":12,"name":"B","character":"b","order":1},{"id":11,"name":"A","character":"a","order":0}]},
         "videos":{"results":[{"site":"Vimeo","key":"aaaaaaaa","type":"Trailer","official":true},
           {"site":"YouTube","key":"bad key!","type":"Trailer","official":true},
           {"site":"YouTube","key":"teaser_key","type":"Teaser","official":true},
           {"site":"YouTube","key":"fan_trailer","type":"Trailer","official":false},
           {"site":"YouTube","key":"official-1","type":"Trailer","official":true}]},
         "recommendations":{"results":[{"id":8},{"id":9}]},"similar":{"results":[{"id":10}]}}
        """;

    private static readonly EntertainmentTitle Movie = Title("fixture", withMetadata: false);

    [Fact]
    public async Task DetailsRequestAppendsTheDiscoveryFieldsWithoutExtraRequests()
    {
        using var temp = new TemporaryDirectory();
        using var index = new LibraryIndex(Path.Combine(temp.Path, "index.sqlite"));
        var handler = new FakeHttpHandler(_ => Task.FromResult(FakeHttpHandler.Text(200, MovieDetails)));
        var discovery = new DiscoveryService(handler.Client(), TimeSpan.Zero);
        var correction = new EntertainmentMatchCorrection("Fixture", null, EntertainmentKind.Movie, 7);

        var metadata = await discovery.LookupAsync(Movie, correction, "token", index);

        var request = Assert.Single(handler.Requests).Url;
        Assert.Equal("/3/movie/7", request.AbsolutePath);
        Assert.Equal("?append_to_response=videos%2Ccredits%2Ckeywords%2Crelease_dates%2Crecommendations%2Csimilar", request.Query);
        Assert.Null(metadata.Tagline);
        Assert.Equal("R", metadata.Certification);
        Assert.Equal([1, 2], metadata.Keywords.Select(k => k.Id));
        Assert.Equal([5], metadata.Directors.Select(d => d.Id));
        Assert.Equal([11, 12], metadata.Cast.Select(c => c.Id));
        Assert.Equal("official-1", metadata.TrailerKey);
        Assert.Equal([8, 9], metadata.TmdbRecommendationIds);
        Assert.Equal([10], metadata.TmdbSimilarIds);
        Assert.NotNull(metadata.DiscoveryFetchedAt);

        // A fresh v2 record answers from the cache.
        await discovery.LookupAsync(Movie, correction, "token", index);
        Assert.Single(handler.Requests);
    }

    [Fact]
    public async Task SeriesUseContentRatingsCreatorsAndResultKeywords()
    {
        using var temp = new TemporaryDirectory();
        using var index = new LibraryIndex(Path.Combine(temp.Path, "index.sqlite"));
        var handler = new FakeHttpHandler(_ => Task.FromResult(FakeHttpHandler.Text(200, """
            {"id":7,"name":"Fixture","tagline":"T","created_by":[{"id":3,"name":"C"}],
             "keywords":{"results":[{"id":4,"name":"k"}]},
             "content_ratings":{"results":[{"iso_3166_1":"US","rating":"TV-MA"}]}}
            """)));
        var discovery = new DiscoveryService(handler.Client(), TimeSpan.Zero);
        var series = Title("fixture", kind: EntertainmentKind.Series, withMetadata: false);

        var metadata = await discovery.LookupAsync(series, new EntertainmentMatchCorrection("Fixture", null, EntertainmentKind.Series, 7), "token", index);

        Assert.Contains("content_ratings%2Crecommendations%2Csimilar%2Cexternal_ids", handler.Requests.Single().Url.Query);
        Assert.Equal(("T", "TV-MA", 3, 4), (metadata.Tagline, metadata.Certification, metadata.Directors[0].Id, metadata.Keywords[0].Id));
        Assert.Null(metadata.TrailerKey);
    }

    [Fact]
    public void CachedRecordsFromOlderVersionsStayUsableAndAreQueuedAgain()
    {
        using var temp = new TemporaryDirectory();
        using var index = new LibraryIndex(Path.Combine(temp.Path, "index.sqlite"));
        const string old = """{"providerID":7,"title":"Old","overview":"o","rating":7,"voteCount":1,"genres":["Drama"],"language":"en"}""";
        index.SaveMetadata("key", old);
        var decoded = EntertainmentMetadata.Decode(index.CachedMetadata("key")!)!;
        Assert.Equal("Old", decoded.Title);
        Assert.Empty(decoded.Keywords);
        Assert.Empty(decoded.Cast);
        Assert.Null(decoded.DiscoveryFetchedAt);
        Assert.False(decoded.IsDiscoveryFresh(DateTimeOffset.UtcNow));
        Assert.True((decoded with { DiscoveryFetchedAt = DateTimeOffset.UtcNow.AddDays(-6) }).IsDiscoveryFresh(DateTimeOffset.UtcNow));
        Assert.False((decoded with { DiscoveryFetchedAt = DateTimeOffset.UtcNow.AddDays(-8) }).IsDiscoveryFresh(DateTimeOffset.UtcNow));
    }

    [Fact]
    public async Task OnlyCurrentRecordsLeaveTheQueueAndAFailureWaitsADay()
    {
        var secrets = new InMemorySecretStore();
        secrets.Save(SecretNames.TmdbReadToken, "token");
        var handler = new FakeHttpHandler(_ => Task.FromResult(FakeHttpHandler.Text(500, "")));
        using var fixture = new StoreFixture(secrets, new DiscoveryService(handler.Client(), TimeSpan.Zero));
        fixture.SetCatalogue([Title("Alpha.2020", file: "Alpha.2020.mkv", withMetadata: false)]);
        var title = fixture.Store.Catalogue.Single();
        var key = title.MetadataCacheKey();
        bool Queued() => EntertainmentCatalogue.Prepare(fixture.Index, new EntertainmentPersonalData(), now: DateTimeOffset.Now)
            .EnrichmentIds.Contains(title.Id);
        void Save(DateTimeOffset? fetched) => fixture.Index.SaveMetadata(key, JsonSerializer.Serialize(
            new EntertainmentMetadata { ProviderId = 7, Title = "Alpha", DiscoveryFetchedAt = fetched }, SwiftJson.Options));

        Save(DateTimeOffset.Now);
        Assert.False(Queued());
        Save(null); // a record from an older version, written moments ago
        Assert.True(Queued());

        await fixture.Store.ReloadAsync();
        await fixture.Store.EnrichAsync();
        Assert.Single(handler.Requests);
        Assert.Equal("Alpha", fixture.Store.Catalogue.Single().Metadata!.Title); // stale data stays usable
        Assert.Equal("failed", fixture.Index.CachedMetadata("tmdb-attempt|" + key));
        Assert.False(Queued());
        Assert.True(EntertainmentCatalogue.Prepare(fixture.Index, new EntertainmentPersonalData(), now: DateTimeOffset.Now.AddHours(25))
            .EnrichmentIds.Contains(title.Id));
    }

    [Fact]
    public void ThumbsMirrorIntoTheOlderSetsAndClearingRestoresStars()
    {
        using var temp = new TemporaryDirectory();
        var path = Path.Combine(temp.Path, "personal.json");
        File.WriteAllText(path, """
            {"schemaVersion":1,"ratings":{"a":5,"b":2},"notes":{"a":"keep"},"futureKey":{"x":1},
             "recommendationFeedback":{"liked":["c"],"disliked":[],"dismissed":{}}}
            """);
        var store = new EntertainmentStore(() => throw new InvalidOperationException(), path, new InMemorySecretStore(), automaticEnrichment: false);
        Assert.Equal(MyraThumb.Love, MyraThumbs.Effective(store.Personal, "a"));
        Assert.Equal(MyraThumb.Down, MyraThumbs.Effective(store.Personal, "b"));
        Assert.Equal(MyraThumb.Up, MyraThumbs.Effective(store.Personal, "c"));

        Assert.True(store.SetThumb("a", MyraThumb.Down));
        Assert.Contains("a", store.Personal.RecommendationFeedback!.Disliked);
        Assert.Equal("down", store.Personal.Thumbs!["a"]);
        Assert.True(store.SetThumb("a", null));
        Assert.DoesNotContain("a", store.Personal.RecommendationFeedback.Disliked);
        Assert.Equal(MyraThumb.Love, MyraThumbs.Effective(store.Personal, "a"));

        // Like on a legacy like clears it; Like on a star-only love records a thumb.
        store.React(MyraReaction.Like, "c");
        Assert.Null(MyraThumbs.Effective(store.Personal, "c"));
        store.React(MyraReaction.Like, "a");
        Assert.Equal("up", store.Personal.Thumbs["a"]);

        var saved = JsonDocument.Parse(File.ReadAllText(path)).RootElement;
        Assert.Equal(5, saved.GetProperty("ratings").GetProperty("a").GetInt32());
        Assert.Equal("keep", saved.GetProperty("notes").GetProperty("a").GetString());
        Assert.Equal(1, saved.GetProperty("futureKey").GetProperty("x").GetInt32());
        Assert.Equal(1, saved.GetProperty("schemaVersion").GetInt32());
    }

    [Fact]
    public void ImportMergesThumbsPerTitleAndTheCurrentProfileWins()
    {
        var current = new EntertainmentPersonalData
        {
            Thumbs = new() { ["a"] = "up" },
            RecommendationFeedback = new MyraRecommendationFeedback { Disliked = ["b"] },
        };
        var incoming = new EntertainmentPersonalData { Thumbs = new() { ["a"] = "down", ["b"] = "love", ["c"] = "love" } };

        var merged = EntertainmentStore.Merge(current, incoming);

        Assert.Equal("up", merged.Thumbs!["a"]);
        Assert.Equal("love", merged.Thumbs["b"]); // explicit beats the current legacy dislike
        Assert.DoesNotContain("b", merged.RecommendationFeedback!.Disliked);
        Assert.Equal("love", merged.Thumbs["c"]);
    }

    /// What the version before Discovery v2 knew: it drops every other key when it saves.
    private sealed class OldProfile
    {
        public int SchemaVersion { get; set; }
        public HashSet<string> Watched { get; set; } = [];
        public Dictionary<string, EntertainmentPlaybackRecord> History { get; set; } = [];
        public MyraRecommendationFeedback? RecommendationFeedback { get; set; }
    }

    private static EntertainmentStore Open(string path) =>
        new(() => throw new InvalidOperationException(), path, new InMemorySecretStore(), automaticEnrichment: false);

    private static void RewriteAsOldVersion(string path, Action<OldProfile>? change = null)
    {
        var old = JsonSerializer.Deserialize<OldProfile>(File.ReadAllText(path), SwiftJson.Options)!;
        change?.Invoke(old);
        File.WriteAllText(path, JsonSerializer.Serialize(old, SwiftJson.Options));
    }

    [Fact]
    public void ThumbsSurviveARollbackToAnOlderVersionAndTheOriginalProfileIsKept()
    {
        using var temp = new TemporaryDirectory();
        var path = Path.Combine(temp.Path, "EntertainmentPersonal.json");
        const string original = """{"schemaVersion":1,"ratings":{"r":5},"notes":{"r":"keep"}}""";
        File.WriteAllText(path, original);
        var store = Open(path);
        Assert.False(File.Exists(path + EntertainmentStore.OriginalBackupSuffix));
        store.SetThumb("a", MyraThumb.Love);
        store.SetThumb("b", MyraThumb.Down);
        store.SetThumb("c", MyraThumb.Up);
        Assert.Equal(original, File.ReadAllText(path + EntertainmentStore.OriginalBackupSuffix));
        Assert.DoesNotContain("thumbs", File.ReadAllText(path));
        Assert.Contains("a", JsonSerializer.Deserialize<OldProfile>(File.ReadAllText(path), SwiftJson.Options)!.RecommendationFeedback!.Liked);

        RewriteAsOldVersion(path);
        var upgraded = Open(path);
        Assert.Equal(("love", "down", "up"), (upgraded.Personal.Thumbs!["a"], upgraded.Personal.Thumbs["b"], upgraded.Personal.Thumbs["c"]));
        Assert.Equal(5, upgraded.Personal.Ratings!["r"]);
        Assert.Equal("keep", upgraded.Personal.Notes!["r"].GetString());
        upgraded.ToggleWatched("x");
        Assert.Equal(original, File.ReadAllText(path + EntertainmentStore.OriginalBackupSuffix));

        // A change made in the older version wins over the saved thumb.
        RewriteAsOldVersion(path, old =>
        {
            old.RecommendationFeedback!.Liked.Remove("a");
            old.RecommendationFeedback.Disliked.Add("a");
            old.RecommendationFeedback.Liked.Remove("c");
        });
        var changed = Open(path);
        Assert.Equal(MyraThumb.Down, MyraThumbs.Effective(changed.Personal, "a"));
        Assert.Equal(MyraThumb.Down, MyraThumbs.Effective(changed.Personal, "b"));
        Assert.Null(MyraThumbs.Effective(changed.Personal, "c"));
    }

    [Fact]
    public void ADamagedSidecarIsKeptAndTheProfileStaysUsable()
    {
        using var temp = new TemporaryDirectory();
        var path = Path.Combine(temp.Path, "EntertainmentPersonal.json");
        File.WriteAllText(Path.Combine(temp.Path, EntertainmentStore.DiscoveryFileName), "{broken");
        var store = Open(path);
        Assert.True(store.SetThumb("a", MyraThumb.Up));
        Assert.Single(Directory.GetFiles(temp.Path, EntertainmentStore.DiscoveryFileName + ".corrupt-*"));
    }

    [Fact]
    public void AnIncomingThumbBeatsACurrentLegacyLikeOrDislike()
    {
        var current = new EntertainmentPersonalData
        {
            Ratings = new() { ["stars"] = 5 },
            RecommendationFeedback = new MyraRecommendationFeedback { Liked = ["liked"], Disliked = ["disliked"] },
        };
        var incoming = new EntertainmentPersonalData { Thumbs = new() { ["liked"] = "down", ["disliked"] = "love", ["stars"] = "down" } };

        var merged = EntertainmentStore.Merge(current, incoming);

        Assert.Equal(MyraThumb.Down, MyraThumbs.Effective(merged, "liked"));
        Assert.Equal(MyraThumb.Love, MyraThumbs.Effective(merged, "disliked"));
        Assert.Equal(MyraThumb.Down, MyraThumbs.Effective(merged, "stars"));
        Assert.Equal(["disliked"], merged.RecommendationFeedback!.Liked);
        Assert.Equal(["liked", "stars"], merged.RecommendationFeedback.Disliked.Order());
    }

    [Fact]
    public async Task ARefreshUsesTheStoredIdAndAFailedTitleReturnsAfterADayWithoutAReload()
    {
        var secrets = new InMemorySecretStore();
        secrets.Save(SecretNames.TmdbReadToken, "token");
        var handler = new FakeHttpHandler(_ => Task.FromResult(FakeHttpHandler.Text(500, "")));
        using var fixture = new StoreFixture(secrets, new DiscoveryService(handler.Client(), TimeSpan.Zero));
        fixture.SetCatalogue([Title("Alpha.2020", file: "Alpha.2020.mkv", withMetadata: false)]);
        var key = fixture.Store.Catalogue.Single().MetadataCacheKey();
        fixture.Index.SaveMetadata(key, JsonSerializer.Serialize(new EntertainmentMetadata { ProviderId = 42, Title = "Alpha" }, SwiftJson.Options));
        await fixture.Store.ReloadAsync();

        await fixture.Store.EnrichAsync();
        await fixture.Store.EnrichAsync(); // within the retry interval
        Assert.Equal("/3/movie/42", Assert.Single(handler.Requests).Url.AbsolutePath);

        using (var database = new Microsoft.Data.Sqlite.SqliteConnection("Data Source=" + fixture.Index.Path))
        {
            database.Open();
            using var age = database.CreateCommand();
            age.CommandText = "UPDATE metadata SET fetched=fetched-90000 WHERE cache_key LIKE 'tmdb-attempt|%'";
            Assert.Equal(1, age.ExecuteNonQuery());
        }
        await fixture.Store.EnrichAsync();
        Assert.Equal(2, handler.Requests.Count);
    }

    [Theory]
    [InlineData("8.8", "87%", 8.8, 87)]
    [InlineData("N/A", "N/A", null, null)]
    public async Task CachedOmdbRatingsReachMovieMetadataWithoutRequests(string imdb, string tomatoes, double? score, int? percent)
    {
        using var fixture = new StoreFixture();
        fixture.SetCatalogue([Title("Alpha.2020", file: "Alpha.2020.mkv", withMetadata: false)]);
        var key = fixture.Store.Catalogue.Single().MetadataCacheKey();
        fixture.Index.SaveMetadata(key, JsonSerializer.Serialize(new EntertainmentMetadata { ProviderId = 42, Title = "Alpha" }, SwiftJson.Options));
        fixture.Index.SaveMetadata(MediaIdentity.Parse("Alpha.2020.mkv").CacheKey,
            $$"""{"Response":"True","imdbRating":"{{imdb}}","Ratings":[{"Source":"Rotten Tomatoes","Value":"{{tomatoes}}"}]}""");

        await fixture.Store.ReloadAsync();

        var metadata = fixture.Store.Catalogue.Single().Metadata!;
        Assert.Equal(score, metadata.ImdbRating);
        Assert.Equal(percent, metadata.RottenTomatoes);
    }

    [Fact]
    public void TheJitterEveningEndsAtFive()
    {
        static ulong Day(int day, int hour, int minute = 0) =>
            DiscoveryEngine.EpochDay(new DateTimeOffset(2026, 12, day, hour, minute, 0, TimeSpan.FromHours(6)));
        Assert.Equal(Day(20, 23), Day(21, 4, 59));
        Assert.Equal(Day(20, 23) + 1, Day(21, 5));
    }

    [Fact]
    public void RowsForFiveThousandTitlesStayFastAndExact()
    {
        var random = new Random(7);
        var genres = Enumerable.Range(0, 18).Select(i => "genre" + i).ToArray();
        List<MetadataPerson> People(int count, int pool) =>
            Enumerable.Range(0, count).Select(_ => new MetadataPerson(random.Next(pool), "p")).ToList();
        var titles = Enumerable.Range(0, 5000).Select(i =>
        {
            var title = Title($"t{i:0000}", [genres[random.Next(18)], genres[random.Next(18)], genres[random.Next(18)]], 100);
            return title with
            {
                Metadata = title.Metadata! with
                {
                    ProviderId = i + 1,
                    Keywords = People(8, 1500).Select(p => new MetadataKeyword(p.Id, "k")).ToList(),
                    Cast = People(8, 4000).Select(p => new MetadataCastMember(p.Id, "c")).ToList(),
                    Directors = People(1, 800),
                    TmdbRecommendationIds = Enumerable.Range(0, 20).Select(_ => random.Next(1, 5001)).ToList(),
                },
            };
        }).ToList();
        var personal = new EntertainmentPersonalData { Watched = [.. titles.Where((_, i) => i % 4 == 0).Select(t => t.Id)] };

        var watch = System.Diagnostics.Stopwatch.StartNew();
        var engine = new DiscoveryEngine(titles, personal, DateTimeOffset.UnixEpoch);
        var rows = engine.Rows();
        watch.Stop();

        Assert.NotEmpty(rows);
        Assert.True(watch.Elapsed < TimeSpan.FromSeconds(3), $"rows took {watch.Elapsed}");
        foreach (var title in titles.Where((_, i) => i % 25 == 0))
            Assert.Equal(engine.ClosestPositiveByScan(title), engine.ClosestPositive(title));
        using var cancelled = new CancellationTokenSource();
        cancelled.Cancel();
        Assert.ThrowsAny<OperationCanceledException>(() =>
            new DiscoveryEngine(titles, personal, DateTimeOffset.UnixEpoch).Rows(cancellationToken: cancelled.Token));
    }

    [Fact]
    public void TrailerKeysAreValidatedBeforeUse()
    {
        Assert.Equal("https://www.youtube.com/watch?v=abc_DEF-12", TrailerLink.WebUrl("abc_DEF-12"));
        Assert.Null(TrailerLink.WebUrl(null));
        Assert.Null(TrailerLink.WebUrl("abc12&x=1"));
        Assert.Null(TrailerLink.WebUrl("abcdef\n"));
        Assert.Null(TrailerLink.WebUrl("short"));
    }
}

public class BrowseSortSettingsTests
{
    [Fact]
    public void BrowseSortsSurviveSaveAndLoadAndDefaultToEmpty()
    {
        var path = Path.Combine(Path.GetTempPath(), "myra-browse-" + Guid.NewGuid().ToString("N"), "Myra.json");
        var store = AppStore.Load(path);
        Assert.Empty(store.Settings.BrowseSorts);
        store.Settings.BrowseSorts["discovery:topPicks"] = "Runtime-";
        store.Save();
        Assert.Equal("Runtime-", AppStore.Load(path).Settings.BrowseSorts["discovery:topPicks"]);
        Directory.Delete(Path.GetDirectoryName(path)!, recursive: true);
    }
}
