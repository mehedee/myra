using System.Text.Json;

namespace Myra.Core.Torrents;

public enum TorrentLinkKind
{
    Ignored,
    Magnet,
    TorrentFile,
}

/// What an opened or pasted link means for torrents. Value is the magnet text or the local file path.
public sealed record TorrentLinkRoute(TorrentLinkKind Kind, string Value = "")
{
    public static readonly TorrentLinkRoute Ignored = new(TorrentLinkKind.Ignored);
}

public static class TorrentLinkRouter
{
    /// Largest accepted .torrent file (also the limit for downloaded .torrent data).
    public const int MaximumTorrentFileBytes = 16 * 1024 * 1024;

    /// Magnets route to Magnet; a local file ending in .torrent (any case) routes to TorrentFile. Remote
    /// .torrent URLs and every other link are ignored.
    public static TorrentLinkRoute Route(string text)
    {
        var value = text.Trim();
        if (value.StartsWith("magnet:", StringComparison.OrdinalIgnoreCase)) return new(TorrentLinkKind.Magnet, value);
        string? path = null;
        if (Uri.TryCreate(value, UriKind.Absolute, out var url) && url.IsFile) path = url.LocalPath;
        else if (!value.Contains("://", StringComparison.Ordinal) && Path.IsPathFullyQualified(value)) path = value;
        return path is not null && path.EndsWith(".torrent", StringComparison.OrdinalIgnoreCase)
            ? new(TorrentLinkKind.TorrentFile, path)
            : TorrentLinkRoute.Ignored;
    }

    public static TorrentLinkRoute Route(Uri url) => url.IsFile ? Route(url.LocalPath) : Route(url.OriginalString);

    /// Display name from the magnet's dn parameter. Null when absent or blank.
    public static string? DisplayName(string magnet)
    {
        var value = TorrentIdentity.MagnetParameters(magnet).FirstOrDefault(p => p.Name == "dn").Value?.Trim();
        return string.IsNullOrEmpty(value) ? null : value.Length > 300 ? value[..300] : value;
    }

    /// Reads a local .torrent file for import: the extension, size limit and a regular (non-link) file are required.
    public static byte[] ReadTorrentFile(string path)
    {
        if (!path.EndsWith(".torrent", StringComparison.OrdinalIgnoreCase)) throw new TorrentException(TorrentErrorKind.UnsafePath);
        var info = new FileInfo(path);
        if (!info.Exists || TorrentPaths.IsLink(path) || info.Length > MaximumTorrentFileBytes)
            throw new TorrentException(TorrentErrorKind.UnsafePath);
        using var stream = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read);
        var data = new byte[Math.Min(stream.Length, MaximumTorrentFileBytes + 1L)];
        stream.ReadExactly(data);
        if (stream.ReadByte() != -1) throw new TorrentException(TorrentErrorKind.UnsafePath);
        return data;
    }
}

/// A link waiting for the one-time networking consent before it may be used.
/// A discovery result waits here before its .torrent or Archive metadata is fetched.
public sealed record PendingTorrentLink(string? Magnet = null, byte[]? TorrentData = null, TorrentDiscoveryItem? DiscoveryItem = null)
{
    public bool Equals(PendingTorrentLink? other) =>
        other is not null && Magnet == other.Magnet && Equals(DiscoveryItem, other.DiscoveryItem)
        && (TorrentData is null ? other.TorrentData is null : other.TorrentData is not null && TorrentData.AsSpan().SequenceEqual(other.TorrentData));

    public override int GetHashCode() => HashCode.Combine(Magnet, TorrentData?.Length);
}

/// One-time privacy consent (macOS key torrentNetworkConsentDate). Networking starts only after this is
/// granted and the user adds, resumes or plays a link in the current session; never on launch.
public sealed class TorrentConsent
{
    public const string Key = "torrentNetworkConsentDate";

    /// Shown before the first link is used, and from Settings > Review.
    public const string Notice =
        "Torrent peers and trackers can see your IP address. This is not anonymous. Myra connects to torrent peers only for links you add, never on launch. Only play or download content you have permission to use.";

    public const string NotAccepted = "Not accepted. Networking starts only after you add a link.";

    private readonly string _path;
    private readonly Lock _lock = new();

    public TorrentConsent(string? path = null) => _path = path ?? Path.Combine(TorrentPaths.DefaultDataDirectory, "Consent.json");

    public DateTimeOffset? GrantedAt
    {
        get
        {
            lock (_lock)
            {
                try
                {
                    if (!File.Exists(_path)) return null;
                    using var document = JsonDocument.Parse(File.ReadAllText(_path));
                    if (!document.RootElement.TryGetProperty(Key, out var value) || !value.TryGetDouble(out var seconds)
                        || !double.IsFinite(seconds) || Math.Abs(seconds) > 1e11)
                        return null;
                    return SwiftJson.FromReferenceSeconds(seconds);
                }
                catch (Exception error) when (error is IOException or JsonException or UnauthorizedAccessException)
                {
                    return null;
                }
            }
        }
    }

    public bool IsGranted => GrantedAt is not null;

    public void Grant(DateTimeOffset? at = null)
    {
        lock (_lock)
        {
            var seconds = SwiftJson.ToReferenceSeconds(at ?? DateTimeOffset.Now);
            AtomicFile.WriteAllText(_path, JsonSerializer.Serialize(new Dictionary<string, double> { [Key] = seconds }));
        }
    }

    public void Withdraw()
    {
        lock (_lock)
        {
            if (File.Exists(_path)) File.Delete(_path);
        }
    }
}

public static class TorrentExportPath
{
    /// Path below the shared download folder, e.g. Torrents/{name}/{file path}, with sanitised names.
    public static string RelativePath(string jobName, TorrentFile file)
    {
        var folder = DestinationSafety.Sanitize(jobName);
        var components = file.Path.Split('/', StringSplitOptions.RemoveEmptyEntries).Select(DestinationSafety.Sanitize);
        return string.Join('/', ["Torrents", folder, .. components]);
    }

    /// Never overwrites an existing download: "Name 2.ext", "Name 3.ext" and so on are tried instead.
    public static string UniqueDestination(string destination)
    {
        var folder = Path.GetDirectoryName(destination)!;
        var stem = Path.GetFileNameWithoutExtension(destination);
        var extension = Path.GetExtension(destination);
        var target = destination;
        for (var counter = 2; File.Exists(target) || Directory.Exists(target); counter++)
            target = Path.Combine(folder, $"{stem} {counter}{extension}");
        return target;
    }
}
