using System.Net;
using System.Reflection;
using Myra.Core.Torrents;

namespace Myra.Core.Tests;

/// Regression checks for review findings: consent before discovery fetches, a stale player close and
/// the saved export intent.
public sealed class TorrentReviewFixTests : IAsyncLifetime
{
    private readonly string _root = Path.Combine(Path.GetTempPath(), "Myra-torrent-review-" + Guid.NewGuid());
    private readonly List<TorrentService> _services = [];

    public Task InitializeAsync() => Task.CompletedTask;

    public async Task DisposeAsync()
    {
        foreach (var service in _services) await service.ShutdownAsync();
        if (Directory.Exists(_root)) Directory.Delete(_root, true);
    }

    private TorrentService Service(HttpClient? discovery = null)
    {
        var service = new TorrentService(new TorrentServiceOptions
        {
            DataDirectory = Path.Combine(_root, "Data"),
            CacheDirectory = Path.Combine(_root, "Cache"),
            Consent = new TorrentConsent(Path.Combine(_root, "Consent.json")),
            FreeSpace = _ => null,
            DiscoveryClient = discovery,
            Engine = new TorrentEngineOptions { LoopbackOnly = true },
        });
        _services.Add(service);
        return service;
    }

    private sealed class CountingHandler(byte[] body) : HttpMessageHandler
    {
        public int Requests;

        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
        {
            Interlocked.Increment(ref Requests);
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK) { Content = new ByteArrayContent(body) });
        }
    }

    [Fact]
    public async Task DiscoveryImportFetchesNothingBeforeConsentAndContinuesAfterIt()
    {
        var data = TorrentMetadataTests.TorrentBytes("Open Movie", [(["Open Movie.mp4"], 5000, null)]);
        var handler = new CountingHandler(data);
        var service = Service(new HttpClient(handler));
        await service.LoadAsync();
        var item = new TorrentDiscoveryItem("open-1", "Open Movie", "open", new Uri("https://example.org/open-movie"),
            "CC BY", TorrentUrl: new Uri("https://example.org/open-movie.torrent"));

        await service.ImportDiscoveryAsync(item);
        Assert.Equal(0, handler.Requests);
        Assert.Equal(item, service.ConsentRequest?.DiscoveryItem);
        Assert.Empty(service.Jobs);

        await service.GrantConsentAsync();
        await TorrentServiceTests.WaitUntil(() => service.Jobs.Count == 1);
        Assert.Equal(1, handler.Requests);
        Assert.Equal("Open Movie", Assert.Single(service.Jobs).Name);
        Assert.Equal(0, service.EngineStarts);
    }

    [Fact]
    public async Task CloseQueuedBehindTheNextPlaybackDoesNotForgetIt()
    {
        var service = Service();
        await service.LoadAsync();
        var type = typeof(TorrentService);
        var gate = (SemaphoreSlim)type.GetField("_gate", BindingFlags.NonPublic | BindingFlags.Instance)!.GetValue(service)!;
        var active = type.GetField("_activePlayback", BindingFlags.NonPublic | BindingFlags.Instance)!;
        var generation = type.GetField("_playbackGeneration", BindingFlags.NonPublic | BindingFlags.Instance)!;
        var episode = (TorrentIdentity.Parse("btih-" + new string('e', 40)), 1);
        active.SetValue(service, episode);

        await gate.WaitAsync();
        // The previous playback's close is queued while the next episode is starting.
        var close = service.PlayerClosedAsync();
        generation.SetValue(service, (long)generation.GetValue(service)! + 1);
        gate.Release();
        await close;
        Assert.Equal(episode, active.GetValue(service));

        // A close made for the current playback still applies.
        await service.PlayerClosedAsync();
        Assert.Null(active.GetValue(service));
    }

    [Fact]
    public void PendingExportSurvivesTheDatabase()
    {
        var identity = TorrentIdentity.Parse("btih-" + new string('f', 40));
        var path = Path.Combine(_root, "Torrents.sqlite");
        Directory.CreateDirectory(_root);
        using (var database = new TorrentDatabase(path))
            database.Save(new TorrentJob(identity, "Film", TorrentSource.FromMagnet($"magnet:?xt=urn:btih:{new string('f', 40)}"),
                [new TorrentFile(0, "Film.mp4", 1024)]) { SelectedFileIndex = 0, KeepDownload = true, PendingExportIndex = 0 });
        using (var database = new TorrentDatabase(path))
            Assert.Equal(0, Assert.Single(database.Jobs()).PendingExportIndex);
    }
}
