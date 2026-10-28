namespace Myra.Core.Torrents;

/// Path rules for names that come from torrent metadata. The same rules apply on Windows and Linux, so
/// a torrent accepted on one platform is accepted on the other and can never leave its folder.
public static class TorrentPaths
{
    /// Torrent database, imported .torrent copies, sources and consent (durable profile data).
    public static string DefaultDataDirectory => Path.Combine(AppPaths.DataDirectory, "Torrents");

    /// Downloaded pieces. Kept in the local cache folder, never in roaming profile data.
    public static string DefaultCacheDirectory => Path.Combine(AppPaths.CacheDirectory, "Torrents");

    public const int MaximumPathLength = 4096;
    public const int MaximumComponentLength = 255;

    // Windows rejects these in any path component; ':' would also create an NTFS alternate data stream.
    private static readonly char[] Forbidden = ['/', '\\', ':', '*', '?', '"', '<', '>', '|'];

    private static readonly HashSet<string> ReservedNames = new(StringComparer.OrdinalIgnoreCase)
    {
        "CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$", "CLOCK$",
        "COM0", "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9", "COM¹", "COM²", "COM³",
        "LPT0", "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9", "LPT¹", "LPT²", "LPT³",
    };

    /// One name inside a torrent path. Rejects empty names, "." and "..", separators, drive and stream
    /// markers (':'), characters Windows cannot store, control characters, trailing dots or spaces
    /// (Windows drops them, so two names could share one file) and reserved device names.
    public static bool IsSafeComponent(string component)
    {
        if (component.Length is 0 or > MaximumComponentLength || component is "." or "..") return false;
        if (component.IndexOfAny(Forbidden) >= 0 || component.Any(char.IsControl) || !HasPairs(component)) return false;
        if (component[^1] is '.' or ' ') return false;
        var stem = component.Split('.')[0].TrimEnd(' ');
        return !ReservedNames.Contains(stem);
    }

    /// False for unpaired UTF-16 surrogates, which cannot be stored as file names on every platform.
    private static bool HasPairs(string text)
    {
        for (var i = 0; i < text.Length; i++)
        {
            if (char.IsHighSurrogate(text[i]) && i + 1 < text.Length && char.IsLowSurrogate(text[i + 1])) i++;
            else if (char.IsSurrogate(text[i])) return false;
        }
        return true;
    }

    /// A relative path with '/' separators: no leading separator, no empty, "." or ".." components.
    public static bool IsSafeRelativePath(string path) =>
        path.Length is > 0 and <= MaximumPathLength && path.Split('/').All(IsSafeComponent);

    /// Validates a whole file list: every path is safe, and no two paths name the same file when
    /// compared without case (Windows and default macOS volumes) or where one is a folder of another.
    public static bool AreSafeAndDistinct(IEnumerable<string> paths)
    {
        var files = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var folders = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var path in paths)
        {
            if (!IsSafeRelativePath(path) || !files.Add(path) || folders.Contains(path)) return false;
            var components = path.Split('/');
            for (var i = 1; i < components.Length; i++)
            {
                var folder = string.Join('/', components[..i]);
                if (files.Contains(folder)) return false;
                folders.Add(folder);
            }
        }
        return true;
    }

    /// Full path of relative below root. Throws UnsafePath unless the result stays inside root and no
    /// existing component is a symbolic link, junction or other reparse point.
    public static string Resolve(string root, string relative)
    {
        if (!IsSafeRelativePath(relative)) throw new TorrentException(TorrentErrorKind.UnsafePath);
        var fullRoot = Path.TrimEndingDirectorySeparator(Path.GetFullPath(root));
        var destination = Path.GetFullPath(Path.Combine([fullRoot, .. relative.Split('/')]));
        if (!IsInside(fullRoot, destination)) throw new TorrentException(TorrentErrorKind.UnsafePath);
        var current = fullRoot;
        foreach (var component in relative.Split('/'))
        {
            current = Path.Combine(current, component);
            if (IsLink(current)) throw new TorrentException(TorrentErrorKind.UnsafePath);
        }
        return destination;
    }

    public static bool IsInside(string root, string candidate)
    {
        var fullRoot = Path.TrimEndingDirectorySeparator(Path.GetFullPath(root));
        var full = Path.GetFullPath(candidate);
        var comparison = OperatingSystem.IsWindows() ? StringComparison.OrdinalIgnoreCase : StringComparison.Ordinal;
        return full.StartsWith(fullRoot + Path.DirectorySeparatorChar, comparison);
    }

    /// True when the path exists and is a symbolic link, junction or other reparse point.
    public static bool IsLink(string path)
    {
        try
        {
            var info = new FileInfo(path);
            if (!info.Exists && !Directory.Exists(path)) return false;
            return info.Attributes.HasFlag(FileAttributes.ReparsePoint) || info.LinkTarget is not null;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            return true;
        }
    }

    /// Creates a private folder (0700 on Linux). Refuses to use a link in its place.
    public static void CreatePrivateDirectory(string path)
    {
        if (IsLink(path)) throw new TorrentException(TorrentErrorKind.UnsafePath);
        if (OperatingSystem.IsWindows()) Directory.CreateDirectory(path);
        else Directory.CreateDirectory(path, UnixFileMode.UserRead | UnixFileMode.UserWrite | UnixFileMode.UserExecute);
        if (IsLink(path)) throw new TorrentException(TorrentErrorKind.UnsafePath);
    }
}
