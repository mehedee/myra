using System.Text.Json;
using Myra.Core.Torrents;

namespace Myra.Core.Tests;

/// Identities, path rules, link routing, consent and settings. No engine is started.
public sealed class TorrentModelTests : IDisposable
{
    private static readonly string Hash = new('a', 40);
    private readonly string _root = Path.Combine(Path.GetTempPath(), "Myra-torrent-model-" + Guid.NewGuid());

    public void Dispose()
    {
        if (Directory.Exists(_root)) Directory.Delete(_root, true);
    }

    [Fact]
    public void IdentityIsStableAcrossMagnetTitlesAndTrackers()
    {
        var first = TorrentIdentity.FromMagnet($"magnet:?xt=urn:btih:{Hash}&dn=Episode&tr=https%3A%2F%2Fexample.org");
        var second = TorrentIdentity.FromMagnet($"magnet:?dn=Other&xt=urn:btih:{Hash.ToUpperInvariant()}");
        Assert.Equal(first, second);
        Assert.Equal("btih-" + Hash, first.RawValue);
        Assert.Equal($"myra-torrent:btih-{Hash}:7", first.FileKey(7));
        Assert.Equal("btih-" + new string('0', 40), TorrentIdentity.FromMagnet("magnet:?xt=urn:btih:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA").RawValue);
        Assert.Equal("btmh-" + new string('b', 64), TorrentIdentity.FromMagnet("magnet:?xt=urn:btmh:1220" + new string('B', 64)).RawValue);
        // Hybrids prefer the v1 identity.
        Assert.Equal("btih-" + Hash,
            TorrentIdentity.FromMagnet($"magnet:?xt=urn:btmh:1220{new string('c', 64)}&xt=urn:btih:{Hash}").RawValue);
        foreach (var invalid in new[]
        {
            "https://example.org/movie", "magnet:?xt=urn:btih:../movie", "magnet:?xt=urn:btih:abc", "magnet:?dn=NoHash",
            "magnet:?xt=urn:btih:" + new string('g', 40), "magnet:", "",
        })
            Assert.Equal(TorrentErrorKind.InvalidIdentity, Assert.Throws<TorrentException>(() => TorrentIdentity.FromMagnet(invalid)).Kind);
    }

    [Fact]
    public void IdentityJsonRevalidates()
    {
        var identity = TorrentIdentity.Parse("btih-" + Hash);
        var json = JsonSerializer.Serialize(identity, SwiftJson.Options);
        Assert.Equal($"{{\"rawValue\":\"btih-{Hash}\"}}", json);
        Assert.Equal(identity, JsonSerializer.Deserialize<TorrentIdentity>(json, SwiftJson.Options));
        Assert.Throws<JsonException>(() => JsonSerializer.Deserialize<TorrentIdentity>("{\"rawValue\":\"../outside\"}", SwiftJson.Options));
    }

    [Theory]
    [InlineData("/movie.mkv")]
    [InlineData("../movie.mkv")]
    [InlineData("Show/../movie.mkv")]
    [InlineData("Show/..")]
    [InlineData("Show//movie.mkv")]
    [InlineData("Show\\movie.mkv")]
    [InlineData("\\\\server\\share\\movie.mkv")]
    [InlineData("Show/./movie.mkv")]
    [InlineData("movie.mkv\0")]
    [InlineData("C:/movie.mkv")]
    [InlineData("C:movie.mkv")]
    [InlineData("movie.mkv:Zone.Identifier")]
    [InlineData("movie.mkv::$DATA")]
    [InlineData("CON.mkv")]
    [InlineData("Show/nul.mkv")]
    [InlineData("Show/com1/movie.mkv")]
    [InlineData("Show/LPT9.txt.mkv")]
    [InlineData("Show./movie.mkv")]
    [InlineData("Show /movie.mkv")]
    [InlineData("movie?.mkv")]
    [InlineData("mo*vie.mkv")]
    [InlineData("Show|1/movie.mkv")]
    [InlineData("")]
    public void UnsafeTorrentPathsAreRejected(string path)
    {
        Assert.False(TorrentPaths.IsSafeRelativePath(path), path);
        Assert.False(new TorrentFile(0, path, 900).IsPlayable, path);
        Assert.Throws<TorrentException>(() => TorrentPaths.Resolve(_root, path));
    }

    [Fact]
    public void SafePathsResolveInsideTheRoot()
    {
        Assert.True(new TorrentFile(0, "Show/Season 1/Episode 2.mkv", 900).IsPlayable);
        Assert.True(TorrentPaths.IsSafeRelativePath("Show/CONSOLE.mkv"));
        Assert.True(TorrentPaths.IsSafeRelativePath("Ünïcødé/映画.mp4"));
        var resolved = TorrentPaths.Resolve(_root, "Show/Season 1/Episode 2.mkv");
        Assert.True(TorrentPaths.IsInside(_root, resolved));
        Assert.EndsWith(Path.Combine("Show", "Season 1", "Episode 2.mkv"), resolved);
        Assert.False(new TorrentFile(0, "poster.jpg", 100).IsPlayable);
        Assert.False(new TorrentFile(0, "movie.mp4", 0).IsPlayable);
        Assert.False(new TorrentFile(0, "movie.mp4", 100, IsSymlink: true).IsPlayable);
        Assert.False(new TorrentFile(-1, "movie.mp4", 100).IsPlayable);
    }

    [Fact]
    public void FileListsRejectCaseAliasesAndFileFolderClashes()
    {
        Assert.True(TorrentPaths.AreSafeAndDistinct(["Show/a.mkv", "Show/b.mkv", "Other/a.mkv"]));
        Assert.False(TorrentPaths.AreSafeAndDistinct(["Show/A.mkv", "show/a.mkv"]));
        Assert.False(TorrentPaths.AreSafeAndDistinct(["Show/a.mkv", "Show/a.mkv/b.mkv"]));
        Assert.False(TorrentPaths.AreSafeAndDistinct(["Show/a/b.mkv", "Show/a"]));
    }

    [Fact]
    public void LinksAboveTheRootAreRefused()
    {
        if (OperatingSystem.IsWindows()) return;
        Directory.CreateDirectory(_root);
        var outside = Path.Combine(_root, "outside");
        Directory.CreateDirectory(outside);
        Directory.CreateSymbolicLink(Path.Combine(_root, "Show"), outside);
        Assert.Equal(TorrentErrorKind.UnsafePath, Assert.Throws<TorrentException>(() => TorrentPaths.Resolve(_root, "Show/movie.mkv")).Kind);
    }

    [Fact]
    public void EpisodesSortBySeasonAndEpisodeAndDefaultSelectionMatchesMacOS()
    {
        TorrentFile F(int index, string path, long size = 1000) => new(index, path, size);
        var series = new[] { F(0, "Show/Season 10/S10E01.mkv"), F(1, "Show/S01E10.mkv"), F(2, "Show/S01E02.mkv"), F(3, "Show/1x01.mkv"), F(4, "Show/Extras.mkv") };
        Assert.Equal([3, 2, 1, 0, 4], TorrentFile.PlaybackOrder(series).Select(f => f.Index));
        Assert.Equal(3, TorrentFile.DefaultSelection(series)!.Index);
        var movies = new[] { F(0, "Movie/Sample.mkv", 10), F(1, "Movie/Movie.mkv", 5000), F(2, "Movie/Other.mkv", 5000), F(3, "Movie/poster.jpg", 99999) };
        Assert.Equal(1, TorrentFile.DefaultSelection(movies)!.Index);
        Assert.Equal([1, 0], TorrentFile.PlaybackOrder([F(0, "Show/Episode 10.mkv"), F(1, "Show/Episode 2.mkv"), F(2, "Show/poster.jpg")]).Select(f => f.Index));
        Assert.Equal(new TorrentEpisode(1, 2), TorrentEpisode.FromFileName("Show.S01 E02.mkv"));
        Assert.Null(TorrentEpisode.FromFileName("Movie 1080p.mkv"));
    }

    [Fact]
    public void LinksRouteToMagnetOrLocalTorrentFileOnly()
    {
        var magnet = $"magnet:?xt=urn:btih:{Hash}&dn=Series";
        Assert.Equal(new TorrentLinkRoute(TorrentLinkKind.Magnet, magnet), TorrentLinkRouter.Route(magnet));
        var local = Path.Combine(Path.GetTempPath(), "Movie.TORRENT");
        Assert.Equal(TorrentLinkKind.TorrentFile, TorrentLinkRouter.Route(local).Kind);
        Assert.Equal(TorrentLinkKind.TorrentFile, TorrentLinkRouter.Route(new Uri(local)).Kind);
        Assert.Equal(TorrentLinkKind.Ignored, TorrentLinkRouter.Route("https://example.org/a.torrent").Kind);
        Assert.Equal(TorrentLinkKind.Ignored, TorrentLinkRouter.Route(Path.Combine(Path.GetTempPath(), "notes.txt")).Kind);
        Assert.Equal(TorrentLinkKind.Ignored, TorrentLinkRouter.Route("myra://open").Kind);
        Assert.Equal(TorrentLinkKind.Ignored, TorrentLinkRouter.Route("relative.torrent").Kind);
    }

    [Fact]
    public void DisplayNameComesFromDnParameterOnly()
    {
        Assert.Equal("Show Name S01", TorrentLinkRouter.DisplayName($"magnet:?xt=urn:btih:{Hash}&dn=Show%20Name+S01"));
        Assert.Null(TorrentLinkRouter.DisplayName($"magnet:?xt=urn:btih:{Hash}"));
        Assert.Null(TorrentLinkRouter.DisplayName($"magnet:?xt=urn:btih:{Hash}&dn=%20%20"));
    }

    [Fact]
    public void TorrentFileImportChecksExtensionSizeAndLinks()
    {
        Directory.CreateDirectory(_root);
        var good = Path.Combine(_root, "a.torrent");
        File.WriteAllBytes(good, [1, 2, 3]);
        Assert.Equal([1, 2, 3], TorrentLinkRouter.ReadTorrentFile(good));
        var wrong = Path.Combine(_root, "a.txt");
        File.WriteAllBytes(wrong, [1]);
        Assert.Throws<TorrentException>(() => TorrentLinkRouter.ReadTorrentFile(wrong));
        var large = Path.Combine(_root, "large.torrent");
        using (var stream = File.Create(large)) stream.SetLength(TorrentLinkRouter.MaximumTorrentFileBytes + 1L);
        Assert.Throws<TorrentException>(() => TorrentLinkRouter.ReadTorrentFile(large));
        if (!OperatingSystem.IsWindows())
        {
            var link = Path.Combine(_root, "link.torrent");
            File.CreateSymbolicLink(link, good);
            Assert.Throws<TorrentException>(() => TorrentLinkRouter.ReadTorrentFile(link));
        }
    }

    [Fact]
    public void ConsentIsOneTimeAndStoredUnderNamedKey()
    {
        var path = Path.Combine(_root, "Consent.json");
        var consent = new TorrentConsent(path);
        Assert.False(consent.IsGranted);
        var date = SwiftJson.FromReferenceSeconds(800_000_000);
        consent.Grant(date);
        Assert.Contains("\"torrentNetworkConsentDate\":800000000", File.ReadAllText(path));
        Assert.Equal(date, new TorrentConsent(path).GrantedAt);
        consent.Withdraw();
        Assert.False(new TorrentConsent(path).IsGranted);
        File.WriteAllText(path, "not json");
        Assert.False(new TorrentConsent(path).IsGranted);
        Assert.Contains("privacy notice", new TorrentException(TorrentErrorKind.ConsentRequired).Message);
        Assert.Contains("IP address", TorrentConsent.Notice);
    }

    [Fact]
    public void ExportPathStaysBelowSharedDownloadFolderAndNeverOverwrites()
    {
        var path = TorrentExportPath.RelativePath("Series: Part/1", new TorrentFile(0, "Season 1/Episode 1.mkv", 10));
        Assert.Equal("Torrents/Series_ Part_1/Season 1/Episode 1.mkv", path);
        Assert.False(path.StartsWith('/'));
        Assert.DoesNotContain("..", path);
        Directory.CreateDirectory(_root);
        var destination = Path.Combine(_root, "Episode 1.mkv");
        Assert.Equal(destination, TorrentExportPath.UniqueDestination(destination));
        File.WriteAllText(destination, "x");
        Assert.Equal(Path.Combine(_root, "Episode 1 2.mkv"), TorrentExportPath.UniqueDestination(destination));
    }

    [Fact]
    public void SettingsDefaultAndValidation()
    {
        var settings = new TorrentPreferences();
        Assert.Equal(10, settings.CacheLimitGB);
        Assert.False(settings.SeedAfterCompletion);
        Assert.Equal(10L * 1024 * 1024 * 1024, settings.CacheLimitBytes);
        Assert.Throws<TorrentException>(() => (settings with { CacheLimitGB = 0 }).Validated());
        Assert.Throws<TorrentException>(() => (settings with { CacheLimitGB = 10241 }).Validated());
        Assert.Throws<TorrentException>(() => (settings with { UploadLimitKB = -1 }).Validated());
        var model = new TorrentSettingsModel { CacheLimitGB = 20, SeedAfterCompletion = true, UploadLimitKB = 512 };
        Assert.Equal(new TorrentPreferences { CacheLimitGB = 20, SeedAfterCompletion = true, UploadLimitKB = 512 }, model.ToPreferences());
    }

    [Fact]
    public void PlaybackBuildsAPlayerResult()
    {
        var identity = TorrentIdentity.Parse("btih-" + Hash);
        var file = new TorrentFile(2, "Show/Episode 1.mkv", 1234);
        var playback = new TorrentPlayback(identity, file, new Uri("http://127.0.0.1:5000/token/2.mkv"), 12);
        var result = playback.ToSearchResult();
        Assert.True(result.Entry.IsVideo);
        Assert.Equal("Episode 1.mkv", result.Entry.Name);
        Assert.Equal("Torrents", result.CategoryName);
        Assert.Equal(1234, result.Entry.Size);
        Assert.Equal("video/x-matroska", TorrentStreamTypes.ContentType(file.Path));
    }
}
