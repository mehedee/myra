using Myra.Core;

namespace Myra.App.Chrome;

/// Text and icons for the sidebar footer's indexing status (macOS IndexRefreshState titles and
/// LibraryController.statusDetail). Pure functions, so checks can test every state.
public static class IndexFooterText
{
    public static string Title(IndexRefreshState state, bool hasSources, bool everScanned) =>
        !hasSources && state is not (IndexRefreshState.Running or IndexRefreshState.Paused) ? "No library sources" : state switch
        {
            IndexRefreshState.Running => "Indexing library",
            IndexRefreshState.Paused => "Indexing paused",
            IndexRefreshState.Completed => "Library refreshed",
            IndexRefreshState.Partial => "Refresh completed with issues",
            IndexRefreshState.Failed => "Refresh failed",
            IndexRefreshState.Cancelled => "Indexing cancelled",
            _ => everScanned ? "Library refreshed" : "Library not yet scanned",
        };

    /// Resource key of the icon in App.axaml.
    public static string Icon(IndexRefreshState state, bool hasSources, bool everScanned) =>
        !hasSources && state is not (IndexRefreshState.Running or IndexRefreshState.Paused) ? "IconDrive" : state switch
        {
            IndexRefreshState.Running => "IconRefresh",
            IndexRefreshState.Paused => "IconPause",
            IndexRefreshState.Completed => "IconCheckCircle",
            IndexRefreshState.Partial or IndexRefreshState.Failed => "IconWarning",
            IndexRefreshState.Cancelled => "IconStop",
            _ => everScanned ? "IconCheckCircle" : "IconDrive",
        };

    public static string Detail(IndexRefreshState state, bool hasSources, bool everScanned, GlobalSearchProgress progress, int failedSources) =>
        !hasSources && state is not (IndexRefreshState.Running or IndexRefreshState.Paused) ? "Add a source to build your library." : state switch
        {
            IndexRefreshState.Running or IndexRefreshState.Paused =>
                $"{progress.FoldersVisited:N0} folders · {progress.MatchesFound:N0} videos",
            IndexRefreshState.Cancelled => "Saved results retained. Refresh to continue.",
            IndexRefreshState.Partial => $"{failedSources} source(s) with issues. Saved results retained.",
            IndexRefreshState.Failed => "Saved library retained. Check the source and retry.",
            IndexRefreshState.Completed => "Your saved library is available.",
            _ => everScanned ? "Your saved library is available." : "Refresh to index your sources.",
        };

    public static string Titles(int count) => $"{count:N0} {(count == 1 ? "title" : "titles")}";

    /// "Scanned 5 minutes ago", or the sources done so far while a refresh runs.
    public static string Scanned(DateTimeOffset? date, DateTimeOffset now)
    {
        if (date is not { } value) return "Not yet scanned";
        var age = now - value;
        if (age < TimeSpan.FromMinutes(1)) return "Scanned just now";
        if (age < TimeSpan.FromHours(1)) return $"Scanned {(int)age.TotalMinutes} minute{((int)age.TotalMinutes == 1 ? "" : "s")} ago";
        if (age < TimeSpan.FromDays(1)) return $"Scanned {(int)age.TotalHours} hour{((int)age.TotalHours == 1 ? "" : "s")} ago";
        return $"Scanned {(int)age.TotalDays} day{((int)age.TotalDays == 1 ? "" : "s")} ago";
    }

    public static string Line(IndexRefreshState state, GlobalSearchProgress progress, DateTimeOffset? lastRefresh, DateTimeOffset now) =>
        state is IndexRefreshState.Running or IndexRefreshState.Paused
            ? $"{progress.SourcesCompleted}/{progress.SourcesTotal} sources"
            : Scanned(lastRefresh, now);
}
