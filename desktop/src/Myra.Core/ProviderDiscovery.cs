using AngleSharp.Html.Parser;

namespace Myra.Core;

/// Path rules shared by provider selection and index exclusions (macOS URL.covers).
public static class ProviderUrls
{
    /// Scheme, host and port, without credentials, path or query.
    public static string Origin(this Uri url) => url.GetComponents(UriComponents.SchemeAndServer, UriFormat.UriEscaped);

    /// Decoded folder names, so "/A%20B/" and "/A B/" match and "/Movies" never covers "/Movies2".
    private static string[] Segments(Uri url) =>
        url.AbsolutePath.Split('/', StringSplitOptions.RemoveEmptyEntries).Select(Uri.UnescapeDataString).ToArray();

    /// True when url is root, or is inside root on the same origin.
    public static bool Covers(this Uri root, Uri url)
    {
        if (!string.Equals(root.Origin(), url.Origin(), StringComparison.OrdinalIgnoreCase)) return false;
        var prefix = Segments(root);
        var path = Segments(url);
        return path.Length >= prefix.Length && prefix.AsSpan().SequenceEqual(path.AsSpan(0, prefix.Length));
    }

    /// The excluded folders of a saved source: newline-separated http(s) addresses. Anything else is ignored.
    public static IReadOnlyList<Uri> ParseExclusions(string? text) =>
        string.IsNullOrWhiteSpace(text) ? [] : text.Split('\n', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
            .Select(line => Uri.TryCreate(line, UriKind.Absolute, out var url) && url.Scheme is "http" or "https" ? url : null)
            .OfType<Uri>().ToList();
}

/// The closest explicit choice wins. A new parent choice replaces its descendants.
public sealed class ProviderSelection
{
    private readonly Dictionary<Uri, bool> _rules = [];

    public IReadOnlyList<Uri> Roots =>
        _rules.Where(r => r.Value).Select(r => r.Key).OrderBy(u => u.AbsoluteUri, StringComparer.Ordinal).ToList();

    public bool Includes(Uri url)
    {
        var best = -1;
        var included = false;
        foreach (var (key, value) in _rules)
            if (key.Covers(url) && key.AbsolutePath.Length > best)
            {
                best = key.AbsolutePath.Length;
                included = value;
            }
        return included;
    }

    /// Some folder below this one was chosen differently.
    public bool Partial(Uri url) => _rules.Keys.Any(key => !key.Equals(url) && url.Covers(key));

    public IReadOnlyList<Uri> Excluded(Uri root) =>
        _rules.Where(r => !r.Value && root.Covers(r.Key)).Select(r => r.Key)
            .OrderBy(u => u.AbsolutePath, StringComparer.Ordinal).ToList();

    public void Set(Uri url, bool selected)
    {
        foreach (var key in _rules.Keys.Where(url.Covers).ToList()) _rules.Remove(key);
        if (Includes(url) != selected) _rules[url] = selected;
    }

    /// The sources this selection adds. Throws when a choice overlaps a saved source; nothing is added then.
    public List<Category> NewSources(IEnumerable<Category> existing)
    {
        var saved = existing.ToList();
        var additions = new List<Category>();
        foreach (var url in Roots)
        {
            var overlap = saved.FirstOrDefault(c => c.RootUrl is { } root && root.Scheme is "http" or "https"
                && ((root.Covers(url) && !ProviderUrls.ParseExclusions(c.ExcludedDirectories).Any(e => e.Covers(url))) || url.Covers(root)));
            if (overlap is not null)
                throw new ProviderException(
                    $"{Uri.UnescapeDataString(url.AbsolutePath)} overlaps the saved source “{overlap.Name}”. Go back to adjust your selection or manage it in Sources.");
            var excluded = Excluded(url);
            var name = url.LastPathComponent();
            additions.Add(new Category
            {
                Name = name.Length == 0 ? url.Origin() : name,
                RootUrlString = url.AbsoluteUri,
                ExcludedDirectories = excluded.Count == 0 ? null : string.Join('\n', excluded.Select(e => e.AbsoluteUri)),
            });
        }
        return additions;
    }
}

public sealed class ProviderException(string message) : Exception(message);

/// Reads a provider page and its folders. No cookies or credentials, bounded pages, checked redirects.
public sealed class ProviderDiscovery
{
    internal const int PageLimit = 12 * 1024 * 1024;
    private static readonly HttpClient SharedClient = SafeHttp.CreateClient(TimeSpan.FromSeconds(15));
    private readonly HttpClient _client;

    public ProviderDiscovery(HttpClient? client = null) => _client = client ?? SharedClient;

    /// A typed address: http(s) with no credentials, query or fragment, ending in "/".
    public static Uri Address(string text)
    {
        var trimmed = text.Trim();
        if (!Uri.TryCreate(trimmed, UriKind.Absolute, out var url) || url.Scheme is not ("http" or "https")
            || url.Host.Length == 0 || url.UserInfo.Length > 0 || trimmed.Contains('?') || trimmed.Contains('#'))
            throw new DirectoryException(DirectoryErrorKind.InvalidUrl);
        if (!url.AbsolutePath.EndsWith('/')) url = new Uri(url.AbsoluteUri + "/");
        if (!new UrlBoundary(url).Contains(url)) throw new DirectoryException(DirectoryErrorKind.InvalidUrl);
        return url;
    }

    /// Only the supplied page advertises additional servers. Browsing below it stays scoped.
    public static List<DirectoryEntry> Links(string html, Uri baseUrl)
    {
        var document = new HtmlParser().ParseDocument(html);
        var seen = new HashSet<Uri>();
        var result = new List<DirectoryEntry>();
        foreach (var anchor in document.QuerySelectorAll("a[href]"))
        {
            var href = (anchor.GetAttribute("href") ?? "").Trim();
            if (!href.EndsWith('/') || href.Split('/').Contains("..") || !Uri.TryCreate(baseUrl, href, out var absolute)) continue;
            Uri url;
            try
            {
                url = Address(absolute.AbsoluteUri);
            }
            catch (DirectoryException)
            {
                continue;
            }
            if (url.Covers(baseUrl)) continue;
            if (string.Equals(url.Origin(), baseUrl.Origin(), StringComparison.OrdinalIgnoreCase) && !baseUrl.Covers(url)) continue;
            if (!seen.Add(url)) continue;
            var label = anchor.TextContent.Trim().TrimEnd('/');
            result.Add(new DirectoryEntry(label.Length == 0 ? url.LastPathComponent() : label, url, EntryKind.Folder));
        }
        return result;
    }

    /// portal: the first page, which may link to folders on other servers. Otherwise the subfolders of url.
    public async Task<List<DirectoryEntry>> LoadAsync(Uri url, bool portal = false, CancellationToken cancellationToken = default)
    {
        var boundary = new UrlBoundary(url);
        var (response, _) = await SafeHttp.SendAsync(
            _client, url, next => new HttpRequestMessage(HttpMethod.Get, next),
            next => next.UserInfo.Length == 0 && url.Covers(next) && boundary.Contains(next),
            cancellationToken).ConfigureAwait(false);
        string html;
        using (response)
        {
            if (!SafeHttp.IsSuccess(response.StatusCode))
                throw new DirectoryException(DirectoryErrorKind.BadResponse, (int)response.StatusCode);
            // A client that follows redirects itself must still stay inside the folder.
            if (response.RequestMessage?.RequestUri is { } final && !boundary.Contains(final))
                throw new DirectoryException(DirectoryErrorKind.OutsideCategoryRoot);
            var data = await SafeHttp.ReadBoundedAsync(response, PageLimit,
                () => new DirectoryException(DirectoryErrorKind.UnsupportedListing), cancellationToken).ConfigureAwait(false);
            html = System.Text.Encoding.UTF8.GetString(data);
        }
        var parent = html.Contains("Parent Directory", StringComparison.OrdinalIgnoreCase);
        if (portal)
        {
            var folders = Links(html, url);
            if (parent || folders.Count == 0 || html.Contains("Index of ", StringComparison.OrdinalIgnoreCase)
                || html.Contains("h5ai", StringComparison.OrdinalIgnoreCase))
            {
                var listed = DirectoryService.Parse(html, url, boundary);
                if (listed.Any(e => e.IsVideo || e.IsFolder))
                {
                    var name = url.LastPathComponent();
                    folders.Insert(0, new DirectoryEntry(name.Length == 0 ? "All folders" : name, url, EntryKind.Folder));
                }
            }
            return folders.Count > 0 ? folders : throw new DirectoryException(DirectoryErrorKind.UnsupportedListing);
        }
        var entries = DirectoryService.Parse(html, url, boundary);
        if (!entries.Any(e => e.IsFolder || e.IsVideo) && !parent)
            throw new DirectoryException(DirectoryErrorKind.UnsupportedListing);
        return entries.Where(e => e.IsFolder && e.Url.UserInfo.Length == 0 && url.Covers(e.Url) && !e.Url.Covers(url)).ToList();
    }
}
