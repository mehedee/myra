using System.Diagnostics;
using System.Net;
using System.Text;
using Myra.Core.Torrents;

namespace Myra.Core.Tests;

/// Torrent search, ported from the Mac's TorrentSearchTests. Requests are answered in process by host.
public sealed class TorrentSearchTests : IDisposable
{
    private static readonly string HashA = new('a', 40);
    private static readonly string HashB = new('b', 40);
    private static readonly string HashC = new('c', 40);

    private const string Caps = """<caps><searching><search available="yes"/><tv-search available="yes"/><movie-search available="yes"/><audio-search available="no"/></searching></caps>""";
    private const string Unauthorized = """<error code="100" description="Incorrect user credentials"/>""";

    private readonly string _root = Path.Combine(Path.GetTempPath(), "Myra-torrent-search-" + Guid.NewGuid());
    private readonly Dictionary<string, Func<Uri, Task<HttpResponseMessage>>> _hosts = [];
    private readonly FakeHttpHandler _handler;
    private readonly InMemorySecretStore _secrets = new();

    public TorrentSearchTests()
    {
        Directory.CreateDirectory(_root);
        _handler = new FakeHttpHandler(request => _hosts.TryGetValue(request.RequestUri!.Host, out var reply)
            ? reply(request.RequestUri)
            : throw new HttpRequestException("unreachable"));
    }

    public void Dispose()
    {
        if (Directory.Exists(_root)) Directory.Delete(_root, true);
    }

    private void Serve(string host, int status, string body) => _hosts[host] = _ => Task.FromResult(FakeHttpHandler.Text(status, body, "application/xml"));

    private static string Item(string title, string? hash = null, int? seeders = null, int? peers = null, long? size = null, string? magnet = null, string? link = null)
    {
        var xml = new StringBuilder($"<item><title>{title}</title><pubDate>Mon, 05 Oct 2026 10:00:00 +0000</pubDate>");
        if (link is not null) xml.Append($"""<enclosure url="{link}" length="{size ?? 0}" type="application/x-bittorrent"/>""");
        void Attr(string name, object? value)
        {
            if (value is not null) xml.Append($"""<torznab:attr name="{name}" value="{value}"/>""");
        }
        Attr("infohash", hash);
        Attr("magneturl", magnet);
        Attr("seeders", seeders);
        Attr("peers", peers);
        Attr("size", size);
        return xml.Append("</item>").ToString();
    }

    private static string Rss(params string[] items) =>
        """<?xml version="1.0"?><rss version="2.0" xmlns:torznab="http://torznab.com/schemas/2015/feed"><channel><title>x</title>"""
        + string.Concat(items) + "</channel></rss>";

    private static string Valid => Rss(
        Item("Sintel 2010 1080p BluRay", HashA, 40, 55, 1_500_000_000, link: "https://idx.example/dl?id=1&amp;passkey=SECRETPASS"),
        Item("Sintel 2010 720p", seeders: 8, peers: 9, size: 700_000_000, magnet: $"magnet:?xt=urn:btih:{HashB}&amp;dn=Sintel"));

    private static TorrentIndexer Indexer(string name = "Fixture", string host = "idx.example") =>
        new(Guid.NewGuid(), name, TorrentIndexerKind.Torznab, new Uri($"https://{host}/api"), true);

    private static TorrentSearchResult Result(string title, string indexer = "A", int? seeders = null, long? size = null, string? hash = null, string? id = null) =>
        new(id ?? indexer + title, title, Guid.NewGuid(), indexer) { Seeders = seeders, Size = size, Infohash = hash };

    private TorrentDiscovery Store(string file = "sources.json") =>
        new(new TorrentDiscoveryService(_handler.Client()), _secrets, Path.Combine(_root, file));

    [Fact]
    public void PasskeysStayOutOfCopiedLinksAndPrivateTorrentsKeepTheirFile()
    {
        var url = new Uri("https://idx.example/dl?passkey=SECRETPASS");
        var both = Result("Private", hash: HashA) with { TorrentUrl = url };
        Assert.Null(both.ToDiscoveryItem().Magnet);
        Assert.Equal(url, both.ToDiscoveryItem().TorrentUrl);

        var magnet = $"magnet:?xt=urn:btih:{HashA}&tr=https%3A%2F%2Ftracker.example%2FSECRETPASS%2Fannounce";
        var supplied = Result("Private", hash: HashA) with { Magnet = magnet };
        Assert.DoesNotContain("SECRETPASS", supplied.ShareableMagnet);
        Assert.Equal(magnet, supplied.ToDiscoveryItem().Magnet);
    }

    [Fact]
    public async Task ARemovedIndexerTakesItsResultsAndAFailedRemovalKeepsTheKey()
    {
        Serve("one.example", 200, Rss(Item("Sintel 2010 1080p", HashA, 5, link: "https://one.example/dl")));
        Serve("two.example", 200, Rss(Item("Sintel 2010 1080p", HashA, 9), Item("Sintel 2010 720p", HashB, 3)));
        var store = Store();
        store.SetEnabled(TorrentIndexer.InternetArchiveId, false);
        store.SetEnabled(TorrentIndexer.BlenderId, false);
        var one = store.AddSource("One", "https://one.example/api", "KEY1");
        store.AddSource("Two", "https://two.example/api", "KEY2");
        await store.Search.Search("sintel");
        Assert.Equal(2, store.Search.Collected.Count);

        var file = Path.Combine(_root, "sources.json");
        var saved = File.ReadAllText(file);
        File.Delete(file);
        Directory.CreateDirectory(Path.Combine(file, "held")); // the list cannot be written
        Assert.ThrowsAny<Exception>(() => store.RemoveSource(one.Id));
        Assert.Equal("KEY1", _secrets.Read(one.SecretName));
        Assert.Equal(2, store.Sources.Count);
        Directory.Delete(file, true);
        File.WriteAllText(file, saved);

        store.RemoveSource(one.Id);
        Assert.Equal("", _secrets.Read(one.SecretName));
        Assert.All(store.Search.Collected, r => Assert.Null(r.TorrentUrl));
        Assert.All(store.Search.Collected, r => Assert.Empty(r.AlsoFrom));
        Assert.Equal(2, store.Search.Collected.Count);
    }

    [Fact]
    public void AKeyIsRemovedBeforeALongMessageIsCut()
    {
        var failure = new TorrentSearchFailure(TorrentSearchFailureKind.Provider, 900, new string('x', 155) + "SECRETKEY").Without("SECRETKEY");
        Assert.DoesNotContain("SECRE", failure.Message);
    }

    private static Dictionary<string, string> Query(Uri url) =>
        url.Query.TrimStart('?').Split('&', StringSplitOptions.RemoveEmptyEntries)
            .Select(p => p.Split('=', 2))
            .ToDictionary(p => Uri.UnescapeDataString(p[0]), p => Uri.UnescapeDataString(p[1]));

    private static TorznabFeed Parse(string xml, TorrentIndexer? indexer = null) => TorznabParser.Parse(Encoding.UTF8.GetBytes(xml), indexer ?? Indexer());

    [Fact]
    public void ParsesSeedersPeersSizeInfohashAndMagnet()
    {
        var feed = Parse(Valid);
        Assert.Equal(2, feed.Results.Count);
        var first = feed.Results[0];
        Assert.Equal(40, first.Seeders);
        Assert.Equal(15, first.Leechers);
        Assert.Equal(1_500_000_000, first.Size);
        Assert.Equal(HashA, first.Infohash);
        Assert.NotNull(first.TorrentUrl);
        Assert.NotNull(first.Published);
        Assert.Equal(TorrentQuality.P1080, first.Quality);
        // The passkey link is kept for the fetch only: never in the source link or the magnet.
        Assert.DoesNotContain("SECRET", first.SourceUrl!.AbsoluteUri);
        Assert.DoesNotContain("SECRET", first.ShareableMagnet);
        Assert.Contains("urn:btih:" + HashA, first.ShareableMagnet);
        Assert.Equal(HashB, feed.Results[1].Infohash);
        Assert.Equal($"magnet:?xt=urn:btih:{HashB}&dn=Sintel", feed.Results[1].Magnet);
        Assert.All(feed.Results, r => Assert.Equal("Fixture", r.IndexerName));
    }

    [Fact]
    public void ParsesCapabilitiesAndNormalisesBase32()
    {
        Assert.Equal(["search", "TV", "movies"], Parse(Caps).Capabilities);
        Assert.Equal(new string('0', 40), TorznabParser.NormalizedInfohash(new string('a', 32)));
        Assert.Null(TorznabParser.NormalizedInfohash("not-a-hash"));
        Assert.Equal(HashA, TorznabParser.NormalizedInfohash(HashA.ToUpperInvariant()));
    }

    [Fact]
    public void BrokenItemsAreSkippedAndGoodOnesKept()
    {
        var feed = Parse(Rss(Item("Good one 1080p", HashA, 3), "<item><title></title></item>", "<item><title>No link at all</title></item>",
            Item("Unsafe link", link: "file:///etc/passwd"), Item("Plain HTTP", link: "http://public.example/a.torrent"), Item("Second good", HashB, 1)));
        Assert.Equal(["Good one 1080p", "Second good"], feed.Results.Select(r => r.Title));
        Assert.False(feed.Truncated);
    }

    [Fact]
    public void TruncatedFeedKeepsEarlierItemsButAnEmptyOneFails()
    {
        var full = Rss(Item("Kept", HashA, 2), Item("Cut", HashB));
        var feed = Parse(full[..^60]);
        Assert.Equal(["Kept"], feed.Results.Select(r => r.Title));
        Assert.True(feed.Truncated);
        Assert.Throws<TorrentSearchFailure>(() => Parse("<rss><channel><item><title>x"));
    }

    [Theory]
    [InlineData("<html><body>Login</body></html>", TorrentSearchFailureKind.NotTorznab)]
    [InlineData("this is not xml", TorrentSearchFailureKind.NotTorznab)]
    [InlineData("", TorrentSearchFailureKind.NotTorznab)]
    [InlineData(Unauthorized, TorrentSearchFailureKind.BadKey)]
    [InlineData("<error code=\"201\" description=\"Incorrect parameter\"/>", TorrentSearchFailureKind.Provider)]
    [InlineData("<!DOCTYPE rss [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><rss>&x;</rss>", TorrentSearchFailureKind.NotTorznab)]
    public void HostileResponsesBecomeClearFailures(string body, TorrentSearchFailureKind kind)
    {
        var failure = Assert.Throws<TorrentSearchFailure>(() => Parse(body));
        Assert.Equal(kind, failure.Kind);
        Assert.NotEmpty(failure.Message);
    }

    [Fact]
    public void OversizedResponsesAreRefusedAndEveryFailureHasAMessage()
    {
        Assert.Equal(TorrentSearchFailureKind.TooLarge,
            Assert.Throws<TorrentSearchFailure>(() => Parse(new string('x', TorznabParser.MaximumBytes + 1))).Kind);
        Assert.All(Enum.GetValues<TorrentSearchFailureKind>(), kind => Assert.NotEmpty(new TorrentSearchFailure(kind).Message));
    }

    [Fact]
    public async Task NothingIsSentUntilSearchAndShortQueriesAreRefusedLocally()
    {
        Serve("quiet.example", 200, Valid);
        var store = Store();
        store.AddSource("Quiet", "https://quiet.example/api", "k");
        await store.Search.Search("x");
        Assert.NotNull(store.Search.Notice);
        await store.Search.Search(new string('q', 201));
        Assert.Equal("Keep the search under 200 characters.", store.Search.Notice);
        Assert.Equal(TorrentSearchPhase.Idle, store.Search.Phase);
        Assert.Empty(_handler.Requests);
    }

    [Fact]
    public async Task ParallelSearchGivesPartialResultsAndAStatusPerIndexer()
    {
        Serve("good.example", 200, Valid);
        Serve("badkey.example", 401, "");
        Serve("junk.example", 200, "<html>nope</html>");
        _hosts["slow.example"] = _ => new TaskCompletionSource<HttpResponseMessage>().Task;
        var store = Store();
        store.AddSource("Good", "https://good.example/api", "GOODKEY");
        store.AddSource("BadKey", "https://badkey.example/api", "k");
        store.AddSource("Slow", "https://slow.example/api", "k");
        store.AddSource("Junk", "https://junk.example/api", "k");
        store.Search.Engine.Timeout = TimeSpan.FromMilliseconds(400);
        var timer = Stopwatch.StartNew();
        var search = store.Search.Search("Sintel");
        Assert.Equal(TorrentSearchPhase.Searching, store.Search.Phase);
        await search;
        // The hung indexer times out on its own deadline and does not hold the others.
        Assert.True(timer.Elapsed < TimeSpan.FromSeconds(5));
        Assert.Equal(TorrentSearchPhase.Done, store.Search.Phase);
        var failures = store.Search.Failed.ToDictionary(s => s.Name, s => s.Failure!.Kind);
        Assert.Equal(TorrentSearchFailureKind.BadKey, failures["BadKey"]);
        Assert.Equal(TorrentSearchFailureKind.Timeout, failures["Slow"]);
        Assert.Equal(TorrentSearchFailureKind.NotTorznab, failures["Junk"]);
        Assert.Equal(TorrentSearchFailureKind.Unreachable, failures["Internet Archive"]);
        Assert.Equal(4, failures.Count);
        Assert.Equal(["Blender Open Movies", "Good"], store.Search.Collected.Select(r => r.IndexerName).Distinct().Order());
        var sent = Query(_handler.Requests.Single(r => r.Url.Host == "good.example").Url);
        Assert.Equal("GOODKEY", sent["apikey"]);
        Assert.Equal("Sintel", sent["q"]);
        Assert.Equal("50", sent["limit"]);
    }

    [Fact]
    public async Task RetryAsksOnlyFailedIndexersAndMergesResults()
    {
        Serve("steady.example", 200, Rss(Item("Steady 1080p", HashA, 5)));
        Serve("flaky.example", 503, "");
        var store = Store();
        store.SetEnabled(TorrentIndexer.InternetArchiveId, false);
        store.SetEnabled(TorrentIndexer.BlenderId, false);
        store.AddSource("Steady", "https://steady.example/api", "k");
        store.AddSource("Flaky", "https://flaky.example/api", "k");
        await store.Search.Search("movie");
        Assert.Equal(["Steady 1080p"], store.Search.Collected.Select(r => r.Title));
        var failed = Assert.Single(store.Search.Failed);
        Assert.Equal("Flaky", failed.Name);
        Assert.Equal("The indexer returned HTTP 503.", failed.Failure!.Message);
        Serve("flaky.example", 200, Rss(Item("Flaky 720p", HashB, 9)));
        await store.Search.RetryFailed();
        Assert.Single(_handler.Requests, r => r.Url.Host == "steady.example");
        Assert.Equal(["Flaky 720p", "Steady 1080p"], store.Search.Collected.Select(r => r.Title).Order());
        Assert.Empty(store.Search.Failed);
    }

    [Fact]
    public async Task CancelKeepsWhatArrivedAndIgnoresLateAnswers()
    {
        var late = new TaskCompletionSource<HttpResponseMessage>();
        _hosts["late.example"] = _ => late.Task;
        var store = Store();
        store.SetEnabled(TorrentIndexer.InternetArchiveId, false);
        store.AddSource("Late", "https://late.example/api", "k");
        var search = store.Search.Search("Sintel");
        while (store.Search.Collected.Count == 0) await Task.Delay(5);
        store.Search.Cancel();
        late.TrySetResult(FakeHttpHandler.Text(200, Valid, "application/xml"));
        await search;
        Assert.Equal(TorrentSearchPhase.Done, store.Search.Phase);
        Assert.Equal(["Sintel"], store.Search.Collected.Select(r => r.Title));
        Assert.Empty(store.Search.Failed);
    }

    [Fact]
    public async Task TurnedOffIndexersAreNotQueried()
    {
        Serve("off.example", 200, Valid);
        var store = Store();
        var source = store.AddSource("Off", "https://off.example/api", "k");
        store.SetEnabled(source.Id, false);
        store.SetEnabled(TorrentIndexer.InternetArchiveId, false);
        store.SetEnabled(TorrentIndexer.BlenderId, false);
        await store.Search.Search("sintel");
        Assert.Equal("Turn on at least one indexer to search.", store.Search.Notice);
        Assert.Empty(_handler.Requests);
    }

    [Fact]
    public async Task InternetArchiveAndBlenderAreBuiltIn()
    {
        Serve("archive.org", 200, """{"response":{"docs":[{"identifier":"sintel-pd","title":"Sintel (open)","licenseurl":"https://creativecommons.org/licenses/by/3.0/"},{"identifier":"closed","title":"Closed","licenseurl":"https://example.org/x"}]}}""");
        var store = Store();
        await store.Search.Search("sintel");
        Assert.Equal("/advancedsearch.php", Assert.Single(_handler.Requests).Url.AbsolutePath);
        var archive = store.Search.Collected.Single(r => r.ArchiveId == "sintel-pd");
        Assert.True(archive.IsActionable);
        Assert.NotNull(archive.License);
        Assert.Equal("sintel-pd", archive.ToDiscoveryItem().ArchiveId);
        var blender = store.Search.Collected.Single(r => r.IndexerName == "Blender Open Movies");
        Assert.Equal("Sintel", blender.Title);
        Assert.Equal("webtorrent.io", blender.TorrentUrl!.Host);
        Assert.Null(blender.ShareableMagnet);
    }

    [Fact]
    public async Task TestConnectionReportsCapabilitiesAndMapsFailuresWithoutTheKey()
    {
        _hosts["ok.example"] = url => Task.FromResult(FakeHttpHandler.Text(200, Query(url)["apikey"] switch
        {
            "good" => Caps,
            "echo-me" => $"""<error code="900" description="bad request apikey=echo-me"/>""",
            _ => Unauthorized,
        }, "application/xml"));
        var engine = Store().Search.Engine;
        var outcome = await engine.TestAsync("https://ok.example/api", " good ");
        Assert.Equal(["search", "TV", "movies"], outcome.Capabilities);
        Assert.Equal("caps", Query(_handler.Requests[0].Url)["t"]);
        var wrong = await Assert.ThrowsAsync<TorrentSearchFailure>(() => engine.TestAsync("https://ok.example/api", "wrong"));
        Assert.Equal(TorrentSearchFailureKind.BadKey, wrong.Kind);
        var echoed = await Assert.ThrowsAsync<TorrentSearchFailure>(() => engine.TestAsync("https://ok.example/api", "echo-me"));
        Assert.DoesNotContain("echo-me", echoed.Message);
        var plain = await Assert.ThrowsAsync<TorrentSearchFailure>(() => engine.TestAsync("http://public.example/api", "x"));
        Assert.Equal(TorrentSearchFailureKind.InvalidEndpoint, plain.Kind);
        Assert.DoesNotContain(_handler.Requests, r => r.Url.Host == "public.example");
    }

    [Fact]
    public async Task RedirectsAwayFromTheIndexerAreNotFollowed()
    {
        _hosts["moved.example"] = _ => Task.FromResult(new HttpResponseMessage(HttpStatusCode.Redirect)
        {
            Content = new StringContent(""),
            Headers = { Location = new Uri("https://evil.example/api") },
        });
        var failure = await Assert.ThrowsAsync<TorrentSearchFailure>(() => Store().Search.Engine.TestAsync("https://moved.example/api", "key"));
        Assert.Equal(TorrentSearchFailureKind.Http, failure.Kind);
        Assert.DoesNotContain(_handler.Requests, r => r.Url.Host == "evil.example");
    }

    [Fact]
    public void DeduplicationKeepsTheBestSeededEntryAndFillsItsLinks()
    {
        var a = Result("Sintel 1080p", "A", 5, hash: HashA) with { TorrentUrl = new Uri("https://a.example/dl") };
        var b = Result("Sintel.1080p.x264", "B", 30, hash: HashA) with { Magnet = "magnet:?xt=urn:btih:" + HashA };
        var merged = TorrentSearchDeduper.Merge([a, Result("Other", seeders: 1, hash: HashC), b]);
        Assert.Equal([HashA, HashC], merged.Select(r => r.Infohash));
        Assert.Equal("B", merged[0].IndexerName);
        Assert.Equal(30, merged[0].Seeders);
        Assert.Equal("a.example", merged[0].TorrentUrl!.Host);
        Assert.Equal(["A"], merged[0].AlsoFrom);
        var first = Result("Some Movie (2020)", "A", 2, 100);
        Assert.Single(TorrentSearchDeduper.Merge([first, Result("some.movie.2020", "B", 9, 100)]));
        Assert.Equal(2, TorrentSearchDeduper.Merge([first, Result("some.movie.2020", "B", 9, 200, id: "x")]).Count);
    }

    [Theory]
    [InlineData("Movie.2020.2160p.WEB", TorrentQuality.P2160)]
    [InlineData("Movie 4K HDR", TorrentQuality.P2160)]
    [InlineData("Movie (2020) 1080p", TorrentQuality.P1080)]
    [InlineData("Movie_720p_x265", TorrentQuality.P720)]
    [InlineData("Movie 480p", TorrentQuality.P480)]
    [InlineData("Movie 1080 pages", null)]
    [InlineData("Movie 21080p0", null)]
    [InlineData("Sintel", null)]
    public void QualityIsReadFromTheTitle(string title, TorrentQuality? expected) => Assert.Equal(expected, TorrentQualities.Parse(title));

    [Fact]
    public void FiltersAndSortOrders()
    {
        TorrentSearchResult[] all =
        [
            Result("Alpha 1080p", seeders: 10, size: 500), Result("Beta 720p", seeders: 100, size: 100),
            Result("Gamma 2160p", seeders: 0, size: 900), Result("Delta", seeders: 50, size: 300), Result("Open film 1080p", "Archive"),
        ];
        string[] Titles(TorrentSearchFilter filter) => [.. filter.Apply(all).Select(r => r.Title)];
        var filter = new TorrentSearchFilter();
        Assert.Equal(["Beta 720p", "Delta", "Alpha 1080p", "Open film 1080p"], Titles(filter));
        Assert.Equal(["Alpha 1080p", "Delta", "Beta 720p", "Open film 1080p"], Titles(filter with { Sort = TorrentSearchSort.Size }));
        Assert.Equal(["Alpha 1080p", "Beta 720p", "Delta", "Open film 1080p"], Titles(filter with { Sort = TorrentSearchSort.Name }));
        var strict = filter with { Sort = TorrentSearchSort.Name, MinimumSeeders = 20 };
        Assert.Equal(["Beta 720p", "Delta", "Open film 1080p"], Titles(strict));
        Assert.Equal(["Open film 1080p"], Titles(strict with { Qualities = new HashSet<TorrentQuality> { TorrentQuality.P1080 } }));
        var two = filter with { Sort = TorrentSearchSort.Name, Qualities = new HashSet<TorrentQuality> { TorrentQuality.P1080, TorrentQuality.P2160 } };
        Assert.Equal(["Alpha 1080p", "Open film 1080p"], Titles(two));
        Assert.False(two.IsDefault);
        Assert.True(filter.IsDefault);
    }

    [Fact]
    public void MagnetIsBuiltFromTheInfoHash()
    {
        var item = Result("Sintel & Co", hash: HashA);
        Assert.StartsWith("magnet:?xt=urn:btih:" + HashA, item.ShareableMagnet);
        Assert.True(TorrentIdentity.FromMagnet(item.ShareableMagnet!).IsV1);
        Assert.Null(Result("No hash").ShareableMagnet);
        Assert.False(Result("No hash").IsActionable);
    }

    [Theory]
    [InlineData(" ", "https://x.example/api", "Give the indexer a name.")]
    [InlineData("N", "http://public.example/api", "Use an HTTPS address")]
    [InlineData("N", "https://x.example/api?apikey=abc", "Use an HTTPS address")]
    [InlineData("N", "https://u:p@x.example/api", "Use an HTTPS address")]
    [InlineData("mine", "https://other.example/api", "already exists")]
    [InlineData("Other", "https://mine.example/api", "already exists")]
    [InlineData("internet archive", "https://other.example/api", "already exists")]
    [InlineData("Local", "http://localhost:9117/api", null)]
    public void NewIndexersAreValidated(string name, string url, string? problem)
    {
        var store = Store();
        store.AddSource("Mine", "https://mine.example/api", "k");
        if (problem is null) Assert.Null(store.Problem(name, url));
        else Assert.Contains(problem, store.Problem(name, url));
    }

    [Fact]
    public void TheListKeepsNoKeysAndSurvivesAReload()
    {
        var store = Store();
        var added = store.AddSource("Jackett", "http://localhost:9117/api/v2.0/indexers/all/results/torznab/", "  TOPSECRET  ");
        Assert.Equal("TOPSECRET", _secrets.Read(added.SecretName));
        Assert.DoesNotContain("TOPSECRET", File.ReadAllText(Path.Combine(_root, "sources.json")));
        store.SetEnabled(TorrentIndexer.InternetArchiveId, false);
        store.SetEnabled(added.Id, false);

        var reloaded = Store();
        reloaded.Load();
        Assert.Equal([false, true, false], reloaded.Indexers.Select(i => i.Enabled));
        reloaded.RemoveSource(added.Id);
        Assert.Equal("", _secrets.Read(added.SecretName));
        reloaded.RemoveSource(TorrentIndexer.BlenderId);
        Assert.Equal(2, reloaded.Indexers.Count);

        for (var i = 0; i < TorrentDiscovery.MaximumSources; i++) reloaded.AddSource("N" + i, $"https://h{i}.example/api", "");
        Assert.Contains("up to 10", reloaded.Problem("One more", "https://z.example/api"));
    }

    [Fact]
    public void SourcesSavedByAnOlderVersionStayOn()
    {
        var id = Guid.NewGuid();
        File.WriteAllText(Path.Combine(_root, "sources.json"), $$"""[{"id":"{{id.ToString().ToUpperInvariant()}}","name":"Old","endpoint":"https://old.example/api"}]""");
        var store = Store();
        store.Load();
        var old = store.Indexers[^1];
        Assert.Equal((id, "Old", true), (old.Id, old.Name, old.Enabled));
    }
}
