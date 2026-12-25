namespace Myra.Core.Tests;

/// Scheduling rules for automatic downloads, checked with fixed dates and an injected clock.
/// Nothing here starts a real transfer.
public sealed class AutomaticDownloadTests : IDisposable
{
    private static readonly TimeZoneInfo Utc = TimeZoneInfo.Utc;
    private readonly string _directory = Path.Combine(Path.GetTempPath(), $"MyraAutomaticTests-{Guid.NewGuid():N}");

    private string Storage => Path.Combine(_directory, AutomaticDownloadQueue.FileName);

    public void Dispose()
    {
        if (Directory.Exists(_directory)) Directory.Delete(_directory, recursive: true);
    }

    private static DateTimeOffset Date(int day, int hour, int minute) => new(2026, 10, day, hour, minute, 0, TimeSpan.Zero);

    private static Uri Url(string name) => new($"https://media.example.test/harbour/{name}.mkv");

    private static AutomaticDownloadItem Item(
        string name, AutomaticDownloadStatus status = AutomaticDownloadStatus.Pending, int foundDay = 1, Guid? batch = null) =>
        new()
        {
            SeriesTitle = "Harbour Watch", SourceUrl = Url(name).AbsoluteUri, RelativePath = $"TV/Harbour Watch/{name}.mkv",
            Size = 1200, FoundAt = Date(foundDay, 9, 0), Status = status, BatchId = batch,
        };

    private static AutomaticDownloadCandidate Candidate(string name, int minute = 0) =>
        new("Harbour Watch", Url(name), $"TV/Harbour Watch/{name}.mkv", 42, Date(4, 9, minute));

    private AutomaticDownloadQueue Queue() => new(Storage) { Zone = Utc, Now = () => Date(5, 12, 0) };

    [Fact]
    public void StandardWindowOpensAtOneAndClosesAtSeven()
    {
        var window = OffPeakWindow.Standard;
        Assert.False(window.Contains(Date(5, 0, 59), Utc));
        Assert.True(window.Contains(Date(5, 1, 0), Utc));
        Assert.True(window.Contains(Date(5, 6, 59), Utc));
        Assert.False(window.Contains(Date(5, 7, 0), Utc));
        Assert.Equal("01:00–07:00", window.Text);
    }

    [Fact]
    public void WindowThatWrapsPastMidnightIsOpenAcrossIt()
    {
        var window = new OffPeakWindow(22 * 60, 2 * 60);
        Assert.True(window.Contains(Date(5, 23, 0), Utc));
        Assert.True(window.Contains(Date(5, 1, 30), Utc));
        Assert.False(window.Contains(Date(5, 2, 0), Utc));
        Assert.False(window.Contains(Date(5, 12, 0), Utc));
    }

    [Fact]
    public void NextOpeningIsTodayBeforeTheWindowAndTomorrowAfterIt()
    {
        var window = OffPeakWindow.Standard;
        Assert.Equal(Date(5, 1, 0), window.NextOpening(Date(5, 0, 30), Utc));
        Assert.Equal(Date(6, 1, 0), window.NextOpening(Date(5, 9, 0), Utc));
        Assert.Equal(Date(5, 3, 15), window.NextOpening(Date(5, 3, 15), Utc));
    }

    [Fact]
    public void InvalidWindowIsRejected()
    {
        Assert.False(new OffPeakWindow(60, 60).IsValid);
        Assert.False(new OffPeakWindow(-1, 60).IsValid);
        Assert.True(OffPeakWindow.Standard.IsValid);
    }

    [Fact]
    public void NothingStartsWhileDisabledOrOutsideTheWindow()
    {
        AutomaticDownloadItem[] items = [Item("E1"), Item("E2", foundDay: 2)];
        Assert.Empty(AutomaticDownloadPolicy.DueIds(items, false, OffPeakWindow.Standard, Date(5, 2, 0), Utc));
        Assert.Empty(AutomaticDownloadPolicy.DueIds(items, true, OffPeakWindow.Standard, Date(5, 12, 0), Utc));
    }

    [Fact]
    public void DueItemsAreOldestFirstAndExcludeNonPendingOnes()
    {
        var older = Item("Old");
        var newer = Item("New", foundDay: 3);
        var skipped = Item("Skipped", AutomaticDownloadStatus.Skipped, 2);
        var running = Item("Running", AutomaticDownloadStatus.Running, 2);
        Assert.Equal([older.Id, newer.Id],
            AutomaticDownloadPolicy.DueIds([newer, skipped, older, running], true, OffPeakWindow.Standard, Date(5, 2, 0), Utc));
    }

    [Fact]
    public void EachSourceIsQueuedAtMostOnce()
    {
        var first = AutomaticDownloadPolicy.Merging([Candidate("E1"), Candidate("E1")], []);
        Assert.Single(first);
        var again = AutomaticDownloadPolicy.Merging([Candidate("E1")], [first[0] with { Status = AutomaticDownloadStatus.Skipped }]);
        Assert.Equal(AutomaticDownloadStatus.Skipped, Assert.Single(again).Status);
    }

    [Fact]
    public void RunningItemsFollowTheirBatch()
    {
        Guid done = Guid.NewGuid(), broken = Guid.NewGuid(), busy = Guid.NewGuid();
        var updated = AutomaticDownloadPolicy.Reconciled(
            [
                Item("A", AutomaticDownloadStatus.Running, batch: done), Item("B", AutomaticDownloadStatus.Running, batch: broken),
                Item("C", AutomaticDownloadStatus.Running, batch: busy), Item("D", AutomaticDownloadStatus.Running, batch: Guid.NewGuid()) with { HandedOver = true },
                Item("E", AutomaticDownloadStatus.Failed, batch: done),
            ],
            new Dictionary<Guid, TransferStatus>
            {
                [done] = TransferStatus.Completed, [broken] = TransferStatus.Failed, [busy] = TransferStatus.Active,
            });
        Assert.Equal(
            [
                AutomaticDownloadStatus.Finished, AutomaticDownloadStatus.Failed, AutomaticDownloadStatus.Running,
                AutomaticDownloadStatus.Skipped, AutomaticDownloadStatus.Finished,
            ],
            updated.Select(i => i.Status));
        Assert.Equal(AutomaticDownloadPolicy.DidNotFinish, updated[1].Message);
    }

    [Fact]
    public void PruningKeepsOpenItemsAndTheNewestHistory()
    {
        var history = Enumerable.Range(0, 60)
            .Select(i => Item($"H{i}", AutomaticDownloadStatus.Finished) with { FoundAt = Date(1, 0, 0).AddMinutes(i) }).ToList();
        var pruned = AutomaticDownloadPolicy.Pruned([Item("P1"), Item("R1", AutomaticDownloadStatus.Running), .. history], 50);
        Assert.Equal(52, pruned.Count);
        Assert.Equal(2, pruned.Count(i => i.IsOpen));
        Assert.DoesNotContain(pruned, i => i.Id == history[9].Id);
        Assert.Contains(pruned, i => i.Id == history[10].Id);
    }

    [Fact]
    public void EpisodeNameComesFromTheRelativePath()
    {
        Assert.Equal("E6.mkv", Item("E6").EpisodeName);
        Assert.Equal("TV/Harbour Watch/E6.mkv", Item("E6").ManifestItem?.RelativePath);
    }

    [Fact]
    public async Task TickStartsOnlyInsideTheWindowAndRecordsTheBatchBeforeStarting()
    {
        var queue = Queue();
        var started = new List<(string Name, Guid Batch)>();
        queue.StartDownload = (item, batch) =>
        {
            // A crash here must leave a queue that never starts this file again.
            var stored = Assert.Single(new AutomaticDownloadQueue(Storage).Items);
            Assert.Equal((AutomaticDownloadStatus.Running, (Guid?)batch), (stored.Status, stored.BatchId));
            started.Add((item.EpisodeName, batch));
            return Task.CompletedTask;
        };
        queue.Enqueue([Candidate("E6")], enabled: true);

        await queue.TickAsync(true, OffPeakWindow.Standard);
        Assert.Empty(started);

        queue.Now = () => Date(5, 1, 30);
        await queue.TickAsync(true, OffPeakWindow.Standard);
        await queue.TickAsync(true, OffPeakWindow.Standard);
        Assert.Equal("E6.mkv", Assert.Single(started).Name);
        Assert.Equal(started[0].Batch, queue.Items[0].BatchId);
    }

    [Fact]
    public async Task RunNowIgnoresTheWindowAndSkipPreventsStart()
    {
        var queue = Queue();
        var started = 0;
        queue.StartDownload = (_, _) =>
        {
            started++;
            return Task.CompletedTask;
        };
        queue.Enqueue([Candidate("E1"), Candidate("E2", 1)], enabled: true);
        var (first, second) = (queue.Items[0].Id, queue.Items[1].Id);

        queue.Skip(second);
        await queue.RunNowAsync(first);
        await queue.RunNowAsync(second);

        Assert.Equal(1, started);
        Assert.Equal([AutomaticDownloadStatus.Running, AutomaticDownloadStatus.Skipped], queue.Items.Select(i => i.Status));
    }

    [Fact]
    public async Task TheWindowAndTheSwitchAreReadAgainBeforeEachStart()
    {
        var queue = Queue();
        var clock = Date(5, 6, 59);
        var enabled = true;
        var started = 0;
        queue.Now = () => clock;
        queue.StartDownload = (_, _) =>
        {
            started++;
            clock = Date(5, 7, 0);
            return Task.CompletedTask;
        };
        queue.Enqueue([Candidate("E1"), Candidate("E2", 1), Candidate("E3", 2)], enabled: true);
        await queue.TickAsync(() => (enabled, OffPeakWindow.Standard));
        Assert.Equal(1, started);

        clock = Date(6, 2, 0);
        queue.StartDownload = (_, _) =>
        {
            started++;
            enabled = false;
            return Task.CompletedTask;
        };
        await queue.TickAsync(() => (enabled, OffPeakWindow.Standard));
        Assert.Equal(2, started);
        Assert.Equal(AutomaticDownloadStatus.Pending, queue.Items[2].Status);
    }

    [Fact]
    public async Task AnEpisodeThatIsNoLongerWantedDoesNotStartByItself()
    {
        var queue = Queue();
        var started = new List<string>();
        queue.StartDownload = (item, _) =>
        {
            started.Add(item.EpisodeName);
            return Task.CompletedTask;
        };
        queue.NotWanted = item => item.EpisodeName == "E1.mkv" ? AutomaticDownloadPolicy.SourceRemoved : null;
        queue.Enqueue([Candidate("E1"), Candidate("E2", 1)], enabled: true);
        queue.Now = () => Date(5, 2, 0);
        await queue.TickAsync(true, OffPeakWindow.Standard);
        Assert.Equal(["E2.mkv"], started);
        Assert.Equal((AutomaticDownloadStatus.Skipped, AutomaticDownloadPolicy.SourceRemoved), (queue.Items[0].Status, queue.Items[0].Message));
    }

    [Fact]
    public async Task AStartInterruptedByAnExitWaitsAgainAfterTheRestart()
    {
        var queue = Queue();
        var never = new TaskCompletionSource();
        queue.StartDownload = (_, _) => never.Task;
        queue.Enqueue([Candidate("E1")], enabled: true);
        _ = queue.RunNowAsync(queue.Items[0].Id);

        var restarted = Queue();
        Assert.Equal(AutomaticDownloadStatus.Running, restarted.Items[0].Status);
        restarted.Reconcile([]);
        Assert.Equal((AutomaticDownloadStatus.Pending, (Guid?)null), (restarted.Items[0].Status, restarted.Items[0].BatchId));
        var started = 0;
        restarted.StartDownload = (_, _) =>
        {
            started++;
            return Task.CompletedTask;
        };
        await restarted.RunNowAsync(restarted.Items[0].Id);
        Assert.Equal(1, started);
    }

    [Fact]
    public async Task ABatchThatCompletesDuringTheStartFinishesTheItem()
    {
        var queue = Queue();
        var batches = new List<DownloadBatch>();
        queue.Batches = () => batches;
        queue.StartDownload = (_, id) =>
        {
            batches.Add(new DownloadBatch { Id = id, Status = TransferStatus.Completed });
            queue.Reconcile(batches);
            return Task.CompletedTask;
        };
        queue.Enqueue([Candidate("E1")], enabled: true);
        await queue.RunNowAsync(queue.Items[0].Id);
        Assert.Equal(AutomaticDownloadStatus.Finished, queue.Items[0].Status);
    }

    [Fact]
    public async Task FailedStartIsRecordedAndNotRetriedByItself()
    {
        var queue = Queue();
        var attempts = 0;
        queue.StartDownload = (_, _) =>
        {
            attempts++;
            throw new InvalidOperationException("aria2 is not installed");
        };
        queue.Enqueue([Candidate("E3")], enabled: true);
        queue.Now = () => Date(5, 2, 0);
        await queue.TickAsync(true, OffPeakWindow.Standard);
        await queue.TickAsync(true, OffPeakWindow.Standard);

        Assert.Equal(1, attempts);
        Assert.Equal(AutomaticDownloadStatus.Failed, queue.Items[0].Status);
        Assert.Equal("aria2 is not installed", queue.Items[0].Message);
    }

    [Fact]
    public async Task AFileAlreadyInDownloadsIsNotQueuedASecondTime()
    {
        var queue = Queue();
        queue.AlreadyListed = _ => true;
        queue.StartDownload = (_, _) => throw new InvalidOperationException("must not start");
        queue.Enqueue([Candidate("E1")], enabled: true);
        await queue.RunNowAsync(queue.Items[0].Id);
        Assert.Equal(AutomaticDownloadStatus.Skipped, queue.Items[0].Status);
    }

    [Fact]
    public void EpisodesFoundWhileDisabledAreNotQueued()
    {
        var queue = Queue();
        queue.Enqueue([Candidate("E4")], enabled: false);
        Assert.Empty(queue.Items);
    }

    [Fact]
    public void QueueSurvivesARestart()
    {
        var queue = Queue();
        queue.Enqueue([Candidate("E5")], enabled: true);
        queue.Skip(queue.Items[0].Id);

        var reloaded = Assert.Single(Queue().Items);
        Assert.Equal(AutomaticDownloadStatus.Skipped, reloaded.Status);
        Assert.Equal(42, reloaded.Size);
    }

    [Fact]
    public void ADamagedFileIsKeptAsideAndTheQueueStartsEmpty()
    {
        Directory.CreateDirectory(_directory);
        File.WriteAllText(Storage, "[{ broken");
        var queue = Queue();
        Assert.Empty(queue.Items);
        Assert.Equal("[{ broken", File.ReadAllText(Storage + ".damaged"));
        queue.Enqueue([Candidate("E1")], enabled: true);
        Assert.Single(Queue().Items);
    }

    [Fact]
    public void NewEpisodesGiveOneFileEachFromFollowedSeries()
    {
        var root = new Uri("https://media.example.test/");
        EntertainmentVersion Version(string path) => new(new GlobalSearchResult(
            Guid.Empty, "TV", root, new DirectoryEntry(path[(path.LastIndexOf('/') + 1)..], new Uri(root, path), EntryKind.File), path, null),
            DateTimeOffset.MinValue);
        var versions = new[] { Version("Show/Show.S01E01.720p.mkv"), Version("Show/Show.S01E01.1080p.mkv"), Version("Show/Show.S01E02.mkv") };
        var series = new EntertainmentTitle("series|show", "Show", null, EntertainmentKind.Series, versions);
        var episodes = versions.Select(FollowedEpisodes.EpisodeId).ToHashSet();

        var found = AutomaticDownloadCandidate.ForNewEpisodes(
            [series], new HashSet<string> { series.Id }, episodes, (_, releases) => releases[^1], Date(1, 9, 0));

        Assert.Equal(["TV/Show/Show.S01E01.1080p.mkv", "TV/Show/Show.S01E02.mkv"], found.Select(c => c.RelativePath));
        Assert.Empty(AutomaticDownloadCandidate.ForNewEpisodes([series], new HashSet<string>(), episodes, (_, _) => null, Date(1, 9, 0)));
    }
}
