using System.Net;
using System.Security.Cryptography;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Headless;
using Avalonia.Styling;
using Avalonia.Threading;
using Avalonia.VisualTree;
using MonoTorrent.BEncoding;
using Myra.App.Services;
using Myra.Core.Torrents;

/// Shared helpers for the Sources, Downloads, Transfers, popover, Torrents settings and Updates checks.
/// Nothing here reaches the internet: torrents run in isolated loopback mode and the discovery client is a
/// stub that serves fixtures and counts requests.
internal static class PageCheckSupport
{
    /// An address that refuses connections at once. A fixed low port such as 9 can time out instead (WSL).
    public static string ClosedAddress { get; } = FindClosedAddress();

    private static string FindClosedAddress()
    {
        using var listener = new System.Net.Sockets.TcpListener(System.Net.IPAddress.Loopback, 0);
        listener.Start();
        return $"http://127.0.0.1:{((System.Net.IPEndPoint)listener.LocalEndpoint).Port}/";
    }

    public static T? Named<T>(Visual root, string name) where T : Control =>
        root.GetVisualDescendants().OfType<T>().FirstOrDefault(c => c.Name == name);

    public static void Capture(Window target, string output, string name)
    {
        for (var i = 0; i < 3; i++)
        {
            Dispatcher.UIThread.RunJobs();
            AvaloniaHeadlessPlatform.ForceRenderTimerTick();
        }
        target.CaptureRenderedFrame()?.Save(Path.Combine(output, name));
        Console.WriteLine("saved " + name);
    }

    /// Saves "{name}-light.png" and "{name}-dark.png" and returns to the system theme.
    public static async Task ShotsAsync(Window target, string output, string name, Func<Func<bool>, int, Task> pump)
    {
        foreach (var (variant, suffix) in new[] { (ThemeVariant.Light, "light"), (ThemeVariant.Dark, "dark") })
        {
            Application.Current!.RequestedThemeVariant = variant;
            await pump(() => false, 120);
            Capture(target, output, $"{name}-{suffix}.png");
        }
        Application.Current!.RequestedThemeVariant = ThemeVariant.Default;
        await pump(() => false, 60);
    }

    /// A v1 torrent with the given files. Piece hashes are zero: nothing here downloads real data.
    public static byte[] TorrentBytes(string name, IReadOnlyList<(string[] Path, long Length)> files, int pieceLength = 16384)
    {
        var info = new BEncodedDictionary { ["name"] = (BEncodedString)name, ["piece length"] = new BEncodedNumber(pieceLength) };
        var list = new BEncodedList();
        foreach (var (path, length) in files)
        {
            var components = new BEncodedList();
            foreach (var component in path) components.Add((BEncodedString)component);
            list.Add(new BEncodedDictionary { ["length"] = new BEncodedNumber(length), ["path"] = components });
        }
        info["files"] = list;
        var total = files.Sum(f => f.Length);
        info["pieces"] = new BEncodedString(new byte[20 * (int)Math.Max(1, (total + pieceLength - 1) / pieceLength)]);
        return new BEncodedDictionary { ["info"] = info }.Encode();
    }

    public static string Magnet(char digit, string name) => $"magnet:?xt=urn:btih:{new string(digit, 40)}&dn={Uri.EscapeDataString(name)}";

    /// Stands in for the network. It serves a fixed torrent file, a fixed Internet Archive page and one Torznab indexer, fails every other
    /// address with 500 and records each request, so a check can prove that nothing was fetched.
    public sealed class FixtureHandler : HttpMessageHandler
    {
        public List<Uri> Requests { get; } = [];
        public byte[] SintelTorrent { get; set; } = [];

        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
        {
            var url = request.RequestUri!;
            lock (Requests) Requests.Add(url);
            if (url.Host == "webtorrent.io" && url.AbsolutePath == "/torrents/sintel.torrent")
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK) { Content = new ByteArrayContent(SintelTorrent) });
            if (url.Host == "archive.org" && url.AbsolutePath == "/advancedsearch.php")
            {
                var docs = string.Join(',', Enumerable.Range(1, 20).Select(i =>
                    $"{{\"identifier\":\"fixture-film-{i}\",\"title\":\"Fixture Film {i}\",\"licenseurl\":\"https://creativecommons.org/licenses/by/4.0/\"}}"));
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK) { Content = new StringContent("{\"response\":{\"docs\":[" + docs + "]}}") });
            }
            // A Torznab indexer: capabilities, two results, or a hundred for the query "many".
            if (url.Host == "index.example")
                return Task.FromResult(new HttpResponseMessage(HttpStatusCode.OK) { Content = new StringContent(Torznab(url.Query)) });
            return Task.FromResult(new HttpResponseMessage(HttpStatusCode.InternalServerError));
        }

        private static string Torznab(string query)
        {
            if (query.Contains("t=caps")) return "<caps><searching><search available=\"yes\"/><movie-search available=\"yes\"/></searching></caps>";
            static string Item(string title, char hash, int seeders, long size, string link = "") =>
                $"<item><title>{title}</title>{link}<torznab:attr name=\"infohash\" value=\"{new string(hash, 40)}\"/>"
                + $"<torznab:attr name=\"seeders\" value=\"{seeders}\"/><torznab:attr name=\"size\" value=\"{size}\"/></item>";
            var items = query.Contains("q=many")
                ? string.Concat(Enumerable.Range(1, 100).Select(i =>
                    $"<item><title>Many {i} 1080p</title><torznab:attr name=\"infohash\" value=\"{i:x40}\"/><torznab:attr name=\"seeders\" value=\"{i}\"/></item>"))
                : Item("Sintel 2010 1080p BluRay", 'e', 40, 1_500_000_000,
                    "<enclosure url=\"https://index.example/dl?id=1&amp;passkey=SECRETPASS\" length=\"0\" type=\"application/x-bittorrent\"/>")
                  + Item("Sintel 2010 720p WEB with a long release name that needs a second line in a narrow window", 'f', 8, 700_000_000);
            return "<rss version=\"2.0\" xmlns:torznab=\"http://torznab.com/schemas/2015/feed\"><channel>" + items + "</channel></rss>";
        }
    }

    public static FixtureHandler Handler { get; } = new();

    /// A torrent service for the checks: temporary folders, loopback-only engine, fixture discovery client.
    public static TorrentService IsolatedTorrents(AppServices services, string data) => new(new TorrentServiceOptions
    {
        DataDirectory = Path.Combine(data, "TorrentData"),
        CacheDirectory = Path.Combine(data, "TorrentCache"),
        Secrets = services.Secrets,
        DownloadDirectory = () => services.Store.Settings.DownloadDirectory,
        DiscoveryClient = new HttpClient(Handler),
        FreeSpace = _ => null,
        Engine = new TorrentEngineOptions { LoopbackOnly = true },
    });

    /// A signed update feed and archive on disk, for the updater UI. The key is made here and trusted only by the stub service.
    public static (string Feed, string PublicKey) UpdateFixture(string folder, string version)
    {
        Directory.CreateDirectory(folder);
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var archive = Path.Combine(folder, $"release-{version}.zip");
        using (var zip = System.IO.Compression.ZipFile.Open(archive, System.IO.Compression.ZipArchiveMode.Create))
        using (var writer = new StreamWriter(zip.CreateEntry("Myra-win-x64/Myra.exe").Open())) writer.Write("new");
        var manifest = new Myra.Core.Updates.UpdateManifest(version, "10.0", "x64", new Uri(archive).AbsoluteUri,
            Convert.ToHexString(SHA256.HashData(File.ReadAllBytes(archive))), "https://example.invalid/notes/" + version);
        manifest = manifest with { Signature = Convert.ToBase64String(key.SignData(manifest.SignedBytes(), HashAlgorithmName.SHA256)) };
        var feed = Path.Combine(folder, "feed.json");
        File.WriteAllText(feed, System.Text.Json.JsonSerializer.Serialize(manifest));
        return (feed, key.ExportSubjectPublicKeyInfoPem());
    }
}
