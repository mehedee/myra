using System.Globalization;

namespace Myra.Core;

/// What Myra keeps on disk, grouped as the Storage view shows it. Only `ReclaimableBytes` may be
/// removed by the one-click cleanup; the library index, backups and artwork are kept.
public sealed record StorageSummary(long LibraryIndexBytes, long BackupBytes, long ArtworkBytes, long ReclaimableBytes, long HomeCacheBytes)
{
    public long TotalBytes => LibraryIndexBytes + BackupBytes + ArtworkBytes + ReclaimableBytes;

    /// The library index and its SQLite side files.
    public static long IndexFileBytes(string indexPath) =>
        new[] { "", "-wal", "-shm" }.Sum(suffix => DirectorySize.Bytes(indexPath + suffix));

    public static StorageSummary Make(string indexPath, string backupsPath, string artworkPath, IReadOnlyList<CleanupCandidate> reclaimable)
    {
        // Copies Myra made before an index upgrade or a library import are backups too.
        var directory = Path.GetDirectoryName(Path.GetFullPath(indexPath))!;
        var copies = Directory.Exists(directory)
            ? Directory.EnumerateFiles(directory).Where(IsUpgradeOrImportCopy).Sum(DirectorySize.Bytes)
            : 0;
        // Leftover folders inside Backups are counted once, as reclaimable.
        var stale = reclaimable.Where(c => c.Path.StartsWith(backupsPath + Path.DirectorySeparatorChar, StringComparison.Ordinal)).Sum(c => c.Bytes);
        return new(IndexFileBytes(indexPath), Math.Max(0, DirectorySize.Bytes(backupsPath) - stale) + copies, DirectorySize.Bytes(artworkPath),
            reclaimable.Sum(c => c.Bytes), reclaimable.Where(c => c.Kind == CleanupKind.HomeCache).Sum(c => c.Bytes));

        static bool IsUpgradeOrImportCopy(string path)
        {
            var name = Path.GetFileName(path);
            return name.StartsWith(LibraryBackupStore.DatabaseName + ".v", StringComparison.Ordinal) && name.Contains("-backup", StringComparison.Ordinal)
                || name.StartsWith("EntertainmentPersonal.backup-", StringComparison.Ordinal);
        }
    }

    /// Share of the total for a bar segment, between 0 and 1.
    public static double Share(long bytes, long total) => total > 0 ? Math.Min(1, (double)bytes / total) : 0;

    public static string Formatted(long bytes)
    {
        string[] units = ["bytes", "KB", "MB", "GB", "TB"];
        double value = bytes;
        var unit = 0;
        while (value >= 1000 && unit < units.Length - 1)
        {
            value /= 1000;
            unit++;
        }
        return value.ToString(unit < 2 ? "0" : "0.#", CultureInfo.CurrentCulture) + " " + units[unit];
    }
}
