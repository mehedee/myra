namespace Myra.Core;

public enum CleanupKind
{
    /// The saved Home catalogue; the next catalogue load writes it again.
    HomeCache,
    /// A leftover folder from an interrupted index run.
    StagingFolder,
    /// A leftover folder from an interrupted backup or restore. Never a finished backup.
    UnfinishedBackup,
}

public sealed record CleanupCandidate(string Path, CleanupKind Kind, long Bytes);

public sealed record CleanupReport(IReadOnlyList<CleanupCandidate> Removed, IReadOnlyList<string> Failed)
{
    public long ReclaimedBytes => Removed.Sum(c => c.Bytes);
}

/// Reclaims regenerable caches. It never touches the library index, settings, personal data, backups,
/// downloads or credentials.
public static class LibraryCleanup
{
    private static readonly TimeSpan Stale = TimeSpan.FromHours(1);

    /// Everything that would be removed, without removing it.
    public static IReadOnlyList<CleanupCandidate> Plan(string indexPath, LibraryBackupStore backups,
        string? temporaryDirectory = null, DateTimeOffset? now = null)
    {
        var time = now ?? DateTimeOffset.UtcNow;
        var result = new List<CleanupCandidate>();
        var home = indexPath + ".home-cache";
        if (File.Exists(home)) result.Add(new(home, CleanupKind.HomeCache, DirectorySize.Bytes(home)));
        result.AddRange(StaleFolders(temporaryDirectory ?? System.IO.Path.GetTempPath(), "Myra-staging-*", CleanupKind.StagingFolder, time));
        result.AddRange(StaleBackupFolders(backups, time));
        return result;
    }

    internal static IEnumerable<CleanupCandidate> StaleBackupFolders(LibraryBackupStore backups, DateTimeOffset now) =>
        StaleFolders(backups.Root, "*" + LibraryBackupStore.PartialSuffix, CleanupKind.UnfinishedBackup, now)
            .Concat(StaleFolders(backups.RollbackDirectory, "*" + LibraryBackupStore.PartialSuffix, CleanupKind.UnfinishedBackup, now))
            .Concat(StaleFolders(backups.StagingDirectory, "*", CleanupKind.UnfinishedBackup, now));

    private static List<CleanupCandidate> StaleFolders(string parent, string pattern, CleanupKind kind, DateTimeOffset now)
    {
        var result = new List<CleanupCandidate>();
        try
        {
            if (!Directory.Exists(parent)) return result;
            foreach (var folder in new DirectoryInfo(parent).EnumerateDirectories(pattern))
            {
                if (folder.LinkTarget is not null || StagingFolder.InUse(folder.FullName)) continue;
                // A run in progress was written moments ago.
                var newest = folder.EnumerateFiles("*", SearchOption.AllDirectories)
                    .Select(f => f.LastWriteTimeUtc).Append(folder.LastWriteTimeUtc).Max();
                if (now.UtcDateTime - newest > Stale) result.Add(new(folder.FullName, kind, DirectorySize.Bytes(folder.FullName)));
            }
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
        }
        return result;
    }

    public static CleanupReport Perform(IReadOnlyList<CleanupCandidate> candidates)
    {
        var removed = new List<CleanupCandidate>();
        var failed = new List<string>();
        foreach (var candidate in candidates)
        {
            try
            {
                if (candidate.Kind != CleanupKind.HomeCache && StagingFolder.InUse(candidate.Path)) continue;
                if (candidate.Kind == CleanupKind.HomeCache) File.Delete(candidate.Path);
                else Directory.Delete(candidate.Path, recursive: true);
                removed.Add(candidate);
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException)
            {
                failed.Add($"{System.IO.Path.GetFileName(candidate.Path)}: {error.Message}");
            }
        }
        return new(removed, failed);
    }
}
