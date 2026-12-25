namespace Myra.Core;

/// The version that playback starts for a title with several releases, and the reason it was chosen.
/// FollowsTitlePreference is true when the choice follows an "Always use" preference of the title.
public sealed record BestVersionChoice(EntertainmentVersion Version, string Reason, bool FollowsTitlePreference);

/// Picks one release from several. Order of precedence: the title's "Always use" quality, then the
/// global preferred quality, then the highest quality in the file names. This is the one version rule.
public static class BestVersionPicker
{
    public const string Highest = "highest";

    /// Resolutions a preference can name, best first. "highest" means no preference.
    public static IReadOnlyList<string> QualityChoices { get; } = [Highest, "2160p", "1080p", "720p", "480p"];

    /// The resolution label of a file-name quality token, or null for tokens that are not one.
    public static string? Resolution(string token) => token.ToLowerInvariant() switch
    {
        "2160p" or "4k" => "2160p",
        "1080p" => "1080p",
        "720p" => "720p",
        "480p" => "480p",
        _ => null,
    };

    /// The highest resolution in the file name, 0 when it names none.
    public static int Height(EntertainmentVersion version) => Height(version.Media.Entry.Name);

    public static int Height(string fileName) =>
        MediaIdentity.Quality(fileName).Split(" · ").Select(t => Resolution(t) is { } label ? TargetHeight(label) ?? 0 : 0).Max();

    /// Releases in the order they are offered: highest resolution first, then the smallest file.
    /// Unknown sizes follow known sizes, unknown resolutions come last, and ties keep their order.
    public static List<EntertainmentVersion> Ranked(IReadOnlyList<EntertainmentVersion> versions) =>
        Ranked(versions, v => v.Media);

    /// The same order for any list that carries a library file.
    public static List<T> Ranked<T>(IReadOnlyList<T> items, Func<T, GlobalSearchResult> media) => items
        .OrderByDescending(item => Height(media(item).Entry.Name))
        .ThenBy(item => media(item).Entry.Size is long size && size > 0 ? size : long.MaxValue)
        .ToList();

    /// titleQuality and preferredQuality are labels such as "1080p"; null or "highest" means the best.
    public static BestVersionChoice? Choose(
        IReadOnlyList<EntertainmentVersion> unranked, string? titleQuality, string? preferredQuality)
    {
        if (unranked.Count == 0) return null;
        var versions = Ranked(unranked);
        if (titleQuality is not null && TargetHeight(titleQuality) is { } forTitle)
        {
            return versions.FirstOrDefault(v => Height(v) == forTitle) is { } exact
                ? new(exact, $"Always use {titleQuality} for this title", true)
                : Fallback(versions, forTitle, titleQuality, "for this title");
        }
        if (preferredQuality is not null && TargetHeight(preferredQuality) is { } preferred)
        {
            return versions.FirstOrDefault(v => Height(v) == preferred) is { } exact
                ? new(exact, $"Matches your preferred {preferredQuality}", false)
                : Fallback(versions, preferred, preferredQuality, "as preferred");
        }
        var first = versions[0];
        var best = Height(first);
        var reason = best == 0 ? "Quality is not tagged in the file names, so the first file is used."
            : versions.Count == 1 ? $"The only release, {best}p."
            : $"Highest quality available, {best}p, of {versions.Count} releases.";
        return new(first, reason, false);
    }

    private static int? TargetHeight(string label) =>
        label.EndsWith('p') && int.TryParse(label[..^1], out var value) ? value : null;

    /// No release at the wanted quality: take the best one below it, else the closest one above it.
    private static BestVersionChoice Fallback(List<EntertainmentVersion> versions, int target, string label, string reason)
    {
        var version = versions.Where(v => Height(v) > 0 && Height(v) < target).MaxBy(Height)
            ?? versions.MinBy(Height)!;
        var height = Height(version);
        return new(version, height == 0
            ? $"No {label} release {reason}. Using the first file, which has no quality tag."
            : $"No {label} release {reason}. Using {height}p, the closest available.", false);
    }
}
