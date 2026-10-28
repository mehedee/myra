using System.Net;
using System.Net.Http.Headers;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using MonoTorrent;
using MonoTorrent.BEncoding;
using MonoTorrent.Client;
using Myra.Core.Torrents;
using TorrentFile = Myra.Core.Torrents.TorrentFile;

namespace Myra.Core.Tests;

/// Two in-process MonoTorrent engines on 127.0.0.1: a fixture seeder and Myra's service in isolated mode.
/// No public swarm, tracker or DHT node is contacted. The magnet and export flow is heavier and runs only
/// with MYRA_TORRENT_E2E=1.
public sealed class TorrentEngineIntegrationTests : IAsyncLifetime
{
    private readonly string _root = Path.Combine(Path.GetTempPath(), "Myra-torrent-engine-" + Guid.NewGuid());
    private readonly List<TorrentService> _services = [];
    private ClientEngine? _seeder;
    private byte[] _movie = [];
    private byte[] _torrent = [];
    private int _seederPort;

    public async Task InitializeAsync()
    {
        // Fixture: Fixture/movie.mp4 (about 3 MB of random bytes) and a small second video, 64 KB pieces.
        var content = Path.Combine(_root, "Seed", "Fixture");
        Directory.CreateDirectory(content);
        _movie = RandomNumberGenerator.GetBytes(3 * 1024 * 1024 + 12345);
        File.WriteAllBytes(Path.Combine(content, "movie.mp4"), _movie);
        File.WriteAllBytes(Path.Combine(content, "extra.mkv"), RandomNumberGenerator.GetBytes(200_000));
        var creator = new TorrentCreator(TorrentType.V1Only) { PieceLength = 64 * 1024 };
        _torrent = (await creator.CreateAsync(new TorrentFileSource(content))).Encode();

        _seederPort = FreePort();
        _seeder = new ClientEngine(new EngineSettingsBuilder
        {
            AllowPortForwarding = false,
            AllowLocalPeerDiscovery = false,
            AutoSaveLoadDhtCache = false,
            AutoSaveLoadFastResume = false,
            AutoSaveLoadMagnetLinkMetadata = false,
            CacheDirectory = Path.Combine(_root, "SeedEngine"),
            DhtEndPoint = null,
            ListenEndPoints = new() { ["ipv4"] = new IPEndPoint(IPAddress.Loopback, _seederPort) },
        }.ToSettings());
        var manager = await _seeder.AddAsync(Torrent.Load(_torrent), Path.Combine(_root, "Seed"),
            new TorrentSettingsBuilder { AllowDht = false, AllowPeerExchange = false }.ToSettings());
        await manager.StartAsync();
        await TorrentServiceTests.WaitUntil(() => manager.State == TorrentState.Seeding, 30);
    }

    public async Task DisposeAsync()
    {
        foreach (var service in _services) await service.ShutdownAsync();
        if (_seeder is not null)
        {
            await _seeder.StopAllAsync(TimeSpan.FromSeconds(2));
            _seeder.Dispose();
        }
        if (Directory.Exists(_root)) Directory.Delete(_root, true);
    }

    private static int FreePort()
    {
        var listener = new TcpListener(IPAddress.Loopback, 0);
        listener.Start();
        var port = ((IPEndPoint)listener.LocalEndpoint).Port;
        listener.Stop();
        return port;
    }

    private TorrentService Service(string? downloads = null, int extraPeerPort = 0)
    {
        List<IPEndPoint> peers = [new IPEndPoint(IPAddress.Loopback, _seederPort)];
        var service = new TorrentService(new TorrentServiceOptions
        {
            DataDirectory = Path.Combine(_root, "Data"),
            CacheDirectory = Path.Combine(_root, "Cache"),
            Consent = new TorrentConsent(Path.Combine(_root, "Consent.json")),
            FreeSpace = _ => null,
            DownloadDirectory = () => downloads,
            StatusInterval = TimeSpan.FromMilliseconds(200),
            Engine = new TorrentEngineOptions { LoopbackOnly = true, LoopbackPeers = peers },
        });
        _services.Add(service);
        return service;
    }

    private static HttpClient Client() => new(new SocketsHttpHandler { UseProxy = false }) { Timeout = TimeSpan.FromSeconds(60) };

    [Fact]
    public async Task ImportedTorrentStreamsVerifiedBytesFromALoopbackPeerAndRestartsPaused()
    {
        new TorrentConsent(Path.Combine(_root, "Consent.json")).Grant();
        var service = Service();
        await service.LoadAsync();
        await service.ImportTorrentAsync(_torrent);
        Assert.Null(service.LastError);
        var job = Assert.Single(service.Jobs);
        var movie = job.Files.Single(f => f.Name == "movie.mp4");
        Assert.Equal("Fixture/movie.mp4", movie.Path);
        Assert.Equal(movie, TorrentFile.DefaultSelection(job.Files));

        var playback = await service.PlayAsync(job.Identity, movie.Index);
        Assert.Null(service.LastError);
        Assert.NotNull(playback);
        Assert.Equal("127.0.0.1", playback.Url.Host);
        Assert.True(service.IsTorrentStream(playback.Url));
        Assert.True(Assert.Single(service.Rows).IsStreaming);

        using var client = Client();
        // A seek first: the read-ahead cursor moves there and the range arrives before the whole file.
        using (var request = new HttpRequestMessage(HttpMethod.Get, playback.Url))
        {
            request.Headers.Range = new RangeHeaderValue(2_000_000, 2_100_000);
            using var response = await client.SendAsync(request);
            Assert.Equal(HttpStatusCode.PartialContent, response.StatusCode);
            Assert.Equal(_movie[2_000_000..2_100_001], await response.Content.ReadAsByteArrayAsync());
        }
        var full = await client.GetByteArrayAsync(playback.Url);
        Assert.Equal(_movie, full);
        // The wrong token is refused even while the stream is selected.
        var wrong = new Uri(playback.Url, "/" + new string('0', 64) + "/" + movie.Index + ".mp4");
        Assert.Equal(HttpStatusCode.NotFound, (await client.GetAsync(wrong)).StatusCode);

        await TorrentServiceTests.WaitUntil(() => service.Transfers[job.Id].Completed, 30);
        Assert.Equal(_movie.Length, service.Transfers[job.Id].Total);
        Assert.Equal("Download completed: Fixture", service.Notice);
        // Seeding is off by default: the completed transfer pauses.
        await TorrentServiceTests.WaitUntil(() => service.Transfers[job.Id].Paused, 10);
        Assert.Equal("Completed", service.Transfers[job.Id].State);
        // Playback progress is recorded against the stream URL.
        service.RecordProgress(playback.Url, 42, 600);

        await service.PauseAsync(job.Identity);
        await service.ResumeAsync(job.Identity);
        Assert.Null(service.LastError);
        await service.CancelAsync(job.Identity);
        Assert.Equal("Cancelled — cached files retained", service.Transfers[job.Id].State);
        Assert.False(service.IsTorrentStream(playback.Url));
        await Assert.ThrowsAnyAsync<HttpRequestException>(() => client.GetByteArrayAsync(playback.Url));

        // Restart: listed paused, nothing started, resume data and progress kept.
        await service.ShutdownAsync();
        var restarted = Service();
        await restarted.LoadAsync();
        Assert.False(restarted.NetworkingActive);
        var saved = Assert.Single(restarted.Jobs);
        Assert.True(restarted.Transfers[saved.Id].Paused);
        Assert.Equal("Completed", restarted.Transfers[saved.Id].State);
        Assert.Equal(movie.Index, saved.SelectedFileIndex);
        var replay = await restarted.PlayAsync(saved.Identity, movie.Index);
        Assert.Null(restarted.LastError);
        Assert.Equal(42, replay!.ResumeSeconds);
        Assert.Equal(_movie[..1000], await RangeAsync(client, replay.Url, 0, 999));

        // The file in use cannot be removed with its data; after the player closes it can.
        await restarted.RemoveAsync(saved.Identity);
        Assert.Contains("Keep Download", restarted.LastError ?? "");
        restarted.ClearError();
        await restarted.PlayerClosedAsync();
        Assert.Null(restarted.LastError);
        // Not kept and not downloaded: closing the player forgets the torrent and deletes its cache.
        Assert.Empty(restarted.Jobs);
        Assert.False(Directory.Exists(Path.Combine(_root, "Cache", "Cache", saved.Id)));
    }

    private static async Task<byte[]> RangeAsync(HttpClient client, Uri url, long from, long to)
    {
        using var request = new HttpRequestMessage(HttpMethod.Get, url);
        request.Headers.Range = new RangeHeaderValue(from, to);
        using var response = await client.SendAsync(request);
        Assert.Equal(HttpStatusCode.PartialContent, response.StatusCode);
        return await response.Content.ReadAsByteArrayAsync();
    }

    [Fact]
    public async Task MagnetResolvesThroughALoopbackTrackerAndDownloadIsExported()
    {
        if (Environment.GetEnvironmentVariable("MYRA_TORRENT_E2E") != "1") return;
        using var tracker = new LoopbackTracker(_seederPort);
        var infoHash = Torrent.Load(_torrent).InfoHashes.V1!.ToHex().ToLowerInvariant();
        var magnet = $"magnet:?xt=urn:btih:{infoHash}&dn=Fixture&tr={Uri.EscapeDataString(tracker.Url)}";
        new TorrentConsent(Path.Combine(_root, "Consent.json")).Grant();
        var downloads = Path.Combine(_root, "Downloads");
        var service = Service(downloads);
        await service.LoadAsync();
        await service.AddMagnetAsync(magnet);
        var identity = TorrentIdentity.FromMagnet(magnet);
        await TorrentServiceTests.WaitUntil(() => service.Jobs.Single().Files.Count > 0, 60);
        Assert.Null(service.LastError);
        var job = service.Jobs.Single();
        Assert.Equal("Fixture", job.Name);
        var movie = job.Files.Single(f => f.Name == "movie.mp4");
        Assert.True(await service.DownloadAsync(identity, movie.Index));
        await TorrentServiceTests.WaitUntil(() => service.Transfers[job.Id].Exported, 60);
        Assert.Equal(_movie, File.ReadAllBytes(Path.Combine(downloads, "Torrents", "Fixture", "Fixture", "movie.mp4")));
        Assert.True(service.Jobs.Single().KeepDownload);
        Assert.True(tracker.Announces > 0);
    }

    /// Minimal HTTP tracker on 127.0.0.1 that always returns the fixture seeder (compact peer list).
    private sealed class LoopbackTracker : IDisposable
    {
        private readonly TcpListener _listener = new(IPAddress.Loopback, 0);
        private readonly CancellationTokenSource _stop = new();
        private int _announces;

        public LoopbackTracker(int peerPort)
        {
            _listener.Start();
            Url = $"http://127.0.0.1:{((IPEndPoint)_listener.LocalEndpoint).Port}/announce";
            _ = Task.Run(async () =>
            {
                while (!_stop.IsCancellationRequested)
                {
                    try
                    {
                        using var client = await _listener.AcceptTcpClientAsync(_stop.Token);
                        var stream = client.GetStream();
                        var buffer = new byte[4096];
                        var read = 0;
                        while (read < buffer.Length)
                        {
                            var count = await stream.ReadAsync(buffer.AsMemory(read), _stop.Token);
                            if (count == 0) break;
                            read += count;
                            if (buffer.AsSpan(0, read).IndexOf("\r\n\r\n"u8) >= 0) break;
                        }
                        Interlocked.Increment(ref _announces);
                        byte[] peer = [127, 0, 0, 1, (byte)(peerPort >> 8), (byte)peerPort];
                        var body = new BEncodedDictionary { ["interval"] = new BEncodedNumber(60), ["peers"] = new BEncodedString(peer) }.Encode();
                        var head = Encoding.ASCII.GetBytes($"HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: {body.Length}\r\nConnection: close\r\n\r\n");
                        await stream.WriteAsync(head.Concat(body).ToArray(), _stop.Token);
                    }
                    catch (Exception)
                    {
                    }
                }
            });
        }

        public string Url { get; }
        public int Announces => Volatile.Read(ref _announces);

        public void Dispose()
        {
            _stop.Cancel();
            _listener.Stop();
        }
    }
}
