using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Text.RegularExpressions;
using System.Xml;

namespace Myra.Core.Torrents;

/// A user-configured Torznab endpoint. The API key is kept in the secret store, never in this record.
public sealed record TorznabSource(Guid Id, string Name, Uri Endpoint)
{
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
    public static Uri TorznabUrl(TorznabSource source, string key, string query, int page)
    {
        TorznabSource.ValidatedEndpoint(source.Endpoint.AbsoluteUri);
        string[] replaced = ["t", "q", "apikey", "offset", "limit", "extended"];
        var kept = QueryPairs(source.Endpoint).Where(p => !replaced.Contains(p.Name.ToLowerInvariant()));
        var builder = new UriBuilder(source.Endpoint)
        {
            Query = Query([.. kept,
                ("t", "search"), ("q", query), ("offset", ((Math.Max(1, page) - 1) * PageSize).ToString()),
                ("limit", PageSize.ToString()), ("extended", "1"), ("apikey", key)]),
        };
        return builder.Uri;
    }

    /// Torznab RSS. DTDs and entities are rejected; provider errors throw. Links that may contain
    /// passkeys are kept only as TorrentUrl for the import and never shown or saved.
    public static List<TorrentDiscoveryItem> ParseTorznab(byte[] data, TorznabSource source)
    {
        if (data.Length > ResponseLimit) throw new TorrentException(TorrentErrorKind.UnsafePath);
        var text = Encoding.UTF8.GetString(data);
        if (text.Contains("<!DOCTYPE", StringComparison.OrdinalIgnoreCase) || text.Contains("<!ENTITY", StringComparison.OrdinalIgnoreCase))
            throw new TorrentException(TorrentErrorKind.UnsafePath);
        var items = new List<TorrentDiscoveryItem>();
        var settings = new XmlReaderSettings
        {
            DtdProcessing = DtdProcessing.Prohibit,
            XmlResolver = null,
            MaxCharactersFromEntities = 0,
            MaxCharactersInDocument = ResponseLimit,
            IgnoreComments = true,
        };
        try
        {
            using var reader = XmlReader.Create(new MemoryStream(data), settings);
            var inItem = false;
            string title = "", magnet = "", enclosure = "";
            long? size = null;
            int? seeders = null;
            var advanced = false;
            // ReadElementContentAsString moves past the title, so the loop reads again only when needed.
            for (var more = reader.Read(); more; more = advanced ? !reader.EOF : reader.Read())
            {
                advanced = false;
                if (reader.NodeType == XmlNodeType.Element)
                {
                    var name = reader.LocalName;
                    if (name == "error") throw TorrentException.Database("Torznab source returned an invalid response or rejected the request.");
                    if (name == "item")
                    {
                        inItem = true;
                        (title, magnet, enclosure, size, seeders) = ("", "", "", null, null);
                        continue;
                    }
                    if (!inItem) continue;
                    if (name == "title" && !reader.IsEmptyElement)
                    {
                        title += reader.ReadElementContentAsString();
                        advanced = true;
                    }
                    else if (name == "enclosure" && reader.GetAttribute("type")?.StartsWith("application/x-bittorrent", StringComparison.Ordinal) == true)
                    {
                        enclosure = reader.GetAttribute("url") ?? "";
                        size = long.TryParse(reader.GetAttribute("length"), out var length) ? length : null;
                    }
                    else if (name == "attr")
                    {
                        var value = reader.GetAttribute("value");
                        switch (reader.GetAttribute("name"))
                        {
                            case "magneturl": magnet = value ?? ""; break;
                            case "size": size = long.TryParse(value, out var bytes) ? bytes : null; break;
                            case "seeders": seeders = int.TryParse(value, out var count) ? count : null; break;
                        }
                    }
                }
                else if (reader.NodeType == XmlNodeType.EndElement && reader.LocalName == "item" && inItem)
                {
                    inItem = false;
                    if (magnet.Length == 0 && enclosure.StartsWith("magnet:", StringComparison.OrdinalIgnoreCase)) magnet = enclosure;
                    string? validMagnet = null;
                    try
                    {
                        TorrentIdentity.FromMagnet(magnet);
                        validMagnet = magnet;
                    }
                    catch (TorrentException)
                    {
                    }
                    Uri? validUrl = Uri.TryCreate(enclosure, UriKind.Absolute, out var url) && IsAllowedTransport(url) ? url : null;
                    title = title.Trim();
                    if (items.Count >= PageSize || title.Length == 0 || validMagnet is null && validUrl is null) continue;
                    items.Add(new TorrentDiscoveryItem(source.Id.ToString().ToUpperInvariant() + ":" + items.Count + ":" + title, title,
                        source.Name, source.Endpoint, "Rights depend on your source", validUrl, validMagnet, Size: size, Seeders: seeders));
                }
            }
        }
        catch (XmlException error)
        {
            throw TorrentException.Database("Torznab source returned an invalid response or rejected the request.", error);
        }
        return items;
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

/// Discovery search state for the Transfers page: provider choice ("open", "archive", "all" or a
/// source id), query, paged results and per-source failures. Changed is raised on a worker thread.
public sealed class TorrentDiscovery
{
    public const string OpenProvider = "open";
    public const string ArchiveProvider = "archive";
    public const string AllProviders = "all";
    public const int MaximumSources = 10;

    private readonly TorrentDiscoveryService _service;
    private readonly ISecretStore _secrets;
    private readonly string _storagePath;
    private readonly Lock _lock = new();
    private CancellationTokenSource? _search;
    private int _generation;
    private List<TorznabSource> _sources = [];
    private List<TorrentDiscoveryItem> _results = [.. TorrentDiscoveryService.OpenMovies];
    private List<string> _failures = [];

    public TorrentDiscovery(TorrentDiscoveryService service, ISecretStore secrets, string storagePath)
    {
        _service = service;
        _secrets = secrets;
        _storagePath = storagePath;
    }

    public event EventHandler? Changed;

    public TorrentDiscoveryService Service => _service;

    public IReadOnlyList<TorznabSource> Sources
    {
        get { lock (_lock) return [.. _sources]; }
    }

    public IReadOnlyList<TorrentDiscoveryItem> Results
    {
        get { lock (_lock) return [.. _results]; }
    }

    public IReadOnlyList<string> Failures
    {
        get { lock (_lock) return [.. _failures]; }
    }

    public bool Searching { get; private set; }
    public string? Error { get; private set; }
    public int Page { get; private set; } = 1;
    public bool HasMore { get; private set; }
    public string SelectedProvider { get; set; } = OpenProvider;
    public string Query { get; set; } = "";

    /// Reads sources.json (under 1 MB) and revalidates every endpoint.
    public void Load()
    {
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

    public TorznabSource AddSource(string name, string endpoint, string key)
    {
        lock (_lock)
        {
            if (_sources.Count >= MaximumSources || string.IsNullOrWhiteSpace(name)) throw new TorrentException(TorrentErrorKind.InvalidSettings);
        }
        var trimmed = name.Trim();
        var source = new TorznabSource(Guid.NewGuid(), trimmed.Length > 100 ? trimmed[..100] : trimmed, TorznabSource.ValidatedEndpoint(endpoint));
        _secrets.Save(source.SecretName, key.Trim());
        lock (_lock) _sources.Add(source);
        try
        {
            Persist();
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
        Cancel();
        TorznabSource? source;
        lock (_lock) source = _sources.FirstOrDefault(s => s.Id == id);
        if (source is null) return;
        _secrets.Save(source.SecretName, "");
        lock (_lock) _sources.RemoveAll(s => s.Id == id);
        Persist();
        if (SelectedProvider == id.ToString().ToUpperInvariant() || SelectedProvider == id.ToString())
        {
            SelectedProvider = OpenProvider;
            _ = Search();
        }
        Raise();
    }

    private void Persist()
    {
        List<TorznabSource> sources;
        lock (_lock) sources = [.. _sources];
        AtomicFile.WriteAllBytes(_storagePath, JsonSerializer.SerializeToUtf8Bytes(sources, SwiftJson.Options));
    }

    public void Cancel()
    {
        lock (_lock)
        {
            _generation++;
            _search?.Cancel();
            _search = null;
        }
        Searching = false;
    }

    /// Open Movies filter locally and finish at once. Other providers need three characters; network
    /// sources run in the background and append results. The returned task completes with the search.
    public Task Search(bool more = false)
    {
        Cancel();
        Error = null;
        var text = Query.Trim();
        if (text.Length > 200)
        {
            Error = "Keep the query under 200 characters.";
            Raise();
            return Task.CompletedTask;
        }
        lock (_lock)
        {
            if (!more)
            {
                Page = 1;
                _results = [];
                _failures = [];
            }
            else Page++;
        }
        HasMore = false;
        if (SelectedProvider == OpenProvider)
        {
            lock (_lock)
                _results = TorrentDiscoveryService.OpenMovies
                    .Where(m => text.Length == 0 || m.Title.Contains(text, StringComparison.OrdinalIgnoreCase)).ToList();
            Raise();
            return Task.CompletedTask;
        }
        if (text.Length < 3)
        {
            Error = "Enter at least three characters and press Return.";
            Raise();
            return Task.CompletedTask;
        }
        int generation;
        CancellationTokenSource search;
        List<TorznabSource> chosen;
        lock (_lock)
        {
            generation = _generation;
            search = _search = new CancellationTokenSource();
            var provider = SelectedProvider;
            chosen = _sources.Where(s => provider == AllProviders || provider.Equals(s.Id.ToString(), StringComparison.OrdinalIgnoreCase)).ToList();
        }
        var page = Page;
        var archive = SelectedProvider is ArchiveProvider or AllProviders;
        Searching = true;
        Raise();
        return Task.Run(async () =>
        {
            if (archive)
            {
                try
                {
                    var items = TorrentDiscoveryService.ParseArchive(await _service.FetchAsync(TorrentDiscoveryService.ArchiveUrl(text, page),
                        cancellationToken: search.Token));
                    if (!Append(generation, items)) return;
                    HasMore = items.Count == TorrentDiscoveryService.PageSize;
                }
                catch (Exception) when (!search.IsCancellationRequested)
                {
                    Fail(generation, "Internet Archive unavailable. Try again later.");
                }
                catch (Exception)
                {
                    return;
                }
            }
            foreach (var source in chosen)
            {
                try
                {
                    var url = TorrentDiscoveryService.TorznabUrl(source, _secrets.Read(source.SecretName), text, page);
                    var items = TorrentDiscoveryService.ParseTorznab(await _service.FetchAsync(url, cancellationToken: search.Token), source);
                    if (!Append(generation, items)) return;
                    HasMore |= items.Count == TorrentDiscoveryService.PageSize;
                }
                catch (Exception) when (!search.IsCancellationRequested)
                {
                    Fail(generation, source.Name + " unavailable. Check its endpoint and API key in Settings.");
                }
                catch (Exception)
                {
                    return;
                }
            }
            lock (_lock)
            {
                if (generation != _generation) return;
            }
            Searching = false;
            Raise();
        });
    }

    private bool Append(int generation, IEnumerable<TorrentDiscoveryItem> items)
    {
        lock (_lock)
        {
            if (generation != _generation) return false;
            _results.AddRange(items.Where(item => !_results.Any(r => r.Id == item.Id)));
        }
        Raise();
        return true;
    }

    private void Fail(int generation, string message)
    {
        lock (_lock)
        {
            if (generation != _generation) return;
            _failures.Add(message);
        }
        Raise();
    }

    private void Raise() => Changed?.Invoke(this, EventArgs.Empty);
}
