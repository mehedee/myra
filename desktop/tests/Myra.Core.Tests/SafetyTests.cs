using Microsoft.Data.Sqlite;

namespace Myra.Core.Tests;

/// Backup retention, the daily schedule, backup, restore and undo, the first-run checks and the
/// storage totals (ported from SafetyTests.swift), on isolated temporary folders only.
public class SafetyTests
{
    private sealed class Clock : TimeProvider
    {
        public DateTimeOffset Now { get; set; } = new(2026, 1, 10, 12, 0, 0, TimeSpan.Zero);
        public override DateTimeOffset GetUtcNow() => Now;
    }

    private sealed class Profile : IDisposable
    {
        private readonly TemporaryDirectory _temporary = new();
        public Clock Clock { get; } = new();
        public long? FreeSpace { get; set; }
        public string Data => _temporary.Path;
        public string Index => Path.Combine(Data, "LibraryIndex.sqlite");
        public string Personal => Path.Combine(Data, "EntertainmentPersonal.json");
        public string Discovery => Path.Combine(Data, "DiscoveryPersonal.json");
        private LibraryIndex? _index;
        private EntertainmentStore? _store;
        private LibraryBackupService? _backups;

        public LibraryIndex OpenIndex() => _index ??= new LibraryIndex(Index);

        public EntertainmentStore Store => _store ??= NewStore();

        public EntertainmentStore NewStore() => new(OpenIndex, Personal, new InMemorySecretStore(), automaticEnrichment: false);

        public LibraryBackupService Backups => _backups ??= new LibraryBackupService(Store, () => OpenIndex().Path, Data, "test", _ => FreeSpace, Clock);

        public async Task<BackupRecord> BackUp(BackupKind kind = BackupKind.Manual)
        {
            Assert.True(await Backups.BackUpNowAsync(kind), Backups.Message);
            return Backups.Records()[0];
        }

        public string[] Folders() => Directory.Exists(Backups.Store.Root)
            ? Directory.GetDirectories(Backups.Store.Root).Select(f => Path.GetFileName(f)!).Where(n => n is not ("Rollbacks" or "Staging")).ToArray()
            : [];

        public void Dispose()
        {
            _store?.StopBackgroundWork(TimeSpan.FromSeconds(5));
            _index?.Dispose();
            _temporary.Dispose();
        }
    }

    private static readonly GlobalSearchResult Media = new(Guid.Empty, "Films", new Uri("http://files.test/"),
        new DirectoryEntry("Film.2020.mkv", new Uri("http://files.test/Film.2020.mkv"), EntryKind.File), "Film.2020.mkv", null);

    // ---------- Retention and schedule ----------

    [Fact]
    public void RetentionKeepsTheNewestInAnyInputOrder()
    {
        var start = DateTimeOffset.UnixEpoch;
        int[] items = [4, 0, 9, 2, 7, 1, 8, 3, 6, 5];
        var removed = BackupRetention.Removals(items, 7, i => start.AddHours(i));
        Assert.Equal([2, 1, 0], removed);
        Assert.Equal(2, BackupRetention.Removals([1, 2, 3], 0, i => start.AddHours(i)).Count);
    }

    [Fact]
    public void DailyBackupIsDueOnlyAfterAFullDay()
    {
        var now = new DateTimeOffset(2026, 1, 10, 12, 0, 0, TimeSpan.Zero);
        Assert.True(BackupRetention.IsDailyDue(null, now));
        Assert.False(BackupRetention.IsDailyDue(now.AddDays(-1).AddSeconds(1), now));
        Assert.True(BackupRetention.IsDailyDue(now.AddDays(-1), now));
    }

    [Fact]
    public async Task DailyBackupRunsOncePerDayAndCanBeTurnedOff()
    {
        using var profile = new Profile();
        profile.Store.ToggleWatchlist("movie|a|2020");
        Assert.True(await profile.Backups.RunDailyIfDueAsync());
        profile.Clock.Now = profile.Clock.Now.AddHours(23);
        Assert.True(await profile.Backups.RunDailyIfDueAsync());
        Assert.Single(profile.Backups.Records());
        profile.Clock.Now = profile.Clock.Now.AddHours(1);
        Assert.True(await profile.Backups.RunDailyIfDueAsync());
        Assert.Equal(2, profile.Backups.Records().Count);
        Assert.All(profile.Backups.Records(), r => Assert.Equal(BackupKind.Daily, r.Manifest.Kind));

        profile.Backups.DailyEnabled = false;
        profile.Clock.Now = profile.Clock.Now.AddDays(3);
        Assert.True(await profile.Backups.RunDailyIfDueAsync());
        Assert.Equal(2, profile.Backups.Records().Count);
    }

    // ---------- Backup creation ----------

    [Fact]
    public async Task BackupHoldsTheIndexAndBothPersonalFilesAndNoSecrets()
    {
        using var profile = new Profile();
        profile.Store.ToggleWatchlist("movie|a|2020");
        profile.Store.SetThumb("movie|a|2020", MyraThumb.Up);
        profile.OpenIndex().SavePlaybackPosition(Media.Entry.Url, 100, 1000);
        Directory.CreateDirectory(Path.Combine(profile.Data, "Secrets"));
        File.WriteAllText(Path.Combine(profile.Data, "Secrets", "omdb.api-key.secret"), "key");

        var record = await profile.BackUp();

        Assert.True(record.Manifest is { HasDatabase: true, HasPersonal: true, HasDiscovery: true });
        var folder = profile.Backups.Store.FolderOf(record);
        Assert.Equal(["DiscoveryPersonal.json", "EntertainmentPersonal.json", "LibraryIndex.sqlite", "manifest.json"],
            Directory.GetFiles(folder, "*", SearchOption.AllDirectories).Select(f => Path.GetFileName(f)!).Order(StringComparer.Ordinal));
        // The copy has the committed WAL pages, while the live index is still open.
        using var copy = new LibraryIndex(Path.Combine(folder, "LibraryIndex.sqlite"));
        Assert.Equal(100, copy.PlaybackPosition(Media.Entry.Url));
    }

    [Fact]
    public async Task IndexCopyIsConsistentWhileTheAppKeepsWriting()
    {
        using var profile = new Profile();
        var index = profile.OpenIndex();
        for (var i = 0; i < 200; i++) index.SaveMetadata("seed" + i, new string('x', 4000));
        using var stop = new CancellationTokenSource();
        var writer = Task.Run(() =>
        {
            for (var i = 0; !stop.IsCancellationRequested; i++) index.SaveMetadata("live" + i % 500, new string('y', 4000));
        });
        var record = await profile.BackUp();
        stop.Cancel();
        await writer;
        using var connection = new SqliteConnection($"Data Source={Path.Combine(profile.Backups.Store.FolderOf(record), "LibraryIndex.sqlite")};Mode=ReadOnly;Pooling=False");
        connection.Open();
        using var command = connection.CreateCommand();
        command.CommandText = "PRAGMA integrity_check";
        Assert.Equal("ok", command.ExecuteScalar());
    }

    [Fact]
    public void InterruptedBackupLeavesNoFinishedFolder()
    {
        using var profile = new Profile();
        var store = profile.Backups.Store;
        Assert.Throws<IOException>(() => store.Create(BackupKind.Daily, profile.Clock.Now, "test", null, destination =>
        {
            File.WriteAllText(destination, "half");
            throw new IOException("There is not enough space on the disk.");
        }));
        Assert.Empty(store.Records());
        Assert.Empty(profile.Folders());
    }

    [Fact]
    public async Task UnfinishedAndUnreadableFoldersAreNotBackups()
    {
        using var profile = new Profile();
        var older = await profile.BackUp();
        profile.Clock.Now = profile.Clock.Now.AddMinutes(1);
        var newer = await profile.BackUp();
        var root = profile.Backups.Store.Root;
        // A process that stopped mid-way: the files are there, the manifest is not.
        var partial = Directory.CreateDirectory(Path.Combine(root, "stopped" + LibraryBackupStore.PartialSuffix)).FullName;
        File.WriteAllText(Path.Combine(partial, "LibraryIndex.sqlite"), "half");
        File.Copy(Path.Combine(root, newer.Id, "manifest.json"), Path.Combine(partial, "manifest.json"));
        var corrupt = Directory.CreateDirectory(Path.Combine(root, "corrupt")).FullName;
        File.WriteAllText(Path.Combine(corrupt, "manifest.json"), "{ not json");
        Directory.CreateDirectory(Path.Combine(root, "empty"));

        Assert.Equal([newer.Id, older.Id], profile.Backups.Records().Select(r => r.Id));
    }

    [Fact]
    public async Task PruneKeepsTheNewestBackups()
    {
        using var profile = new Profile();
        var ids = new List<string>();
        for (var day = 0; day < 9; day++)
        {
            ids.Add((await profile.BackUp(BackupKind.Daily)).Id);
            profile.Clock.Now = profile.Clock.Now.AddDays(1);
        }
        Assert.Equal(ids.Skip(2).Reverse(), profile.Backups.Records().Select(r => r.Id));
    }

    [Fact]
    public async Task TooLittleDiskSpaceFailsAndListsNothingNew()
    {
        using var profile = new Profile();
        profile.Store.ToggleWatchlist("movie|a|2020");
        var good = await profile.BackUp();
        profile.Clock.Now = profile.Clock.Now.AddDays(2);
        profile.FreeSpace = 1000;
        Assert.False(await profile.Backups.RunDailyIfDueAsync());
        Assert.True(profile.Backups.Failed);
        Assert.Contains("Not enough free disk space", profile.Backups.Message);
        Assert.Equal([good.Id], profile.Folders());
    }

    [Theory]
    [InlineData("EntertainmentPersonal.json")]
    [InlineData("DiscoveryPersonal.json")]
    public async Task DamagedPersonalFileIsNotBackedUpAndOlderBackupsStay(string name)
    {
        using var profile = new Profile();
        profile.Store.ToggleWatchlist("movie|a|2020");
        var good = await profile.BackUp();
        profile.Backups.Keep = 7;
        File.WriteAllText(Path.Combine(profile.Data, name), "{ damaged");
        Assert.False(await profile.Backups.BackUpNowAsync());
        Assert.Equal([good.Id], profile.Folders());
    }

    // ---------- Restore ----------

    [Fact]
    public async Task RestoreThenUndoThenNormalSaves()
    {
        using var profile = new Profile();
        var store = profile.Store;
        store.ToggleWatchlist("movie|old|1999");
        store.SetThumb("movie|old|1999", MyraThumb.Up);
        var record = await profile.BackUp();

        store.ToggleWatchlist("movie|old|1999");
        store.ToggleWatchlist("movie|new|2024");
        store.SetThumb("movie|old|1999", null);
        store.SetThumb("movie|new|2024", MyraThumb.Down);
        store.RecordPlayback(Media, 120, 1000);

        Assert.True(await profile.Backups.RestoreAsync(record), profile.Backups.Message);
        Assert.Equal(["movie|old|1999"], store.Personal.Watchlist);
        Assert.Equal("up", store.Personal.Thumbs!["movie|old|1999"]);
        Assert.False(store.Personal.Thumbs.ContainsKey("movie|new|2024"));
        // Playback history is kept, as on macOS.
        Assert.Equal(120, store.Personal.History[Media.Entry.Url.AbsoluteUri].Seconds);

        // A later save builds on the restored data, in memory and on disk.
        store.ToggleWatched("movie|later|2001");
        var reread = profile.NewStore();
        Assert.Equal(["movie|old|1999"], reread.Personal.Watchlist);
        Assert.Contains("movie|later|2001", reread.Personal.Watched);
        Assert.Equal("up", reread.Personal.Thumbs!["movie|old|1999"]);

        Assert.True(profile.Backups.RollbackAvailable);
        profile.Clock.Now = profile.Clock.Now.AddMinutes(1);
        Assert.True(await profile.Backups.UndoLastRestoreAsync(), profile.Backups.Message);
        Assert.Equal(["movie|new|2024"], store.Personal.Watchlist);
        Assert.Equal("down", store.Personal.Thumbs!["movie|new|2024"]);
        Assert.False(store.Personal.Thumbs.ContainsKey("movie|old|1999"));
        Assert.Equal(["movie|new|2024"], profile.NewStore().Personal.Watchlist);

        // Undo keeps the state it replaced, so it can be undone too.
        profile.Clock.Now = profile.Clock.Now.AddMinutes(1);
        Assert.True(await profile.Backups.UndoLastRestoreAsync());
        Assert.Equal(["movie|old|1999"], store.Personal.Watchlist);
        Assert.Empty(Directory.GetDirectories(profile.Backups.Store.StagingDirectory));
    }

    [Fact]
    public async Task BackupWithoutThumbsFileRestoresAsOneUnit()
    {
        using var profile = new Profile();
        // A profile written by an older Myra: no DiscoveryPersonal.json.
        File.WriteAllText(profile.Personal, System.Text.Json.JsonSerializer.Serialize(
            new EntertainmentPersonalData { Watchlist = ["movie|old|1999"] }, SwiftJson.Options));
        var record = await profile.BackUp();
        Assert.False(record.Manifest.HasDiscovery);

        profile.Store.SetThumb("movie|new|2024", MyraThumb.Up);
        Assert.True(await profile.Backups.RestoreAsync(record), profile.Backups.Message);
        Assert.Equal(["movie|old|1999"], profile.NewStore().Personal.Watchlist);
        Assert.Empty(profile.NewStore().Personal.Thumbs ?? []);
    }

    [Theory]
    [InlineData("corrupt-profile")]
    [InlineData("corrupt-thumbs")]
    [InlineData("missing-thumbs")]
    [InlineData("missing-profile")]
    [InlineData("newer-schema")]
    public async Task BadBackupChangesNothing(string damage)
    {
        using var profile = new Profile();
        profile.Store.ToggleWatchlist("movie|old|1999");
        var record = await profile.BackUp();
        profile.Store.ToggleWatchlist("movie|new|2024");
        profile.Store.SetThumb("movie|new|2024", MyraThumb.Up);
        var before = (File.ReadAllText(profile.Personal), File.ReadAllText(profile.Discovery));

        var folder = profile.Backups.Store.FolderOf(record);
        var saved = Path.Combine(folder, "EntertainmentPersonal.json");
        var thumbs = Path.Combine(folder, "DiscoveryPersonal.json");
        switch (damage)
        {
            // Still valid JSON: only the checksum shows the damage.
            case "corrupt-profile": File.WriteAllText(saved, File.ReadAllText(saved).Replace("1999", "1998")); break;
            case "corrupt-thumbs": File.WriteAllText(thumbs, "{ damaged"); break;
            case "missing-thumbs": File.Delete(thumbs); break;
            case "missing-profile": File.Delete(saved); break;
            case "newer-schema": record = record with { Manifest = record.Manifest with { SchemaVersion = 2 } }; break;
        }

        Assert.False(await profile.Backups.RestoreAsync(record));
        Assert.StartsWith("Restore did not change anything", profile.Backups.Message);
        Assert.Equal(before, (File.ReadAllText(profile.Personal), File.ReadAllText(profile.Discovery)));
        Assert.Contains("movie|new|2024", profile.Store.Personal.Watchlist);
        Assert.False(profile.Backups.RollbackAvailable);
    }

    [Fact]
    public async Task RestoreRecoversAProfileThatCannotBeReadAndKeepsItsFiles()
    {
        using var profile = new Profile();
        File.WriteAllText(profile.Personal, System.Text.Json.JsonSerializer.Serialize(
            new EntertainmentPersonalData { Watchlist = ["movie|old|1999"] }, SwiftJson.Options));
        // Backed up by an earlier run, before the file was damaged.
        var earlier = new LibraryBackupService(profile.NewStore(), () => profile.OpenIndex().Path, profile.Data, "test", clock: profile.Clock);
        Assert.True(await earlier.BackUpNowAsync(), earlier.Message);
        var record = earlier.Records()[0];
        File.WriteAllText(profile.Personal, "{ damaged");

        Assert.False(profile.Store.CanWrite);
        Assert.True(await profile.Backups.RestoreAsync(record), profile.Backups.Message);
        Assert.True(profile.Store.CanWrite);
        Assert.Equal(["movie|old|1999"], profile.Store.Personal.Watchlist);
        var kept = Directory.GetFiles(profile.Backups.Store.RollbackDirectory, "EntertainmentPersonal.json", SearchOption.AllDirectories);
        Assert.Equal("{ damaged", File.ReadAllText(Assert.Single(kept)));
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public void InterruptedReplacementIsFinishedOnlyWhenBothNewFilesWereWritten(bool marked)
    {
        using var profile = new Profile();
        profile.Store.ToggleWatchlist("movie|old|1999");
        var newer = File.ReadAllText(profile.Personal).Replace("movie|old|1999", "movie|new|2024");
        File.WriteAllText(profile.Personal + ".restore-tmp", newer);
        if (marked) File.WriteAllText(profile.Personal + ".restore-pending", "");

        Assert.Equal([marked ? "movie|new|2024" : "movie|old|1999"], profile.NewStore().Personal.Watchlist);
        Assert.False(File.Exists(profile.Personal + ".restore-tmp"));
        Assert.False(File.Exists(profile.Personal + ".restore-pending"));
    }

    [Fact]
    public async Task ALockedFileDuringARestoreIsFinishedBeforeTheNextSave()
    {
        using var profile = new Profile();
        var store = profile.Store;
        store.ToggleWatchlist("movie|old|1999");
        store.SetThumb("movie|old|1999", MyraThumb.Up);
        var record = await profile.BackUp();
        store.ToggleWatchlist("movie|new|2024");
        var (data, staged) = profile.Backups.Store.Stage(record);

        // A folder in place of the profile makes the second rename fail, as an open file does on Windows.
        store.RestorePersonalBackup(data, _ =>
        {
            File.Delete(profile.Personal);
            Directory.CreateDirectory(Path.Combine(profile.Personal, "held"));
        });
        LibraryBackupStore.TryDelete(staged);
        Assert.NotNull(store.ErrorMessage);
        store.ToggleWatched("movie|later|2001"); // still locked: refused, and the waiting restore stays complete
        Assert.DoesNotContain("movie|later|2001", store.Personal.Watched);
        Assert.False(profile.NewStore().CanWrite, "a start that cannot finish the restore does not save");

        Directory.Delete(profile.Personal, recursive: true);
        store.ToggleWatched("movie|later|2001");
        var reread = profile.NewStore();
        Assert.Equal(["movie|old|1999"], reread.Personal.Watchlist);
        Assert.Contains("movie|later|2001", reread.Personal.Watched);
        Assert.Equal("up", reread.Personal.Thumbs!["movie|old|1999"]);
    }

    [Fact]
    public async Task AFailedRestoreKeepsTheEarlierUndoPoint()
    {
        using var profile = new Profile();
        profile.Store.ToggleWatchlist("movie|old|1999");
        var record = await profile.BackUp();
        profile.Store.ToggleWatchlist("movie|new|2024");
        Assert.True(await profile.Backups.RestoreAsync(record), profile.Backups.Message);
        var undo = Assert.Single(Directory.GetDirectories(profile.Backups.Store.RollbackDirectory));

        profile.Clock.Now = profile.Clock.Now.AddMinutes(1);
        Directory.CreateDirectory(profile.Discovery + ".restore-tmp"); // the new files cannot be written
        Directory.CreateDirectory(Path.Combine(profile.Discovery + ".restore-tmp", "held"));
        Assert.False(await profile.Backups.RestoreAsync(record));
        Assert.Equal(undo, Assert.Single(Directory.GetDirectories(profile.Backups.Store.RollbackDirectory)));
    }

    [Fact]
    public async Task UndoWithoutARestoreSaysSo()
    {
        using var profile = new Profile();
        Assert.False(await profile.Backups.UndoLastRestoreAsync());
        Assert.Contains("no earlier state", profile.Backups.Message);
    }

    [Fact]
    public void PreferencesPersistAndFallBackToTheDefault()
    {
        using var profile = new Profile();
        profile.Backups.Keep = 30;
        profile.Backups.DailyEnabled = false;
        var again = new LibraryBackupService(profile.Store, () => profile.Index, profile.Data, "test");
        Assert.Equal((30, false), (again.Keep, again.DailyEnabled));
        again.Keep = 3;
        Assert.Equal(BackupRetention.DefaultKeep, again.Keep);
    }

    // ---------- Setup checks ----------

    [Fact]
    public void FirstRunOnlyForANewProfileWithoutSources()
    {
        using var temporary = new TemporaryDirectory();
        Assert.True(SetupCheck.IsNewProfile(temporary.Path));
        Assert.True(SetupCheck.NeedsFirstRun(0, true));
        Assert.False(SetupCheck.NeedsFirstRun(1, true));
        Assert.False(SetupCheck.NeedsFirstRun(0, false));
        File.WriteAllText(Path.Combine(temporary.Path, "Myra.json"), "{}");
        Assert.False(SetupCheck.IsNewProfile(temporary.Path));
    }

    [Theory]
    [InlineData("http://nas.local/movies/", SetupStatus.Ok)]
    [InlineData("nas.local/movies", SetupStatus.Ok)]
    [InlineData("ftp://nas.local/", SetupStatus.Failed)]
    [InlineData("   ", SetupStatus.Failed)]
    public void SourceAddressMustBeAWebAddress(string text, SetupStatus expected) =>
        Assert.Equal(expected, SetupCheck.SourceAddress(text).Status);

    [Fact]
    public void DownloadFolderCheckCoversMissingFileAndWritable()
    {
        using var temporary = new TemporaryDirectory();
        Assert.Equal(SetupStatus.Warning, SetupCheck.DownloadFolder(Path.Combine(temporary.Path, "later")).Status);
        var file = Path.Combine(temporary.Path, "not-a-folder");
        File.WriteAllText(file, "");
        Assert.Equal(SetupStatus.Failed, SetupCheck.DownloadFolder(file).Status);
        Assert.Equal(SetupStatus.Ok, SetupCheck.DownloadFolder(temporary.Path).Status);
        Assert.Single(Directory.GetFileSystemEntries(temporary.Path));
    }

    // ---------- Storage and cleanup ----------

    [Fact]
    public void StorageCountsIndexFilesAndCleanUpRemovesOnlyRegenerableCaches()
    {
        using var temporary = new TemporaryDirectory();
        string Write(string relative, int bytes, bool old = false)
        {
            var path = Path.Combine(temporary.Path, relative);
            Directory.CreateDirectory(Path.GetDirectoryName(path)!);
            File.WriteAllBytes(path, new byte[bytes]);
            if (old)
            {
                File.SetLastWriteTimeUtc(path, DateTime.UtcNow.AddDays(-1));
                Directory.SetLastWriteTimeUtc(Path.GetDirectoryName(path)!, DateTime.UtcNow.AddDays(-1));
            }
            return path;
        }

        var index = Write("LibraryIndex.sqlite", 100);
        Write("LibraryIndex.sqlite-wal", 40);
        var kept = new[]
        {
            index, Write("Myra.json", 3), Write("EntertainmentPersonal.json", 3), Write("Secrets/omdb.api-key.secret", 3),
            Write("LibraryIndex.sqlite.v3-backup", 7), Write("Backups/done/LibraryIndex.sqlite", 9, old: true),
            Write("Backups/Rollbacks/done/EntertainmentPersonal.json", 4, old: true),
            Write("Backups/running.partial/LibraryIndex.sqlite", 5), Write("Artwork/a", 25),
        };
        Write("LibraryIndex.sqlite.home-cache", 300);
        Write("Backups/stopped.partial/LibraryIndex.sqlite", 30, old: true);
        Write("Temp/Myra-staging-x/staging.sqlite", 20, old: true);
        var backups = new LibraryBackupStore(Path.Combine(temporary.Path, "Backups"));

        // A paused scan can be older than an hour. Its folder is held, so neither the plan nor an old plan removes it.
        var temp = Path.Combine(temporary.Path, "Temp");
        using (StagingFolder.Lock(Path.Combine(temp, "Myra-staging-x")))
        {
            File.SetLastWriteTimeUtc(Path.Combine(temp, "Myra-staging-x", "owner.lock"), DateTime.UtcNow.AddDays(-1));
            Assert.DoesNotContain(LibraryCleanup.Plan(index, backups, temp), c => c.Kind == CleanupKind.StagingFolder);
            LibraryCleanup.Perform([new(Path.Combine(temp, "Myra-staging-x"), CleanupKind.StagingFolder, 20)]);
            Assert.True(File.Exists(Path.Combine(temp, "Myra-staging-x", "staging.sqlite")));
        }
        File.Delete(Path.Combine(temp, "Myra-staging-x", "owner.lock"));
        Directory.SetLastWriteTimeUtc(Path.Combine(temp, "Myra-staging-x"), DateTime.UtcNow.AddDays(-1));

        var plan = LibraryCleanup.Plan(index, backups, Path.Combine(temporary.Path, "Temp"));
        var summary = StorageSummary.Make(index, backups.Root, Path.Combine(temporary.Path, "Artwork"), plan);

        Assert.Equal(140, summary.LibraryIndexBytes);
        Assert.Equal(25, summary.ArtworkBytes);
        Assert.Equal(9 + 4 + 5 + 7, summary.BackupBytes);
        Assert.Equal(350, summary.ReclaimableBytes);
        Assert.Equal(300, summary.HomeCacheBytes);
        var report = LibraryCleanup.Perform(plan);
        Assert.Equal(350, report.ReclaimedBytes);
        Assert.Empty(report.Failed);
        Assert.All(kept, path => Assert.True(File.Exists(path), path));
        Assert.Empty(LibraryCleanup.Plan(index, backups, Path.Combine(temporary.Path, "Temp")));
        Assert.Equal(0.25, StorageSummary.Share(50, 200));
        Assert.Equal(0, StorageSummary.Share(10, 0));
    }
}
