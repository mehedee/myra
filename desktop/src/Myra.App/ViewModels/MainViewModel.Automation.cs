using System.ComponentModel;
using Avalonia.Threading;
using Myra.Core;

namespace Myra.App.ViewModels;

/// Automatic downloads of new episodes: found after an index refresh, queued, and started through the
/// ordinary download queue in the off-peak window. Myra must be open; nothing runs in the background.
public sealed partial class MainViewModel
{
    private DispatcherTimer? _automaticTimer;

    public AutomaticDownloadQueue Automatic { get; private set; } = null!;

    private void InitializeAutomation()
    {
        var queue = Automatic = new AutomaticDownloadQueue(Path.Combine(AppPaths.DataDirectory, AutomaticDownloadQueue.FileName))
        {
            StartDownload = StartAutomaticAsync,
            AlreadyListed = item => Store.Items.Any(i => i.SourceUrlString == item.SourceUrl
                && i.Status is not (TransferStatus.Cancelled or TransferStatus.Failed)),
        };
        queue.Failed += message => ErrorMessage = message;
        _services.Entertainment.NewEpisodesDetected += (_, e) => Dispatcher.UIThread.Post(() => _ = QueueNewEpisodesAsync(e));
    }

    /// Run once the download queue has recovered, so that the state of each batch is known.
    private void StartAutomation()
    {
        foreach (var batch in Store.Batches) batch.PropertyChanged += OnAutomaticBatchChanged;
        Store.Batches.CollectionChanged += (_, e) =>
        {
            foreach (DownloadBatch batch in e.OldItems ?? Array.Empty<DownloadBatch>()) batch.PropertyChanged -= OnAutomaticBatchChanged;
            foreach (DownloadBatch batch in e.NewItems ?? Array.Empty<DownloadBatch>()) batch.PropertyChanged += OnAutomaticBatchChanged;
            if (e.OldItems is not null || e.Action == System.Collections.Specialized.NotifyCollectionChangedAction.Reset)
                Dispatcher.UIThread.Post(() => Automatic.Reconcile(Store.Batches));
        };
        Automatic.Reconcile(Store.Batches);
        _automaticTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(60) };
        _automaticTimer.Tick += (_, _) => _ = TickAutomaticAsync();
        _automaticTimer.Start();
        _ = TickAutomaticAsync();
    }

    public void StopAutomation() => _automaticTimer?.Stop();

    /// Starts what is due now. Nothing starts while automatic downloads are off or outside the window.
    public Task TickAutomaticAsync() => Automatic.TickAsync(Store.Settings.AutomaticDownloads, Store.Settings.OffPeakWindow);

    private void OnAutomaticBatchChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(DownloadBatch.Status)) Automatic.Reconcile(Store.Batches);
    }

    private async Task QueueNewEpisodesAsync(NewEpisodesEventArgs e)
    {
        if (!Store.Settings.AutomaticDownloads) return;
        var found = AutomaticDownloadCandidate.ForNewEpisodes(
            Entertainment.Catalogue, Entertainment.Personal.Followed, e.EpisodeIds,
            (title, releases) => Entertainment.BestVersion(title, releases)?.Version, Automatic.Now());
        Automatic.Enqueue(found, enabled: true);
        if (_automaticTimer is not null) await TickAutomaticAsync();
    }

    /// The same path as a manual download: the chosen download folder and its rules apply.
    private async Task StartAutomaticAsync(AutomaticDownloadItem item, Guid batchId)
    {
        await Downloads.DownloadManifestAsync(item.EpisodeName, [item.ManifestItem!], batchId);
        if (Store.Batches.FirstOrDefault(b => b.Id == batchId) is { Status: TransferStatus.Failed } failed)
            throw new InvalidOperationException(failed.ErrorMessage ?? AutomaticDownloadPolicy.DidNotFinish);
    }
}
