using System.Text;
using Myra.Core.Torrents;

namespace Myra.Core.Tests;

/// Discovery parsing and source rules. Network requests go to the in-process FakeHttpHandler only.
public sealed class TorrentDiscoveryTests : IDisposable
{
    private readonly string _root = Path.Combine(Path.GetTempPath(), "Myra-torrent-discovery-" + Guid.NewGuid());

    public void Dispose()
    {
        if (Directory.Exists(_root)) Directory.Delete(_root, true);
    }

    private static Dictionary<string, string> Query(Uri url) =>
        url.Query.TrimStart('?').Split('&', StringSplitOptions.RemoveEmptyEntries)
            .Select(p => p.Split('=', 2))
            .GroupBy(p => Uri.UnescapeDataString(p[0]))
            .ToDictionary(g => g.Key, g => Uri.UnescapeDataString(g.First()[1]));

    [Fact]
    public void SourceValidationSeparatesKeysAndRejectsUnsafeTransports()
    {
        Assert.Equal("index.example", TorznabSource.ValidatedEndpoint("https://index.example/api").Host);
        Assert.Equal(9117, TorznabSource.ValidatedEndpoint("http://127.0.0.1:9117/api").Port);
        Assert.Equal(9117, TorznabSource.ValidatedEndpoint("http://localhost:9117/api").Port);
        foreach (var invalid in new[]
        {
            "http://public.example/api", "https://user:secret@index.example/api", "https://index.example/api?apikey=secret",
            "https://index.example/api?passkey=1", "file:///tmp/api", "https://index.example/api#fragment", "ftp://index.example/", "not a url",
        })
            Assert.Throws<TorrentException>(() => TorznabSource.ValidatedEndpoint(invalid));
        var source = new TorznabSource(Guid.NewGuid(), "Test", new Uri("https://index.example/api?custom=1&t=caps"));
        var query = Query(TorrentDiscoveryService.TorznabUrl(source, "fixture + key", "Series & Episode", 2));
        Assert.Equal("20", query["offset"]);
        Assert.Equal("fixture + key", query["apikey"]);
        Assert.Equal("Series & Episode", query["q"]);
        Assert.Equal("search", query["t"]);
        Assert.Equal("1", query["custom"]);
    }

    [Fact]
    public void ArchiveParsingKeepsDeclaredOpenLicensesAndSafeIdentifiers()
    {
        var data = Encoding.UTF8.GetBytes("""
            {"response":{"docs":[
              {"identifier":"open-movie","title":"Movie","licenseurl":"https://creativecommons.org/licenses/by/4.0/"},
              {"identifier":"public-domain","title":"PD","licenseurl":["http://creativecommons.org/publicdomain/mark/1.0/"]},
              {"identifier":"../bad","title":"Bad","licenseurl":"https://creativecommons.org/licenses/by/4.0/"},
              {"identifier":"closed","title":"Closed","licenseurl":"https://example.org/closed"},
              {"identifier":"lookalike","title":"Lookalike","licenseurl":"https://creativecommons.org.evil.example/licenses/by/4.0/"},
              {"identifier":"other-path","title":"Other","licenseurl":"https://creativecommons.org/about/"},
              {"identifier":"missing","title":"Missing"}]}}
            """);
        var items = TorrentDiscoveryService.ParseArchive(data);
        Assert.Equal(["open-movie", "public-domain"], items.Select(i => i.ArchiveId));
        Assert.Null(items[0].TorrentUrl);
        Assert.Equal("Internet Archive", items[0].Provider);
        var url = TorrentDiscoveryService.ArchiveUrl("movie\" OR licenseurl:*", 1);
        Assert.Equal("mediatype:movies AND licenseurl:* AND title:\"movie\\\" OR licenseurl:*\"", Query(url)["q"]);
        Assert.Throws<TorrentException>(() => TorrentDiscoveryService.ParseArchive("{}"u8.ToArray()));
        Assert.Throws<TorrentException>(() => TorrentDiscoveryService.ParseArchive("not json"u8.ToArray()));
    }

    [Fact]
    public void TorznabMagnetAndEnclosureParsingRejectsEntities()
    {
        var source = new TorznabSource(Guid.NewGuid(), "Fixture", new Uri("https://index.example/api"));
        var hash = new string('b', 40);
        var xml = $"""
            <rss xmlns:torznab="http://torznab.com/schemas/2015/feed"><channel>
            <item><title>Episode 1 &amp; more</title><enclosure url="https://index.example/get?id=2&amp;apikey=fixture" type="application/x-bittorrent" length="4096"/><torznab:attr name="magneturl" value="magnet:?xt=urn:btih:{hash}"/><torznab:attr name="seeders" value="5"/></item>
            <item><title>Episode 2</title><enclosure url="https://index.example/get?id=3&amp;apikey=fixture" type="application/x-bittorrent" length="8192"/></item>
            <item><title>Not torrent</title><enclosure url="file:///etc/passwd" type="text/plain"/></item>
            <item><title>Plain HTTP</title><enclosure url="http://public.example/a.torrent" type="application/x-bittorrent"/></item>
            </channel></rss>
            """;
        var items = TorrentDiscoveryService.ParseTorznab(Encoding.UTF8.GetBytes(xml), source);
        Assert.Equal(2, items.Count);
        Assert.Equal("Episode 1 & more", items[0].Title);
        Assert.Equal(5, items[0].Seeders);
        Assert.Equal(4096, items[0].Size);
        Assert.NotNull(items[0].Magnet);
        Assert.NotNull(items[1].TorrentUrl);
        Assert.Equal(source.Endpoint, items[1].SourceUrl);
        Assert.DoesNotContain("fixture", items[1].SourceUrl.AbsoluteUri);
        Assert.Equal("Rights depend on your source", items[1].License);
        Assert.Throws<TorrentException>(() => TorrentDiscoveryService.ParseTorznab(
            "<!DOCTYPE rss [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><rss>&x;</rss>"u8.ToArray(), source));
        Assert.Throws<TorrentException>(() => TorrentDiscoveryService.ParseTorznab("<error code='100'/>"u8.ToArray(), source));
        Assert.Throws<TorrentException>(() => TorrentDiscoveryService.ParseTorznab("<rss><item>"u8.ToArray(), source));
    }

    [Fact]
    public void RedirectsStayOnTheOriginOrArchiveHosts()
    {
        var origin = new Uri("https://index.example/api?t=search");
        Assert.True(TorrentDiscoveryService.AllowRedirect(origin, new Uri("https://index.example/other")));
        Assert.False(TorrentDiscoveryService.AllowRedirect(origin, new Uri("https://evil.example/")));
        Assert.False(TorrentDiscoveryService.AllowRedirect(origin, new Uri("http://index.example/api")));
        Assert.False(TorrentDiscoveryService.AllowRedirect(origin, new Uri("https://user:pw@index.example/api")));
        var archive = new Uri("https://archive.org/download/item/item.torrent");
        Assert.True(TorrentDiscoveryService.AllowRedirect(archive, new Uri("https://ia800.us.archive.org/1/item.torrent")));
        Assert.False(TorrentDiscoveryService.AllowRedirect(archive, new Uri("https://archive.org.evil.example/item.torrent")));
    }

    [Fact]
    public async Task FetchFollowsAllowedRedirectsAndBoundsTheBody()
    {
        var handler = new FakeHttpHandler(request => Task.FromResult(request.RequestUri!.AbsolutePath switch
        {
            "/start" => new HttpResponseMessage(System.Net.HttpStatusCode.Redirect) { Headers = { Location = new Uri("https://index.example/final") } },
            "/away" => new HttpResponseMessage(System.Net.HttpStatusCode.Redirect) { Headers = { Location = new Uri("https://evil.example/final") } },
            "/large" => FakeHttpHandler.Text(200, new string('x', 2000)),
            _ => FakeHttpHandler.Text(200, "ok"),
        }));
        var service = new TorrentDiscoveryService(handler.Client());
        Assert.Equal("ok"u8.ToArray(), await service.FetchAsync(new Uri("https://index.example/start")));
        await Assert.ThrowsAsync<TorrentException>(() => service.FetchAsync(new Uri("https://index.example/away")));
        await Assert.ThrowsAsync<TorrentException>(() => service.FetchAsync(new Uri("https://index.example/large"), 1000));
        await Assert.ThrowsAsync<TorrentException>(() => service.FetchAsync(new Uri("http://public.example/x")));
        Assert.DoesNotContain(handler.Requests, r => r.Url.Host == "evil.example" || r.Url.Host == "public.example");
    }

    [Fact]
    public async Task ArchiveTorrentLookupRejectsUnsafeIdentifiersAndNames()
    {
        var handler = FakeHttpHandler.ByPath(new()
        {
            ["/metadata/good/files"] = (200, """{"result":[{"name":"good_meta.xml"},{"name":"good archive.torrent"}]}"""),
            ["/metadata/nested/files"] = (200, """{"result":[{"name":"sub/evil.torrent"}]}"""),
        });
        var service = new TorrentDiscoveryService(handler.Client());
        Assert.Equal("https://archive.org/download/good/good%20archive.torrent", (await service.ArchiveTorrentAsync("good")).AbsoluteUri);
        await Assert.ThrowsAsync<TorrentException>(() => service.ArchiveTorrentAsync("nested"));
        await Assert.ThrowsAsync<TorrentException>(() => service.ArchiveTorrentAsync("../etc"));
    }

    [Fact]
    public async Task SourcesKeepKeysInTheSecretStoreAndSearchStaysEphemeral()
    {
        var secrets = new InMemorySecretStore();
        var hash = new string('c', 40);
        var handler = new FakeHttpHandler(request => Task.FromResult(FakeHttpHandler.Text(200,
            $"""<rss><channel><item><title>Fixture Show</title><torznab:attr xmlns:torznab="http://torznab.com/schemas/2015/feed" name="magneturl" value="magnet:?xt=urn:btih:{hash}"/></item></channel></rss>""",
            "application/xml")));
        var storage = Path.Combine(_root, "Sources.json");
        Directory.CreateDirectory(_root);
        var discovery = new TorrentDiscovery(new TorrentDiscoveryService(handler.Client()), secrets, storage);
        var source = discovery.AddSource("Local", "http://127.0.0.1:9117/api", " secret-key ");
        Assert.Equal("secret-key", secrets.Read(source.SecretName));
        Assert.DoesNotContain("secret-key", File.ReadAllText(storage));
        Assert.Throws<TorrentException>(() => discovery.AddSource(" ", "https://index.example/api", ""));

        var reloaded = new TorrentDiscovery(new TorrentDiscoveryService(handler.Client()), secrets, storage);
        reloaded.Load();
        Assert.Equal(source, Assert.Single(reloaded.Sources));

        discovery.Query = "sInTeL";
        await discovery.Search();
        Assert.Equal(["Sintel"], discovery.Results.Select(r => r.Title));
        discovery.Query = "";
        await discovery.Search();
        Assert.Equal(4, discovery.Results.Count);
        discovery.SelectedProvider = TorrentDiscovery.ArchiveProvider;
        discovery.Query = "ab";
        await discovery.Search();
        Assert.NotNull(discovery.Error);
        Assert.False(discovery.Searching);
        Assert.Empty(handler.Requests);

        discovery.SelectedProvider = source.Id.ToString();
        discovery.Query = "Fixture";
        await discovery.Search();
        Assert.False(discovery.Searching);
        Assert.Equal("Fixture Show", Assert.Single(discovery.Results).Title);
        Assert.Equal("secret-key", Query(Assert.Single(handler.Requests).Url)["apikey"]);

        discovery.RemoveSource(source.Id);
        Assert.Empty(discovery.Sources);
        Assert.Equal("", secrets.Read(source.SecretName));
        Assert.Equal(TorrentDiscovery.OpenProvider, discovery.SelectedProvider);
    }

    [Fact]
    public async Task FailedSourcesAreReportedWithoutStoppingOtherResults()
    {
        var handler = FakeHttpHandler.ByPath(new() { ["/advancedsearch.php"] = (503, "") });
        var discovery = new TorrentDiscovery(new TorrentDiscoveryService(handler.Client()), new InMemorySecretStore(), Path.Combine(_root, "Sources.json"))
        {
            SelectedProvider = TorrentDiscovery.ArchiveProvider,
            Query = "Big Buck",
        };
        await discovery.Search();
        Assert.Equal(["Internet Archive unavailable. Try again later."], discovery.Failures);
        Assert.Empty(discovery.Results);
        Assert.False(discovery.Searching);
    }
}
