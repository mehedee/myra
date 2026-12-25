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
            NotWanted = WhyNotWanted,
            Batches = () => Store.Batches,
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

    public void StopAutomation()
    {
        _automaticTimer?.Stop();
        TitlePage?.CancelRequests();
    }

    /// Starts what is due now. Nothing starts while automatic downloads are off or outside the window.
    /// When Myra.json could not be read the sources are unknown, so nothing starts either.
    public Task TickAutomaticAsync() => Automatic.TickAsync(() =>
        (Store.Settings.AutomaticDownloads && Store.LoadError is null, Store.Settings.OffPeakWindow));

    /// The user can remove a source or unfollow a series while an episode waits for the window.
    private string? WhyNotWanted(AutomaticDownloadItem item)
    {
        if (!Uri.TryCreate(item.SourceUrl, UriKind.Absolute, out var url)
            || !Categories.Any(c => c.RootUrl is { Scheme: "http" or "https" } root && new UrlBoundary(root).Contains(url)))
            return AutomaticDownloadPolicy.SourceRemoved;
        var followed = Entertainment.Personal.Followed;
        if (item.SeriesId is not { } series || followed.Contains(series)) return null;
        // A corrected match gives the series another id.
        return Entertainment.Catalogue.Any(t => followed.Contains(t.Id) && t.Versions.Any(v => v.Media.Entry.Url == url))
            ? null : AutomaticDownloadPolicy.NotFollowed;
    }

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
