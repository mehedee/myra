namespace Myra.Core;

public enum SetupStatus
{
    Ok,
    Warning,
    Failed,
}

public sealed record SetupResult(string Id, string Title, SetupStatus Status, string Detail);

/// The first-run checks. Each returns a plain result the setup window can show as a row.
public static class SetupCheck
{
    private static readonly string[] ProfileFiles = ["Myra.json", "LibraryIndex.sqlite", "EntertainmentPersonal.json", "PlayerPreferences.json"];

    /// True when the data folder holds no profile yet. Read before anything opens or writes the profile.
    public static bool IsNewProfile(string dataDirectory) => !ProfileFiles.Any(name => File.Exists(Path.Combine(dataDirectory, name)));

    /// First run is shown only for a new profile without sources.
    public static bool NeedsFirstRun(int sourceCount, bool isNewProfile) => sourceCount == 0 && isNewProfile;

    /// A source must be a web address of a directory listing, as the engine reads it.
    public static SetupResult SourceAddress(string text)
    {
        var trimmed = text.Trim();
        var withScheme = trimmed.Contains("://", StringComparison.Ordinal) ? trimmed : "http://" + trimmed;
        var ok = trimmed.Length > 0 && Uri.TryCreate(withScheme, UriKind.Absolute, out var url)
            && url.Scheme is "http" or "https" && url.Host.Length > 0;
        return new("source-address", "Source address", ok ? SetupStatus.Ok : SetupStatus.Failed,
            ok ? "Address is well formed." : "Enter a web address such as http://nas.local/movies/.");
    }

    /// A missing folder is created on the first download, so only an unusable one is a failure.
    public static SetupResult DownloadFolder(string path)
    {
        SetupResult Result(SetupStatus status, string detail) => new("downloads", "Download folder", status, detail);
        if (File.Exists(path)) return Result(SetupStatus.Failed, "The path exists but is a file, not a folder.");
        if (!Directory.Exists(path)) return Result(SetupStatus.Warning, "Will be created when the first download starts.");
        try
        {
            using var probe = new FileStream(Path.Combine(path, ".myra-write-check-" + Guid.NewGuid().ToString("N")),
                FileMode.CreateNew, FileAccess.Write, FileShare.None, 1, FileOptions.DeleteOnClose);
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            return Result(SetupStatus.Failed, "Myra cannot write to this folder. Choose another in Settings.");
        }
        return Result(SetupStatus.Ok, "Writable.");
    }

    /// Result of asking the engine to read a source listing.
    public static SetupResult Readability(string name, bool readable, string? message) =>
        new("source-" + name, name, readable ? SetupStatus.Ok : SetupStatus.Failed,
            readable ? "Readable and listing videos." : message ?? "The folder could not be read.");
}
