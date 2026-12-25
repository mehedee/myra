namespace Myra.Core;

/// Marks a private staging folder as in use for as long as its scan runs, also while the scan is paused.
/// File ages alone cannot tell a paused scan from a crashed one, and Linux lets a cleanup delete open files.
internal static class StagingFolder
{
    private const string LockName = "owner.lock";

    /// Dispose the result just before the folder is deleted.
    public static FileStream Lock(string folder) =>
        new(Path.Combine(folder, LockName), FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None);

    /// Another run, in this process or another one, still holds the folder.
    public static bool InUse(string folder)
    {
        var path = Path.Combine(folder, LockName);
        if (!File.Exists(path)) return false;
        try
        {
            using var probe = new FileStream(path, FileMode.Open, FileAccess.ReadWrite, FileShare.None);
            return false;
        }
        catch (FileNotFoundException)
        {
            return false;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            return true;
        }
    }
}
