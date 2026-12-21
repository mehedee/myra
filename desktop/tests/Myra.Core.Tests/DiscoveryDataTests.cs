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
        Assert.False(merged.Thumbs.ContainsKey("b"));
        Assert.Equal("love", merged.Thumbs["c"]);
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
