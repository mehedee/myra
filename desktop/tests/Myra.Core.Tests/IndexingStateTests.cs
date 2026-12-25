using Microsoft.Data.Sqlite;

namespace Myra.Core.Tests;

/// Per-source health, retry with backoff, pause and cancel (ported from IndexingStateTests.swift).
public sealed class IndexingStateTests : IDisposable
{
    private readonly TemporaryDirectory _temp = new();
    private readonly Server _server = new();

    public void Dispose()
    {
        SqliteConnection.ClearAllPools();
        _temp.Dispose();
    }

    private LibraryIndex Index() => new(Path.Combine(_temp.Path, "LibraryIndex.sqlite"));

    private IndexRefreshController Controller(LibraryIndex index, IndexRetryPolicy? retry = null) =>
        new(() => index, new DirectoryService(new FakeHttpHandler(_server.ReplyAsync).Client()), new IndexPolicies(), Path.Combine(_temp.Path, "policies.json"))
        {
            RetryPolicy = retry ?? IndexRetryPolicy.Default,
            TransientRetryDelay = TimeSpan.Zero,
        };

    private static GlobalSearchRoot Root(string name) => new(Guid.NewGuid(), name, new Uri($"https://{name.ToLowerInvariant()}.example/{name}/"));

    private static SourceIndexStatus Status(IndexRefreshController controller, GlobalSearchRoot root) =>
        controller.Sources.Single(s => s.Id == root.Id);

    private static async Task Until(Func<bool> condition, string what)
    {
        for (var i = 0; i < 1000; i++)
        {
            if (condition()) return;
            await Task.Delay(10);
        }
        Assert.Fail("Timed out: " + what);
    }

    private static Task<IndexRefreshOutcome> Refresh(IndexRefreshController controller, params GlobalSearchRoot[] roots) =>
        controller.RefreshAsync(roots, IndexRefreshMode.All, manual: true);

    [Fact]
    public void BackoffDoublesAndIsCapped()
    {
        var policy = IndexRetryPolicy.Default;
        Assert.Equal([0d, 60, 120, 240, 1800], new[] { 0, 1, 2, 3, 10 }.Select(n => policy.Delay(n).TotalSeconds));
    }

    [Fact]
    public async Task RunPublishesStateCountsAndHealthPerSource()
    {
        var movies = Root("Movies");
        var shows = Root("Shows");
        _server.Publish(movies, "First.Film.2020.mkv", "Second.Film.2021.mkv");
        _server.Publish(shows, "Show.S01E01.mkv");
        using var index = Index();
        var controller = Controller(index);
        _server.Delay = TimeSpan.FromMilliseconds(40);
        await Refresh(controller, movies, shows);

        Assert.Equal(IndexRefreshState.Completed, controller.State);
        Assert.Equal([movies.Id, shows.Id], controller.Sources.Select(s => s.Id));
        Assert.Equal([2, 1], controller.Sources.Select(s => s.VideosFound));
        Assert.All(controller.Sources, s =>
        {
            Assert.Equal(SourceIndexState.Ok, s.State);
            Assert.NotNull(s.Health.LastSuccess);
            Assert.Null(s.Health.LastError);
            Assert.Null(s.Health.NextRetry);
            Assert.InRange(s.Health.Latency!.Value.TotalSeconds, 0.03, 2);
        });
    }

    [Fact]
    public async Task FailingSourceNeverBlocksOthersAndKeepsItsSavedTitles()
    {
        var good = Root("Good");
        var bad = Root("Bad");
        _server.Publish(good, "New.Movie.2022.mkv");
        _server.Publish(bad, "Saved.Movie.2019.mkv");
        using var index = Index();
        var controller = Controller(index);
        await Refresh(controller, bad);
        _server.Offline(bad.Url);
        await Refresh(controller, good, bad);

        Assert.Equal(IndexRefreshState.Partial, controller.State);
        Assert.Equal(SourceIndexState.Ok, Status(controller, good).State);
        var failed = Status(controller, bad);
        Assert.Equal(SourceIndexState.Failed, failed.State);
        Assert.NotNull(failed.Health.LastError);
        Assert.NotNull(failed.Health.LastProblem);
        Assert.NotNull(failed.Health.LastSuccess);
        Assert.Equal(1, failed.Health.ConsecutiveFailures);
        Assert.NotNull(failed.Health.NextRetry);
        Assert.Equal(["New.Movie.2022.mkv", "Saved.Movie.2019.mkv"], index.Inventory().Select(v => v.Media.Entry.Name).Order());

        // Health is saved for the next launch.
        var reopened = Controller(index);
        await reopened.RefreshAsync([good, bad], IndexRefreshMode.Selected, manual: false, scopes: []);
        Assert.Equal(SourceIndexState.Failed, Status(reopened, bad).State);
        Assert.Equal(SourceIndexState.Ok, Status(reopened, good).State);

        // Removing the source removes its health.
        index.SynchronizeSources([good]);
        Assert.DoesNotContain(bad.Id, index.SourceHealth().Keys);
    }

    [Fact]
    public async Task SlowSourceDoesNotDelayAHealthySource()
    {
        var slow = Root("Slow");
        var fast = Root("Fast");
        _server.Publish(fast, "Quick.Movie.2022.mkv");
        _server.Hold(slow.Url);
        using var index = Index();
        var controller = Controller(index);
        var run = Refresh(controller, slow, fast); // the slow source is first
        await Until(() => controller.Sources.Count == 2 && Status(controller, fast).State == SourceIndexState.Ok, "fast source finishes");
        Assert.Equal(SourceIndexState.Indexing, Status(controller, slow).State);
        Assert.False(run.IsCompleted);
        controller.Cancel();
        await run;
        Assert.DoesNotContain(controller.Sources, s => s.State is SourceIndexState.Queued or SourceIndexState.Indexing);
    }

    [Fact]
    public async Task RepeatedFolderFailuresStopHammeringADeadSource()
    {
        var dead = Root("Dead");
        var seasons = Enumerable.Range(0, 20).Select(n => new Uri(dead.Url, $"Season{n}/")).ToList();
        _server.PublishFolders(dead, seasons); // the root answers; every season folder is down
        using var index = Index();
        var controller = Controller(index);
        await Refresh(controller, dead);

        Assert.True(seasons.Count(u => _server.Requests(u) > 0) < 20, "the breaker skips folders");
        Assert.Equal(SourceIndexState.Failed, Status(controller, dead).State);
    }

    [Fact]
    public async Task MissingFoldersDoNotSkipTheHealthyOnes()
    {
        var shows = Root("Shows");
        var seasons = Enumerable.Range(0, 20).Select(n => new Uri(shows.Url, $"Season{n:00}/")).ToList();
        _server.PublishFolders(shows, seasons);
        foreach (var missing in seasons.Take(12)) _server.Missing(missing);
        foreach (var season in seasons.Skip(12)) _server.Publish(new GlobalSearchRoot(Guid.NewGuid(), "Season", season), "Show.S01E01.mkv");
        using var index = Index();
        await Refresh(Controller(index), shows);

        Assert.All(seasons, u => Assert.Equal(1, _server.Requests(u)));
    }

    [Fact]
    public async Task AManualSourceIsNeverRetriedAutomatically()
    {
        var manual = Root("Manual");
        var daily = Root("Daily");
        _server.Offline(manual.Url);
        _server.Offline(daily.Url);
        using var index = Index();
        var controller = Controller(index, new IndexRetryPolicy(TimeSpan.FromMilliseconds(100), 2, TimeSpan.FromSeconds(5)));
        controller.SetSchedule(IndexScope.ForRoot(manual), IndexSchedule.Manual);
        var due = new List<Guid>();
        controller.RetryDue += ids => { lock (due) due.AddRange(ids); };
        await controller.RefreshAsync([manual, daily], IndexRefreshMode.Selected, manual: true,
            scopes: [IndexScope.ForRoot(manual), IndexScope.ForRoot(daily)]);

        Assert.All([manual, daily], r => Assert.Equal(SourceIndexState.Failed, Status(controller, r).State));
        await Until(() => { lock (due) return due.Count > 0; }, "the daily source is due");
        Assert.Equal([daily.Id], due);
    }

    [Fact]
    public async Task AutomaticRetryRecoversASourceWithBackoff()
    {
        var flaky = Root("Flaky");
        _server.Publish(flaky, "Recovered.Movie.2020.mkv");
        _server.Offline(flaky.Url);
        using var index = Index();
        var controller = Controller(index, new IndexRetryPolicy(TimeSpan.FromMilliseconds(300), 2, TimeSpan.FromSeconds(5)));
        var retries = 0;
        controller.RetryDue += ids =>
        {
            Assert.Equal([flaky.Id], ids);
            Interlocked.Increment(ref retries);
            _ = controller.RefreshAsync([flaky], IndexRefreshMode.Selected, manual: false, scopes: [IndexScope.ForRoot(flaky)]);
        };
        await Refresh(controller, flaky);
        Assert.Equal(SourceIndexState.Failed, Status(controller, flaky).State);

        await Until(() => !controller.IsRefreshing && Status(controller, flaky).Health.ConsecutiveFailures >= 2, "first retry fails again");
        var health = Status(controller, flaky).Health;
        Assert.True(health.NextRetry - health.LastProblem > TimeSpan.FromMilliseconds(500), "the wait doubles");

        // Back online: the next retry succeeds with no user action.
        _server.Online(flaky.Url);
        await Until(() => !controller.IsRefreshing && Status(controller, flaky).State == SourceIndexState.Ok, "source recovers");
        Assert.Equal(0, Status(controller, flaky).Health.ConsecutiveFailures);
        Assert.Null(Status(controller, flaky).Health.NextRetry);
        Assert.Equal(1, index.VideoCount());
        Assert.True(retries >= 2);
    }

    [Fact]
    public async Task ManualRefreshAlwaysChecksSourcesEvenWhenFresh()
    {
        var movies = Root("Movies");
        _server.Publish(movies, "Fresh.Movie.2020.mkv");
        using var index = Index();
        var controller = Controller(index);
        await Refresh(controller, movies);
        var first = _server.Requests(movies.Url);
        await controller.RefreshAsync([movies], IndexRefreshMode.Due, manual: false);
        Assert.Equal(first, _server.Requests(movies.Url));
        _server.Publish(movies, "Fresh.Movie.2020.mkv", "Added.Movie.2021.mkv");
        await Refresh(controller, movies);
        Assert.True(_server.Requests(movies.Url) > first);
        Assert.Equal(2, index.VideoCount());
    }

    private sealed class Server
    {
        private readonly Dictionary<string, string> _pages = [];
        private readonly Dictionary<string, int> _requests = [];
        private readonly HashSet<string> _offline = [];
        private readonly HashSet<string> _held = [];
        private readonly HashSet<string> _missing = [];
        public TimeSpan Delay { get; set; }

        private const string Parent = "<a href='../'>Parent Directory</a>";

        public void Publish(GlobalSearchRoot root, params string[] files)
        {
            lock (_pages) _pages[root.Url.AbsoluteUri] = Parent + string.Concat(files.Select(f => $"<a href='{f}'>{f}</a>"));
        }

        public void PublishFolders(GlobalSearchRoot root, IReadOnlyList<Uri> folders)
        {
            lock (_pages)
                _pages[root.Url.AbsoluteUri] = Parent + string.Concat(folders.Select(u => $"<a href='{u.AbsolutePath}'>{u.Segments[^1].TrimEnd('/')}</a>"));
        }

        public void Offline(Uri url) { lock (_pages) _offline.Add(url.AbsoluteUri); }
        public void Online(Uri url) { lock (_pages) _offline.Remove(url.AbsoluteUri); }
        /// The server is up, but this folder is gone.
        public void Missing(Uri url) { lock (_pages) _missing.Add(url.AbsoluteUri); }
        /// The address never answers until the request is cancelled.
        public void Hold(Uri url) { lock (_pages) _held.Add(url.AbsoluteUri); }
        public int Requests(Uri url) { lock (_pages) return _requests.GetValueOrDefault(url.AbsoluteUri); }

        public async Task<HttpResponseMessage> ReplyAsync(HttpRequestMessage request)
        {
            var key = request.RequestUri!.AbsoluteUri;
            bool offline, held, missing;
            string? page;
            lock (_pages)
            {
                _requests[key] = _requests.GetValueOrDefault(key) + 1;
                offline = _offline.Contains(key);
                held = _held.Contains(key);
                missing = _missing.Contains(key);
                page = _pages.GetValueOrDefault(key);
            }
            if (Delay > TimeSpan.Zero) await Task.Delay(Delay);
            if (held) await Task.Delay(TimeSpan.FromSeconds(30));
            if (offline) throw new HttpRequestException("The source is offline.");
            if (missing) return FakeHttpHandler.Text(404, "gone", "text/html");
            return page is null ? FakeHttpHandler.Text(503, "down", "text/html") : FakeHttpHandler.Text(200, page, "text/html");
        }
    }
}
