namespace Myra.Core.Torrents;

/// Owns only identity-named children of a dedicated torrent cache, never HTTP downloads or library folders.
/// Reservations count bytes already on disk plus planned downloads against the limit. Active (engine
/// running or streaming) and retained (Keep Download) torrents cannot be removed.
public sealed class TorrentCache
{
    /// Extra room reserved around a selected video for the boundary pieces it shares with other files.
    public const long BoundaryAllowance = 48L * 1024 * 1024;

    private readonly Lock _lock = new();
    private readonly Dictionary<TorrentIdentity, long> _reservations = [];
    private readonly HashSet<TorrentIdentity> _active = [];
    private readonly HashSet<TorrentIdentity> _retained = [];
    private long _limitBytes;

    /// freeSpace: bytes available on the cache volume (tests replace it). Null means unknown.
    public TorrentCache(string root, long limitBytes, Func<string, long?>? freeSpace = null)
    {
        if (limitBytes <= 0) throw new TorrentException(TorrentErrorKind.InvalidSettings);
        TorrentPaths.CreatePrivateDirectory(root);
        Root = Path.TrimEndingDirectorySeparator(Path.GetFullPath(root));
        _limitBytes = limitBytes;
        _freeSpace = freeSpace ?? VolumeFreeSpace;
        // Account for existing payloads after a crash or restart, before permitting a new download.
        foreach (var child in Directory.EnumerateDirectories(Root))
        {
            if (!TorrentIdentity.TryParse(Path.GetFileName(child), out var identity) || identity!.RawValue != Path.GetFileName(child)
                || TorrentPaths.IsLink(child))
                continue;
            _reservations[identity] = PayloadBytes(child);
        }
    }

    private readonly Func<string, long?> _freeSpace;

    public string Root { get; }

    public long LimitBytes
    {
        get { lock (_lock) return _limitBytes; }
    }

    public long ReservedBytes
    {
        get { lock (_lock) return _reservations.Values.Sum(); }
    }

    /// Identities with a folder or reservation, for the "unused cache" cleanup.
    public IReadOnlyList<TorrentIdentity> Identities
    {
        get { lock (_lock) return [.. _reservations.Keys]; }
    }

    public void SetLimit(long bytes)
    {
        if (bytes <= 0) throw new TorrentException(TorrentErrorKind.InvalidSettings);
        lock (_lock)
        {
            var reserved = _reservations.Values.Sum();
            if (bytes < reserved) throw TorrentException.Quota(reserved, bytes);
            _limitBytes = bytes;
        }
    }

    /// Reserves at least bytes for the identity and returns its folder. Selecting another file of the
    /// same torrent expands, not duplicates, the reservation. A quota failure never evicts anything.
    public string Reserve(TorrentIdentity identity, long bytes)
    {
        if (bytes <= 0) throw new TorrentException(TorrentErrorKind.InvalidSettings);
        lock (_lock)
        {
            var folder = CheckedFolder(identity);
            var existing = _reservations.GetValueOrDefault(identity);
            var requested = Math.Max(existing, bytes);
            var available = Math.Max(0, _limitBytes - (_reservations.Values.Sum() - existing));
            if (requested > available) throw TorrentException.Quota(requested, available);
            // A logical reservation also checks the physical volume before the engine starts downloading.
            if (_freeSpace(Root) is { } capacity)
            {
                var additional = Math.Max(0, requested - PayloadBytes(folder));
                if (additional > capacity) throw TorrentException.Quota(additional, capacity);
            }
            if (!Directory.Exists(folder)) TorrentPaths.CreatePrivateDirectory(folder);
            _reservations[identity] = requested;
            return folder;
        }
    }

    /// Reserves the bytes already used by the torrent plus the whole selected video and boundary pieces.
    public string ReserveVideo(TorrentIdentity identity, TorrentFile file)
    {
        if (!file.IsPlayable) throw new TorrentException(TorrentErrorKind.UnsafePath);
        string folder;
        lock (_lock) folder = CheckedFolder(identity);
        var used = PayloadBytes(folder);
        var selected = TorrentPaths.Resolve(folder, file.Path);
        var existing = File.Exists(selected) ? new FileInfo(selected).Length : 0;
        long required;
        try
        {
            required = checked(used - existing + file.Size + BoundaryAllowance);
        }
        catch (OverflowException)
        {
            throw new TorrentException(TorrentErrorKind.UnsafePath);
        }
        return Reserve(identity, required);
    }

    public void Protect(TorrentIdentity identity, bool active, bool retained)
    {
        lock (_lock)
        {
            if (active) _active.Add(identity);
            else _active.Remove(identity);
            if (retained) _retained.Add(identity);
            else _retained.Remove(identity);
        }
    }

    public bool IsProtected(TorrentIdentity identity)
    {
        lock (_lock) return _active.Contains(identity) || _retained.Contains(identity);
    }

    /// Deletes the identity's folder. Throws ProtectedDownload while it is active or retained.
    public void Remove(TorrentIdentity identity)
    {
        lock (_lock)
        {
            if (_active.Contains(identity) || _retained.Contains(identity)) throw new TorrentException(TorrentErrorKind.ProtectedDownload);
            var folder = CheckedFolder(identity);
            if (Directory.Exists(folder)) DeleteTree(folder);
            _reservations.Remove(identity);
        }
    }

    public string Folder(TorrentIdentity identity)
    {
        lock (_lock) return CheckedFolder(identity);
    }

    private string CheckedFolder(TorrentIdentity identity)
    {
        // Recheck the root each time; do not rely solely on construction when deleting.
        if (TorrentPaths.IsLink(Root) || !Directory.Exists(Root)) throw new TorrentException(TorrentErrorKind.UnsafePath);
        var folder = Path.Combine(Root, identity.RawValue);
        if (Path.GetDirectoryName(folder) != Root || TorrentPaths.IsLink(folder) || File.Exists(folder))
            throw new TorrentException(TorrentErrorKind.UnsafePath);
        return folder;
    }

    /// Deletes files and folders without following links: a link inside the cache is removed, not its target.
    private static void DeleteTree(string folder)
    {
        foreach (var entry in new DirectoryInfo(folder).EnumerateFileSystemInfos())
        {
            if (entry.Attributes.HasFlag(FileAttributes.ReparsePoint) || entry.LinkTarget is not null) entry.Delete();
            else if (entry is DirectoryInfo directory) DeleteTree(directory.FullName);
            else entry.Delete();
        }
        Directory.Delete(folder);
    }

    internal static long PayloadBytes(string folder)
    {
        if (!Directory.Exists(folder)) return 0;
        long total = 0;
        var pending = new Stack<DirectoryInfo>([new DirectoryInfo(folder)]);
        while (pending.Count > 0)
        {
            foreach (var entry in pending.Pop().EnumerateFileSystemInfos())
            {
                if (entry.Attributes.HasFlag(FileAttributes.ReparsePoint) || entry.LinkTarget is not null)
                    throw new TorrentException(TorrentErrorKind.UnsafePath);
                if (entry is DirectoryInfo directory) pending.Push(directory);
                else if (entry is FileInfo file)
                {
                    try
                    {
                        total = checked(total + file.Length);
                    }
                    catch (OverflowException)
                    {
                        throw new TorrentException(TorrentErrorKind.UnsafePath);
                    }
                }
            }
        }
        return total;
    }

    private static long? VolumeFreeSpace(string path)
    {
        try
        {
            // The mount point that contains the path (Linux volumes are not identified by the path root).
            var full = Path.GetFullPath(path);
            var comparison = OperatingSystem.IsWindows() ? StringComparison.OrdinalIgnoreCase : StringComparison.Ordinal;
            var drive = DriveInfo.GetDrives()
                .Where(d => d.IsReady && Contains(d.RootDirectory.FullName))
                .MaxBy(d => d.RootDirectory.FullName.Length);
            return drive?.AvailableFreeSpace;

            bool Contains(string root) =>
                full.StartsWith(root, comparison)
                && (full.Length == root.Length || Path.EndsInDirectorySeparator(root) || full[root.Length] == Path.DirectorySeparatorChar);
        }
        catch (Exception error) when (error is IOException or ArgumentException or UnauthorizedAccessException)
        {
            return null;
        }
    }
}
