using Myra.Core;

namespace Myra.App.Pages;

public enum SourceStatus
{
    Unavailable,
    Indexing,
    Indexed,
    NotIndexed,
}

/// One source card: name, host, status and counts from the library index (macOS SourceSummary).
public sealed record SourceSummary(Guid Id, string Name, string Host, SourceStatus Status, int TitleCount, int MediaCount, long MediaBytes);

public static class SourceSummaries
{
    /// The host for a source card. Local folders show as "This PC", remote sources by host.
    public static string Host(string rootUrl)
    {
        if (!Uri.TryCreate(rootUrl, UriKind.Absolute, out var url)) return "Unknown location";
        return url.IsFile ? "This PC" : url.Host.Length > 0 ? url.Host : url.Scheme;
    }

    /// Counts titles, videos and bytes per source from the catalogue. Unavailable beats indexing, which beats indexed.
    public static List<SourceSummary> Make(IEnumerable<Category> sources, IReadOnlyList<EntertainmentTitle> titles, ISet<string> unavailableNames, bool isIndexing)
    {
        Dictionary<Guid, int> titleCounts = [], mediaCounts = [];
        Dictionary<Guid, long> mediaBytes = [];
        foreach (var title in titles)
        {
            HashSet<Guid> seen = [];
            foreach (var version in title.Versions)
            {
                var id = version.Media.CategoryId;
                mediaCounts[id] = mediaCounts.GetValueOrDefault(id) + 1;
                mediaBytes[id] = mediaBytes.GetValueOrDefault(id) + (version.Media.Entry.Size ?? 0);
                seen.Add(id);
            }
            foreach (var id in seen) titleCounts[id] = titleCounts.GetValueOrDefault(id) + 1;
        }
        return sources.Select(source =>
        {
            var media = mediaCounts.GetValueOrDefault(source.Id);
            var status = unavailableNames.Contains(source.Name) ? SourceStatus.Unavailable
                : isIndexing ? SourceStatus.Indexing
                : media > 0 ? SourceStatus.Indexed : SourceStatus.NotIndexed;
            return new SourceSummary(source.Id, source.Name, Host(source.RootUrlString), status, titleCounts.GetValueOrDefault(source.Id), media,
                mediaBytes.GetValueOrDefault(source.Id));
        }).ToList();
    }

    /// The compact "since scan" age: "now", "4 min", "2 hr", "2 days".
    public static string ScanAge(DateTimeOffset? since, DateTimeOffset now)
    {
        if (since is not { } date) return "never";
        var seconds = Math.Max(0, (now - date).TotalSeconds);
        if (seconds < 60) return "now";
        if (seconds < 3600) return $"{(int)(seconds / 60)} min";
        if (seconds < 86_400) return $"{(int)(seconds / 3600)} hr";
        var days = (int)(seconds / 86_400);
        return days == 1 ? "1 day" : $"{days} days";
    }
}

/// Resolution labels read from file names, shown as the Quality tag in the source browser.
public static class SourceFileFormat
{
    private static readonly string[] Resolutions = ["2160p", "1080p", "720p", "480p"];

    public static string? Resolution(string? fileName) =>
        fileName is null ? null : Resolutions.FirstOrDefault(r => fileName.Contains(r, StringComparison.OrdinalIgnoreCase));
}
