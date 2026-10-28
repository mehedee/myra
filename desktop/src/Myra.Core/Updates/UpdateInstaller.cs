using System.Diagnostics;
using System.Security.Cryptography;
using System.Text.Json;

namespace Myra.Core.Updates;

public static class UpdateInstaller
{
    public static async Task InstallAsync(string work, string install, int parentId, string publicKey,
        CancellationToken token = default)
    {
        if (parentId > 0)
        {
            try
            {
                using var parent = Process.GetProcessById(parentId);
                using var timeout = CancellationTokenSource.CreateLinkedTokenSource(token);
                timeout.CancelAfter(TimeSpan.FromMinutes(2));
                await parent.WaitForExitAsync(timeout.Token).ConfigureAwait(false);
            }
            catch (ArgumentException) { /* Parent already exited. */ }
        }
        var manifest = JsonSerializer.Deserialize<UpdateManifest>(File.ReadAllText(Path.Combine(work, "manifest.json")))
            ?? throw new InvalidDataException("Missing manifest.");
        manifest.Verify(publicKey);
        var archive = Path.Combine(work, "update.zip");
        await using (var input = File.OpenRead(archive))
            if (!Convert.ToHexString(await SHA256.HashDataAsync(input, token).ConfigureAwait(false))
                .Equals(manifest.ArchiveSha256, StringComparison.OrdinalIgnoreCase))
                throw new CryptographicException("Staged archive checksum mismatch.");
        if (OperatingSystem.IsWindows())
        {
            if (manifest.Architecture != System.Runtime.InteropServices.RuntimeInformation.ProcessArchitecture.ToString().ToLowerInvariant()
                || new Version(manifest.MinimumWindowsVersion) > Environment.OSVersion.Version)
                throw new InvalidDataException("The staged release is incompatible with this Windows installation.");
            var installedVersion = FileVersionInfo.GetVersionInfo(Path.Combine(install, "Myra.exe")).ProductVersion?.Split('+')[0];
            if (!Version.TryParse(installedVersion, out var current) || new Version(manifest.Version) <= current)
                throw new InvalidDataException("The staged release must be newer than the installed app.");
        }
        var verified = Path.Combine(work, "install-" + Guid.NewGuid().ToString("N"));
        SafeUpdateArchive.Extract(archive, verified, token);
        try
        {
            await SwapAsync(Path.Combine(verified, "Myra-win-x64"), install, async executable =>
            {
                using var process = Process.Start(new ProcessStartInfo(executable)
                    { UseShellExecute = false, WorkingDirectory = Path.GetDirectoryName(executable)! })
                    ?? throw new IOException("Myra could not be relaunched.");
                // Early exits indicate a failed launch. This is not a full application health check.
                try
                {
                    await Task.Delay(TimeSpan.FromSeconds(5), token).ConfigureAwait(false);
                    if (process.HasExited) throw new IOException("Myra exited during relaunch.");
                }
                catch
                {
                    if (!process.HasExited)
                    {
                        process.Kill(entireProcessTree: true);
                        await process.WaitForExitAsync(CancellationToken.None).ConfigureAwait(false);
                    }
                    throw;
                }
            }, token, OperatingSystem.IsWindows() ? ReadDownloadPaths() : []).ConfigureAwait(false);
        }
        finally { Directory.Delete(verified, true); }
    }

    /// Only app installation trees belong here. No profile or download path is accepted.
    public static async Task SwapAsync(string source, string install, Func<string, Task> launch,
        CancellationToken token = default, IEnumerable<string>? downloadPaths = null)
    {
        install = Path.TrimEndingDirectorySeparator(Path.GetFullPath(install));
        source = Path.TrimEndingDirectorySeparator(Path.GetFullPath(source));
        if (Path.GetPathRoot(install) == install || source.Equals(install, StringComparison.OrdinalIgnoreCase)
            || source.StartsWith(install + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase)
            || install.StartsWith(source + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase))
            throw new IOException("Invalid installation paths.");
        if (!File.Exists(Path.Combine(source, "Myra.exe"))) throw new IOException("Update is missing Myra.exe.");
        foreach (var protectedPath in new[] { AppPaths.DataDirectory, AppPaths.DefaultDownloadDirectory(),
                     Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData) }.Concat(downloadPaths ?? []))
        {
            if (string.IsNullOrEmpty(protectedPath)) continue;
            var full = Path.TrimEndingDirectorySeparator(Path.GetFullPath(protectedPath));
            if (install.Equals(full, StringComparison.OrdinalIgnoreCase)
                || install.StartsWith(full + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase)
                || full.StartsWith(install + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase))
                throw new IOException("Profile and download folders cannot be installation targets.");
        }
        using var updateLock = new FileStream(install + ".update-lock", FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None);
        var backup = install + ".previous";
        var journal = install + ".update-pending";
        if (File.Exists(journal) && Directory.Exists(backup))
        {
            if (Directory.Exists(install)) Directory.Move(install, install + ".interrupted-" + Guid.NewGuid().ToString("N"));
            Directory.Move(backup, install);
            File.Delete(journal);
        }
        // A prior interrupted swap is recoverable without deleting any retained copy.
        if (!Directory.Exists(install) && Directory.Exists(backup)) Directory.Move(backup, install);
        if (!File.Exists(Path.Combine(install, "Myra.exe"))) throw new IOException("Select an existing Myra installation.");
        var candidate = install + ".update-" + Guid.NewGuid().ToString("N");
        var moved = false;
        var replaced = false;
        try
        {
            CopyTree(source, candidate, token);
            token.ThrowIfCancellationRequested();
            if (Directory.Exists(backup)) Directory.Move(backup, backup + "." + Guid.NewGuid().ToString("N"));
            File.WriteAllText(journal, "Restore .previous if installation is interrupted.");
            Directory.Move(install, backup);
            moved = true;
            Directory.Move(candidate, install);
            replaced = true;
            await launch(Path.Combine(install, "Myra.exe")).ConfigureAwait(false);
            File.Delete(journal);
        }
        catch (Exception error)
        {
            try
            {
                if (moved)
                {
                    // Keep the failed tree for diagnostics; do not delete user files.
                    if (replaced) Directory.Move(install, install + ".failed-" + Guid.NewGuid().ToString("N"));
                    Directory.Move(backup, install);
                    File.Delete(journal);
                }
            }
            catch (Exception rollback)
            {
                throw new IOException($"Update failed: {error.Message}. Rollback failed: {rollback.Message}. Restore {backup} manually.", rollback);
            }
            throw new IOException("Update failed; the prior installation is retained. Close programs locking Myra and check folder write permissions. " + error.Message, error);
        }
        finally { if (Directory.Exists(candidate)) Directory.Delete(candidate, true); }
    }

    // Read only the path fields. Do not load/save AppStore or migrate the profile here.
    private static IEnumerable<string> ReadDownloadPaths()
    {
        if (!File.Exists(AppPaths.StorePath)) return [];
        using var document = JsonDocument.Parse(File.ReadAllText(AppPaths.StorePath));
        var paths = new List<string>();
        if (document.RootElement.TryGetProperty("Settings", out var settings)
            && settings.TryGetProperty("DownloadDirectory", out var directory)
            && directory.GetString() is { Length: > 0 } path) paths.Add(path);
        if (document.RootElement.TryGetProperty("Items", out var items))
            foreach (var item in items.EnumerateArray())
                if (item.TryGetProperty("DestinationPath", out var destination)
                    && destination.GetString() is { Length: > 0 } file)
                    paths.Add(Path.GetDirectoryName(Path.GetFullPath(file))!);
        return paths;
    }

    private static void CopyTree(string source, string target, CancellationToken token)
    {
        if ((File.GetAttributes(source) & FileAttributes.ReparsePoint) != 0) throw new IOException("Installation links are not allowed.");
        Directory.CreateDirectory(target);
        foreach (var file in Directory.EnumerateFiles(source))
        {
            token.ThrowIfCancellationRequested();
            if ((File.GetAttributes(file) & FileAttributes.ReparsePoint) != 0) throw new IOException("Installation links are not allowed.");
            File.Copy(file, Path.Combine(target, Path.GetFileName(file)));
        }
        foreach (var directory in Directory.EnumerateDirectories(source))
            CopyTree(directory, Path.Combine(target, Path.GetFileName(directory)), token);
    }
}
