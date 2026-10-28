using System.Globalization;

namespace Myra.Core;

/// One wide Up Next tile (macOS HomeStillCard): a 16:9 still with a progress bar at the bottom and a line
/// such as "S1, E2 · 1h 5m left". Replaces Continue Watching.
public sealed record UpNextTile(EntertainmentTitle Title, EntertainmentVersion Resume)
{
    public string Id => Title.Id;
    public string DisplayName => Title.DisplayName;

    /// Played fraction 0...1. Null when the duration is unknown, so the bar is hidden.
    public double? Progress => Resume.Duration > 0 ? Math.Min(1, Resume.ProgressSeconds / Resume.Duration) : null;

    /// Whole minutes left, rounded down. Null when the duration is unknown.
    public int? MinutesLeft => Resume.Duration > 0 ? Math.Max(0, (int)((Resume.Duration - Resume.ProgressSeconds) / 60)) : null;

    /// "1h 5m left", or null when the duration is unknown.
    public string? TimeLeftText => MinutesLeft is { } minutes ? MyraFormat.Duration(minutes) + " left" : null;

    /// "S1, E2" for an episode, otherwise null.
    public string? EpisodeLabel => Resume.Season is { } season && Resume.Episode is { } episode
        ? string.Create(CultureInfo.InvariantCulture, $"S{season}, E{episode}")
        : null;

    /// The line under the progress bar: episode label and time left, else the year.
    public string Subtitle
    {
        get
        {
            var parts = new List<string>();
            if (EpisodeLabel is { } label) parts.Add(label);
            if (TimeLeftText is { } left) parts.Add(left);
            return parts.Count == 0 ? Title.Year ?? "" : string.Join(" · ", parts);
        }
    }

    public DateTimeOffset? LastPlayed => Resume.LastPlayed;

    /// What to show behind the tile: the poster, else the generated title card.
    public IReadOnlyList<ArtworkCandidate> Artwork => ArtworkResolver.PosterCandidates(Title);
}

/// Up Next: unfinished movies and episodes to resume. Clearing keeps the 3.0.2 behaviour:
/// EntertainmentStore.ClearContinueWatchingAsync (ClearUpNextAsync) after the user confirms.
public static class UpNext
{
    public const string Name = "Up Next";
    public const string Subtitle = "Resume unfinished movies and episodes";
    public const string ClearMenuLabel = "Clear Up Next…";
    /// Tiles shown in the row.
    public const int VisibleLimit = 20;

    /// Titles with an unfinished file that are not marked watched, in the given order (the filtered
    /// catalogue order, as on macOS). Pass the titles that pass the current Home filters.
    public static List<UpNextTile> Tiles(IEnumerable<EntertainmentTitle> titles, IReadOnlySet<string> watched, int limit = VisibleLimit)
    {
        var tiles = new List<UpNextTile>();
        foreach (var title in titles)
        {
            if (tiles.Count >= limit) break;
            if (title.ResumeVersion is { } resume && !watched.Contains(title.Id)) tiles.Add(new UpNextTile(title, resume));
        }
        return tiles;
    }
}
