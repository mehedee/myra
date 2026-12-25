using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Text.RegularExpressions;
using System.Xml;

namespace Myra.Core.Torrents;

/// A user-configured Torznab endpoint. The API key is kept in the secret store, never in this record.
public sealed record TorznabSource(Guid Id, string Name, Uri Endpoint)
{
    /// Set when the user turns the indexer off. Older editions ignore it.
    public bool? Disabled { get; init; }

    [JsonIgnore]
    public string SecretName => "torznab." + Id.ToString("N");

    /// HTTPS, or HTTP to loopback only. No credentials, fragment or key-like query parameter in the URL.
    public static Uri ValidatedEndpoint(string text)
    {
        if (!Uri.TryCreate(text.Trim(), UriKind.Absolute, out var url) || string.IsNullOrEmpty(url.Host)
            || url.UserInfo.Length > 0 || url.Fragment.Length > 0
            || !(url.Scheme == Uri.UriSchemeHttps || url.Scheme == Uri.UriSchemeHttp && IsLoopbackHost(url))
            || TorrentDiscoveryService.QueryNames(url).Any(n => n.Contains("key", StringComparison.OrdinalIgnoreCase)))
            throw TorrentException.Database("Use HTTPS (or local loopback HTTP) and enter the API key separately.");
        return url;
    }

    internal static bool IsLoopbackHost(Uri url) => url.Host is "localhost" or "127.0.0.1" or "[::1]" or "::1";
}

public sealed record TorrentDiscoveryItem(
    string Id,
    string Title,
    string Provider,
    Uri SourceUrl,
    string License,
    Uri? TorrentUrl = null,
    string? Magnet = null,
    string? ArchiveId = null,
    long? Size = null,
    int? Seeders = null);

/// Network and parsing rules for discovery sources. Requests use HTTPS (or loopback HTTP), no cookies,
/// checked redirects and bounded responses.
public sealed partial class TorrentDiscoveryService(HttpClient? client = null)
{
    public const int PageSize = 20;
    public const int ResponseLimit = 2 * 1024 * 1024;

    private readonly HttpClient _client = client ?? SafeHttp.CreateClient(TimeSpan.FromSeconds(25));

    public static IReadOnlyList<TorrentDiscoveryItem> OpenMovies { get; } =
        new[] { ("Big Buck Bunny", "big-buck-bunny"), ("Cosmos Laundromat", "cosmos-laundromat"), ("Sintel", "sintel"), ("Tears of Steel", "tears-of-steel") }
            .Select(movie => new TorrentDiscoveryItem(
                "open:" + movie.Item2, movie.Item1, "Open Movies", new Uri("https://webtorrent.io/free-torrents"),
                "Creative Commons — verify the source license", TorrentUrl: new Uri("https://webtorrent.io/torrents/" + movie.Item2 + ".torrent")))
            .ToList();

    /// GET with a 45-second limit and a size limit. Redirects stay on the same scheme, host and port
    /// (Internet Archive may move to a *.archive.org download host).
    public async Task<byte[]> FetchAsync(Uri url, int limit = ResponseLimit, CancellationToken cancellationToken = default)
    {
        if (!IsAllowedTransport(url)) throw new TorrentException(TorrentErrorKind.UnsafePath);
        using var deadline = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        deadline.CancelAfter(TimeSpan.FromSeconds(45));
        var (response, _) = await SafeHttp.SendAsync(_client, url, target => new HttpRequestMessage(HttpMethod.Get, target),
            target => AllowRedirect(url, target), deadline.Token).ConfigureAwait(false);
        using (response)
        {
            if ((int)response.StatusCode != 200) throw TorrentException.Database("Source is unavailable or its response is too large.");
            return await SafeHttp.ReadBoundedAsync(response, limit,
                () => TorrentException.Database("Source response exceeds the size limit."), deadline.Token).ConfigureAwait(false);
        }
    }

    internal static bool IsAllowedTransport(Uri url) =>
        url.IsAbsoluteUri && url.UserInfo.Length == 0
        && (url.Scheme == Uri.UriSchemeHttps || url.Scheme == Uri.UriSchemeHttp && TorznabSource.IsLoopbackHost(url));

    internal static bool AllowRedirect(Uri origin, Uri target)
    {
        var archive = origin.Host == "archive.org" && target.Host.EndsWith(".archive.org", StringComparison.OrdinalIgnoreCase)
            && origin.Query.Length == 0;
        return (string.Equals(target.Host, origin.Host, StringComparison.OrdinalIgnoreCase) || archive)
            && target.Port == origin.Port && target.Scheme == origin.Scheme && target.UserInfo.Length == 0;
    }

    /// Quoted literal title matching: user text cannot change the licence filter.
    public static Uri ArchiveUrl(string query, int page)
    {
        var escaped = query.Replace("\\", "\\\\").Replace("\"", "\\\"");
        return new Uri("https://archive.org/advancedsearch.php?" + Query([
            ("q", "mediatype:movies AND licenseurl:* AND title:\"" + escaped + "\""),
            ("fl[]", "identifier"), ("fl[]", "title"), ("fl[]", "licenseurl"),
            ("rows", PageSize.ToString()), ("page", Math.Max(1, page).ToString()), ("output", "json"),
        ]));
    }

    /// Keeps only items with a safe identifier and a declared Creative Commons licence or public-domain mark.
    public static List<TorrentDiscoveryItem> ParseArchive(byte[] data)
    {
        try
        {
            using var document = JsonDocument.Parse(data);
            if (!document.RootElement.TryGetProperty("response", out var response) || response.ValueKind != JsonValueKind.Object
                || !response.TryGetProperty("docs", out var docs) || docs.ValueKind != JsonValueKind.Array)
                throw new TorrentException(TorrentErrorKind.InvalidSettings);
            var items = new List<TorrentDiscoveryItem>();
            foreach (var doc in docs.EnumerateArray().Take(PageSize))
            {
                if (doc.ValueKind != JsonValueKind.Object || String(doc, "identifier") is not { } id || !SafeIdentifier().IsMatch(id)
                    || String(doc, "title") is not { } title)
                    continue;
                var license = String(doc, "licenseurl")
                    ?? (doc.TryGetProperty("licenseurl", out var list) && list.ValueKind == JsonValueKind.Array
                        ? list.EnumerateArray().Select(v => v.ValueKind == JsonValueKind.String ? v.GetString() : null).FirstOrDefault()
                        : null)
                    ?? "";
                if (!IsOpenLicense(license)) continue;
                items.Add(new TorrentDiscoveryItem("archive:" + id, title, "Internet Archive", new Uri("https://archive.org/details/" + id),
                    license, ArchiveId: id));
            }
            return items;
        }
        catch (JsonException error)
        {
            throw new TorrentException(TorrentErrorKind.InvalidSettings, inner: error);
        }
    }

    /// creativecommons.org licences (/licenses/...) and public-domain tools (/publicdomain/...).
    public static bool IsOpenLicense(string license) =>
        Uri.TryCreate(license, UriKind.Absolute, out var url) && url.Scheme is "http" or "https"
        && url.Host.Equals("creativecommons.org", StringComparison.OrdinalIgnoreCase)
        && (url.AbsolutePath.StartsWith("/licenses/", StringComparison.Ordinal) || url.AbsolutePath.StartsWith("/publicdomain/", StringComparison.Ordinal));

    /// The .torrent download URL of an Archive item.
    public async Task<Uri> ArchiveTorrentAsync(string id, CancellationToken cancellationToken = default)
    {
        if (!SafeIdentifier().IsMatch(id)) throw new TorrentException(TorrentErrorKind.UnsafePath);
        var data = await FetchAsync(new Uri("https://archive.org/metadata/" + id + "/files"), cancellationToken: cancellationToken).ConfigureAwait(false);
        string? name = null;
        try
        {
            using var document = JsonDocument.Parse(data);
            if (document.RootElement.TryGetProperty("result", out var files) && files.ValueKind == JsonValueKind.Array)
                name = files.EnumerateArray().Select(f => f.ValueKind == JsonValueKind.Object ? String(f, "name") : null)
                    .FirstOrDefault(n => n is not null && n.EndsWith(".torrent", StringComparison.Ordinal));
        }
        catch (JsonException)
        {
        }
        if (name is null || name.Contains('/') || name.Contains('\\') || name == "..")
            throw TorrentException.Database("This Archive item has no torrent available.");
        return new Uri("https://archive.org/download/" + id + "/" + Uri.EscapeDataString(name));
    }

    /// Replaces search parameters and keeps the endpoint's own parameters. The key is only in this URL,
    /// which is never shown or saved.
    public static Uri TorznabUrl(TorznabSource source, string key, string query, int page, int limit = PageSize)
    {
        TorznabSource.ValidatedEndpoint(source.Endpoint.AbsoluteUri);
        string[] replaced = ["t", "q", "apikey", "offset", "limit", "extended"];
        var kept = QueryPairs(source.Endpoint).Where(p => !replaced.Contains(p.Name.ToLowerInvariant()));
        var builder = new UriBuilder(source.Endpoint)
        {
            Query = Query([.. kept,
                ("t", "search"), ("q", query), ("offset", ((Math.Max(1, page) - 1) * limit).ToString()),
                ("limit", limit.ToString()), ("extended", "1"), ("apikey", key)]),
        };
        return builder.Uri;
    }

    /// The capabilities request of Test connection.
    public static Uri TorznabCapabilitiesUrl(Uri endpoint, string key)
    {
        var kept = QueryPairs(endpoint).Where(p => !new[] { "t", "q", "apikey" }.Contains(p.Name.ToLowerInvariant()));
        return new UriBuilder(endpoint) { Query = Query([.. kept, ("t", "caps"), ("apikey", key)]) }.Uri;
    }

    internal static IEnumerable<string> QueryNames(Uri url) => QueryPairs(url).Select(p => p.Name);

    private static IEnumerable<(string Name, string Value)> QueryPairs(Uri url)
    {
        var query = url.Query.TrimStart('?');
        foreach (var pair in query.Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            var equals = pair.IndexOf('=');
            var name = Uri.UnescapeDataString((equals < 0 ? pair : pair[..equals]).Replace('+', ' '));
            var value = equals < 0 ? "" : Uri.UnescapeDataString(pair[(equals + 1)..].Replace('+', ' '));
            yield return (name, value);
        }
    }

    private static string Query(IEnumerable<(string Name, string Value)> pairs) =>
        string.Join('&', pairs.Select(p => Uri.EscapeDataString(p.Name) + "=" + Uri.EscapeDataString(p.Value)));

    private static string? String(JsonElement element, string name) =>
        element.TryGetProperty(name, out var value) && value.ValueKind == JsonValueKind.String ? value.GetString() : null;

    [GeneratedRegex("^[A-Za-z0-9._-]+$")]
    private static partial Regex SafeIdentifier();
}

/// The indexers the user can search: the two built-in sources and their own Torznab endpoints.
/// sources.json keeps the endpoints in the format older editions read; the built-in on/off choices are in a
/// second file beside it. API keys are only in the secret store.
public sealed class TorrentDiscovery
{
    public const int MaximumSources = 10;

    private readonly TorrentDiscoveryService _service;
    private readonly ISecretStore _secrets;
    private readonly string _storagePath;
    private readonly Lock _lock = new();
    private List<TorznabSource> _sources = [];
    private HashSet<Guid> _builtInsOff = [];

    public TorrentDiscovery(TorrentDiscoveryService service, ISecretStore secrets, string storagePath)
    {
        _service = service;
        _secrets = secrets;
        _storagePath = storagePath;
        Search = new TorrentSearchSession(new TorrentSearchEngine(service, secrets), () => Indexers);
    }

    /// The indexer list changed.
    public event EventHandler? Changed;

    public TorrentDiscoveryService Service => _service;

    public TorrentSearchSession Search { get; }

    public IReadOnlyList<TorznabSource> Sources
    {
        get { lock (_lock) return [.. _sources]; }
    }

    /// Built-ins first, then the user's endpoints.
    public IReadOnlyList<TorrentIndexer> Indexers
    {
        get
        {
            lock (_lock)
                return
                [
                    new(TorrentIndexer.InternetArchiveId, "Internet Archive", TorrentIndexerKind.InternetArchive, null, !_builtInsOff.Contains(TorrentIndexer.InternetArchiveId)),
                    new(TorrentIndexer.BlenderId, "Blender Open Movies", TorrentIndexerKind.BlenderOpenMovies, null, !_builtInsOff.Contains(TorrentIndexer.BlenderId)),
                    .. _sources.Select(s => new TorrentIndexer(s.Id, s.Name, TorrentIndexerKind.Torznab, s.Endpoint, s.Disabled != true)),
                ];
        }
    }

    private string BuiltInPath => Path.Combine(Path.GetDirectoryName(_storagePath)!, "BuiltInIndexers.json");

    /// Reads sources.json (under 1 MB) and revalidates every endpoint.
    public void Load()
    {
        LoadBuiltIns();
        if (!File.Exists(_storagePath)) return;
        var data = File.ReadAllBytes(_storagePath);
        if (data.Length >= 1024 * 1024) throw new TorrentException(TorrentErrorKind.InvalidSettings);
        List<TorznabSource> sources;
        try
        {
            sources = JsonSerializer.Deserialize<List<TorznabSource>>(data, SwiftJson.Options) ?? [];
        }
        catch (JsonException error)
        {
            throw new TorrentException(TorrentErrorKind.InvalidSettings, inner: error);
        }
        foreach (var source in sources) TorznabSource.ValidatedEndpoint(source.Endpoint.AbsoluteUri);
        lock (_lock) _sources = [.. sources.Take(MaximumSources)];
    }

    /// An unreadable choice file leaves the built-ins on; it holds nothing else.
    private void LoadBuiltIns()
    {
        try
        {
            var info = new FileInfo(BuiltInPath);
            if (!info.Exists || info.Length >= 64 * 1024) return;
            var off = JsonSerializer.Deserialize<HashSet<Guid>>(File.ReadAllBytes(BuiltInPath), SwiftJson.Options) ?? [];
            lock (_lock) _builtInsOff = off;
        }
        catch (Exception error) when (error is JsonException or IOException or UnauthorizedAccessException)
        {
        }
    }

    /// Turns an indexer on or off. The choice is applied only when it could be saved.
    public void SetEnabled(Guid id, bool enabled)
    {
        lock (_lock)
        {
            var index = _sources.FindIndex(s => s.Id == id);
            if (index >= 0)
            {
                var previous = _sources[index];
                _sources[index] = previous with { Disabled = enabled ? null : true };
                try
                {
                    Persist();
                }
                catch
                {
                    _sources[index] = previous;
                    throw;
                }
            }
            else if (id == TorrentIndexer.InternetArchiveId || id == TorrentIndexer.BlenderId)
            {
                var off = new HashSet<Guid>(_builtInsOff);
                if (enabled) off.Remove(id);
                else off.Add(id);
                AtomicFile.WriteAllBytes(BuiltInPath, JsonSerializer.SerializeToUtf8Bytes(off, SwiftJson.Options));
                _builtInsOff = off;
            }
        }
        Raise();
    }

    /// Why this name and address cannot be added, or null. The wording is shown to the user.
    public string? Problem(string name, string endpoint)
    {
        var trimmed = Trimmed(name);
        if (trimmed.Length == 0) return "Give the indexer a name.";
        Uri url;
        try
        {
            url = TorznabSource.ValidatedEndpoint(endpoint);
        }
        catch (TorrentException)
        {
            return "Use an HTTPS address, or http://localhost for your own Jackett or Prowlarr. Enter the API key in its own field, not in the address.";
        }
        lock (_lock)
        {
            if (_sources.Count >= MaximumSources) return $"You can add up to {MaximumSources} indexers. Remove one first.";
        }
        return Indexers.Any(i => i.Name.Equals(trimmed, StringComparison.OrdinalIgnoreCase) || i.Url == url)
            ? "An indexer with this name or address already exists." : null;
    }

    private static string Trimmed(string name)
    {
        var trimmed = name.Trim();
        return trimmed.Length > 100 ? trimmed[..100] : trimmed;
    }

    public TorznabSource AddSource(string name, string endpoint, string key)
    {
        if (Problem(name, endpoint) is { } problem) throw TorrentException.Database(problem);
        var source = new TorznabSource(Guid.NewGuid(), Trimmed(name), TorznabSource.ValidatedEndpoint(endpoint));
        _secrets.Save(source.SecretName, key.Trim());
        try
        {
            lock (_lock)
            {
                _sources.Add(source);
                Persist();
            }
        }
        catch
        {
            lock (_lock) _sources.RemoveAll(s => s.Id == source.Id);
            _secrets.Save(source.SecretName, "");
            throw;
        }
        Raise();
        return source;
    }

    public void RemoveSource(Guid id)
    {
        TorznabSource source;
        lock (_lock)
        {
            var index = _sources.FindIndex(s => s.Id == id);
            if (index < 0) return;
            source = _sources[index];
            _sources.RemoveAt(index);
            try
            {
                Persist();
            }
            catch
            {
                // Still configured on disk, so it keeps its place and its key.
                _sources.Insert(index, source);
                throw;
            }
        }
        Search.Forget(id);
        Raise();
        _secrets.Save(source.SecretName, "");
    }

    /// Called with the lock held, so two changes cannot write an older list over a newer one.
    private void Persist() => AtomicFile.WriteAllBytes(_storagePath, JsonSerializer.SerializeToUtf8Bytes(_sources, SwiftJson.Options));

    private void Raise() => Changed?.Invoke(this, EventArgs.Empty);
}
