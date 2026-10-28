using Myra.App.ViewModels;
using Myra.Core;
using Myra.Core.Torrents;

namespace Myra.App.Chrome;

/// Text for download rows and the popover. Matches the wording of the macOS Downloads page.
public static class DownloadFormat
{
    /// "About 1 min left" or "Less than a minute left".
    public static string Remaining(double seconds) =>
        seconds < 60 ? "Less than a minute left" : $"About {(int)Math.Round(seconds / 60)} min left";

    /// "12.0 MB of 40.0 MB".
    public static string Progress(long done, long total) => $"{Format.Bytes(done)} of {Format.Bytes(total)}";
}

/// One running download in the toolbar popover. Tag is "HTTP" for an aria2 batch and "Torrent" for a torrent transfer.
public sealed record DownloadOverviewRow(string Id, string Title, string Tag, IReadOnlyList<string> Details, double Fraction);

/// Overall progress across the downloads that are still running: aria2 batches and torrents (macOS DownloadOverview).
/// Built only from queue state, so the ring, the popover and the checks read the same numbers.
public sealed record DownloadOverview(IReadOnlyList<DownloadOverviewRow> Rows, long CompletedBytes, long TotalBytes)
{
    public static DownloadOverview Empty { get; } = new([], 0, 0);

    public bool HasDownloads => Rows.Count > 0;

    /// Completed bytes over total bytes across every running download, clamped to 0 to 1.
    public double Fraction => TotalBytes > 0 ? Math.Min(1, (double)CompletedBytes / TotalBytes) : 0;

    public int Percent => (int)Math.Round(Fraction * 100);

    /// "3 downloads · 42%", or a note when nothing runs.
    public string Summary => Rows.Count == 0 ? "Nothing is downloading" : $"{Rows.Count} {(Rows.Count == 1 ? "download" : "downloads")} · {Percent}%";

    /// Batch statuses that count as running. Completed, failed and cancelled batches are not downloads now.
    private static bool IsRunning(TransferStatus status) =>
        status is TransferStatus.Preparing or TransferStatus.Queued or TransferStatus.Active or TransferStatus.Paused;

    public static DownloadOverview Make(IEnumerable<DownloadBatch> batches, IEnumerable<TorrentTransferRow> torrents)
    {
        List<DownloadOverviewRow> rows = [];
        long completed = 0, total = 0;
        foreach (var batch in batches.Where(b => IsRunning(b.Status)))
        {
            rows.Add(new("batch-" + batch.Id, batch.Title, "HTTP",
                Details(batch.CompletedBytes, batch.TotalBytes, batch.DownloadSpeed, batch.Status == TransferStatus.Paused), batch.Progress));
            completed += batch.CompletedBytes;
            total += batch.TotalBytes;
        }
        foreach (var torrent in torrents.Where(t => !t.IsComplete))
        {
            rows.Add(new("torrent-" + torrent.Id, torrent.Name, "Torrent",
                Details(torrent.BytesDone, torrent.BytesTotal, torrent.DownloadSpeed, torrent.IsPaused),
                torrent.BytesTotal > 0 ? Math.Min(1, (double)torrent.BytesDone / torrent.BytesTotal) : 0));
            completed += torrent.BytesDone;
            total += torrent.BytesTotal;
        }
        return new(rows, completed, total);
    }

    private static IReadOnlyList<string> Details(long done, long total, long speed, bool paused)
    {
        List<string> parts = [DownloadFormat.Progress(done, total)];
        if (paused) parts.Add("Paused");
        else if (speed > 0) parts.Add(Format.Bytes(speed) + "/s");
        return parts;
    }
}
