using Myra.Core.Torrents;

namespace Myra.Core.Tests;

/// SQLite persistence and the cache quota with protection. Isolated temporary folders only.
public sealed class TorrentStorageTests : IDisposable
{
    private static readonly string Hash = new('a', 40);
    private readonly string _root = Path.Combine(Path.GetTempPath(), "Myra-torrent-storage-" + Guid.NewGuid());

    public void Dispose()
    {
        if (Directory.Exists(_root)) Directory.Delete(_root, true);
    }

    private static TorrentIdentity Id(char c) => TorrentIdentity.Parse("btih-" + new string(c, 40));

    [Fact]
    public void SQLiteRoundTripUsesStableIdentityAndRetainsProgressAndResume()
    {
        var path = Path.Combine(_root, "torrents.sqlite");
        var identity = TorrentIdentity.Parse("btih-" + Hash);
        var job = new TorrentJob(identity, "Series", TorrentSource.FromMagnet($"magnet:?xt=urn:btih:{Hash}"), [new TorrentFile(3, "Series/Episode 2.mkv", 1000)]);
        using (var database = new TorrentDatabase(path))
        {
            database.Save(job);
            database.SaveProgress(identity, 3, 123, 1000);
            database.SaveResume(identity, [1, 2, 3]);
            database.Save(job with { Name = "Renamed", SelectedFileIndex = 3, KeepDownload = true, Completed = true });
        }
        using var reopened = new TorrentDatabase(path);
        var saved = Assert.Single(reopened.Jobs());
        Assert.Equal("Renamed", saved.Name);
        Assert.True(saved.KeepDownload);
        Assert.True(saved.Completed);
        Assert.Equal(3, saved.SelectedFileIndex);
        Assert.Equal(identity, saved.Identity);
        Assert.Equal(job.Source, saved.Source);
        Assert.True(Math.Abs((job.AddedAt - saved.AddedAt).TotalMilliseconds) < 1);
        var progress = reopened.Progress(identity, 3);
        Assert.Equal(123, progress!.Seconds);
        Assert.Equal(1000, progress.Duration);
        Assert.Equal([1, 2, 3], reopened.Resume(identity));
        reopened.Remove(identity);
        Assert.Empty(reopened.Jobs());
        Assert.Null(reopened.Progress(identity, 3));
        Assert.Null(reopened.Resume(identity));
        // Progress and resume data are never stored for an unknown job.
        reopened.SaveProgress(identity, 3, 5, 10);
        reopened.SaveResume(identity, [9]);
        Assert.Null(reopened.Progress(identity, 3));
        Assert.Null(reopened.Resume(identity));
    }

    [Fact]
    public void PreferencesPersistAndInvalidJobsNeverEnterTheDatabase()
    {
        var path = Path.Combine(_root, "torrents.sqlite");
        var preferences = new TorrentPreferences { CacheLimitGB = 20, SeedAfterCompletion = true, UploadLimitKB = 512 };
        using (var database = new TorrentDatabase(path))
        {
            Assert.Equal(new TorrentPreferences(), database.Preferences());
            database.SavePreferences(preferences);
            Assert.Throws<TorrentException>(() => database.SavePreferences(preferences with { CacheLimitGB = 0 }));
        }
        using var reopened = new TorrentDatabase(path);
        Assert.Equal(preferences, reopened.Preferences());
        var identity = TorrentIdentity.Parse("btih-" + Hash);
        var job = new TorrentJob(identity, "Invalid", TorrentSource.FromMagnet($"magnet:?xt=urn:btih:{Hash}"), [new TorrentFile(0, "movie.mkv", 1000)])
        {
            SelectedFileIndex = 1,
        };
        Assert.Throws<TorrentException>(() => reopened.Save(job));
        Assert.Throws<TorrentException>(() => reopened.Save(job with { SelectedFileIndex = null, Files = [job.Files[0], job.Files[0]] }));
        Assert.Throws<TorrentException>(() => reopened.Save(job with { SelectedFileIndex = null, Files = [new TorrentFile(0, "../movie.mkv", 10)] }));
        Assert.Throws<TorrentException>(() => reopened.Save(job with { SelectedFileIndex = null, Source = TorrentSource.FromImport("../other.torrent") }));
        Assert.Throws<TorrentException>(() => reopened.Save(job with { SelectedFileIndex = null, Source = new TorrentSource() }));
        Assert.Empty(reopened.Jobs());
    }

    [Fact]
    public void CacheQuotaCountsReservationsAndKeepsActiveAndRetainedFiles()
    {
        var cacheRoot = Path.Combine(_root, "Cache");
        var (first, second) = (Id('a'), Id('b'));
        var cache = new TorrentCache(cacheRoot, 1000, _ => null);
        var folder = cache.Reserve(first, 600);
        File.WriteAllBytes(Path.Combine(folder, "movie.mp4"), new byte[100]);
        Assert.Equal(TorrentErrorKind.Quota, Assert.Throws<TorrentException>(() => cache.Reserve(second, 500)).Kind);
        // Selecting a second episode in the same torrent expands, not duplicates, its reservation.
        cache.Reserve(first, 650);
        Assert.Equal(650, cache.ReservedBytes);
        cache.Protect(first, active: true, retained: false);
        Assert.Equal(TorrentErrorKind.ProtectedDownload, Assert.Throws<TorrentException>(() => cache.Remove(first)).Kind);
        cache.Protect(first, active: false, retained: true);
        Assert.Equal(TorrentErrorKind.ProtectedDownload, Assert.Throws<TorrentException>(() => cache.Remove(first)).Kind);
        Assert.True(File.Exists(Path.Combine(folder, "movie.mp4")));
        cache.Protect(first, active: false, retained: false);
        cache.Remove(first);
        Assert.False(Directory.Exists(folder));
        cache.Reserve(second, 900);
        Assert.Equal(TorrentErrorKind.Quota, Assert.Throws<TorrentException>(() => cache.SetLimit(800)).Kind);
        Assert.Throws<TorrentException>(() => cache.Reserve(second, 0));
    }

    [Fact]
    public void CacheChecksTheVolumeAndRestartCountsPayloadAlreadyOnDisk()
    {
        var cacheRoot = Path.Combine(_root, "Cache");
        var identity = Id('a');
        var full = new TorrentCache(cacheRoot, 1000, _ => 100);
        Assert.Equal(TorrentErrorKind.Quota, Assert.Throws<TorrentException>(() => full.Reserve(identity, 500)).Kind);
        var first = new TorrentCache(cacheRoot, 1000, _ => null);
        var folder = first.Reserve(identity, 600);
        File.WriteAllBytes(Path.Combine(folder, "movie.mkv"), new byte[300]);
        var reopened = new TorrentCache(cacheRoot, 500, _ => null);
        Assert.Equal(300, reopened.ReservedBytes);
        Assert.Throws<TorrentException>(() => reopened.Reserve(Id('b'), 250));
        Assert.True(File.Exists(Path.Combine(folder, "movie.mkv")));
    }

    [Fact]
    public void VideoReservationDoesNotDoubleCountTheSelectedFile()
    {
        var cache = new TorrentCache(Path.Combine(_root, "Cache"), 60 * 1024 * 1024, _ => null);
        var identity = Id('c');
        var file = new TorrentFile(0, "movie.mp4", 1024);
        var folder = cache.ReserveVideo(identity, file);
        var before = cache.ReservedBytes;
        File.WriteAllBytes(Path.Combine(folder, file.Path), new byte[1024]);
        cache.ReserveVideo(identity, file);
        Assert.Equal(before, cache.ReservedBytes);
        Assert.Equal(TorrentErrorKind.Quota,
            Assert.Throws<TorrentException>(() => cache.ReserveVideo(identity, new TorrentFile(1, "second.mp4", 20 * 1024 * 1024))).Kind);
        Assert.Throws<TorrentException>(() => cache.ReserveVideo(identity, new TorrentFile(2, "../escape.mp4", 10)));
    }

    [Fact]
    public void LinksNeverRedirectCacheAllocationOrDeletion()
    {
        if (OperatingSystem.IsWindows()) return;
        var cacheRoot = Path.Combine(_root, "Cache");
        var outside = Path.Combine(_root, "Outside");
        Directory.CreateDirectory(outside);
        File.WriteAllText(Path.Combine(outside, "keep.txt"), "user data");
        var cache = new TorrentCache(cacheRoot, 1000, _ => null);
        var third = Id('c');
        Directory.CreateSymbolicLink(Path.Combine(cacheRoot, third.RawValue), outside);
        Assert.Equal(TorrentErrorKind.UnsafePath, Assert.Throws<TorrentException>(() => cache.Reserve(third, 1)).Kind);
        Assert.Throws<TorrentException>(() => cache.Remove(third));
        // A link inside a torrent folder is removed, never followed.
        var first = Id('a');
        var folder = cache.Reserve(first, 10);
        Directory.CreateSymbolicLink(Path.Combine(folder, "link"), outside);
        Assert.Throws<TorrentException>(() => cache.ReserveVideo(first, new TorrentFile(0, "movie.mp4", 5)));
        cache.Remove(first);
        Assert.True(File.Exists(Path.Combine(outside, "keep.txt")));
        // A linked cache root is refused.
        var linkedRoot = Path.Combine(_root, "LinkedRoot");
        Directory.CreateSymbolicLink(linkedRoot, outside);
        Assert.Throws<TorrentException>(() => new TorrentCache(linkedRoot, 1000));
    }
}
