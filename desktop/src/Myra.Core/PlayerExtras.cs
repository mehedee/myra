using System.Globalization;

namespace Myra.Core;

/// An embedded chapter. Timing is in seconds and is null when libVLC does not report it.
public sealed record PlayerChapter(int Id, string Name, double? StartSeconds = null, double? DurationSeconds = null);

/// Skip Intro from chapter names (macOS PlayerIntroSkip). Offered only near the start of a video, and only
/// while the playhead is inside a chapter whose name says it is an intro or opening.
public static class PlayerIntroSkip
{
    public const double WindowSeconds = 150;

    public static bool IsIntroName(string name) =>
        name.Contains("intro", StringComparison.OrdinalIgnoreCase) || name.Contains("opening", StringComparison.OrdinalIgnoreCase);

    /// The range from the intro chapter's start to its end, or null. A chapter without a duration ends
    /// where the next chapter starts.
    public static PlayerSkipRange? Range(IReadOnlyList<PlayerChapter> chapters, double elapsed, double duration)
    {
        if (!double.IsFinite(elapsed) || elapsed < 0 || elapsed >= WindowSeconds || !double.IsFinite(duration) || duration <= 0) return null;
        foreach (var chapter in chapters.Where(c => IsIntroName(c.Name)))
        {
            if (chapter.StartSeconds is not { } start || !double.IsFinite(start) || start < 0) continue;
            double end;
            if (chapter.DurationSeconds is { } length && double.IsFinite(length) && length > 0) end = start + length;
            else
            {
                var next = chapters.Select(c => c.StartSeconds).Where(s => s is { } v && double.IsFinite(v) && v > start).Min();
                if (next is null) continue;
                end = next.Value;
            }
            if (end <= start || end > duration) continue;
            if (elapsed >= start && elapsed < Math.Min(end, WindowSeconds)) return new PlayerSkipRange(start, end);
        }
        return null;
    }
}

public static class PlayerChapters
{
    /// Within this many seconds of a chapter's start, Previous goes to the chapter before it.
    public const double RestartSeconds = 3;

    /// Chapter starts as fractions of the runtime, for the seek bar. A film with a great many short
    /// chapters keeps a plain bar.
    public static IReadOnlyList<double> Breaks(IReadOnlyList<PlayerChapter> chapters, double duration)
    {
        if (!(duration > 0) || !double.IsFinite(duration) || chapters.Count is < 2 or > 60) return [];
        return chapters.Where(c => c.StartSeconds is not null).Select(c => c.StartSeconds!.Value / duration)
            .Where(f => f > 0.002 && f < 0.998).ToList();
    }

    /// The chapter to jump to for Previous (-1) or Next (+1) from a position, or null when there is none.
    public static PlayerChapter? Step(IReadOnlyList<PlayerChapter> chapters, double elapsed, int direction)
    {
        var timed = chapters.Where(c => c.StartSeconds is { } s && double.IsFinite(s)).OrderBy(c => c.StartSeconds).ToList();
        if (direction > 0) return timed.FirstOrDefault(c => c.StartSeconds > elapsed + 0.5);
        var current = timed.FindLastIndex(c => c.StartSeconds <= elapsed + 0.5);
        if (current < 0) return null;
        return elapsed - timed[current].StartSeconds!.Value > RestartSeconds || current == 0 ? timed[current] : timed[current - 1];
    }
}

/// Subtitle timing in whole milliseconds. Positive values show subtitles later.
public static class PlayerSubtitleSync
{
    public const int StepMilliseconds = 100;
    public const int LimitMilliseconds = 30_000;

    public static int Clamped(int milliseconds) => Math.Clamp(milliseconds, -LimitMilliseconds, LimitMilliseconds);

    public static int Adjusted(int milliseconds, int step) => Clamped(milliseconds + step);

    public static long Microseconds(int milliseconds) => milliseconds * 1_000L;

    public static string Label(int milliseconds) =>
        (milliseconds > 0 ? "+" : milliseconds < 0 ? "−" : "") + Math.Abs(milliseconds).ToString(CultureInfo.InvariantCulture) + " ms";

    /// One key per title. Episodes of a series and the versions of a movie share their offset.
    public static string TitleKey(string filename) => (MediaIdentity.Parse(filename) with { Season = null, Episode = null }).CacheKey;

    /// Zero is not stored, so the dictionary stays small.
    public static void Remember(int milliseconds, string key, PlayerPersonalState state)
    {
        var values = state.SubtitleSync is { } stored ? new Dictionary<string, int>(stored) : [];
        if (milliseconds == 0) values.Remove(key);
        else values[key] = milliseconds;
        state.SubtitleSync = values.Count == 0 ? null : values;
    }

    public static int Stored(string key, PlayerPersonalState state) => Clamped(state.SubtitleSync?.GetValueOrDefault(key) ?? 0);
}

public static class PlayerFinishTime
{
    /// "ends at 22:41": the clock time the video finishes from here at this speed. Empty while unknown.
    public static string Label(double elapsed, double duration, double speed, DateTime now, CultureInfo? culture = null)
    {
        if (!(duration > 0) || !double.IsFinite(duration) || !double.IsFinite(elapsed)) return "";
        var left = Math.Max(0, duration - elapsed) / Math.Max(speed, 0.1);
        if (left > TimeSpan.FromDays(2).TotalSeconds) return "";
        return "ends at " + now.AddSeconds(left).ToString("t", culture ?? CultureInfo.CurrentCulture);
    }
}

public readonly record struct ScreenBox(int X, int Y, int Width, int Height);

public static class PictureInPictureRules
{
    /// Keeps the whole window on the screen's working area. A window larger than the area is pinned to its top left.
    public static (int X, int Y) Clamp(ScreenBox window, ScreenBox area) => (
        Math.Max(area.X, Math.Min(window.X, area.X + area.Width - window.Width)),
        Math.Max(area.Y, Math.Min(window.Y, area.Y + area.Height - window.Height)));

    /// What to tell the viewer when the desktop may ignore "always on top", or null.
    public static string? TopmostNotice(bool linux, string? waylandDisplay, string? sessionType, bool windowManagerSupportsAbove)
    {
        if (!linux) return null;
        if (!string.IsNullOrEmpty(waylandDisplay) || string.Equals(sessionType, "wayland", StringComparison.OrdinalIgnoreCase))
            return "Wayland may not keep this window on top. Use your window manager to pin it.";
        return windowManagerSupportsAbove ? null : "This window manager cannot keep the window on top. Use its own pin option.";
    }
}

/// One video TMDB lists for a title. Only YouTube trailers and teasers are offered.
public sealed record TrailerCandidate(string? Key, string? Site, string? Type, bool? Official = null)
{
    /// The best trailer: an official Trailer, then any Trailer, then a Teaser. Returns its key.
    public static string? BestKey(IEnumerable<TrailerCandidate> videos)
    {
        var usable = videos.Where(v => v.Site == "YouTube" && TrailerLink.IsValidKey(v.Key)).ToList();
        return (usable.FirstOrDefault(v => v.Type == "Trailer" && v.Official == true)
            ?? usable.FirstOrDefault(v => v.Type == "Trailer")
            ?? usable.FirstOrDefault(v => v.Type == "Teaser"))?.Key;
    }
}

/// Links Myra may hand to the browser for a trailer: the known trailer hosts over https only.
public static class TrailerLinks
{
    private static readonly string[] Hosts = ["youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be"];

    public static bool IsAllowed(string? url) =>
        Uri.TryCreate(url, UriKind.Absolute, out var uri) && uri.Scheme == Uri.UriSchemeHttps && uri.IsDefaultPort
        && uri.UserInfo.Length == 0 && Hosts.Contains(uri.Host, StringComparer.OrdinalIgnoreCase);

    public static string SearchUrl(string title, string? year) =>
        "https://www.youtube.com/results?search_query=" + Uri.EscapeDataString(string.Join(' ', new[] { title, year, "trailer" }.Where(p => !string.IsNullOrEmpty(p))));
}
