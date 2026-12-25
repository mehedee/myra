namespace Myra.Core;

public enum AutomaticDownloadStatus
{
    /// Waiting for the off-peak window, or for "Run now".
    Pending,
    /// Handed to the shared download queue; its batch is tracked by BatchId.
    Running,
    Finished,
    Failed,
    Skipped,
}

/// One new episode found for a followed series.
public sealed record AutomaticDownloadItem
{
    public Guid Id { get; init; } = Guid.NewGuid();
    public string SeriesTitle { get; init; } = "";
    /// The followed series. Null in lists written before this field.
    public string? SeriesId { get; init; }
    public string SourceUrl { get; init; } = "";
    public string RelativePath { get; init; } = "";
    public long? Size { get; init; }
    public DateTimeOffset FoundAt { get; init; }
    public AutomaticDownloadStatus Status { get; init; }
    public Guid? BatchId { get; init; }
    /// True once the download queue has the batch. A running item without it was interrupted while starting.
    public bool HandedOver { get; init; }
    public string? Message { get; init; }

    /// The last path component, shown as the episode name.
    public string EpisodeName => RelativePath[(RelativePath.LastIndexOf('/') + 1)..];
    public bool IsOpen => Status is AutomaticDownloadStatus.Pending or AutomaticDownloadStatus.Running;

    public DownloadManifestItem? ManifestItem =>
        Uri.TryCreate(SourceUrl, UriKind.Absolute, out var url) && RelativePath.Length > 0
            ? new DownloadManifestItem(url, RelativePath, Size)
            : null;
}

/// A new episode reported by episode discovery, before it is queued.
public sealed record AutomaticDownloadCandidate(string SeriesTitle, Uri SourceUrl, string RelativePath, long? Size, DateTimeOffset FoundAt,
    string? SeriesId = null)
{
    /// Uses the same source URL and safe relative path as a manual download of this file.
    public static AutomaticDownloadCandidate? Make(string seriesTitle, GlobalSearchResult media, DateTimeOffset foundAt) =>
        GlobalDownloadManifestBuilder.Groups([media]).FirstOrDefault()?.Manifest.FirstOrDefault() is { } item
            ? new(seriesTitle, item.SourceUrl, item.RelativePath, item.Size, foundAt)
            : null;

    /// One file for each new episode of a followed series. preferred picks between releases of an episode.
    public static List<AutomaticDownloadCandidate> ForNewEpisodes(
        IEnumerable<EntertainmentTitle> catalogue, IReadOnlySet<string> followed, IReadOnlySet<string> episodeIds,
        Func<string, IReadOnlyList<EntertainmentVersion>, EntertainmentVersion?> preferred, DateTimeOffset foundAt)
    {
        var result = new List<AutomaticDownloadCandidate>();
        foreach (var title in catalogue.Where(t => t.Kind == EntertainmentKind.Series && followed.Contains(t.Id)))
        {
            var episodes = title.Versions.GroupBy(FollowedEpisodes.EpisodeId).Where(g => episodeIds.Contains(g.Key));
            foreach (var episode in episodes.OrderBy(g => g.Key, NaturalStringComparer.Instance))
            {
                var releases = episode.ToList();
                var version = preferred(title.Id, releases) ?? releases[0];
                if (Make(title.DisplayName, version.Media, foundAt) is { } candidate)
                    result.Add(candidate with { SeriesId = title.Id });
            }
        }
        return result;
    }
}

/// Pure decisions for the automatic download queue. No clock, storage or downloader is touched here.
public static class AutomaticDownloadPolicy
{
    public const int HistoryLimit = 50;
    public const string DidNotFinish = "The download did not finish. Retry it from Downloads.";
    public const string NoLongerListed = "No longer in Downloads.";
    public const string AlreadyListed = "Already in Downloads.";
    public const string SourceRemoved = "Its source was removed.";
    public const string NotFollowed = "You no longer follow this series.";

    /// Adds candidates that are not queued yet. A source URL is queued at most once, even after it was
    /// skipped or finished, so an episode is never downloaded twice by accident.
    public static List<AutomaticDownloadItem> Merging(
        IEnumerable<AutomaticDownloadCandidate> candidates, IReadOnlyList<AutomaticDownloadItem> items)
    {
        var known = items.Select(i => i.SourceUrl).ToHashSet(StringComparer.Ordinal);
        var result = items.ToList();
        foreach (var candidate in candidates)
        {
            var key = candidate.SourceUrl.AbsoluteUri;
            if (!known.Add(key)) continue;
            result.Add(new AutomaticDownloadItem
            {
                SeriesTitle = candidate.SeriesTitle, SeriesId = candidate.SeriesId, SourceUrl = key, RelativePath = candidate.RelativePath,
                Size = candidate.Size, FoundAt = candidate.FoundAt,
            });
        }
        return result;
    }

    /// Pending items that may start now, oldest find first. Nothing starts while automatic downloads are
    /// off, or outside the window.
    public static List<Guid> DueIds(
        IEnumerable<AutomaticDownloadItem> items, bool enabled, OffPeakWindow window, DateTimeOffset now, TimeZoneInfo zone) =>
        enabled && window.IsValid && window.Contains(now, zone)
            ? items.Where(i => i.Status == AutomaticDownloadStatus.Pending).OrderBy(i => i.FoundAt).Select(i => i.Id).ToList()
            : [];

    /// Moves running items to finished or failed once their batch reports a final state. A batch the
    /// user removed ends the item. An item that never reached the download queue waits again. A failed item whose batch was retried and completed is finished.
    public static List<AutomaticDownloadItem> Reconciled(
        IEnumerable<AutomaticDownloadItem> items, IReadOnlyDictionary<Guid, TransferStatus> batches) =>
        items.Select(item =>
        {
            if (item.BatchId is not { } batch) return item;
            var found = batches.TryGetValue(batch, out var status);
            if (found && status == TransferStatus.Completed && item.Status is AutomaticDownloadStatus.Running or AutomaticDownloadStatus.Failed)
                return item with { Status = AutomaticDownloadStatus.Finished, Message = null };
            if (item.Status != AutomaticDownloadStatus.Running) return item;
            if (!found)
                return item.HandedOver
                    ? item with { Status = AutomaticDownloadStatus.Skipped, Message = NoLongerListed }
                    : item with { Status = AutomaticDownloadStatus.Pending, BatchId = null, Message = null };
            return status is TransferStatus.Failed or TransferStatus.Cancelled
                ? item with { Status = AutomaticDownloadStatus.Failed, Message = DidNotFinish }
                : item;
        }).ToList();

    /// Keeps every pending or running item and the newest finished, failed or skipped ones. Their
    /// addresses stay known only while they are kept, so the limit is generous.
    public static List<AutomaticDownloadItem> Pruned(IReadOnlyList<AutomaticDownloadItem> items, int historyLimit = HistoryLimit)
    {
        var keep = items.Where(i => !i.IsOpen).OrderByDescending(i => i.FoundAt).Take(Math.Max(0, historyLimit))
            .Select(i => i.Id).ToHashSet();
        return items.Where(i => i.IsOpen || keep.Contains(i.Id)).ToList();
    }
}
