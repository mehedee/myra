using System.Text.Json;

namespace Myra.Core;

/// Backup and restore of the personal files. EntertainmentPersonal.json and DiscoveryPersonal.json are
/// always copied and replaced together, under the store lock.
public sealed partial class EntertainmentStore
{
    private const string PendingRestoreSuffix = ".restore-pending";
    private const string RestoreTemporarySuffix = ".restore-tmp";

    /// Copies both personal files into `folder`. Progress held in memory is written first.
    public void CopyPersonalFiles(string folder)
    {
        lock (_lock)
        {
            if (!CanWrite) throw new LibraryBackupException("The personal library could not be read, so nothing was backed up.");
            if (!FlushPersonal()) throw new LibraryBackupException("Recent playback progress could not be saved: " + ErrorMessage);
            CopyRawPersonalFiles(folder);
        }
    }

    private void CopyRawPersonalFiles(string folder)
    {
        if (File.Exists(StoragePath)) File.Copy(StoragePath, Path.Combine(folder, LibraryBackupStore.PersonalName));
        if (File.Exists(DiscoveryPath)) File.Copy(DiscoveryPath, Path.Combine(folder, DiscoveryFileName));
    }

    /// Reads and checks the personal files of a backup folder, the same way the app loads them.
    /// Unlike a normal load, a damaged thumbs file is an error.
    public static EntertainmentPersonalData ReadPersonalFiles(string folder)
    {
        try
        {
            var data = JsonSerializer.Deserialize<EntertainmentPersonalData>(
                File.ReadAllText(Path.Combine(folder, LibraryBackupStore.PersonalName)), SwiftJson.Options)
                ?? throw new LibraryBackupException("The backup has an empty personal library.");
            RequireKnownSchema(data.SchemaVersion);
            var discovery = Path.Combine(folder, DiscoveryFileName);
            if (File.Exists(discovery))
            {
                var saved = JsonSerializer.Deserialize<DiscoveryData>(File.ReadAllText(discovery), SwiftJson.Options)
                    ?? throw new LibraryBackupException("The backup has an empty thumbs and ratings file.");
                RequireKnownSchema(saved.SchemaVersion);
                MergeDiscovery(data, saved);
            }
            data.Validate();
            return data;
        }
        catch (Exception error) when (error is JsonException or NotSupportedException or ArgumentException or InvalidImportException)
        {
            throw new LibraryBackupException("The personal data in the backup is not readable: " + error.Message, error);
        }

        static void RequireKnownSchema(int version)
        {
            if (version > 1) throw new LibraryBackupException("This backup was written by a newer version of Myra and cannot be read.");
        }
    }

    /// Replaces the personal data with a verified snapshot, keeping the current playback history and
    /// known episodes (as on macOS). `keepCurrent` saves the files being replaced; it runs first and a
    /// failure there changes nothing. A current file that cannot be read may be replaced: that is what
    /// a backup is for, and `keepCurrent` has already copied it.
    public void RestorePersonalBackup(EntertainmentPersonalData snapshot, Action<Action<string>> keepCurrent)
    {
        lock (_lock)
        {
            // An earlier restore may still wait for a locked file. Finish it before its new files are reused.
            CompletePendingRestore();
            if (CanWrite && !FlushPersonal()) throw new LibraryBackupException("Recent playback progress could not be saved: " + ErrorMessage);
            keepCurrent(CopyRawPersonalFiles);
            var updated = snapshot.Clone();
            if (CanWrite)
            {
                var current = _personal.Clone();
                updated.History = current.History;
                updated.KnownEpisodeIds = current.KnownEpisodeIds;
            }
            updated.Validate();
            ErrorMessage = null;
            var (discovery, profile) = Documents(updated);
            ReplaceBothFiles(discovery, profile);
            _personal = updated;
            _personalDirty = false;
            _lastWrite = Environment.TickCount64;
            CanWrite = true;
        }
        RaiseChanged();
        _ = ReloadAsync();
    }

    /// Both new files are written beside the old ones before either is replaced. A marker lets the next
    /// start finish the pair when Myra stops between the two renames.
    private void StageBothFiles(string discovery, string profile)
    {
        try
        {
            AtomicFile.WriteAllText(DiscoveryPath + RestoreTemporarySuffix, discovery);
            AtomicFile.WriteAllText(StoragePath + RestoreTemporarySuffix, profile);
            AtomicFile.WriteAllText(StoragePath + PendingRestoreSuffix, "");
        }
        catch
        {
            DeleteRestoreFiles();
            throw;
        }
    }

    /// A normal save of both files. When one of them cannot be replaced, the other is put back and the caller
    /// gets the error, so the change is refused as a whole.
    private void SaveBothFiles(string discovery, string profile)
    {
        var previous = File.Exists(DiscoveryPath) ? File.ReadAllText(DiscoveryPath) : null;
        StageBothFiles(discovery, profile);
        try
        {
            CompletePendingRestore();
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            _writtenDiscovery = null;
            // The sidecar is replaced first. While its new file still waits, the old one was never touched.
            if (!File.Exists(DiscoveryPath + RestoreTemporarySuffix))
            {
                if (previous is not null) AtomicFile.WriteAllText(DiscoveryPath, previous);
                else File.Delete(DiscoveryPath);
            }
            File.Delete(StoragePath + PendingRestoreSuffix);
            DeleteRestoreFiles();
            throw;
        }
        _writtenDiscovery = discovery;
    }

    /// A restore is decided once both new files are written: a file that is held now is replaced later.
    private void ReplaceBothFiles(string discovery, string profile)
    {
        StageBothFiles(discovery, profile);
        _keepOriginal = false;
        _writtenDiscovery = discovery;
        try
        {
            CompletePendingRestore();
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            // Another program holds a file. Both new files and the marker are on disk, so the restore is
            // decided: the next save finishes it first (WriteProfile), or else the next start does.
            ErrorMessage = "The restore finishes with the next save or the next start of Myra: " + error.Message;
        }
    }

    private void CompletePendingRestore()
    {
        if (!File.Exists(StoragePath + PendingRestoreSuffix))
        {
            DeleteRestoreFiles();
            return;
        }
        foreach (var target in new[] { DiscoveryPath, StoragePath })
            if (File.Exists(target + RestoreTemporarySuffix)) File.Move(target + RestoreTemporarySuffix, target, overwrite: true);
        File.Delete(StoragePath + PendingRestoreSuffix);
    }

    private void DeleteRestoreFiles()
    {
        foreach (var path in new[] { DiscoveryPath + RestoreTemporarySuffix, StoragePath + RestoreTemporarySuffix })
            foreach (var file in new[] { path, path + ".tmp" })
                if (File.Exists(file)) File.Delete(file);
    }
}
