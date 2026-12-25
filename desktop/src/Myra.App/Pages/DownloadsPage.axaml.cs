using System.ComponentModel;
using Avalonia.Controls;
using Myra.App.Chrome;
using Myra.App.Controls;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.Core;
using Myra.Core.Torrents;

namespace Myra.App.Pages;

/// The sections of the Downloaded page (macOS DownloadsSegment).
public enum DownloadsSegment
{
    InProgress,
    Library,
    Scheduled,
}

/// Downloaded page: the aria2 queue and the torrent transfers (In Progress) and the Offline Library (Library).
/// The lists are RowCards rebuilt when the queue changes and the visible text differs.
public partial class DownloadsPage : UserControl
{
    private MainViewModel? _main;
    private SegmentedControl<DownloadsSegment>? _segments;
    private string _progressKey = "";
    private string _completedKey = "";
    private string _torrentsKey = "";
    private DateTime _storageChecked = DateTime.MinValue;

    public DownloadsPage() => InitializeComponent();

    /// The section on screen.
    public DownloadsSegment Segment { get; private set; } = DownloadsSegment.InProgress;

    public void ShowSegment(DownloadsSegment segment)
    {
        Segment = segment;
        if (_segments is not null) _segments.Selection = segment;
        ProgressScroll.IsVisible = segment == DownloadsSegment.InProgress;
        OfflinePage.IsVisible = segment == DownloadsSegment.Library;
        StorageText.IsVisible = segment == DownloadsSegment.InProgress;
        ScheduledScroll.IsVisible = segment == DownloadsSegment.Scheduled;
        if (segment == DownloadsSegment.Scheduled) RebuildScheduled();
    }

    protected override void OnDataContextChanged(EventArgs e)
    {
        base.OnDataContextChanged(e);
        if (_main is not null)
        {
            _main.PropertyChanged -= OnMainChanged;
            _main.Offline.PropertyChanged -= OnOfflineChanged;
            _main.Automatic.Changed -= RebuildScheduled;
            _main.Store.Settings.PropertyChanged -= OnSettingsChanged;
        }
        _main = DataContext as MainViewModel;
        if (_main is null) return;
        _main.PropertyChanged += OnMainChanged;
        _main.Offline.PropertyChanged += OnOfflineChanged;
        _main.Automatic.Changed += RebuildScheduled;
        _main.Store.Settings.PropertyChanged += OnSettingsChanged;
        _segments = new SegmentedControl<DownloadsSegment>([(DownloadsSegment.InProgress, "In Progress"), (DownloadsSegment.Library, "Library"), (DownloadsSegment.Scheduled, "Scheduled")], Segment, ShowSegment);
        SegmentHost.Content = _segments;
        ShowSegment(Segment);
        Rebuild();
    }

    private void OnMainChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(MainViewModel.DownloadOverview)) Rebuild();
    }

    private void OnOfflineChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName != nameof(OfflineViewModel.Query)) return;
        Rebuild();
        RebuildScheduled();
    }

    private void OnSettingsChanged(object? sender, PropertyChangedEventArgs e) => RebuildScheduled();

    private void RebuildScheduled()
    {
        if (_main is { } main && Segment == DownloadsSegment.Scheduled) ScheduledScroll.Content = ScheduledDownloads.Build(main, Matches);
    }

    // ---------- Lists ----------

    private bool Matches(string name)
    {
        var query = _main!.Offline.Query.Trim();
        return query.Length == 0 || name.Contains(query, StringComparison.CurrentCultureIgnoreCase);
    }

    private void Rebuild()
    {
        if (_main is not { } main) return;
        var batches = main.Batches.Where(b => b.Status != TransferStatus.Completed && Matches(b.Title)).ToList();
        var torrents = main.Transfers.Rows.Where(r => !r.IsComplete && Matches(r.Name)).ToList();
        var today = DateTime.Now.Date;
        var completed = main.Batches.Where(b => b.Status == TransferStatus.Completed && Matches(b.Title)
            && (b.CompletedAt ?? b.CreatedAt).LocalDateTime.Date == today).ToList();
        var torrentsDone = main.Transfers.Rows.Where(r => r.IsComplete && Matches(r.Name)).ToList();

        var progress = batches.Select(BatchRow).Concat(torrents.Select(TorrentRow)).ToList();
        var done = completed.Select(CompletedRow).ToList();
        var doneTorrents = torrentsDone.Select(TorrentRow).ToList();
        EmptyState.IsVisible = progress.Count == 0 && done.Count == 0 && doneTorrents.Count == 0;

        Update(ref _progressKey, progress, ProgressHost, items =>
        {
            var card = new RowCard(items);
            card.Name = "InProgressList";
            return card;
        });
        Update(ref _completedKey, done, CompletedHost, items =>
        {
            var panel = new StackPanel { Name = "CompletedTodaySection" };
            panel.Children.Add(new SectionHeader("Completed Today", items.Count, "Clear", () => main.Downloads.ClearCompleted()));
            panel.Children.Add(new RowCard(items));
            return panel;
        });
        Update(ref _torrentsKey, doneTorrents, TorrentsDoneHost, items =>
        {
            var panel = new StackPanel { Name = "CompletedTorrentsSection" };
            panel.Children.Add(new SectionHeader("Completed Torrents", items.Count));
            panel.Children.Add(new RowCard(items));
            return panel;
        });
        UpdateStorage(main);
    }

    private static void Update(ref string key, List<RowCardItem> items, ContentControl host, Func<List<RowCardItem>, Control> build)
    {
        var next = string.Join('\n', items.Select(i => string.Join('|', i.Id, i.Title, i.ThumbnailIcon, string.Join(',', i.Tags ?? []),
            string.Join(',', i.Meta ?? []), i.Status?.Text, i.Progress?.ToString("0.000"), string.Join(',', (i.Actions ?? []).Select(a => a.Title)))));
        if (next == key) return;
        key = next;
        host.Content = items.Count == 0 ? null : build(items);
    }

    /// "120 GB free · Saving to C:\Users\me\Downloads". The folder may not exist yet, so its nearest parent is measured.
    private void UpdateStorage(MainViewModel main)
    {
        if ((DateTime.UtcNow - _storageChecked).TotalSeconds < 20 && StorageText.Text is { Length: > 0 }) return;
        _storageChecked = DateTime.UtcNow;
        var folder = main.Store.Settings.DownloadDirectory;
        if (string.IsNullOrWhiteSpace(folder))
        {
            StorageText.Text = "Choose a download folder in Settings.";
            return;
        }
        try
        {
            var probe = Path.GetFullPath(folder);
            while (!Directory.Exists(probe) && Path.GetDirectoryName(probe) is { Length: > 0 } parent) probe = parent;
            StorageText.Text = $"{Format.Bytes(new DriveInfo(probe).AvailableFreeSpace)} free · Saving to {folder}";
        }
        catch (Exception)
        {
            StorageText.Text = "Saving to " + folder;
        }
    }

    private static StatusPill Pill(TransferStatus status) => status switch
    {
        TransferStatus.Active => new("Downloading", StatusPillStyle.Live),
        TransferStatus.Queued => new("Queued"),
        TransferStatus.Preparing => new("Preparing"),
        TransferStatus.Paused => new("Paused", StatusPillStyle.Warn),
        TransferStatus.Cancelled => new("Cancelled", StatusPillStyle.Warn),
        TransferStatus.Failed => new("Failed", StatusPillStyle.Err),
        _ => new("Completed", StatusPillStyle.Ok),
    };

    /// The controls a row offers for a status (macOS DownloadsModel.actions). Delete is offered for every status but preparing.
    private RowCardItem BatchRow(DownloadBatch batch)
    {
        var main = _main!;
        var failed = batch.Status == TransferStatus.Failed;
        List<string> meta = [];
        if (failed) meta.Add(batch.ErrorMessage ?? "Source unreachable");
        else
        {
            meta.Add(DownloadFormat.Progress(batch.CompletedBytes, batch.TotalBytes));
            if (batch.DownloadSpeed > 0) meta.Add(Format.Bytes(batch.DownloadSpeed) + "/s");
            if (batch.EstimatedSecondsRemaining is { } eta) meta.Add(DownloadFormat.Remaining(eta));
        }
        List<RowCardAction> actions = [];
        switch (batch.Status)
        {
            case TransferStatus.Active or TransferStatus.Queued:
                actions.Add(new("Pause", "IconPause", () => _ = main.Downloads.PauseAsync(batch)));
                actions.Add(new("Cancel", "IconStop", () => _ = main.Downloads.CancelAsync(batch)));
                break;
            case TransferStatus.Paused or TransferStatus.Cancelled:
                actions.Add(new("Resume", "IconPlay", () => _ = main.Downloads.ResumeAsync(batch)));
                actions.Add(new("Remove Files…", "IconDelete", () => main.DeletePartialFilesCommand.Execute(batch)));
                break;
            case TransferStatus.Failed:
                actions.Add(new("Retry", "IconRefresh", () => _ = main.Downloads.RetryAsync(batch), IsTextButton: true));
                actions.Add(new("Remove Files…", "IconDelete", () => main.DeletePartialFilesCommand.Execute(batch)));
                break;
        }
        if (batch.Status != TransferStatus.Preparing) actions.Add(new("Delete from Queue…", "IconClose", () => _ = DeleteFromQueueAsync(batch)));
        return new RowCardItem(batch.Id.ToString(), batch.Title, failed ? "IconWarning" : "IconMovie", ["HTTP"], meta, Pill(batch.Status),
            failed ? null : batch.Progress, actions);
    }

    private async Task DeleteFromQueueAsync(DownloadBatch batch)
    {
        var main = _main!;
        if (main.Confirm is { } confirm
            && !await confirm("Delete this download from the queue? The transfer will stop, but completed and partial files will remain on disk."))
            return;
        await main.Downloads.DeleteRecordAsync(batch);
    }

    private RowCardItem CompletedRow(DownloadBatch batch)
    {
        var main = _main!;
        var playable = main.Downloads.ItemsFor(batch).FirstOrDefault(i => i.Status == TransferStatus.Completed && File.Exists(i.DestinationPath)
            && MediaFileType.IsVideo(new DirectoryEntry(Path.GetFileName(i.DestinationPath), new Uri(Path.GetFullPath(i.DestinationPath)), EntryKind.File)));
        List<RowCardAction> actions = [];
        if (playable is not null) actions.Add(new("Play", "IconPlay", () => main.PlayBatchCommand.Execute(batch), IsTextButton: true));
        actions.Add(new("Show in File Manager", "IconFolderOpen", () => main.RevealBatchCommand.Execute(batch)));
        return new RowCardItem(batch.Id.ToString(), batch.Title, "IconMovie", ["HTTP"], [Format.Bytes(batch.TotalBytes)],
            playable is null ? new StatusPill("Completed", StatusPillStyle.Ok) : new StatusPill("In Library", StatusPillStyle.Ok), null, actions);
    }

    /// A torrent transfer on the Downloaded page: its state, bytes, speed and peers, with pause, resume and cancel.
    private RowCardItem TorrentRow(TorrentTransferRow row)
    {
        var transfers = _main!.Transfers;
        var fraction = row.BytesTotal > 0 ? Math.Min(1, (double)row.BytesDone / row.BytesTotal) : 0;
        List<RowCardAction> actions = [];
        if (!row.IsComplete)
        {
            actions.Add(row.IsPaused
                ? new("Resume", "IconPlay", () => _ = transfers.ResumeAsync(row.Id))
                : new("Pause", "IconPause", () => _ = transfers.PauseAsync(row.Id)));
            actions.Add(new("Cancel", "IconStop", () => _ = transfers.CancelAsync(row.Id)));
        }
        actions.Add(new("Open in Transfers", "IconTransfers", () => _main.Section = ShellSection.Transfers));
        List<string> meta = row.IsComplete
            ? [Format.Bytes(row.BytesTotal)]
            : [DownloadFormat.Progress(row.BytesDone, row.BytesTotal), "↓ " + Format.Bytes(row.DownloadSpeed) + "/s", $"{row.Peers} peers"];
        var status = row.IsComplete ? new StatusPill(row.State is { Length: > 0 } state ? state : "Complete", StatusPillStyle.Ok)
            : row.IsStreaming ? new StatusPill("Streaming", StatusPillStyle.Live)
            : row.IsPaused ? new StatusPill("Paused", StatusPillStyle.Warn)
            : new StatusPill(row.State, StatusPillStyle.Live);
        return new RowCardItem("torrent-" + row.Id, row.Name, "IconTransfers", ["Torrent"], meta, status, row.IsComplete ? null : fraction, actions);
    }
}
