using System.Net;
using System.Net.Http.Headers;
using static Myra.Core.Tests.RecommenderFixtures;

namespace Myra.Core.Tests;

/// Artwork fallback chain, disk cache and loader (ported from ArtworkResolverTests and ArtworkDiskCacheTests).
public class ArtworkTests
{
    private static Uri Tmdb(string name) => new($"https://image.tmdb.org/t/p/w500/{name}.jpg");

    private sealed class MemoryStorage : IArtworkCacheStorage
    {
        private readonly Dictionary<string, (byte[] Data, DateTimeOffset Date)> _slots = [];

        public HashSet<string> Keys => [.. _slots.Keys];
        public byte[]? Read(string key) => _slots.TryGetValue(key, out var slot) ? slot.Data : null;
        public void Write(string key, byte[] data, DateTimeOffset at) => _slots[key] = (data, at);
        public void Touch(string key, DateTimeOffset at)
        {
            if (_slots.TryGetValue(key, out var slot)) _slots[key] = (slot.Data, at);
        }
        public void Remove(string key) => _slots.Remove(key);
        public IReadOnlyList<ArtworkCacheEntry> Entries() => _slots.Select(p => new ArtworkCacheEntry(p.Key, p.Value.Data.Length, p.Value.Date)).ToList();
    }

    private static EntertainmentTitle WithSourceArtwork(EntertainmentTitle title, Uri artwork) => title with
    {
        Versions = [title.Versions[0] with { Media = title.Versions[0].Media with { ArtworkUrl = artwork } }],
    };

    private static MovieMetadata OmdbPoster(string poster) =>
        System.Text.Json.JsonSerializer.Deserialize<MovieMetadata>($$"""{"Poster":"{{poster}}","Response":"True"}""")!;

    // ---------- Resolver ----------

    [Fact]
    public void FallbackOrderIsSourceThenTmdbThenOmdbThenTitleCard()
    {
        var title = WithSourceArtwork(
            Title("Film", posterUrl: Tmdb("poster"), backdropUrl: new Uri("https://image.tmdb.org/t/p/w780/backdrop.jpg")),
            new Uri("file:///library/poster.jpg"));
        var candidates = ArtworkResolver.Candidates(title, OmdbPoster("https://m.media-amazon.com/images/M/omdb.jpg"));
        Assert.Equal(
            [
                ArtworkCandidate.Image(ArtworkOrigin.Source, new Uri("file:///library/poster.jpg")),
                ArtworkCandidate.Image(ArtworkOrigin.TmdbPoster, Tmdb("poster")),
                ArtworkCandidate.Image(ArtworkOrigin.TmdbBackdrop, new Uri("https://image.tmdb.org/t/p/w780/backdrop.jpg")),
                ArtworkCandidate.Image(ArtworkOrigin.OmdbPoster, new Uri("https://m.media-amazon.com/images/M/omdb.jpg")),
                ArtworkCandidate.TitleCard,
            ],
            candidates);
        Assert.True(candidates[^1].IsTitleCard);
    }

    [Fact]
    public void MissingArtworkLeavesOnlyTheTitleCard()
    {
        Assert.Equal([ArtworkCandidate.TitleCard], ArtworkResolver.Candidates(Title("Film", withMetadata: false)));
        Assert.Equal([ArtworkCandidate.TitleCard], ArtworkResolver.Candidates(Title("Film")));
    }

    [Fact]
    public void DisallowedHostsAreSkipped() =>
        Assert.Equal([ArtworkCandidate.TitleCard], ArtworkResolver.Candidates(
            Title("Film", posterUrl: new Uri("https://example.com/p.jpg"), backdropUrl: new Uri("http://image.tmdb.org/b.jpg"))));

    [Fact]
    public void DuplicateUrlsAppearOnce()
    {
        var url = Tmdb("same");
        Assert.Equal([ArtworkCandidate.Image(ArtworkOrigin.TmdbPoster, url), ArtworkCandidate.TitleCard],
            ArtworkResolver.Candidates(Title("Film", posterUrl: url, backdropUrl: url)));
    }

    [Fact]
    public void OmdbNotAvailablePosterIsIgnored() =>
        Assert.Equal([ArtworkCandidate.TitleCard], ArtworkResolver.Candidates(Title("Film"), OmdbPoster("N/A")));

    [Fact]
    public void BackdropAndPosterCandidatesForBannersAndStills()
    {
        var backdrop = new Uri("https://image.tmdb.org/t/p/w780/b.jpg");
        var both = Title("Film", posterUrl: Tmdb("p"), backdropUrl: backdrop);
        Assert.Equal([ArtworkCandidate.Image(ArtworkOrigin.TmdbBackdrop, backdrop), ArtworkCandidate.Image(ArtworkOrigin.TmdbPoster, Tmdb("p"))],
            ArtworkResolver.BackdropCandidates(both));
        Assert.Equal([ArtworkCandidate.Image(ArtworkOrigin.TmdbPoster, Tmdb("p"))], ArtworkResolver.PosterCandidates(both));
        var none = Title("Film", withMetadata: false);
        Assert.Equal([ArtworkCandidate.TitleCard], ArtworkResolver.BackdropCandidates(none));
        Assert.Equal([ArtworkCandidate.TitleCard], ArtworkResolver.PosterCandidates(none));
    }

    [Fact]
    public void BackdropFieldDecodesWhenMissingAndRoundTrips()
    {
        var legacy = """{"providerID":1,"title":"Film","overview":"","rating":7,"voteCount":1,"genres":[],"language":"en"}""";
        var decoded = EntertainmentMetadata.Decode(legacy)!;
        Assert.Null(decoded.BackdropUrl);
        Assert.Equal("Film", decoded.Title);
        var withBackdrop = decoded with { BackdropUrl = new Uri("https://image.tmdb.org/t/p/w780/b.jpg") };
        var json = System.Text.Json.JsonSerializer.Serialize(withBackdrop, SwiftJson.Options);
        Assert.Contains("\"backdropURL\":", json);
        Assert.Equal(withBackdrop.BackdropUrl, EntertainmentMetadata.Decode(json)!.BackdropUrl);
    }

    [Fact]
    public void TitleCardHueIsStableAcrossCalls()
    {
        Assert.Equal(0xcbf29ce484222325UL, TitleCardPalette.Hash(""));
        Assert.Equal(TitleCardPalette.Hash(" Dangal "), TitleCardPalette.Hash("dangal"));
        Assert.Equal(TitleCardPalette.Hue("Dangal"), TitleCardPalette.Hue("Dangal"));
        Assert.InRange(TitleCardPalette.Hue("Dangal"), 0, 0.9999);
        var style = TitleCardPalette.Style("Dangal");
        Assert.Matches("^#[0-9A-F]{6}$", style.StartColor);
        Assert.Matches("^#[0-9A-F]{6}$", style.EndColor);
        Assert.NotEqual(style.StartColor, style.EndColor);
        Assert.Equal("#6B3030", TitleCardPalette.Hex(0, 0.55, 0.42));
        Assert.Equal("#00FF00", TitleCardPalette.Hex(1.0 / 3, 1, 1));
        Assert.Equal("#0000FF", TitleCardPalette.Hex(2.0 / 3, 1, 1));
    }

    [Fact]
    public void PolicyAllowsOnlyHttpsAllowlistedRemoteHosts()
    {
        Assert.True(ArtworkHostPolicy.AllowsRemote(new Uri("https://image.tmdb.org/a.jpg")));
        Assert.True(ArtworkHostPolicy.AllowsRemote(new Uri("https://m.media-amazon.com/a.jpg")));
        Assert.False(ArtworkHostPolicy.AllowsRemote(new Uri("http://image.tmdb.org/a.jpg")));
        Assert.False(ArtworkHostPolicy.AllowsRemote(new Uri("https://evil.example/a.jpg")));
        Assert.True(ArtworkHostPolicy.Allows(new Uri("file:///a.jpg"), ArtworkOrigin.Source));
        Assert.False(ArtworkHostPolicy.Allows(new Uri("http://media.example/a.jpg"), ArtworkOrigin.Source));
    }

    // ---------- Disk cache ----------

    [Fact]
    public void StoresAndReadsBytes()
    {
        var cache = new ArtworkDiskCache(new MemoryStorage());
        cache.Store(Tmdb("a"), [1, 2, 3]);
        Assert.Equal(new byte[] { 1, 2, 3 }, cache.Get(Tmdb("a")));
        Assert.Null(cache.Get(Tmdb("b")));
    }

    [Fact]
    public void KeysAreStableHexAndDistinct()
    {
        var key = ArtworkDiskCache.Key(Tmdb("a"));
        Assert.Equal(key, ArtworkDiskCache.Key(Tmdb("a")));
        Assert.NotEqual(key, ArtworkDiskCache.Key(Tmdb("b")));
        Assert.Equal(64, key.Length);
        Assert.Matches("^[0-9a-f]{64}$", key);
    }

    [Fact]
    public void EvictsLeastRecentlyUsedFirst()
    {
        var clock = new TestClock(DateTimeOffset.FromUnixTimeSeconds(1000));
        var storage = new MemoryStorage();
        var cache = new ArtworkDiskCache(storage, 10, clock);
        cache.Store(Tmdb("a"), new byte[4]);
        clock.Advance(TimeSpan.FromSeconds(1));
        cache.Store(Tmdb("b"), new byte[4]);
        clock.Advance(TimeSpan.FromSeconds(1));
        // 12 bytes is over the 10-byte limit, so the oldest entry (a) goes.
        cache.Store(Tmdb("c"), new byte[4]);
        Assert.Equal(new HashSet<string> { ArtworkDiskCache.Key(Tmdb("b")), ArtworkDiskCache.Key(Tmdb("c")) }, storage.Keys);
    }

    [Fact]
    public void ReadingRefreshesRecency()
    {
        var clock = new TestClock(DateTimeOffset.FromUnixTimeSeconds(1000));
        var storage = new MemoryStorage();
        var cache = new ArtworkDiskCache(storage, 10, clock);
        cache.Store(Tmdb("a"), new byte[4]);
        clock.Advance(TimeSpan.FromSeconds(1));
        cache.Store(Tmdb("b"), new byte[4]);
        clock.Advance(TimeSpan.FromSeconds(1));
        _ = cache.Get(Tmdb("a"));
        clock.Advance(TimeSpan.FromSeconds(1));
        cache.Store(Tmdb("c"), new byte[4]);
        Assert.Equal(new HashSet<string> { ArtworkDiskCache.Key(Tmdb("a")), ArtworkDiskCache.Key(Tmdb("c")) }, storage.Keys);
    }

    [Fact]
    public void NothingEvictedWithinLimit()
    {
        var storage = new MemoryStorage();
        var cache = new ArtworkDiskCache(storage, 100);
        foreach (var name in new[] { "a", "b", "c" }) cache.Store(Tmdb(name), new byte[10]);
        Assert.Equal(3, storage.Keys.Count);
    }

    [Fact]
    public void DefaultLimitIsNamedAndPositive()
    {
        Assert.Equal(256L * 1024 * 1024, ArtworkDiskCache.DefaultByteLimit);
        Assert.Equal("Artwork", ArtworkDiskCache.FolderName);
        Assert.EndsWith(Path.DirectorySeparatorChar + "Artwork", ArtworkDiskCache.DefaultDirectory());
    }

    [Fact]
    public void FileStorageRoundTripAndEviction()
    {
        using var temp = new TemporaryDirectory();
        var directory = Path.Combine(temp.Path, "art");
        var clock = new TestClock(DateTimeOffset.FromUnixTimeSeconds(1000));
        var cache = new ArtworkDiskCache(new FileArtworkCacheStorage(directory), 8, clock);
        cache.Store(Tmdb("a"), Enumerable.Repeat((byte)1, 4).ToArray());
        clock.Advance(TimeSpan.FromSeconds(1));
        cache.Store(Tmdb("b"), Enumerable.Repeat((byte)2, 4).ToArray());
        clock.Advance(TimeSpan.FromSeconds(1));
        cache.Store(Tmdb("c"), Enumerable.Repeat((byte)3, 4).ToArray());

        var remaining = Directory.GetFiles(directory).Select(Path.GetFileName).Order().ToList();
        Assert.Equal(new[] { ArtworkDiskCache.Key(Tmdb("b")), ArtworkDiskCache.Key(Tmdb("c")) }.Order(), remaining);
        Assert.Equal(Enumerable.Repeat((byte)3, 4).ToArray(), cache.Get(Tmdb("c")));
    }

    // ---------- Loader ----------

    private static ArtworkLoader Loader(FakeHttpHandler handler, out MemoryStorage storage)
    {
        storage = new MemoryStorage();
        return new ArtworkLoader(new ArtworkDiskCache(storage), handler.Client());
    }

    private static HttpResponseMessage Image(byte[] data, string type = "image/jpeg")
    {
        var response = new HttpResponseMessage(HttpStatusCode.OK) { Content = new ByteArrayContent(data) };
        response.Content.Headers.ContentType = new MediaTypeHeaderValue(type);
        return response;
    }

    [Fact]
    public async Task LoaderRefusesDisallowedRemoteWithoutNetwork()
    {
        var handler = new FakeHttpHandler(_ => Task.FromResult(Image([1])));
        var loader = Loader(handler, out _);
        foreach (var url in new[] { "http://image.tmdb.org/a.jpg", "https://evil.example/a.jpg" })
        {
            var error = await Assert.ThrowsAsync<ArtworkLoadException>(() => loader.DataAsync(new Uri(url)));
            Assert.Equal(ArtworkLoadError.DisallowedUrl, error.Error);
        }
        Assert.Empty(handler.Requests);
    }

    [Fact]
    public async Task LoaderReadsLocalFilesWithoutCache()
    {
        using var temp = new TemporaryDirectory();
        var file = Path.Combine(temp.Path, "poster.jpg");
        await File.WriteAllBytesAsync(file, [9, 8, 7]);
        var loader = Loader(new FakeHttpHandler(_ => Task.FromResult(Image([1]))), out var storage);
        Assert.Equal(new byte[] { 9, 8, 7 }, await loader.DataAsync(new Uri(file)));
        Assert.Empty(storage.Keys);
    }

    [Fact]
    public async Task LoaderFetchesOnceThenServesFromCache()
    {
        var handler = new FakeHttpHandler(_ => Task.FromResult(Image([5, 6])));
        var loader = Loader(handler, out var storage);
        Assert.Equal(new byte[] { 5, 6 }, await loader.DataAsync(Tmdb("a")));
        Assert.Equal(new byte[] { 5, 6 }, await loader.DataAsync(Tmdb("a")));
        var request = Assert.Single(handler.Requests);
        Assert.Equal("image/*", request.Header("Accept"));
        Assert.Null(request.Header("Cookie"));
        Assert.Null(request.Header("Authorization"));
        Assert.Single(storage.Keys);
    }

    [Fact]
    public async Task LoaderRejectsBadStatusNonImagesAndOversizedBodies()
    {
        var statuses = new FakeHttpHandler(_ => Task.FromResult(new HttpResponseMessage(HttpStatusCode.NotFound)));
        Assert.Equal(ArtworkLoadError.BadResponse, (await Assert.ThrowsAsync<ArtworkLoadException>(() => Loader(statuses, out _).DataAsync(Tmdb("a")))).Error);
        var html = new FakeHttpHandler(_ => Task.FromResult(Image([1], "text/html")));
        Assert.Equal(ArtworkLoadError.NotImage, (await Assert.ThrowsAsync<ArtworkLoadException>(() => Loader(html, out _).DataAsync(Tmdb("a")))).Error);
        var large = new FakeHttpHandler(_ => Task.FromResult(Image(new byte[ArtworkLoader.MaxImageBytes + 1])));
        var loader = Loader(large, out var storage);
        Assert.Equal(ArtworkLoadError.TooLarge, (await Assert.ThrowsAsync<ArtworkLoadException>(() => loader.DataAsync(Tmdb("a")))).Error);
        Assert.Empty(storage.Keys);
    }

    [Fact]
    public async Task LoaderRefusesRedirectsOutsideTheAllowlist()
    {
        var handler = new FakeHttpHandler(request =>
        {
            var redirect = new HttpResponseMessage(HttpStatusCode.Found);
            redirect.Headers.Location = new Uri("https://evil.example/steal.jpg");
            return Task.FromResult(redirect);
        });
        var error = await Assert.ThrowsAsync<ArtworkLoadException>(() => Loader(handler, out _).DataAsync(Tmdb("a")));
        Assert.Equal(ArtworkLoadError.BadResponse, error.Error);
        Assert.DoesNotContain(handler.Requests, r => r.Url.Host == "evil.example");
    }

    [Fact]
    public async Task FirstAvailableSkipsFailuresAndStopsAtTheTitleCard()
    {
        var handler = new FakeHttpHandler(request => Task.FromResult(
            request.RequestUri!.AbsolutePath.EndsWith("good.jpg", StringComparison.Ordinal)
                ? Image([1, 2, 3])
                : new HttpResponseMessage(HttpStatusCode.NotFound)));
        var loader = Loader(handler, out _);
        var candidates = new[]
        {
            ArtworkCandidate.Image(ArtworkOrigin.TmdbPoster, Tmdb("bad")),
            ArtworkCandidate.Image(ArtworkOrigin.TmdbBackdrop, Tmdb("good")),
            ArtworkCandidate.TitleCard,
        };
        var loaded = await loader.FirstAvailableAsync(candidates);
        Assert.Equal(ArtworkOrigin.TmdbBackdrop, loaded!.Candidate.Origin);
        Assert.Equal(new byte[] { 1, 2, 3 }, loaded.Data);
        Assert.Null(await loader.FirstAvailableAsync([ArtworkCandidate.Image(ArtworkOrigin.TmdbPoster, Tmdb("bad")), ArtworkCandidate.TitleCard]));
        Assert.Null(await loader.FirstAvailableAsync(candidates, data => data.Length > 100));
        Assert.Null(await loader.FirstAvailableAsync([ArtworkCandidate.TitleCard]));
    }
}
