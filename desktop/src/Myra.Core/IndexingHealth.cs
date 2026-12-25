namespace Myra.Core;

/// Where one source stands. Queued and Indexing only occur during a run.
public enum SourceIndexState
{
    NotScanned,
    Queued,
    Indexing,
    Ok,
    Failed,
}

/// What Myra remembers about one source between launches: when it last answered, when it last
/// failed, how quickly it responds, and when the next automatic retry is due.
public sealed record SourceHealthRecord
{
    public DateTimeOffset? LastSuccess { get; init; }
    public DateTimeOffset? LastProblem { get; init; }
    public string? LastError { get; init; }
    /// Mean listing round trip during the last run.
    public TimeSpan? Latency { get; init; }
    public int ConsecutiveFailures { get; init; }
    public DateTimeOffset? NextRetry { get; init; }
}

/// Everything the Sources page shows about one source. Counts are this run's while it is indexing,
/// and the saved total when idle.
public sealed record SourceIndexStatus(Guid Id)
{
    public SourceIndexState State { get; init; }
    public int VideosFound { get; init; }
    public int FoldersVisited { get; init; }
    public SourceHealthRecord Health { get; init; } = new();
}

/// One source's progress inside a run. Health is set when the source finished, successfully or not.
public sealed record SourceRunUpdate(
    Guid SourceId, SourceIndexState State, int VideosFound = 0, int FoldersVisited = 0, SourceHealthRecord? Health = null);

/// Backoff for sources that fail: 1 minute, doubling, capped at 30 minutes.
public sealed record IndexRetryPolicy(TimeSpan Base, double Factor, TimeSpan Maximum)
{
    public static IndexRetryPolicy Default { get; } = new(TimeSpan.FromMinutes(1), 2, TimeSpan.FromMinutes(30));

    public TimeSpan Delay(int failures) => failures <= 0 ? TimeSpan.Zero
        : TimeSpan.FromSeconds(Math.Min(Maximum.TotalSeconds, Base.TotalSeconds * Math.Pow(Factor, failures - 1)));
}

/// Thrown for folders skipped after a source stopped answering.
public sealed class SourceUnavailableException()
    : Exception("The source is not responding. Remaining folders were skipped; Myra will retry automatically.");
