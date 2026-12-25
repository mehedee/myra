namespace Myra.Core.Torrents;

public sealed partial class TorrentDiscoveryService
{
    /// One indexer request: a deadline for the whole exchange, checked redirects, a size cap, and failures in
    /// the user's terms. The address holds the key, so no error carries it.
    internal async Task<byte[]> IndexerGetAsync(Uri url, TimeSpan timeout, CancellationToken cancellationToken)
    {
        if (!IsAllowedTransport(url)) throw new TorrentSearchFailure(TorrentSearchFailureKind.InvalidEndpoint);
        using var deadline = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        deadline.CancelAfter(timeout);
        try
        {
            var (response, _) = await SafeHttp.SendAsync(_client, url, target => new HttpRequestMessage(HttpMethod.Get, target),
                target => AllowRedirect(url, target), deadline.Token).ConfigureAwait(false);
            using (response)
            {
                var status = (int)response.StatusCode;
                if (status is 401 or 403) throw new TorrentSearchFailure(TorrentSearchFailureKind.BadKey);
                if (status != 200) throw new TorrentSearchFailure(TorrentSearchFailureKind.Http, status);
                return await SafeHttp.ReadBoundedAsync(response, ResponseLimit,
                    () => new TorrentSearchFailure(TorrentSearchFailureKind.TooLarge), deadline.Token).ConfigureAwait(false);
            }
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested)
        {
            throw new TorrentSearchFailure(TorrentSearchFailureKind.Timeout);
        }
        catch (Exception error) when (error is HttpRequestException or IOException)
        {
            throw new TorrentSearchFailure(TorrentSearchFailureKind.Unreachable);
        }
    }
}

/// The result of Test connection.
public sealed record IndexerTestOutcome(int Milliseconds, IReadOnlyList<string> Capabilities);

/// Talks to the indexers. Every request starts from a user action: Search, Retry or Test connection.
public sealed class TorrentSearchEngine(TorrentDiscoveryService service, ISecretStore secrets)
{
    public const int ResultLimit = 50;

    /// Per-indexer limit for the whole request.
    public TimeSpan Timeout { get; set; } = TimeSpan.FromSeconds(8);

    public async Task<IReadOnlyList<TorrentSearchResult>> SearchAsync(TorrentIndexer indexer, string query, CancellationToken cancellationToken = default)
    {
        switch (indexer.Kind)
        {
            case TorrentIndexerKind.BlenderOpenMovies:
                return Blender(indexer, query);
            case TorrentIndexerKind.InternetArchive:
                var archive = await service.IndexerGetAsync(TorrentDiscoveryService.ArchiveUrl(query, 1), Timeout, cancellationToken).ConfigureAwait(false);
                try
                {
                    return TorrentDiscoveryService.ParseArchive(archive).Select(item => new TorrentSearchResult(item.Id, item.Title, indexer.Id, indexer.Name)
                    {
                        ArchiveId = item.ArchiveId,
                        License = item.License,
                        SourceUrl = item.SourceUrl,
                    }).ToList();
                }
                catch (TorrentException)
                {
                    throw new TorrentSearchFailure(TorrentSearchFailureKind.NotTorznab);
                }
            default:
                // The credential store can block, so it is read off the caller's thread.
                var key = await Task.Run(() => ReadKey(indexer.Id), cancellationToken).ConfigureAwait(false);
                Uri url;
                try
                {
                    url = TorrentDiscoveryService.TorznabUrl(new TorznabSource(indexer.Id, indexer.Name, indexer.Url!), key, query, 1, ResultLimit);
                }
                catch (TorrentException)
                {
                    throw new TorrentSearchFailure(TorrentSearchFailureKind.InvalidEndpoint);
                }
                var data = await service.IndexerGetAsync(url, Timeout, cancellationToken).ConfigureAwait(false);
                try
                {
                    return TorznabParser.Parse(data, indexer).Results;
                }
                catch (TorrentSearchFailure failure)
                {
                    throw failure.Without(key);
                }
        }
    }

    /// One capabilities request: the response time and what the indexer supports.
    public async Task<IndexerTestOutcome> TestAsync(string endpoint, string key, CancellationToken cancellationToken = default)
    {
        Uri url;
        try
        {
            url = TorrentDiscoveryService.TorznabCapabilitiesUrl(TorznabSource.ValidatedEndpoint(endpoint), key.Trim());
        }
        catch (TorrentException)
        {
            throw new TorrentSearchFailure(TorrentSearchFailureKind.InvalidEndpoint);
        }
        var timer = System.Diagnostics.Stopwatch.StartNew();
        var data = await service.IndexerGetAsync(url, Timeout, cancellationToken).ConfigureAwait(false);
        var elapsed = (int)timer.ElapsedMilliseconds;
        try
        {
            var feed = TorznabParser.Parse(data, new TorrentIndexer(Guid.NewGuid(), "Test", TorrentIndexerKind.Torznab, null, true));
            return new IndexerTestOutcome(elapsed, feed.Capabilities);
        }
        catch (TorrentSearchFailure failure)
        {
            throw failure.Without(key.Trim());
        }
    }

    private string ReadKey(Guid id)
    {
        try
        {
            return secrets.Read(new TorznabSource(id, "", new Uri("https://localhost/")).SecretName);
        }
        catch (SecretStoreException)
        {
            throw new TorrentSearchFailure(TorrentSearchFailureKind.SecretStore);
        }
    }

    /// A fixed list, not a network search: the official WebTorrent "free torrents" files of the Blender films.
    private static List<TorrentSearchResult> Blender(TorrentIndexer indexer, string query)
    {
        var words = query.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);
        return TorrentDiscoveryService.OpenMovies
            .Where(movie => words.All(w => movie.Title.Contains(w, StringComparison.OrdinalIgnoreCase)))
            .Select(movie => new TorrentSearchResult("blender:" + movie.Id["open:".Length..], movie.Title, indexer.Id, indexer.Name)
            {
                TorrentUrl = movie.TorrentUrl,
                License = "Creative Commons Attribution (Blender Foundation) — curated list",
                SourceUrl = movie.SourceUrl,
            })
            .ToList();
    }
}

public enum TorrentSearchPhase
{
    Idle,
    Searching,
    Done,
}

/// Failure is null while the indexer is searching or after it answered.
public sealed record IndexerStatus(Guid IndexerId, string Name, bool Searching, TorrentSearchFailure? Failure);

/// State of the Search tab: progress per indexer and merged results. Nothing runs until Search or
/// RetryFailed is called from a user action. Changed is raised on a worker thread.
public sealed class TorrentSearchSession(TorrentSearchEngine engine, Func<IReadOnlyList<TorrentIndexer>> indexers)
{
    private readonly Lock _lock = new();
    private CancellationTokenSource? _cancellation;
    private int _generation;
    private readonly Dictionary<Guid, IReadOnlyList<TorrentSearchResult>> _answers = [];
    private List<TorrentSearchResult> _collected = [];
    private List<IndexerStatus> _statuses = [];

    public event EventHandler? Changed;

    public TorrentSearchEngine Engine => engine;
    public TorrentSearchPhase Phase { get; private set; }
    /// The query the current results belong to.
    public string SearchedQuery { get; private set; } = "";
    public string? Notice { get; private set; }

    public IReadOnlyList<TorrentSearchResult> Collected
    {
        get { lock (_lock) return [.. _collected]; }
    }

    public IReadOnlyList<IndexerStatus> Statuses
    {
        get { lock (_lock) return [.. _statuses]; }
    }

    public IReadOnlyList<IndexerStatus> Failed => Statuses.Where(s => s.Failure is not null).ToList();

    /// The returned task completes when every indexer has answered or the search was cancelled.
    public Task Search(string query)
    {
        var text = query.Trim();
        var enabled = indexers().Where(i => i.Enabled).ToList();
        Notice = text.Length < 2 ? "Type at least two characters, then press Return."
            : text.Length > 200 ? "Keep the search under 200 characters."
            : enabled.Count == 0 ? "Turn on at least one indexer to search."
            : null;
        if (Notice is not null)
        {
            Raise();
            return Task.CompletedTask;
        }
        Cancel();
        lock (_lock)
        {
            SearchedQuery = text;
            _answers.Clear();
            _collected = [];
            _statuses = [];
        }
        return Begin(enabled, text);
    }

    /// Asks only the indexers that failed last time and merges their results into the list.
    public Task RetryFailed()
    {
        var failed = Failed.Select(s => s.IndexerId).ToHashSet();
        var again = indexers().Where(i => i.Enabled && failed.Contains(i.Id)).ToList();
        if (again.Count == 0 || SearchedQuery.Length == 0) return Task.CompletedTask;
        Cancel();
        return Begin(again, SearchedQuery);
    }

    public void Cancel()
    {
        lock (_lock)
        {
            _generation++;
            _cancellation?.Cancel();
            _cancellation = null;
            // An unanswered indexer is left out, not reported as failed.
            _statuses.RemoveAll(s => s.Searching);
            if (Phase == TorrentSearchPhase.Searching) Phase = TorrentSearchPhase.Done;
        }
        Raise();
    }

    /// Drops everything a removed indexer answered, also the links it added to a shared result.
    public void Forget(Guid indexerId)
    {
        Cancel();
        lock (_lock)
        {
            _statuses.RemoveAll(s => s.IndexerId == indexerId);
            if (_answers.Remove(indexerId)) _collected = TorrentSearchDeduper.Merge(_answers.Values.SelectMany(r => r));
        }
        Raise();
    }

    private Task Begin(IReadOnlyList<TorrentIndexer> chosen, string query)
    {
        int generation;
        CancellationToken token;
        lock (_lock)
        {
            generation = ++_generation;
            var cancellation = _cancellation = new CancellationTokenSource();
            token = cancellation.Token;
            Phase = TorrentSearchPhase.Searching;
            _statuses.RemoveAll(s => chosen.Any(i => i.Id == s.IndexerId));
            _statuses.AddRange(chosen.Select(i => new IndexerStatus(i.Id, i.Name, true, null)));
        }
        Raise();
        return Task.Run(async () =>
        {
            await Task.WhenAll(chosen.Select(async indexer =>
            {
                IReadOnlyList<TorrentSearchResult> results = [];
                TorrentSearchFailure? failure = null;
                try
                {
                    results = await engine.SearchAsync(indexer, query, token).ConfigureAwait(false);
                }
                catch (OperationCanceledException) when (token.IsCancellationRequested)
                {
                    return;
                }
                catch (TorrentSearchFailure error)
                {
                    failure = error;
                }
                catch (Exception)
                {
                    failure = new TorrentSearchFailure(TorrentSearchFailureKind.Unreachable);
                }
                lock (_lock)
                {
                    if (generation != _generation) return;
                    _answers[indexer.Id] = results;
                    _collected = TorrentSearchDeduper.Merge(_answers.Values.SelectMany(r => r));
                    var index = _statuses.FindIndex(s => s.IndexerId == indexer.Id);
                    if (index >= 0) _statuses[index] = new IndexerStatus(indexer.Id, indexer.Name, false, failure);
                }
                Raise();
            })).ConfigureAwait(false);
            lock (_lock)
            {
                if (generation != _generation) return;
                Phase = TorrentSearchPhase.Done;
                _cancellation = null;
            }
            Raise();
        });
    }

    private void Raise() => Changed?.Invoke(this, EventArgs.Empty);
}
