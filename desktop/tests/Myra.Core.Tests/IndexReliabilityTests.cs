using Microsoft.Data.Sqlite;

namespace Myra.Core.Tests;

public sealed class IndexReliabilityTests : IDisposable
{
    private readonly TemporaryDirectory _temp = new();
    private string PathFor(string name = "index.sqlite") => Path.Combine(_temp.Path, name);
    private static GlobalSearchRoot Root() => new(Guid.NewGuid(), "Movies", new Uri("https://example.test/Movies/"));
    private static DirectoryEntry Video(Uri root, int i) => new($"Movie{i}.mkv", new Uri(root, $"Movie{i}.mkv"), EntryKind.File);
    private static Task Ignore(GlobalSearchSnapshot _) => Task.CompletedTask;
    private static void Sql(string path, string sql)
    {
        using var db = new SqliteConnection($"Data Source={path};Pooling=False");
        db.Open();
        using var command = db.CreateCommand();
        command.CommandText = sql;
        command.ExecuteNonQuery();
    }

    [Fact]
    public void CorruptFailureHistoryIsPreservedAndDoesNotBlockNewFailures()
    {
        var root = System.IO.Path.Combine(System.IO.Path.GetTempPath(), "Myra-history-" + Guid.NewGuid());
        Directory.CreateDirectory(root);
        try
        {
            using var index = new LibraryIndex(System.IO.Path.Combine(root, "index.sqlite"));
            var sidecar = index.Path + ".failed-paths.json";
            File.WriteAllText(sidecar, "{ broken");
            Assert.Empty(index.FailedPaths());
            Assert.Equal("{ broken", File.ReadAllText(Assert.Single(Directory.GetFiles(root, "*.corrupt-*"))));
            index.RecordFailure(new(Guid.NewGuid(), "Movies", "https://example.test/a", false, "Failed"));
            Assert.Single(index.FailedPaths());
        }
        finally { Directory.Delete(root, true); }
    }

    [Fact]
    public async Task FiveHundredRecordsCommitDuringTraversalAndCancelSkipsReconciliation()
    {
        using var index = new LibraryIndex(PathFor());
        var root = Root();
        var old = new GlobalSearchResult(root.Id, root.Name, root.Url, Video(root.Url, 9999), "Movie9999.mkv", null);
        index.Upsert([old], Guid.NewGuid());
        using var cancel = new CancellationTokenSource();
        var scanner = new GlobalSearchService((url, _, _) => Task.FromResult(new DirectoryListing(url,
            Enumerable.Range(0, 1000).Select(i => Video(url, i)).ToList(), null)));
        var indexer = new LibraryIndexer(scanner);
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => indexer.RefreshAsync([root], index, Guid.NewGuid(), snapshot =>
        {
            if (snapshot.Progress.MatchesFound == 1000)
            {
                Assert.Equal(1001, index.VideoCount());
                Assert.Equal(2, index.Revision() - 1); // Two main-index chunk transactions.
                cancel.Cancel();
            }
            return Task.CompletedTask;
        }, cancellationToken: cancel.Token));
        Assert.Contains(index.Inventory(), v => v.Media == old);
        Assert.Equal(1000, indexer.Summary.Added);
        Assert.Null(index.LastRefresh());
    }

    [Fact]
    public async Task InvalidFileDoesNotDiscardValidRecordsAndFailureHistorySurvivesRefreshAndReopen()
    {
        var path = PathFor();
        var root = Root();
        using (var index = new LibraryIndex(path))
        {
            var scanner = new GlobalSearchService((url, _, _) => Task.FromResult(new DirectoryListing(url,
                [Video(url, 1), new DirectoryEntry("Bad.mkv", new Uri("https://outside.test/Bad.mkv"), EntryKind.File), Video(url, 2)], null)));
            var result = await new LibraryIndexer(scanner).RefreshAsync([root], index, Guid.NewGuid(), Ignore);
            Assert.Equal(2, index.VideoCount());
            Assert.Single(result.Failures);
            Assert.Equal("https://outside.test/Bad.mkv", Assert.Single(index.FailedPaths()).Url);
            await new LibraryIndexer(new GlobalSearchService((url, _, _) => Task.FromResult(new DirectoryListing(url, [], null))))
                .RefreshAsync([root], index, Guid.NewGuid(), Ignore);
            Assert.Single(index.FailedPaths());
        }
        using var reopened = new LibraryIndex(path);
        Assert.Single(reopened.FailedPaths());
    }

    [Fact]
    public async Task EveryFailedDirectoryIsRecordedAndOnlyItsSavedRecordsAreProtected()
    {
        using var index = new LibraryIndex(PathFor());
        var root = Root();
        var saved = new GlobalSearchResult(root.Id, root.Name, root.Url, Video(new Uri(root.Url, "Bad/"), 1), "Bad/Movie1.mkv", null);
        var stale = saved with { Entry = Video(root.Url, 9), RelativePath = "Movie9.mkv" };
        index.Upsert([saved, stale], Guid.NewGuid());
        var handler = new FakeHttpHandler(request => Task.FromResult(request.RequestUri == root.Url
            ? FakeHttpHandler.Text(200, "<a href='../'>Parent Directory</a><a href='Bad/'>Bad</a><a href='Other/'>Other</a><a href='Movie2.mkv'>Movie2.mkv</a>", "text/html")
            : FakeHttpHandler.Text(503, "unavailable", "text/plain")));
        var result = await new LibraryIndexer(new DirectoryService(handler.Client())).RefreshAsync([root], index, Guid.NewGuid(), Ignore);
        Assert.Single(result.Failures);
        Assert.Equal(2, index.FailedPaths().Count);
        Assert.Contains(index.Inventory(), v => v.Media == saved);
        Assert.DoesNotContain(index.Inventory(), v => v.Media == stale);
        Assert.Equal(2, index.VideoCount());
        Assert.Null(index.LastRefresh());
    }

    [Fact]
    public async Task FailedFileKeepsItsSavedRecordWhileOtherStaleFilesAreRemoved()
    {
        using var index = new LibraryIndex(PathFor());
        var root = Root();
        var saved = new GlobalSearchResult(root.Id, root.Name, root.Url, Video(root.Url, 1), "Movie1.mkv", null);
        var stale = saved with { Entry = Video(root.Url, 9), RelativePath = "Movie9.mkv" };
        index.Upsert([saved, stale], Guid.NewGuid());
        var invalid = saved.Entry with { Name = "../Movie1.mkv" };
        var scanner = new GlobalSearchService((url, _, _) => Task.FromResult(new DirectoryListing(url, [invalid, Video(url, 2)], null)));
        var indexer = new LibraryIndexer(scanner);
        await indexer.RefreshAsync([root], index, Guid.NewGuid(), Ignore);
        Assert.Contains(index.Inventory(), v => v.Media == saved);
        Assert.DoesNotContain(index.Inventory(), v => v.Media == stale);
        Assert.Equal(2, index.VideoCount());
        Assert.Equal(1, indexer.Summary.FailedFiles);
        Assert.False(Assert.Single(index.FailedPaths()).IsDirectory);
    }

    [Fact]
    public async Task DatabaseFailureStopsRefreshAndKeepsEarlierCommittedChunk()
    {
        using var index = new LibraryIndex(PathFor());
        var root = Root();
        // SQLite rejects the second chunk. The first committed chunk must survive.
        Sql(index.Path, "CREATE TRIGGER fail_chunk BEFORE INSERT ON videos WHEN (SELECT COUNT(*) FROM videos)>=500 BEGIN SELECT RAISE(ABORT,'injected storage failure'); END;");
        var scanner = new GlobalSearchService((url, _, _) => Task.FromResult(new DirectoryListing(url,
            Enumerable.Range(0, 1000).Select(i => Video(url, i)).ToList(), null)));
        await Assert.ThrowsAsync<SqliteException>(() => new LibraryIndexer(scanner).RefreshAsync([root], index, Guid.NewGuid(), Ignore));
        Assert.Equal(500, index.VideoCount());
        Assert.Null(index.LastRefresh());
    }

    [Fact]
    public void SchemaFourRemainsCompatibleAndOlderMigrationCreatesVerifiedRotatedBackup()
    {
        var path = PathFor();
        using (var index = new LibraryIndex(path)) Assert.Equal(4, LibraryIndex.SchemaVersion);
        Assert.False(File.Exists(path + ".v4-backup"));
        Sql(path, "PRAGMA user_version=3");
        using (var index = new LibraryIndex(path)) Assert.True(LibraryIndex.IsValidBackup(path + ".v3-backup", 3));
        Sql(path, "PRAGMA user_version=3");
        using (var index = new LibraryIndex(path))
        {
            Assert.True(LibraryIndex.IsValidBackup(path + ".v3-backup", 3));
            Assert.True(LibraryIndex.IsValidBackup(path + ".v3-backup.previous", 3));
        }
    }

    [Fact]
    public async Task MetadataSecretReadsNeverWaitForStorage()
    {
        var storage = new BlockingSecrets();
        var cache = new MetadataSecretCache(storage);
        Assert.Equal("", cache.Read(SecretNames.TmdbReadToken));
        storage.Release.TrySetResult();
        await cache.Loading.WaitAsync(TimeSpan.FromSeconds(5));
        Assert.Equal("token", cache.Read(SecretNames.TmdbReadToken));
    }

    [Fact]
    public async Task OptionalPreparationCannotDelayRefreshAndControllerExposesTerminalStates()
    {
        using var index = new LibraryIndex(PathFor());
        var root = Root();
        var preparation = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var handler = new FakeHttpHandler(_ => Task.FromResult(FakeHttpHandler.Text(200,
            "<a href='../'>Parent Directory</a><a href='Movie.mkv'>Movie.mkv</a>", "text/html")));
        var controller = new IndexRefreshController(() => index, new DirectoryService(handler.Client()), new IndexPolicies());
        Assert.Equal(IndexRefreshState.Idle, controller.State);
        try
        {
            var outcome = await controller.RefreshAsync([root], IndexRefreshMode.All, true,
                prepare: () => preparation.Task).WaitAsync(TimeSpan.FromSeconds(5));
            Assert.Null(outcome.Error);
            Assert.Equal(IndexRefreshState.Completed, controller.State);
            Assert.Equal(1, controller.Summary.Added);
            Assert.False(preparation.Task.IsCompleted);
        }
        finally { preparation.TrySetResult(); }
        index.Dispose();
        var failed = await controller.RefreshAsync([root], IndexRefreshMode.All, true);
        Assert.NotNull(failed.Error);
        Assert.Equal(IndexRefreshState.Failed, controller.State);
    }

    [Fact]
    public async Task SearchDefaultsRetainResultsAndBatchSize()
    {
        var root = Root();
        var entries = Enumerable.Range(0, 501).Select(i => Video(root.Url, i)).ToList();
        var service = new GlobalSearchService((url, _, _) => Task.FromResult(new DirectoryListing(url, entries, null)));
        var result = await service.SearchAsync("Movie", [root], Ignore);
        Assert.Equal(entries.Select(e => e.Url).ToHashSet(), result.Results.Select(r => r.Entry.Url).ToHashSet());
        var batches = new List<int>();
        await service.SearchAsync("Movie", [root], Ignore, batchSink: (batch, _) =>
        {
            batches.Add(batch.Count);
            return Task.CompletedTask;
        });
        Assert.Equal([250, 250, 1], batches);
    }

    private sealed class BlockingSecrets : ISecretStore
    {
        public TaskCompletionSource Release { get; } = new(TaskCreationOptions.RunContinuationsAsynchronously);
        public string Read(string name) { Release.Task.GetAwaiter().GetResult(); return "token"; }
        public void Save(string name, string value) { }
    }

    public void Dispose() { SqliteConnection.ClearAllPools(); _temp.Dispose(); }
}
