using System.Net;
using System.Text;

namespace Myra.Core.Tests;

/// Provider discovery, selection and folder exclusions (ported from the Swift ProviderTests).
public sealed class ProviderDiscoveryTests : IDisposable
{
    private static readonly Uri Base = new("https://one.test/");
    private static readonly Uri Films = new("https://two.test/Films/");
    private static readonly Uri Year = new("https://two.test/Films/1999/");

    private readonly string _folder = Directory.CreateTempSubdirectory("myra-provider-").FullName;

    public void Dispose() => Directory.Delete(_folder, recursive: true);

    private static FakeHttpHandler Pages(Dictionary<string, (int, string)> pages) => FakeHttpHandler.ByPath(pages);

    private static string Listing(params string[] hrefs) =>
        "<h1>Index of /</h1><a href=\"../\">Parent Directory</a>" + string.Concat(hrefs.Select(h => $"<a href=\"{h}\">{h.TrimEnd('/')}</a>"));

    [Fact]
    public void PortalLinksKeepOnlyFoldersOfOtherServersOrBelowThePage()
    {
        var links = ProviderDiscovery.Links("""
            <a href="/Local/">Local</a><a href="https://two.test/Films/">Films</a>
            <a href="https://two.test/Films/">Films</a><a href="https://two.test/Films/1999/">Year</a>
            <a href="../">Up</a><a href="/bad%252Fpath/">Bad</a><a href="file:///tmp/">File</a>
            <a href="/video.mp4">Movie</a><a href="https://user:password@two.test/">Secret</a>
            <a href="/query/?a=1">Query</a><a href="ftp://two.test/x/">Ftp</a>
            """, Base);
        Assert.Equal([new Uri(Base, "Local/"), Films, Year], links.Select(l => l.Url));
    }

    [Theory]
    [InlineData("ftp://one.test/")]
    [InlineData("one.test/films")]
    [InlineData("https://user:pw@one.test/")]
    [InlineData("https://one.test/?q=1")]
    [InlineData("https://one.test/#top")]
    [InlineData("https://one.test/a%252F..%252Fb/")]
    public void AddressRejectsUnusableInput(string text) =>
        Assert.Throws<DirectoryException>(() => ProviderDiscovery.Address(text));

    [Fact]
    public void AddressNormalizesHostAndTrailingSlash() =>
        Assert.Equal("https://one.test/Films/", ProviderDiscovery.Address("  HTTPS://ONE.test/Films ").AbsoluteUri);

    [Fact]
    public void ClosestChoiceWinsAndParentReplacesDescendants()
    {
        var rules = new ProviderSelection();
        rules.Set(Year, true);
        Assert.Equal([Year], rules.Roots);
        rules.Set(Films, true);
        Assert.Equal([Films], rules.Roots);
        rules.Set(Year, false);
        Assert.Equal([Year], rules.Excluded(Films));
        Assert.False(rules.Includes(Year));
        Assert.True(rules.Partial(Films));
        rules.Set(Films, false);
        Assert.Empty(rules.Roots);
    }

    [Fact]
    public void PrefixesRespectFolderBoundariesAndPercentEncoding()
    {
        var movies = new Uri("http://one.test/My%20Movies/");
        Assert.True(movies.Covers(new Uri("http://ONE.test/My Movies/a.mkv")));
        Assert.True(movies.Covers(new Uri("http://one.test/My%20Movies")));
        Assert.False(movies.Covers(new Uri("http://one.test/My%20Movies2/a.mkv")));
        Assert.False(movies.Covers(new Uri("https://one.test/My%20Movies/a.mkv")));
        Assert.False(movies.Covers(new Uri("http://one.test:8080/My%20Movies/a.mkv")));
        Assert.True(new Uri("http://one.test/A%28B%29/").Covers(new Uri("http://one.test/A(B)/x.mkv")));
    }

    [Fact]
    public async Task ExcludedFoldersAreNeverCrawled()
    {
        var root = new GlobalSearchRoot(Guid.NewGuid(), "Films", Films) { Exclusions = [Year] };
        var service = new GlobalSearchService((url, _, _) =>
        {
            Assert.NotEqual(Year, url);
            return Task.FromResult(new DirectoryListing(url,
            [
                new DirectoryEntry("1999", Year, EntryKind.Folder),
                new DirectoryEntry("Kept.mkv", new Uri(Films, "Kept.mkv"), EntryKind.File),
            ], null));
        });
        var result = await service.SearchAsync("", [root], _ => Task.CompletedTask, matchAllVideos: true,
            scopes: [IndexScope.ForRoot(root), new IndexScope(root, Year)]);
        Assert.Equal(1, result.Progress.FoldersVisited);
        Assert.Equal("Kept.mkv", Assert.Single(result.Results).Entry.Name);
    }

    [Fact]
    public async Task LoadsPortalAndSubfoldersAndReportsStatus()
    {
        var handler = Pages(new()
        {
            ["/Movies/"] = (200, Listing("1999/", "2025/", "poster.jpg")),
            ["/Movies/1999/"] = (200, Listing("Title.mkv")),
            ["/Down/"] = (503, ""),
            ["/Login/"] = (200, "<form><input type=password></form>"),
        });
        var service = new ProviderDiscovery(new HttpClient(handler));
        var portal = await service.LoadAsync(new Uri("https://one.test/Movies/"), portal: true);
        Assert.Equal(["Movies", "1999", "2025"], portal.Select(e => e.Name));
        Assert.DoesNotContain(handler.Requests, r => r.Url.AbsolutePath == "/Movies/1999/");
        Assert.Empty(await service.LoadAsync(new Uri("https://one.test/Movies/1999/")));
        var down = await Assert.ThrowsAsync<DirectoryException>(() => service.LoadAsync(new Uri("https://one.test/Down/")));
        Assert.Equal(503, down.StatusCode);
        var login = await Assert.ThrowsAsync<DirectoryException>(() => service.LoadAsync(new Uri("https://one.test/Login/"), portal: true));
        Assert.Equal(DirectoryErrorKind.UnsupportedListing, login.Kind);
    }

    [Theory]
    [InlineData("https://one.test/Movies/sub/", true)]
    [InlineData("https://one.test/Other/", false)]
    [InlineData("https://two.test/Movies/", false)]
    [InlineData("https://user:pw@one.test/Movies/sub/", false)]
    public async Task RedirectsStayInsideTheOpenedFolder(string target, bool followed)
    {
        var handler = new FakeHttpHandler(request =>
        {
            if (request.RequestUri!.AbsoluteUri != "https://one.test/Movies/")
                return Task.FromResult(FakeHttpHandler.Text(200, Listing("a/"), "text/html"));
            var response = new HttpResponseMessage(HttpStatusCode.Found);
            response.Headers.Location = new Uri(target);
            return Task.FromResult(response);
        });
        var service = new ProviderDiscovery(new HttpClient(handler));
        var load = () => service.LoadAsync(new Uri("https://one.test/Movies/"), portal: true);
        if (followed) await load();
        else await Assert.ThrowsAsync<DirectoryException>(load);
        Assert.Equal(followed ? 2 : 1, handler.Requests.Count);
    }

    [Fact]
    public async Task OversizedPagesAreRejected()
    {
        var handler = Pages(new() { ["/"] = (200, new string('a', ProviderDiscovery.PageLimit + 1)) });
        await Assert.ThrowsAsync<DirectoryException>(() => new ProviderDiscovery(new HttpClient(handler)).LoadAsync(Base, portal: true));
    }

    [Fact]
    public void NewSourcesCarryExclusionsAndRefuseOverlaps()
    {
        var selection = new ProviderSelection();
        selection.Set(Films, true);
        selection.Set(Year, false);
        selection.Set(Base, true);
        var additions = selection.NewSources([]);
        Assert.Equal(2, additions.Count);
        Assert.Equal(Year.AbsoluteUri, additions.Single(c => c.RootUrl == Films).ExcludedDirectories);
        Assert.Null(additions.Single(c => c.RootUrl == Base).ExcludedDirectories);
        Assert.Throws<ProviderException>(() => selection.NewSources([new Category { Name = "Films", RootUrlString = Films.AbsoluteUri }]));
        // A folder the saved source excludes can become its own source.
        var year = new ProviderSelection();
        year.Set(Year, true);
        Assert.Single(year.NewSources([new Category { Name = "Films", RootUrlString = Films.AbsoluteUri, ExcludedDirectories = Year.AbsoluteUri }]));
    }

    [Fact]
    public void ExclusionsPersistAndOlderDocumentsStillLoad()
    {
        var path = Path.Combine(_folder, "Myra.json");
        var store = AppStore.Load(path);
        store.Categories.Add(new Category { Name = "Films", RootUrlString = Films.AbsoluteUri, ExcludedDirectories = Year.AbsoluteUri });
        store.Categories.Add(new Category { Name = "All", RootUrlString = Base.AbsoluteUri });
        store.Save();
        var reopened = AppStore.Load(path);
        Assert.Equal([Year], reopened.Categories[0].SearchRoot!.Exclusions);
        Assert.Empty(reopened.Categories[1].SearchRoot!.Exclusions);
        Assert.Equal(1, File.ReadAllText(path).Split("ExcludedDirectories").Length - 1);
    }

    [Fact]
    public void ExcludingAnIndexedFolderRemovesOnlyItsRows()
    {
        var root = new GlobalSearchRoot(Guid.NewGuid(), "Films", new Uri("https://two.test/Films/"));
        GlobalSearchResult Video(string path) => new(root.Id, root.Name, root.Url,
            new DirectoryEntry(path.Split('/')[^1], new Uri(root.Url, path), EntryKind.File), path, null);
        using var index = new LibraryIndex(Path.Combine(_folder, "LibraryIndex.sqlite"));
        var skipped = Video("Old%20Ones/Skipped.mkv");
        index.Upsert([skipped, Video("Old%20Ones2/Sibling.mkv"), Video("Kept.mkv")], Guid.NewGuid());
        index.SavePlaybackPosition(skipped.Entry.Url, 120, 600);
        var folder = new Uri(root.Url, "Old%20Ones/");
        index.SaveFolder(new IndexedFolder(new DirectoryListing(folder, [], null), DateTimeOffset.Now), new IndexScope(root, folder));
        var revision = index.Revision();

        var excluding = root with { Exclusions = [new Uri("https://two.test/Films/Old Ones/")] };
        index.SynchronizeSources([excluding]);

        Assert.Equal(["Kept.mkv", "Sibling.mkv"], index.Inventory().Select(v => v.Media.Entry.Name).Order());
        Assert.Null(index.Folder(new IndexScope(root, folder)));
        Assert.Equal(120, index.PlaybackPosition(skipped.Entry.Url));
        Assert.True(index.Revision() > revision);
    }

    [Fact]
    public void ExclusionsSurviveExportAndImport()
    {
        using var fixture = new StoreFixture();
        var store = AppStore.Load(Path.Combine(_folder, "Myra.json"));
        var player = new PlayerPersonalState();
        store.Categories.Add(new Category { Name = "Films", RootUrlString = Films.AbsoluteUri, ExcludedDirectories = Year.AbsoluteUri });
        var transfer = new PersonalLibraryTransfer(store, fixture.Store, () => player, p => player = p);
        var data = transfer.Export();
        Assert.Contains("excludedDirectories", Encoding.UTF8.GetString(data));

        store.Categories.Clear();
        transfer.Import(PersonalLibraryTransfer.Preview(data).Archive, replace: true, _folder);
        Assert.Equal(Year.AbsoluteUri, Assert.Single(store.Categories).ExcludedDirectories);

        // An archive without exclusions keeps the local list on merge, and clears it on replace.
        var older = PersonalLibraryTransfer.Preview(data).Archive;
        older.Sources = older.Sources.Select(s => s with { ExcludedDirectories = null }).ToList();
        transfer.Import(older, replace: false, _folder);
        Assert.Equal(Year.AbsoluteUri, store.Categories[0].ExcludedDirectories);
        transfer.Import(older, replace: true, _folder);
        Assert.Null(store.Categories[0].ExcludedDirectories);
    }
}
