using System.Globalization;
using System.Security.Cryptography;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace Myra.Core;

public enum BackupKind
{
    Daily,
    Manual,
}

/// Written last into each backup folder. A folder without a readable manifest is not a backup.
public sealed record BackupManifest
{
    public int SchemaVersion { get; init; } = 1;
    public DateTimeOffset CreatedAt { get; init; }
    [JsonConverter(typeof(JsonStringEnumConverter<BackupKind>))]
    public BackupKind Kind { get; init; }
    public string AppVersion { get; init; } = "";
    public bool HasDatabase { get; init; }
    public bool HasPersonal { get; init; }
    public bool HasDiscovery { get; init; }
    /// SHA-256 of each personal file, so a damaged backup is refused even when it still parses.
    public Dictionary<string, string> Checksums { get; init; } = [];
}

public sealed record BackupRecord(string Id, BackupManifest Manifest, long Bytes)
{
    public DateTimeOffset CreatedAt => Manifest.CreatedAt;
}

public sealed class LibraryBackupException(string message, Exception? inner = null) : Exception(message, inner);

/// Backup retention and the daily schedule. Pure, so the rules are tested without a disk.
public static class BackupRetention
{
    public const int DefaultKeep = 7;
    public static readonly IReadOnlyList<int> KeepChoices = [7, 14, 30];
    public static readonly TimeSpan DailyInterval = TimeSpan.FromDays(1);

    public static int Normalize(int keep) => KeepChoices.Contains(keep) ? keep : DefaultKeep;

    /// A daily backup is due when none exists or the newest one is at least a day old.
    public static bool IsDailyDue(DateTimeOffset? newest, DateTimeOffset now) => newest is not { } date || now - date >= DailyInterval;

    /// Entries to remove so that only the newest `keep` remain. Input order does not matter.
    public static IReadOnlyList<T> Removals<T>(IEnumerable<T> items, int keep, Func<T, DateTimeOffset> date) =>
        items.OrderByDescending(date).Skip(Math.Max(1, keep)).ToList();
}

/// Backup folders `<root>/<id>/`. Writes go to a `.partial` folder first and are renamed once complete,
/// so an interrupted backup never looks like a finished one.
public sealed class LibraryBackupStore(string root)
{
    public const string DatabaseName = "LibraryIndex.sqlite";
    public const string PersonalName = "EntertainmentPersonal.json";
    public const string DiscoveryName = EntertainmentStore.DiscoveryFileName;
    public const string ManifestName = "manifest.json";
    public const string PartialSuffix = ".partial";

    private static readonly JsonSerializerOptions Options = new() { WriteIndented = true };

    public string Root { get; } = root;
    public string RollbackDirectory => Path.Combine(Root, "Rollbacks");
    public string StagingDirectory => Path.Combine(Root, "Staging");

    public string FolderOf(BackupRecord record) => Path.Combine(Root, record.Id);

    /// Finished backups, newest first.
    public IReadOnlyList<BackupRecord> Records()
    {
        if (!Directory.Exists(Root)) return [];
        var records = new List<BackupRecord>();
        foreach (var folder in Directory.EnumerateDirectories(Root))
        {
            var name = Path.GetFileName(folder);
            if (name.EndsWith(PartialSuffix, StringComparison.Ordinal)) continue;
            try
            {
                var manifest = JsonSerializer.Deserialize<BackupManifest>(File.ReadAllBytes(Path.Combine(folder, ManifestName)), Options);
                if (manifest is null || manifest.CreatedAt == default || manifest.Checksums is null) continue;
                records.Add(new BackupRecord(name, manifest, DirectorySize.Bytes(folder)));
            }
            catch (Exception error) when (error is IOException or JsonException or UnauthorizedAccessException)
            {
            }
        }
        return records.OrderByDescending(r => r.CreatedAt).ToList();
    }

    /// Writes a complete backup. `copyPersonal` puts the personal files into the folder it is given;
    /// `writeDatabase` must write a consistent copy of the library index to the path it is given.
    /// `verify` refuses a copy that could not be restored (off for the raw copy kept before a restore).
    public BackupRecord Create(BackupKind kind, DateTimeOffset now, string appVersion, Action<string>? copyPersonal,
        Action<string>? writeDatabase, bool verify = true)
    {
        Directory.CreateDirectory(Root);
        var id = FolderName(now, kind);
        var partial = Path.Combine(Root, id + PartialSuffix);
        var final = Path.Combine(Root, id);
        CreatePrivate(partial);
        try
        {
            writeDatabase?.Invoke(Path.Combine(partial, DatabaseName));
            copyPersonal?.Invoke(partial);
            var personal = Path.Combine(partial, PersonalName);
            var discovery = Path.Combine(partial, DiscoveryName);
            var checksums = new Dictionary<string, string>();
            foreach (var file in new[] { personal, discovery })
                if (File.Exists(file)) checksums[Path.GetFileName(file)] = Checksum(file);
            var manifest = new BackupManifest
            {
                CreatedAt = now,
                Kind = kind,
                AppVersion = appVersion,
                HasDatabase = File.Exists(Path.Combine(partial, DatabaseName)),
                HasPersonal = File.Exists(personal),
                HasDiscovery = File.Exists(discovery),
                Checksums = checksums,
            };
            if (verify && manifest.HasPersonal) EntertainmentStore.ReadPersonalFiles(partial);
            AtomicFile.WriteAllBytes(Path.Combine(partial, ManifestName), JsonSerializer.SerializeToUtf8Bytes(manifest, Options));
            Directory.Move(partial, final);
            return new BackupRecord(id, manifest, DirectorySize.Bytes(final));
        }
        catch
        {
            TryDelete(partial);
            throw;
        }
    }

    /// Removes the oldest backups beyond `keep`. Returns the removed folder names.
    public IReadOnlyList<string> Prune(int keep)
    {
        var removals = BackupRetention.Removals(Records(), keep, r => r.CreatedAt);
        // A folder that cannot be removed now (held by another program) is tried again after the next backup.
        foreach (var record in removals) TryDelete(FolderOf(record));
        return removals.Where(r => !Directory.Exists(FolderOf(r))).Select(r => r.Id).ToList();
    }

    /// Copies a backup's personal files into a staging folder and verifies that copy, so the restore is
    /// applied from checked files and the backup itself is never touched. The caller deletes the folder.
    public (EntertainmentPersonalData Data, string Folder) Stage(BackupRecord record)
    {
        var manifest = record.Manifest;
        if (manifest.SchemaVersion != 1) throw new LibraryBackupException("This backup was written by a newer version of Myra and cannot be read.");
        if (!manifest.HasPersonal) throw new LibraryBackupException("This backup has no watched or preferences data to restore.");
        var staged = Path.Combine(StagingDirectory, record.Id + "-" + Guid.NewGuid().ToString("N")[..6]);
        CreatePrivate(staged);
        try
        {
            foreach (var (name, expected) in new[] { (PersonalName, manifest.HasPersonal), (DiscoveryName, manifest.HasDiscovery) })
            {
                if (!expected) continue;
                var source = Path.Combine(FolderOf(record), name);
                if (!File.Exists(source)) throw new LibraryBackupException($"The backup is incomplete: {name} is missing.");
                var copy = Path.Combine(staged, name);
                File.Copy(source, copy);
                if (!manifest.Checksums.TryGetValue(name, out var checksum) || checksum != Checksum(copy))
                    throw new LibraryBackupException($"The backup is damaged: {name} changed after it was written.");
            }
            return (EntertainmentStore.ReadPersonalFiles(staged), staged);
        }
        catch
        {
            TryDelete(staged);
            throw;
        }
    }

    public static string FolderName(DateTimeOffset date, BackupKind kind) =>
        date.UtcDateTime.ToString("yyyyMMdd-HHmmss-fff", CultureInfo.InvariantCulture) + "-"
        + kind.ToString().ToLowerInvariant() + "-" + Guid.NewGuid().ToString("N")[..6];

    private static string Checksum(string path)
    {
        using var stream = File.OpenRead(path);
        return Convert.ToHexStringLower(SHA256.HashData(stream));
    }

    private static void CreatePrivate(string path)
    {
        if (OperatingSystem.IsWindows()) Directory.CreateDirectory(path);
        else
        {
            const UnixFileMode mode = UnixFileMode.UserRead | UnixFileMode.UserWrite | UnixFileMode.UserExecute;
            Directory.CreateDirectory(Path.GetDirectoryName(path)!, mode);
            Directory.CreateDirectory(path, mode);
        }
    }

    internal static void TryDelete(string folder)
    {
        try
        {
            if (Directory.Exists(folder)) Directory.Delete(folder, recursive: true);
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
        }
    }
}

/// Byte totals for files and folders, used by the Storage view and the backup records.
public static class DirectorySize
{
    private static readonly EnumerationOptions Recursive = new()
    {
        RecurseSubdirectories = true,
        IgnoreInaccessible = true,
        AttributesToSkip = FileAttributes.ReparsePoint,
    };

    public static long Bytes(string path)
    {
        try
        {
            if (File.Exists(path)) return new FileInfo(path).Length;
            return Directory.Exists(path) ? new DirectoryInfo(path).EnumerateFiles("*", Recursive).Sum(f => f.Length) : 0;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            return 0;
        }
    }
}
