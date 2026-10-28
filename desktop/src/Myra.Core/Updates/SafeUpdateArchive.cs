using System.IO.Compression;

namespace Myra.Core.Updates;

public static class SafeUpdateArchive
{
    public static void Extract(string archive, string destination, CancellationToken cancellationToken = default)
    {
        // Never extract over existing files or through an existing junction/symlink.
        if (Directory.Exists(destination)) throw new IOException("The extraction folder must be new.");
        Directory.CreateDirectory(destination);
        try
        {
            using var zip = ZipFile.OpenRead(archive);
            if (zip.Entries.Count > 50000) throw new InvalidDataException("Too many update files.");
            long total = 0;
            var names = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (var entry in zip.Entries)
            {
                cancellationToken.ThrowIfCancellationRequested();
                var name = entry.FullName.Replace('\\', '/');
                var parts = name.TrimEnd('/').Split('/');
                if (name.StartsWith('/') || parts.Any(UnsafePart) || !names.Add(name.TrimEnd('/'))
                    || ((entry.ExternalAttributes >> 16) & 0xF000) == 0xA000)
                    throw new InvalidDataException("Unsafe ZIP entry: " + entry.FullName);
                total = checked(total + entry.Length);
                if (total > 8L * 1024 * 1024 * 1024) throw new InvalidDataException("Update expands beyond 8 GiB.");
                var target = Path.GetFullPath(Path.Combine(destination, Path.Combine(parts)));
                if (!target.StartsWith(Path.GetFullPath(destination) + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase))
                    throw new InvalidDataException("ZIP entry escapes staging.");
                if (name.EndsWith('/')) Directory.CreateDirectory(target);
                else
                {
                    Directory.CreateDirectory(Path.GetDirectoryName(target)!);
                    using var input = entry.Open();
                    using var output = new FileStream(target, FileMode.CreateNew);
                    var buffer = new byte[81920];
                    int read;
                    while ((read = input.Read(buffer)) != 0)
                    {
                        cancellationToken.ThrowIfCancellationRequested();
                        output.Write(buffer, 0, read);
                    }
                }
            }
        }
        catch { Directory.Delete(destination, true); throw; }
    }

    private static bool UnsafePart(string part)
    {
        if (string.IsNullOrWhiteSpace(part) || part is "." or ".." || part.EndsWith('.') || part.EndsWith(' ')
            || part.Any(c => c < 32 || "<>:\"|?*".Contains(c))) return true;
        var stem = part.Split('.')[0].ToUpperInvariant();
        return stem is "CON" or "PRN" or "AUX" or "NUL" or "CONIN$" or "CONOUT$"
            || (stem.Length == 4 && (stem.StartsWith("COM") || stem.StartsWith("LPT"))
                && "123456789¹²³".Contains(stem[3]));
    }
}
