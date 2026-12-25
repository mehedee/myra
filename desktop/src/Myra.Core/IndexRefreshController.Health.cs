namespace Myra.Core;

/// Per-source health and the automatic retry of failing sources.
public sealed partial class IndexRefreshController
{
    private CancellationTokenSource? _retry;
    private IReadOnlyList<GlobalSearchRoot> _statusRoots = [];

    /// One entry per source, in source order: live during a run, saved between runs.
    public IReadOnlyList<SourceIndexStatus> Sources { get; private set; } = [];

    public IndexRetryPolicy RetryPolicy { get; set; } = IndexRetryPolicy.Default;
    /// Pause before the single retry of a folder that failed for a transient reason.
    public TimeSpan TransientRetryDelay { get; set; } = TimeSpan.FromMilliseconds(500);

    /// The backoff of these failing sources has elapsed. The owner starts a Selected refresh of their
    /// roots with its current source list. Raised on a worker thread, and only when idle.
    public event Action<IReadOnlyList<Guid>>? RetryDue;

    private void CancelRetry()
    {
        _retry?.Cancel();
        _retry = null;
    }

    private async Task LoadSourceStatusesAsync(LibraryIndex index, IReadOnlyList<GlobalSearchRoot> roots)
    {
        lock (_lock) _statusRoots = roots;
        try
        {
            Sources = await Task.Run(() =>
            {
                var health = index.SourceHealth();
                var counts = index.VideoCounts();
                var scans = index.SourceScanDates();
                return roots.Select(root =>
                {
                    var record = health.GetValueOrDefault(root.Id) ?? new SourceHealthRecord();
                    DateTimeOffset? scanned = scans.TryGetValue(root.Id, out var date) ? date : null;
                    record = record with { LastSuccess = record.LastSuccess ?? scanned };
                    return new SourceIndexStatus(root.Id)
                    {
                        State = record.ConsecutiveFailures > 0 ? SourceIndexState.Failed
                            : record.LastSuccess is not null ? SourceIndexState.Ok : SourceIndexState.NotScanned,
                        VideosFound = counts.GetValueOrDefault(root.Id),
                        Health = record,
                    };
                }).ToList();
            }).ConfigureAwait(false);
        }
        catch (Exception)
        {
            // Health is informational; an unreadable index is reported by the refresh itself.
        }
    }

    private void ReceiveSourceUpdate(SourceRunUpdate update, CancellationTokenSource run)
    {
        bool stateChanged;
        lock (_lock)
        {
            if (_current != run) return;
            var list = Sources.ToList();
            var at = list.FindIndex(s => s.Id == update.SourceId);
            if (at < 0) return;
            stateChanged = list[at].State != update.State;
            list[at] = list[at] with
            {
                State = update.State,
                VideosFound = update.State == SourceIndexState.Queued ? list[at].VideosFound : update.VideosFound,
                FoldersVisited = update.FoldersVisited,
                Health = update.Health ?? list[at].Health,
            };
            Sources = list;
        }
        // Count ticks are published with the throttled run progress.
        if (stateChanged) StateChanged?.Invoke(this, EventArgs.Empty);
    }

    /// Failing sources that may be read without a user action. A source on the Manual schedule never is.
    private List<SourceIndexStatus> RetryCandidates()
    {
        var policies = Policies;
        var manual = _statusRoots.Where(r => policies.ScheduleFor(IndexScope.ForRoot(r)) == IndexSchedule.Manual).Select(r => r.Id).ToHashSet();
        return Sources.Where(s => s.State == SourceIndexState.Failed && !manual.Contains(s.Id)).ToList();
    }

    /// A failing source never delays the others: its retry is a later run of its own. `minimumWait` holds back a run
    /// that could not save the new retry time (a full disk), because the stored time has already passed.
    private void ScheduleRetry(TimeSpan minimumWait)
    {
        CancelRetry();
        if (RetryDue is null) return;
        var due = RetryCandidates().Select(s => s.Health.NextRetry).Min();
        if (due is not { } earliest) return;
        var retry = _retry = new CancellationTokenSource();
        var token = retry.Token;
        var wait = earliest - DateTimeOffset.Now;
        if (wait < minimumWait) wait = minimumWait;
        _ = Task.Delay(wait, token).ContinueWith(_ =>
        {
            List<Guid> ids;
            lock (_lock)
            {
                if (token.IsCancellationRequested || IsRefreshing) return;
                // A little slack: the timer may fire just before the stored time.
                var now = DateTimeOffset.Now.AddSeconds(0.05);
                ids = RetryCandidates().Where(s => s.Health.NextRetry <= now).Select(s => s.Id).ToList();
            }
            if (ids.Count > 0) RetryDue?.Invoke(ids);
        }, CancellationToken.None, TaskContinuationOptions.OnlyOnRanToCompletion, TaskScheduler.Default);
    }
}
