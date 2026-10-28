using System.Globalization;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Text.RegularExpressions;

namespace Myra.Core.Torrents;

public enum TorrentErrorKind
{
    InvalidIdentity,
    UnsafePath,
    InvalidSettings,
    ProtectedDownload,
    ConsentRequired,
    Quota,
    Database,
    Unsupported,
}

/// Torrent failures with the macOS wording. Database also carries engine and source messages.
public sealed class TorrentException : Exception
{
    public TorrentException(TorrentErrorKind kind, string? detail = null, long required = 0, long available = 0, Exception? inner = null)
        : base(Describe(kind, detail, required, available), inner)
    {
        Kind = kind;
        Required = required;
        Available = available;
    }

    public TorrentErrorKind Kind { get; }
    public long Required { get; }
    public long Available { get; }

    public static TorrentException Database(string message, Exception? inner = null) => new(TorrentErrorKind.Database, message, inner: inner);

    public static TorrentException Quota(long required, long available) => new(TorrentErrorKind.Quota, required: required, available: available);

    private static string Describe(TorrentErrorKind kind, string? detail, long required, long available) => kind switch
    {
        TorrentErrorKind.InvalidIdentity => "The magnet does not contain a valid BitTorrent identity.",
        TorrentErrorKind.UnsafePath => "This torrent contains an unsafe file path or symbolic link.",
        TorrentErrorKind.InvalidSettings => "Choose a cache size between 1 and 10,240 GB and a non-negative upload limit.",
        TorrentErrorKind.ProtectedDownload => "Stop playback and turn off Keep Download before removing this cache.",
        TorrentErrorKind.ConsentRequired =>
            "Accept the torrent privacy notice before networking. Torrent networking starts only after you add a link.",
        TorrentErrorKind.Quota =>
            $"This torrent needs {TorrentFormat.Bytes(required)}; {TorrentFormat.Bytes(available)} is available in the cache. Increase the limit or remove an unused torrent.",
        TorrentErrorKind.Unsupported => detail ?? "This torrent is not supported.",
        _ => "Torrent database: " + (detail ?? "unknown error"),
    };
}

public static class TorrentFormat
{
    /// Decimal units, like the macOS file byte counter (1 KB = 1000 bytes).
    public static string Bytes(long count)
    {
        if (count < 1000) return count.ToString(CultureInfo.InvariantCulture) + " bytes";
        string[] units = ["KB", "MB", "GB", "TB", "PB"];
        double value = count;
        var unit = -1;
        while (value >= 1000 && unit < units.Length - 1)
        {
            value /= 1000;
            unit++;
        }
        return value.ToString(value < 10 ? "0.#" : "0", CultureInfo.InvariantCulture) + " " + units[unit];
    }
}

/// Canonical identity: "btih-" + 40 hex (v1) or "btmh-" + 64 hex (v2 SHA-256). Excludes display
/// names, trackers and temporary stream URLs, so the same torrent always maps to the same record.
[JsonConverter(typeof(TorrentIdentityJsonConverter))]
public sealed partial class TorrentIdentity : IEquatable<TorrentIdentity>
{
    private TorrentIdentity(string rawValue) => RawValue = rawValue;

    public string RawValue { get; }

    public static TorrentIdentity Parse(string rawValue)
    {
        var value = rawValue.ToLowerInvariant();
        var length = value.StartsWith("btih-", StringComparison.Ordinal) ? 40
            : value.StartsWith("btmh-", StringComparison.Ordinal) ? 64
            : throw new TorrentException(TorrentErrorKind.InvalidIdentity);
        var hash = value[5..];
        if (hash.Length != length || !hash.All(c => c is >= '0' and <= '9' or >= 'a' and <= 'f'))
            throw new TorrentException(TorrentErrorKind.InvalidIdentity);
        return new TorrentIdentity(value);
    }

    public static bool TryParse(string? rawValue, out TorrentIdentity? identity)
    {
        identity = null;
        if (rawValue is null) return false;
        try
        {
            identity = Parse(rawValue);
            return true;
        }
        catch (TorrentException)
        {
            return false;
        }
    }

    /// Prefers the v1 identity for hybrids (as the macOS engine does). Base32 v1 hashes are accepted.
    public static TorrentIdentity FromMagnet(string magnet)
    {
        var text = magnet.Trim();
        if (!text.StartsWith("magnet:?", StringComparison.OrdinalIgnoreCase) || text.Length > 16 * 1024)
            throw new TorrentException(TorrentErrorKind.InvalidIdentity);
        var topics = MagnetParameters(text)
            .Where(p => p.Name.Equals("xt", StringComparison.OrdinalIgnoreCase))
            .Select(p => p.Value)
            .ToList();
        foreach (var topic in topics.Where(t => t.StartsWith("urn:btih:", StringComparison.OrdinalIgnoreCase)))
        {
            var hash = topic[9..].ToLowerInvariant();
            if (hash.Length == 32)
            {
                if (Base32(hash) is not { } bytes) continue;
                hash = Convert.ToHexStringLower(bytes);
            }
            if (TryParse("btih-" + hash, out var identity)) return identity!;
        }
        foreach (var topic in topics.Where(t => t.StartsWith("urn:btmh:1220", StringComparison.OrdinalIgnoreCase)))
            if (TryParse("btmh-" + topic[13..], out var identity)) return identity!;
        throw new TorrentException(TorrentErrorKind.InvalidIdentity);
    }

    /// Query parameters of a magnet link. '+' decodes to a space, as in form encoding.
    internal static IEnumerable<(string Name, string Value)> MagnetParameters(string magnet)
    {
        var question = magnet.IndexOf('?');
        if (question < 0) yield break;
        var query = magnet[(question + 1)..];
        var hash = query.IndexOf('#');
        if (hash >= 0) query = query[..hash];
        foreach (var pair in query.Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            var equals = pair.IndexOf('=');
            var name = equals < 0 ? pair : pair[..equals];
            var value = equals < 0 ? "" : pair[(equals + 1)..];
            string decoded;
            try
            {
                decoded = Uri.UnescapeDataString(value.Replace('+', ' '));
            }
            catch (UriFormatException)
            {
                continue;
            }
            yield return (Uri.UnescapeDataString(name), decoded);
        }
    }

    /// Progress and completion key for one file of this torrent.
    public string FileKey(int index) => $"myra-torrent:{RawValue}:{index}";

    public bool IsV1 => RawValue.StartsWith("btih-", StringComparison.Ordinal);

    private static byte[]? Base32(string raw)
    {
        const string alphabet = "abcdefghijklmnopqrstuvwxyz234567";
        uint accumulator = 0;
        var bits = 0;
        var bytes = new List<byte>(20);
        foreach (var character in raw)
        {
            var value = alphabet.IndexOf(character);
            if (value < 0) return null;
            accumulator = (accumulator << 5) | (uint)value;
            bits += 5;
            if (bits >= 8)
            {
                bits -= 8;
                bytes.Add((byte)(accumulator >> bits));
            }
        }
        return bytes.Count == 20 ? [.. bytes] : null;
    }

    public bool Equals(TorrentIdentity? other) => other is not null && RawValue == other.RawValue;
    public override bool Equals(object? obj) => obj is TorrentIdentity other && Equals(other);
    public override int GetHashCode() => RawValue.GetHashCode(StringComparison.Ordinal);
    public override string ToString() => RawValue;
    public static bool operator ==(TorrentIdentity? left, TorrentIdentity? right) => Equals(left, right);
    public static bool operator !=(TorrentIdentity? left, TorrentIdentity? right) => !Equals(left, right);
}

/// Stored as {"rawValue": "..."} like the macOS Codable form; decoding revalidates the value.
internal sealed class TorrentIdentityJsonConverter : JsonConverter<TorrentIdentity>
{
    public override TorrentIdentity Read(ref Utf8JsonReader reader, Type typeToConvert, JsonSerializerOptions options)
    {
        using var document = JsonDocument.ParseValue(ref reader);
        if (document.RootElement.ValueKind != JsonValueKind.Object
            || !document.RootElement.TryGetProperty("rawValue", out var raw) || raw.ValueKind != JsonValueKind.String
            || !TorrentIdentity.TryParse(raw.GetString(), out var identity))
            throw new JsonException("Invalid torrent identity.");
        return identity!;
    }

    public override void Write(Utf8JsonWriter writer, TorrentIdentity value, JsonSerializerOptions options)
    {
        writer.WriteStartObject();
        writer.WriteString("rawValue", value.RawValue);
        writer.WriteEndObject();
    }
}

/// One file of a torrent. Path uses '/' separators and is relative to the torrent's cache folder.
public sealed record TorrentFile(int Index, string Path, long Size, bool IsSymlink = false)
{
    [JsonIgnore]
    public string Name => Path[(Path.LastIndexOf('/') + 1)..];

    [JsonIgnore]
    public bool HasSafePath => Index >= 0 && !IsSymlink && TorrentPaths.IsSafeRelativePath(Path);

    [JsonIgnore]
    public bool IsPlayable => HasSafePath && Size > 0 && TorrentStreamTypes.IsVideo(Path);

    /// Season and episode from the file name. Files without markers keep natural path order.
    [JsonIgnore]
    public TorrentEpisode? Episode => TorrentEpisode.FromFileName(Name);

    /// Series episodes first in season/episode order, then remaining videos in natural order.
    public static List<TorrentFile> PlaybackOrder(IEnumerable<TorrentFile> files) =>
        files.Where(f => f.IsPlayable).Order(Comparer<TorrentFile>.Create((left, right) =>
        {
            var (a, b) = (left.Episode, right.Episode);
            if (a is { } x && b is { } y && x != y) return x.CompareTo(y);
            if (a is not null && b is null) return -1;
            if (a is null && b is not null) return 1;
            var comparison = NaturalStringComparer.Instance.Compare(left.Path, right.Path);
            return comparison != 0 ? comparison : left.Index.CompareTo(right.Index);
        })).ToList();

    /// The file Play and Download act on before the user picks another one. A series starts at
    /// its first episode; otherwise the largest video is chosen (lowest index breaks ties).
    public static TorrentFile? DefaultSelection(IEnumerable<TorrentFile> files)
    {
        var playable = PlaybackOrder(files);
        if (playable.Any(f => f.Episode is not null)) return playable.FirstOrDefault();
        return playable.OrderByDescending(f => f.Size).ThenBy(f => f.Index).FirstOrDefault();
    }
}

public readonly partial record struct TorrentEpisode(int Season, int Number) : IComparable<TorrentEpisode>
{
    public int CompareTo(TorrentEpisode other) =>
        Season != other.Season ? Season.CompareTo(other.Season) : Number.CompareTo(other.Number);

    /// Recognises S01E02, S1 E2 and 1x02 markers. Numbers are bounded to avoid overflow.
    public static TorrentEpisode? FromFileName(string fileName)
    {
        var match = Marker().Match(fileName);
        if (!match.Success) return null;
        var season = match.Groups[1].Success ? match.Groups[1].Value : match.Groups[3].Value;
        var episode = match.Groups[2].Success ? match.Groups[2].Value : match.Groups[4].Value;
        return int.TryParse(season, CultureInfo.InvariantCulture, out var s) && int.TryParse(episode, CultureInfo.InvariantCulture, out var e)
            ? new TorrentEpisode(s, e)
            : null;
    }

    [GeneratedRegex(@"(?:^|[^a-z0-9])s(\d{1,3})[ ._-]?e(\d{1,4})(?!\d)|(?:^|[^0-9])(\d{1,2})x(\d{1,3})(?!\d)", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant)]
    private static partial Regex Marker();
}

/// Magnet text or an imported .torrent copied into app-owned storage (never an external path).
public sealed record TorrentSource(string? Magnet = null, string? ImportedTorrent = null)
{
    public static TorrentSource FromMagnet(string magnet) => new(Magnet: magnet);
    public static TorrentSource FromImport(string fileName) => new(ImportedTorrent: fileName);
}

public sealed record TorrentJob(TorrentIdentity Identity, string Name, TorrentSource Source, IReadOnlyList<TorrentFile> Files)
{
    public int? SelectedFileIndex { get; init; }
    public bool KeepDownload { get; init; }
    /// File waiting to be copied to Downloads when it completes. Cleared after a successful copy.
    public int? PendingExportIndex { get; init; }
    public DateTimeOffset AddedAt { get; init; } = DateTimeOffset.Now;
    /// The selected file was fully downloaded and verified. Shown as Completed after a restart.
    public bool Completed { get; init; }

    [JsonIgnore]
    public string Id => Identity.RawValue;

    [JsonIgnore]
    public TorrentFile? SelectedFile => Files.FirstOrDefault(f => f.Index == SelectedFileIndex);
}

public sealed record TorrentPlaybackProgress(double Seconds, double Duration, DateTimeOffset UpdatedAt);

/// Live state of one transfer. Saved transfers start as "Paused — ready to resume".
public sealed record TorrentTransfer
{
    public string State { get; init; } = "Paused — ready to resume";
    public long Downloaded { get; init; }
    public long Total { get; init; }
    public long DownloadSpeed { get; init; }
    public long UploadSpeed { get; init; }
    public int Peers { get; init; }
    public bool Paused { get; init; } = true;
    public bool Completed { get; init; }
    public bool Exported { get; init; }
    /// Contiguous verified seconds ahead of the playhead, estimated from the read-ahead bitrate.
    public double BufferedSeconds { get; init; }
    /// Percent of the selected video that is verified on disk.
    public double StreamPercent { get; init; }
}

/// Plain value for the Downloads and Transfers screens. Built from service state only.
public sealed record TorrentTransferRow(
    string Id,
    string Name,
    string State,
    long BytesDone,
    long BytesTotal,
    long DownloadSpeed,
    long UploadSpeed,
    int Peers,
    bool IsStreaming,
    bool IsComplete,
    bool IsPaused,
    bool KeepDownload,
    double BufferedSeconds,
    double StreamPercent = 0)
{
    public TorrentTransferRow(TorrentJob job, TorrentTransfer transfer, bool isStreaming)
        : this(job.Id, job.Name, transfer.State, transfer.Downloaded, transfer.Total, transfer.DownloadSpeed, transfer.UploadSpeed,
            transfer.Peers, isStreaming, transfer.Completed, transfer.Paused, job.KeepDownload, transfer.BufferedSeconds,
            transfer.StreamPercent)
    {
    }
}

/// A stream the libVLC player can open: http://127.0.0.1:{port}/{token}/{index}.{ext}.
public sealed record TorrentPlayback(TorrentIdentity Identity, TorrentFile File, Uri Url, double ResumeSeconds)
{
    /// Category used for torrent streams in player and history code paths.
    public static readonly Guid CategoryId = new("5E7A11D2-0B7B-4C59-9C1B-1A0F0D7E0C11");

    public GlobalSearchResult ToSearchResult() => new(
        CategoryId, "Torrents", new Uri(Url, "./"),
        new DirectoryEntry(File.Name, Url, EntryKind.File, File.Size), File.Path, null);
}

/// Video types that can be streamed, and their HTTP content types (the macOS engine's table).
public static class TorrentStreamTypes
{
    /// The player's video extensions (MediaFileType). Stream routes need a short alphanumeric extension.
    public static bool IsVideo(string path)
    {
        var extension = Extension(path);
        return extension.Length is > 0 and <= 10 && extension.All(char.IsAsciiLetterOrDigit)
            && MediaFileType.IsVideo(new DirectoryEntry("video." + extension, new Uri("file:///video." + extension), EntryKind.File));
    }

    public static string Extension(string path)
    {
        var name = path[(path.LastIndexOf('/') + 1)..];
        var dot = name.LastIndexOf('.');
        return dot < 0 ? "" : name[(dot + 1)..].ToLowerInvariant();
    }

    public static string ContentType(string path) => Extension(path) switch
    {
        "mp4" or "m4v" => "video/mp4",
        "mkv" => "video/x-matroska",
        "webm" => "video/webm",
        "avi" => "video/x-msvideo",
        "mov" => "video/quicktime",
        "ts" or "m2ts" => "video/mp2t",
        "mpg" or "mpeg" or "vob" => "video/mpeg",
        _ => "application/octet-stream",
    };
}
