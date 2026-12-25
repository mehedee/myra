using System.Globalization;
using System.Text;
using System.Text.RegularExpressions;
using System.Xml;

namespace Myra.Core.Torrents;

public enum TorrentIndexerKind
{
    InternetArchive,
    BlenderOpenMovies,
    Torznab,
}

/// One search indexer. API keys never live here: they stay in the secret store by ID.
public sealed record TorrentIndexer(Guid Id, string Name, TorrentIndexerKind Kind, Uri? Url, bool Enabled)
{
    public static readonly Guid InternetArchiveId = new("6A1D0C0E-0000-4000-8000-000000000001");
    public static readonly Guid BlenderId = new("6A1D0C0E-0000-4000-8000-000000000002");

    public bool IsBuiltIn => Kind != TorrentIndexerKind.Torznab;

    /// One line for Settings. Host, port and path only, so an address never shows credentials or a query.
    public string Note => Kind switch
    {
        TorrentIndexerKind.InternetArchive => "Public-domain and openly licensed films",
        TorrentIndexerKind.BlenderOpenMovies => "Creative Commons short films (curated list)",
        _ => Url is null ? "Torznab" : Url.Authority + Url.AbsolutePath,
    };
}

/// Video quality parsed from a release title, best first.
public enum TorrentQuality
{
    P2160,
    P1080,
    P720,
    P480,
}

public static partial class TorrentQualities
{
    public static string Label(TorrentQuality quality) => quality switch
    {
        TorrentQuality.P2160 => "2160p",
        TorrentQuality.P1080 => "1080p",
        TorrentQuality.P720 => "720p",
        _ => "480p",
    };

    /// Recognises 2160p/4K/UHD, 1080p/1080i, 720p and 480p/576p/DVDRip. Null when the title says nothing.
    public static TorrentQuality? Parse(string title) =>
        Uhd().IsMatch(title) ? TorrentQuality.P2160
        : FullHd().IsMatch(title) ? TorrentQuality.P1080
        : Hd().IsMatch(title) ? TorrentQuality.P720
        : Sd().IsMatch(title) ? TorrentQuality.P480
        : null;

    [GeneratedRegex("(?<![a-z0-9])(2160p|4k|uhd)(?![a-z0-9])", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant)]
    private static partial Regex Uhd();
    [GeneratedRegex("(?<![a-z0-9])1080[pi](?![a-z0-9])", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant)]
    private static partial Regex FullHd();
    [GeneratedRegex("(?<![a-z0-9])720p(?![a-z0-9])", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant)]
    private static partial Regex Hd();
    [GeneratedRegex("(?<![a-z0-9])(480p|576p|dvdrip)(?![a-z0-9])", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant)]
    private static partial Regex Sd();
}

/// One search hit, normalised from any indexer. TorrentUrl can hold a provider passkey, so it is never
/// shown, copied or stored.
public sealed record TorrentSearchResult(string Id, string Title, Guid IndexerId, string IndexerName)
{
    public long? Size { get; init; }
    /// Null when the indexer does not report swarm health.
    public int? Seeders { get; init; }
    public int? Leechers { get; init; }
    /// Lower-case 40-character hex BitTorrent info hash when known.
    public string? Infohash { get; init; }
    public string? Magnet { get; init; }
    public Uri? TorrentUrl { get; init; }
    /// Internet Archive identifier; the torrent link is resolved when the user acts on it.
    public string? ArchiveId { get; init; }
    public DateTimeOffset? Published { get; init; }
    public string? License { get; init; }
    public Uri? SourceUrl { get; init; }
    /// Other indexers that returned the same torrent.
    public IReadOnlyList<string> AlsoFrom { get; init; } = [];

    public TorrentQuality? Quality => TorrentQualities.Parse(Title);

    /// Identity used for de-duplication: the info hash, else a normalised title and size.
    public string DedupeKey => Infohash is not null ? "btih:" + Infohash
        : ArchiveId is not null ? "archive:" + ArchiveId
        : "t:" + new string(Title.ToLowerInvariant().Where(char.IsLetterOrDigit).ToArray()) + ":" + (Size ?? 0).ToString(CultureInfo.InvariantCulture);

    /// A magnet that can be copied. It is always built from the info hash: a supplied magnet can carry the
    /// user's tracker passkey.
    public string? ShareableMagnet => Infohash is null ? null : $"magnet:?xt=urn:btih:{Infohash}&dn={Uri.EscapeDataString(Title)}";

    /// True when Play Now and Download have something to start from.
    public bool IsActionable => Magnet is not null || ShareableMagnet is not null || TorrentUrl is not null || ArchiveId is not null;

    /// The form the transfer service imports: the supplied magnet, else the .torrent file, which holds the trackers
    /// a private torrent needs, else a magnet built from the info hash.
    public TorrentDiscoveryItem ToDiscoveryItem() => new(
        Id, Title, IndexerName, SourceUrl ?? new Uri("https://archive.org/"), License ?? "Rights depend on your source",
        TorrentUrl, Magnet ?? (TorrentUrl is null ? ShareableMagnet : null), ArchiveId, Size, Seeders);
}

public enum TorrentSearchSort
{
    Seeders,
    Size,
    Name,
}

/// Quality and minimum-seeder filters plus ordering.
public sealed record TorrentSearchFilter
{
    public static IReadOnlyList<int> SeederChoices { get; } = [1, 2, 5, 10, 25, 50];

    public IReadOnlySet<TorrentQuality> Qualities { get; init; } = new HashSet<TorrentQuality>();
    public int MinimumSeeders { get; init; } = 1;
    public TorrentSearchSort Sort { get; init; } = TorrentSearchSort.Seeders;

    public bool IsDefault => Qualities.Count == 0 && MinimumSeeders <= 1;

    public static string SortTitle(TorrentSearchSort sort) => sort switch
    {
        TorrentSearchSort.Seeders => "Most seeders",
        TorrentSearchSort.Size => "Largest",
        _ => "A to Z",
    };

    /// Results whose seeder count is unknown (Internet Archive web seeds) pass the seeder filter.
    public List<TorrentSearchResult> Apply(IEnumerable<TorrentSearchResult> results)
    {
        var kept = results.Where(r => (Qualities.Count == 0 || r.Quality is { } q && Qualities.Contains(q))
            && (r.Seeders is not { } seeders || seeders >= MinimumSeeders));
        var ordered = Sort switch
        {
            TorrentSearchSort.Seeders => kept.OrderByDescending(r => r.Seeders ?? -1).ThenBy(r => r.Title, NaturalStringComparer.Instance),
            TorrentSearchSort.Size => kept.OrderByDescending(r => r.Size ?? -1).ThenBy(r => r.Title, NaturalStringComparer.Instance),
            _ => kept.OrderBy(r => r.Title, NaturalStringComparer.Instance),
        };
        return ordered.ThenBy(r => r.Id, StringComparer.Ordinal).ToList();
    }
}

public static class TorrentSearchDeduper
{
    /// Keeps one entry per torrent, in first-seen order. The entry with more seeders wins; missing links and
    /// sizes are filled from the duplicate, and the other indexer's name is remembered.
    public static List<TorrentSearchResult> Merge(IEnumerable<TorrentSearchResult> results)
    {
        var order = new List<string>();
        var byKey = new Dictionary<string, TorrentSearchResult>(StringComparer.Ordinal);
        foreach (var result in results)
        {
            var key = result.DedupeKey;
            if (!byKey.TryGetValue(key, out var existing))
            {
                order.Add(key);
                byKey[key] = result;
                continue;
            }
            var (winner, loser) = (result.Seeders ?? -1) > (existing.Seeders ?? -1) ? (result, existing) : (existing, result);
            byKey[key] = winner with
            {
                Magnet = winner.Magnet ?? loser.Magnet,
                TorrentUrl = winner.TorrentUrl ?? loser.TorrentUrl,
                Size = winner.Size ?? loser.Size,
                Infohash = winner.Infohash ?? loser.Infohash,
                AlsoFrom = winner.AlsoFrom.Concat(loser.AlsoFrom).Append(loser.IndexerName)
                    .Where(name => name != winner.IndexerName).Distinct(StringComparer.Ordinal).ToList(),
            };
        }
        return order.Select(key => byKey[key]).ToList();
    }
}

public enum TorrentSearchFailureKind
{
    BadKey,
    Timeout,
    Unreachable,
    NotTorznab,
    Http,
    Provider,
    SecretStore,
    InvalidEndpoint,
    TooLarge,
}

/// Why one indexer failed, in terms the user can act on. The message never holds an address or a key.
public sealed class TorrentSearchFailure(TorrentSearchFailureKind kind, int code = 0, string text = "") : Exception
{
    public TorrentSearchFailureKind Kind { get; } = kind;
    public int Code { get; } = code;

    public override string Message => Kind switch
    {
        TorrentSearchFailureKind.BadKey => "The indexer rejected the API key. Check it in Settings > Torrents.",
        TorrentSearchFailureKind.Timeout => "The indexer did not answer within 8 seconds.",
        TorrentSearchFailureKind.Unreachable => "The indexer could not be reached. Check the address and your network.",
        TorrentSearchFailureKind.NotTorznab => "The indexer replied with something that is not a Torznab feed.",
        TorrentSearchFailureKind.Http => $"The indexer returned HTTP {Code}.",
        TorrentSearchFailureKind.Provider => text.Length == 0 ? $"The indexer reported error {Code}." : "The indexer reported: " + (text.Length > 160 ? text[..160] : text),
        TorrentSearchFailureKind.SecretStore => "The API key could not be read from the credential store.",
        TorrentSearchFailureKind.InvalidEndpoint => "The indexer address is not allowed. Use HTTPS or a local address.",
        _ => "The indexer response was too large.",
    };

    /// A server can echo the request back; the key is removed from its words.
    internal TorrentSearchFailure Without(string key) => key.Length == 0 ? this
        : new TorrentSearchFailure(Kind, Code, text.Replace(key, "•••", StringComparison.OrdinalIgnoreCase)
            .Replace(Uri.EscapeDataString(key), "•••", StringComparison.OrdinalIgnoreCase));
}

/// What a Torznab response held: search results, or the advertised capabilities.
public sealed record TorznabFeed(IReadOnlyList<TorrentSearchResult> Results, IReadOnlyList<string> Capabilities, bool Truncated);

/// Parses Torznab/Newznab XML. Malformed items are skipped, a provider error becomes a typed failure, and
/// DTDs and entities are refused.
public static class TorznabParser
{
    public const int MaximumBytes = 2 * 1024 * 1024;
    public const int MaximumItems = 100;

    public static TorznabFeed Parse(byte[] data, TorrentIndexer indexer)
    {
        if (data.Length > MaximumBytes) throw new TorrentSearchFailure(TorrentSearchFailureKind.TooLarge);
        var head = Encoding.UTF8.GetString(data);
        if (head.Contains("<!DOCTYPE", StringComparison.OrdinalIgnoreCase) || head.Contains("<!ENTITY", StringComparison.OrdinalIgnoreCase))
            throw new TorrentSearchFailure(TorrentSearchFailureKind.NotTorznab);
        var results = new List<TorrentSearchResult>();
        var capabilities = new List<string>();
        var settings = new XmlReaderSettings
        {
            DtdProcessing = DtdProcessing.Prohibit,
            XmlResolver = null,
            MaxCharactersFromEntities = 0,
            MaxCharactersInDocument = MaximumBytes,
            IgnoreComments = true,
        };
        string? root = null;
        var truncated = false;
        Item? item = null;
        try
        {
            using var reader = XmlReader.Create(new MemoryStream(data), settings);
            var element = "";
            while (reader.Read())
            {
                switch (reader.NodeType)
                {
                    case XmlNodeType.Element:
                        var name = reader.LocalName.ToLowerInvariant();
                        root ??= name;
                        element = name;
                        if (name == "error")
                        {
                            var code = int.TryParse(reader.GetAttribute("code"), out var parsed) ? parsed : 0;
                            var text = reader.GetAttribute("description") ?? "";
                            throw code is >= 100 and <= 102
                                ? new TorrentSearchFailure(TorrentSearchFailureKind.BadKey)
                                : new TorrentSearchFailure(TorrentSearchFailureKind.Provider, code, text);
                        }
                        if (name == "item") item = reader.IsEmptyElement ? null : new Item();
                        else if (root == "caps" && Capability(name) is { } label && reader.GetAttribute("available")?.Equals("yes", StringComparison.OrdinalIgnoreCase) == true
                            && !capabilities.Contains(label))
                            capabilities.Add(label);
                        else if (item is not null && name == "enclosure")
                        {
                            item.Enclosure = reader.GetAttribute("url") ?? "";
                            item.Length = long.TryParse(reader.GetAttribute("length"), out var length) ? length : null;
                        }
                        else if (item is not null && name == "attr" && reader.GetAttribute("name") is { } key && reader.GetAttribute("value") is { } value)
                            item.Attributes[key.ToLowerInvariant()] = value;
                        if (reader.IsEmptyElement) element = "";
                        break;
                    case XmlNodeType.Text or XmlNodeType.CDATA or XmlNodeType.SignificantWhitespace or XmlNodeType.Whitespace when item is not null:
                        if (element == "title") item.Title += reader.Value;
                        else if (element == "link") item.Link += reader.Value;
                        else if (element == "guid") item.Guid += reader.Value;
                        else if (element == "pubdate") item.Date += reader.Value;
                        break;
                    case XmlNodeType.EndElement:
                        element = "";
                        if (reader.LocalName.Equals("item", StringComparison.OrdinalIgnoreCase) && item is not null)
                        {
                            if (results.Count < MaximumItems && item.Result(indexer, results.Count + 1) is { } result) results.Add(result);
                            item = null;
                        }
                        break;
                }
            }
        }
        catch (XmlException)
        {
            // A feed cut off after some good items still helps; anything else is not usable.
            if (results.Count == 0) throw new TorrentSearchFailure(TorrentSearchFailureKind.NotTorznab);
            truncated = true;
        }
        if (root is not ("rss" or "caps")) throw new TorrentSearchFailure(TorrentSearchFailureKind.NotTorznab);
        return new TorznabFeed(results, capabilities, truncated);
    }

    private static string? Capability(string element) => element switch
    {
        "search" => "search",
        "tv-search" => "TV",
        "movie-search" => "movies",
        "audio-search" => "music",
        "book-search" => "books",
        _ => null,
    };

    /// Lower-case 40-character hex from a hex or 32-character base32 info hash. Null when invalid.
    public static string? NormalizedInfohash(string raw)
    {
        var value = raw.Trim().ToLowerInvariant();
        if (value.Length == 40 && value.All(Uri.IsHexDigit)) return value;
        return value.Length == 32 ? MagnetHash("magnet:?xt=urn:btih:" + value) : null;
    }

    private static string? MagnetHash(string magnet)
    {
        try
        {
            var identity = TorrentIdentity.FromMagnet(magnet);
            return identity.IsV1 ? identity.RawValue["btih-".Length..] : null;
        }
        catch (TorrentException)
        {
            return null;
        }
    }

    private static bool IsMagnet(string text)
    {
        if (!text.StartsWith("magnet:", StringComparison.OrdinalIgnoreCase)) return false;
        try
        {
            TorrentIdentity.FromMagnet(text);
            return true;
        }
        catch (TorrentException)
        {
            return false;
        }
    }

    private sealed class Item
    {
        public string Title = "", Link = "", Guid = "", Date = "", Enclosure = "";
        public long? Length;
        public Dictionary<string, string> Attributes { get; } = new(StringComparer.Ordinal);

        public TorrentSearchResult? Result(TorrentIndexer indexer, int number)
        {
            var name = Title.Trim();
            if (name.Length == 0) return null;
            var magnet = new[] { Attributes.GetValueOrDefault("magneturl") ?? "", Enclosure, Link }
                .Select(c => c.Trim()).FirstOrDefault(IsMagnet);
            var infohash = Attributes.TryGetValue("infohash", out var raw) ? NormalizedInfohash(raw) : null;
            if (infohash is null && magnet is not null) infohash = MagnetHash(magnet);
            var download = Download(Enclosure) ?? Download(Link);
            if (magnet is null && infohash is null && download is null) return null;
            var seeders = Count("seeders");
            var leechers = Count("leechers");
            if (leechers is null && Count("peers") is { } peers && seeders is { } s) leechers = Math.Max(0, peers - s);
            var size = long.TryParse(Attributes.GetValueOrDefault("size"), out var bytes) ? bytes : Length;
            var key = infohash ?? (Guid.Trim().Length == 0 ? name : number.ToString(CultureInfo.InvariantCulture));
            return new TorrentSearchResult($"{indexer.Id:N}:{number}:{key}", name, indexer.Id, indexer.Name)
            {
                Size = size is { } value ? Math.Max(0, value) : null,
                Seeders = seeders,
                Leechers = leechers,
                Infohash = infohash,
                Magnet = magnet,
                TorrentUrl = download,
                Published = DateTimeOffset.TryParse(Date.Trim(), CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out var published)
                    ? published : null,
                SourceUrl = indexer.Url,
            };
        }

        private int? Count(string attribute) =>
            int.TryParse(Attributes.GetValueOrDefault(attribute), out var value) ? Math.Max(0, value) : null;

        /// HTTPS, or HTTP to this computer, without credentials.
        private static Uri? Download(string text) =>
            Uri.TryCreate(text.Trim(), UriKind.Absolute, out var url) && url.Host.Length > 0 && TorrentDiscoveryService.IsAllowedTransport(url)
                ? url : null;
    }
}
