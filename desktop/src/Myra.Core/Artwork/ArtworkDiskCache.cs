using System.Security.Cryptography;
using System.Text;

namespace Myra.Core;

/// One cached image as the storage reports it.
public sealed record ArtworkCacheEntry(string Key, long ByteCount, DateTimeOffset LastAccess);

/// Storage behind ArtworkDiskCache. The app uses files; tests may inject an in-memory store.
public interface IArtworkCacheStorage
{
    byte[]? Read(string key);
    void Write(string key, byte[] data, DateTimeOffset at);
    void Touch(string key, DateTimeOffset at);
    void Remove(string key);
    IReadOnlyList<ArtworkCacheEntry> Entries();
}

/// Stores each image as a file, with the modification time used as the last-access time.
public sealed class FileArtworkCacheStorage(string directory) : IArtworkCacheStorage
{
    public string Directory { get; } = directory;

    private string PathFor(string key) => Path.Combine(Directory, key);

    public byte[]? Read(string key)
    {
        var path = PathFor(key);
        return File.Exists(path) ? File.ReadAllBytes(path) : null;
    }

    public void Write(string key, byte[] data, DateTimeOffset at)
    {
        System.IO.Directory.CreateDirectory(Directory);
        var path = PathFor(key);
        AtomicFile.WriteAllBytes(path, data);
        File.SetLastWriteTimeUtc(path, at.UtcDateTime);
    }

    public void Touch(string key, DateTimeOffset at)
    {
        var path = PathFor(key);
        if (File.Exists(path)) File.SetLastWriteTimeUtc(path, at.UtcDateTime);
    }

    public void Remove(string key)
    {
        var path = PathFor(key);
        if (File.Exists(path)) File.Delete(path);
    }

    public IReadOnlyList<ArtworkCacheEntry> Entries()
    {
        if (!System.IO.Directory.Exists(Directory)) return [];
        var result = new List<ArtworkCacheEntry>();
        foreach (var file in new DirectoryInfo(Directory).EnumerateFiles())
            if (!file.Name.EndsWith(".tmp", StringComparison.Ordinal))
                result.Add(new ArtworkCacheEntry(file.Name, file.Length, new DateTimeOffset(file.LastWriteTimeUtc, TimeSpan.Zero)));
        return result;
    }
}

/// Caches downloaded artwork with a size cap. Eviction removes the least recently used images first.
/// Thread-safe.
public sealed class ArtworkDiskCache(IArtworkCacheStorage storage, long byteLimit = ArtworkDiskCache.DefaultByteLimit, TimeProvider? clock = null)
{
    /// Cap on the total size of cached artwork.
    public const long DefaultByteLimit = 256L * 1024 * 1024;
    /// Folder inside the cache directory that holds cached artwork.
    public const string FolderName = "Artwork";

    private readonly TimeProvider _clock = clock ?? TimeProvider.System;
    private readonly Lock _lock = new();

    /// {AppPaths.CacheDirectory}/Artwork.
    public static string DefaultDirectory() => Path.Combine(AppPaths.CacheDirectory, FolderName);

    /// The production cache in DefaultDirectory().
    public static ArtworkDiskCache CreateDefault() => new(new FileArtworkCacheStorage(DefaultDirectory()));

    /// SHA-256 of the URL as 64 lower-case hex digits.
    public static string Key(Uri url) => Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(url.AbsoluteUri)));

    /// Returns cached bytes and marks them as used. Null on a miss or a read failure.
    public byte[]? Get(Uri url)
    {
        lock (_lock)
        {
            var key = Key(url);
            byte[]? data;
            try
            {
                data = storage.Read(key);
                if (data is null) return null;
                storage.Touch(key, _clock.GetUtcNow());
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException)
            {
                return null;
            }
            return data;
        }
    }

    public void Store(Uri url, byte[] data)
    {
        lock (_lock)
        {
            storage.Write(Key(url), data, _clock.GetUtcNow());
            Trim();
        }
    }

    /// Removes the least recently used entries until the total is within the byte limit.
    public void Trim()
    {
        lock (_lock)
        {
            var entries = storage.Entries().ToList();
            var total = entries.Sum(entry => entry.ByteCount);
            if (total <= byteLimit) return;
            entries.Sort((a, b) => a.LastAccess != b.LastAccess ? a.LastAccess.CompareTo(b.LastAccess) : string.CompareOrdinal(a.Key, b.Key));
            foreach (var entry in entries)
            {
                if (total <= byteLimit) break;
                storage.Remove(entry.Key);
                total -= entry.ByteCount;
            }
        }
    }
}
