using Myra.Core.Torrents;

namespace Myra.Core.Tests;

/// Consent gate, link routing and restart behaviour of the service. The engine, when one starts at all,
/// runs in isolated mode: no DHT, peer exchange, local discovery, port mapping or listening socket.
public sealed class TorrentServiceTests : IAsyncLifetime
{
    private static readonly string Hash = new('d', 40);
    private readonly string _root = Path.Combine(Path.GetTempPath(), "Myra-torrent-service-" + Guid.NewGuid());
    private readonly List<TorrentService> _services = [];

    public Task InitializeAsync() => Task.CompletedTask;

    public async Task DisposeAsync()
    {
        foreach (var service in _services) await service.ShutdownAsync();
        if (Directory.Exists(_root)) Directory.Delete(_root, true);
    }

    private TorrentConsent Consent => new(Path.Combine(_root, "Consent.json"));

    private TorrentService Service()
    {
        var service = new TorrentService(new TorrentServiceOptions
        {
            DataDirectory = Path.Combine(_root, "Data"),
            CacheDirectory = Path.Combine(_root, "Cache"),
            Consent = Consent,
            FreeSpace = _ => null,
            Engine = new TorrentEngineOptions { LoopbackOnly = true },
        });
        _services.Add(service);
        return service;
    }

    [Fact]
    public async Task AddingLinkWithoutConsentAsksOnceAndStartsNothing()
    {
        var service = Service();
        await service.LoadAsync();
        Assert.True(service.Ready);
        Assert.False(service.HasConsent);
        var magnet = $"magnet:?xt=urn:btih:{Hash}&dn=Gate";
        await service.AddMagnetAsync(magnet);
        Assert.Equal(new PendingTorrentLink(Magnet: magnet), service.ConsentRequest);
        Assert.Empty(service.Jobs);
        Assert.Null(service.LastError);
        Assert.False(service.NetworkingActive);
        Assert.Equal(0, service.EngineStarts);
        service.DeclineConsent();
        Assert.Null(service.ConsentRequest);
        Assert.False(service.HasConsent);
        Assert.False(Consent.IsGranted);
    }

    [Fact]
    public async Task OpenedLinksRunTheSameConsentGateAndOtherLinksChangeNothing()
    {
        var service = Service();
        var magnet = $"magnet:?xt=urn:btih:{Hash}&dn=Opened";
        Assert.Equal(TorrentLinkKind.Magnet, await service.OpenLinkAsync(magnet));
        Assert.Equal(magnet, service.ConsentRequest?.Magnet);
        Assert.Empty(service.Jobs);
        service.DeclineConsent();
        Assert.Equal(TorrentLinkKind.Ignored, await service.OpenLinkAsync("https://example.org/movie"));
        Assert.Null(service.ConsentRequest);
        Assert.Null(service.LastError);
        Assert.Empty(service.Jobs);
        await service.AddMagnetAsync("magnet:?xt=urn:btih:invalid");
        Assert.Contains("valid BitTorrent identity", service.LastError);
        Assert.Equal(0, service.EngineStarts);
    }

    [Fact]
    public async Task ImportWaitsForConsentAndThenListsVideosWithoutNetworking()
    {
        var service = Service();
        await service.LoadAsync();
        var data = TorrentMetadataTests.TorrentBytes("Show", [(["S01E02.mkv"], 5000, null), (["S01E01.mkv"], 5000, null), (["notes.txt"], 10, null)]);
        var file = Path.Combine(_root, "Show.torrent");
        File.WriteAllBytes(file, data);
        Assert.Equal(TorrentLinkKind.TorrentFile, await service.OpenLinkAsync(file));
        Assert.Equal(data, service.ConsentRequest?.TorrentData);
        Assert.Empty(service.Jobs);

        await service.GrantConsentAsync();
        Assert.True(service.HasConsent);
        Assert.True(Consent.IsGranted);
        Assert.Null(service.ConsentRequest);
        var job = Assert.Single(service.Jobs);
        Assert.Equal("Show", job.Name);
        Assert.Equal(["Show/S01E02.mkv", "Show/S01E01.mkv"], job.Files.Select(f => f.Path));
        Assert.Equal(1, TorrentFile.DefaultSelection(job.Files)!.Index);
        Assert.Equal(job.Identity, service.SelectingJob);
        Assert.Equal(job.Id + ".torrent", job.Source.ImportedTorrent);
        Assert.True(File.Exists(Path.Combine(_root, "Data", "Imports", job.Id + ".torrent")));
        // Listing a torrent's videos never starts the engine.
        Assert.Equal(0, service.EngineStarts);
        Assert.False(service.NetworkingActive);
        Assert.Equal("Paused — ready to resume", Assert.Single(service.Rows).State);

        // A hostile torrent is refused after consent too, and nothing is saved.
        await service.ImportTorrentAsync(TorrentMetadataTests.TorrentBytes("Show", [(["..", "x.mkv"], 10, null), (["y.mkv"], 10, null)]));
        Assert.Contains("unsafe file path", service.LastError);
        Assert.Single(service.Jobs);
    }

    [Fact]
    public async Task RestartIsPausedAndNetworkingRequiresConsent()
    {
        var identity = TorrentIdentity.Parse("btih-" + Hash);
        using (var database = new TorrentDatabase(Path.Combine(_root, "Data", "Torrents.sqlite")))
            database.Save(new TorrentJob(identity, "Series", TorrentSource.FromMagnet($"magnet:?xt=urn:btih:{Hash}"),
                [new TorrentFile(0, "Episode 1.mp4", 1024)]) { KeepDownload = true, SelectedFileIndex = 0 });
        var service = Service();
        await service.LoadAsync();
        Assert.True(service.Ready);
        Assert.False(service.HasConsent);
        Assert.Single(service.Jobs);
        Assert.True(service.Transfers[identity.RawValue].Paused);
        Assert.True(Assert.Single(service.Rows).KeepDownload);
        await service.ResumeAsync(identity);
        Assert.Contains("privacy notice", service.LastError);
        service.ClearError();
        Assert.Null(await service.PlayAsync(identity, 0));
        Assert.Contains("privacy notice", service.LastError);
        service.ClearError();
        await service.RemoveAsync(identity);
        Assert.Contains("Keep Download", service.LastError);
        Assert.Single(service.Jobs);
        Assert.Equal(0, service.EngineStarts);
        Assert.False(service.NetworkingActive);

        await service.SetKeepAsync(identity, false);
        service.ClearError();
        await service.RemoveAsync(identity);
        Assert.Null(service.LastError);
        Assert.Empty(service.Jobs);
    }

    [Fact]
    public async Task MagnetAfterConsentResolvesInIsolationAndWithdrawStopsTheEngine()
    {
        Consent.Grant();
        var service = Service();
        await service.LoadAsync();
        await service.AddMagnetAsync($"magnet:?xt=urn:btih:{Hash}&dn=Isolated+Show");
        var job = Assert.Single(service.Jobs);
        Assert.Equal("Isolated Show", job.Name);
        Assert.Empty(job.Files);
        Assert.Equal("Resolving metadata…", service.Transfers[job.Id].State);
        Assert.True(service.NetworkingActive);
        Assert.Equal(1, service.EngineStarts);
        // The same magnet again selects the job instead of adding another.
        await service.AddMagnetAsync($"magnet:?xt=urn:btih:{Hash.ToUpperInvariant()}");
        Assert.Single(service.Jobs);
        Assert.Equal(1, service.EngineStarts);

        await service.WithdrawConsentAsync();
        Assert.False(service.HasConsent);
        Assert.False(service.NetworkingActive);
        Assert.True(service.Transfers[job.Id].Paused);
        await service.ResumeAsync(job.Identity);
        Assert.Contains("privacy notice", service.LastError);
    }

    [Fact]
    public async Task IsolatedModeRefusesPublicTrackers()
    {
        Consent.Grant();
        var service = Service();
        await service.LoadAsync();
        await service.AddMagnetAsync($"magnet:?xt=urn:btih:{Hash}&tr=udp%3A%2F%2Ftracker.example%3A80");
        await WaitUntil(() => service.LastError is not null);
        Assert.Contains("loopback trackers only", service.LastError);
    }

    [Fact]
    public async Task PreferencesValidateAndPersist()
    {
        var service = Service();
        await service.LoadAsync();
        await service.SavePreferencesAsync(new TorrentPreferences { CacheLimitGB = 20, SeedAfterCompletion = true, UploadLimitKB = 256 });
        Assert.Null(service.LastError);
        Assert.Equal("Torrent settings saved.", service.Notice);
        var model = new TorrentSettingsModel();
        model.Load(service);
        Assert.Equal(20, model.CacheLimitGB);
        Assert.True(model.SeedAfterCompletion);
        model.CacheLimitGB = 0;
        Assert.False(await model.ApplyAsync(service));
        Assert.NotNull(model.Error);
        await service.ShutdownAsync();
        var reopened = Service();
        await reopened.LoadAsync();
        Assert.Equal(20, reopened.Preferences.CacheLimitGB);
    }

    internal static async Task WaitUntil(Func<bool> condition, int seconds = 10)
    {
        var deadline = DateTime.UtcNow + TimeSpan.FromSeconds(seconds);
        while (!condition())
        {
            if (DateTime.UtcNow > deadline) throw new TimeoutException("Condition was not met.");
            await Task.Delay(25);
        }
    }
}
