using System.Text.Json;
using Microsoft.Data.Sqlite;

namespace Myra.Core;

/// Runs backups, the daily schedule, restore and its undo, and cleanup. Blocking work runs off the
/// caller's thread and one operation runs at a time. Changed may be raised on a worker thread.
public sealed class LibraryBackupService
{
    /// Free space kept beyond the size of the data to copy.
    public const long SpaceMargin = 32 * 1024 * 1024;

    private sealed class Preferences
    {
        public int Keep { get; set; } = BackupRetention.DefaultKeep;
        public bool Daily { get; set; } = true;
    }

    private readonly EntertainmentStore _entertainment;
    private readonly Func<string> _openIndex;
    private readonly string _settingsPath;
    private readonly Func<string, long?> _freeSpace;
    private readonly TimeProvider _clock;
    private readonly Preferences _preferences;
    private int _working;

    /// openIndex returns the path of the opened (already upgraded) library index, or throws.
    public LibraryBackupService(EntertainmentStore entertainment, Func<string> openIndex, string dataDirectory,
        string appVersion, Func<string, long?>? freeSpace = null, TimeProvider? clock = null)
    {
        _entertainment = entertainment;
        _openIndex = openIndex;
        DataDirectory = dataDirectory;
        AppVersion = appVersion;
        Store = new LibraryBackupStore(Path.Combine(dataDirectory, "Backups"));
        _settingsPath = Path.Combine(dataDirectory, "BackupSettings.json");
        _freeSpace = freeSpace ?? AvailableFreeSpace;
        _clock = clock ?? TimeProvider.System;
        _preferences = Load();
    }

    public LibraryBackupStore Store { get; }
    public string DataDirectory { get; }
    public string AppVersion { get; }
    public bool IsWorking => Volatile.Read(ref _working) == 1;
    /// Result of the last action, shown beside the Data settings.
    public string? Message { get; private set; }
    public bool Failed { get; private set; }
    public event Action? Changed;

    /// How many backups to keep. Applies to daily and manual backups alike.
    public int Keep
    {
        get => BackupRetention.Normalize(_preferences.Keep);
        set
        {
            _preferences.Keep = BackupRetention.Normalize(value);
            Persist();
        }
    }

    public bool DailyEnabled
    {
        get => _preferences.Daily;
        set
        {
            _preferences.Daily = value;
            Persist();
        }
    }

    public IReadOnlyList<BackupRecord> Records() => Store.Records();

    public bool RollbackAvailable => Rollbacks.Records().Count > 0;

    private LibraryBackupStore Rollbacks => new(Store.RollbackDirectory);

    /// Runs the daily backup when none has been made in the last day. Called at launch.
    /// Returns false only when a due backup failed.
    public Task<bool> RunDailyIfDueAsync() => Task.Run(async () =>
    {
        if (!DailyEnabled) return true;
        DateTimeOffset? newest = Records() is [var first, ..] ? first.CreatedAt : null;
        return !BackupRetention.IsDailyDue(newest, _clock.GetUtcNow()) || await BackUpNowAsync(BackupKind.Daily).ConfigureAwait(false);
    });

    /// Creates a backup of the library index and the personal data now.
    public Task<bool> BackUpNowAsync(BackupKind kind = BackupKind.Manual) => RunAsync("Backup failed", () =>
    {
        RemoveStalePartials();
        string? index = null;
        string? skipped = null;
        try
        {
            index = _openIndex();
        }
        catch (LibraryIndexException error)
        {
            // The personal data is the part that cannot be rebuilt, so it is saved even without the index.
            skipped = error.Message;
        }
        RequireFreeSpace(index);
        var record = Store.Create(kind, _clock.GetUtcNow(), AppVersion, _entertainment.CopyPersonalFiles,
            index is null ? null : destination => CopyDatabase(index, destination));
        var keep = Keep;
        var removed = Store.Prune(keep).Count;
        return $"Backed up {Date(record.CreatedAt)}."
            + (removed == 0 ? "" : $" Removed {removed} older backup(s) beyond {keep}.")
            + (skipped is null ? "" : " The library index was not included: " + skipped);
    });

    /// Restores watched state and preferences from a backup. The current state is kept first, so
    /// Undo can return to it. The library index is not changed.
    public Task<bool> RestoreAsync(BackupRecord record) => RunAsync("Restore did not change anything", () =>
    {
        Apply(Store, record);
        return $"Restored watched state and preferences from {Date(record.CreatedAt)}. Use Undo to return to the state before.";
    });

    /// Returns to the personal data kept before the most recent restore.
    public Task<bool> UndoLastRestoreAsync() => RunAsync("Undo did not change anything", () =>
    {
        var rollbacks = Rollbacks;
        if (rollbacks.Records() is not [var latest, ..]) throw new LibraryBackupException("There is no earlier state to return to.");
        Apply(rollbacks, latest);
        return "Returned to the state before the last restore.";
    });

    private void Apply(LibraryBackupStore source, BackupRecord record)
    {
        var (data, staged) = source.Stage(record);
        var rollbacks = Rollbacks;
        BackupRecord? kept = null;
        try
        {
            _entertainment.RestorePersonalBackup(data, copyCurrent =>
            {
                if (!File.Exists(_entertainment.StoragePath)) return;
                // Keeps the state being replaced, so an undo can itself be undone. Unchecked: a damaged file is kept too.
                kept = rollbacks.Create(BackupKind.Manual, _clock.GetUtcNow(), AppVersion, copyCurrent, null, verify: false);
            });
            rollbacks.Prune(Keep);
        }
        catch
        {
            // Nothing was replaced. Undo must keep pointing at the last restore that did happen.
            if (kept is not null) LibraryBackupStore.TryDelete(rollbacks.FolderOf(kept));
            throw;
        }
        finally
        {
            LibraryBackupStore.TryDelete(staged);
        }
    }

    /// Removes regenerable caches only. The library index, settings, backups and credentials are kept.
    public Task<bool> CleanUpAsync(IReadOnlyList<CleanupCandidate> candidates) => RunAsync("Clean up failed", () =>
    {
        var report = LibraryCleanup.Perform(candidates);
        return $"Reclaimed {StorageSummary.Formatted(report.ReclaimedBytes)}."
            + (report.Failed.Count == 0 ? "" : " Some items could not be removed.");
    });

    private async Task<bool> RunAsync(string failure, Func<string> work)
    {
        if (Interlocked.CompareExchange(ref _working, 1, 0) != 0) return false;
        Message = null;
        Failed = false;
        try
        {
            Changed?.Invoke();
            Message = await Task.Run(work).ConfigureAwait(false);
            return true;
        }
        catch (Exception error) when (error is LibraryBackupException or LibraryIndexException or SqliteException
            or IOException or UnauthorizedAccessException or InvalidImportException or ObjectDisposedException)
        {
            Failed = true;
            Message = $"{failure}: {error.Message}";
            return false;
        }
        finally
        {
            Volatile.Write(ref _working, 0);
            Changed?.Invoke();
        }
    }

    private void RequireFreeSpace(string? index)
    {
        long Size(string path) => File.Exists(path) ? new FileInfo(path).Length : 0;
        var required = SpaceMargin + Size(_entertainment.StoragePath) + Size(_entertainment.DiscoveryPath)
            + (index is null ? 0 : Size(index) + Size(index + "-wal"));
        Directory.CreateDirectory(Store.Root);
        if (_freeSpace(Store.Root) is { } available && available < required)
            throw new LibraryBackupException(
                $"Not enough free disk space. A backup needs about {StorageSummary.Formatted(required)} and "
                + $"{StorageSummary.Formatted(available)} is free.");
    }

    /// SQLite's backup API on a second connection: the copy includes committed WAL pages and is consistent
    /// while the app keeps writing. The copy is checked before the backup counts as complete.
    internal static void CopyDatabase(string source, string destination)
    {
        static SqliteConnection Open(string path, SqliteOpenMode mode)
        {
            var connection = new SqliteConnection(new SqliteConnectionStringBuilder { DataSource = path, Mode = mode, Pooling = false }.ToString());
            connection.Open();
            return connection;
        }

        using var from = Open(source, SqliteOpenMode.ReadWrite);
        using var to = Open(destination, SqliteOpenMode.ReadWriteCreate);
        using (var wait = from.CreateCommand())
        {
            wait.CommandText = "PRAGMA busy_timeout=10000";
            wait.ExecuteNonQuery();
        }
        from.BackupDatabase(to);
        using var command = to.CreateCommand();
        // A rollback-journal file opens without -wal/-shm side files.
        command.CommandText = "PRAGMA journal_mode=DELETE";
        command.ExecuteNonQuery();
        command.CommandText = "PRAGMA quick_check";
        if (command.ExecuteScalar() as string != "ok") throw new LibraryBackupException("The index copy did not pass verification.");
    }

    /// Folders left by a backup that was interrupted. A recent one may belong to a second Myra window.
    private void RemoveStalePartials()
    {
        foreach (var candidate in LibraryCleanup.StaleBackupFolders(Store, _clock.GetUtcNow()))
            LibraryBackupStore.TryDelete(candidate.Path);
    }

    private static long? AvailableFreeSpace(string directory)
    {
        try
        {
            return new DriveInfo(Path.GetFullPath(directory)).AvailableFreeSpace;
        }
        catch (Exception error) when (error is IOException or ArgumentException or UnauthorizedAccessException)
        {
            return null;
        }
    }

    private static string Date(DateTimeOffset date) => date.ToLocalTime().ToString("g");

    private Preferences Load()
    {
        try
        {
            return File.Exists(_settingsPath) ? JsonSerializer.Deserialize<Preferences>(File.ReadAllText(_settingsPath)) ?? new() : new();
        }
        catch (Exception error) when (error is IOException or JsonException or UnauthorizedAccessException)
        {
            return new();
        }
    }

    private void Persist()
    {
        try
        {
            AtomicFile.WriteAllText(_settingsPath, JsonSerializer.Serialize(_preferences));
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            Failed = true;
            Message = "Could not save backup settings: " + error.Message;
        }
        Changed?.Invoke();
    }
}
