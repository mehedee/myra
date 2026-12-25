namespace Myra.Core;

/// Words for the tray menu (the macOS menu bar item).
public static class TrayText
{
    public static string Playing(string? fileName, bool paused) =>
        string.IsNullOrWhiteSpace(fileName) ? "Nothing playing"
        : $"{(paused ? "Paused" : "Playing")} · {Path.GetFileNameWithoutExtension(fileName)}";

    public static string Indexing(IndexRefreshState state, int videosFound) => state switch
    {
        IndexRefreshState.Running => $"Indexing · {videosFound:N0} videos found",
        IndexRefreshState.Paused => "Indexing paused",
        _ => "Library up to date",
    };

    /// speed is the formatted rate, for example "3.2 MB", or null when nothing is moving.
    public static string Downloads(int active, string? speed)
    {
        if (active <= 0) return "No active downloads";
        var text = active == 1 ? "1 download" : $"{active:N0} downloads";
        return speed is null ? text : $"{text} · {speed}/s";
    }

    public static string IndexingAction(IndexRefreshState state) => state == IndexRefreshState.Paused ? "Resume Indexing" : "Pause Indexing";

    public static bool CanToggleIndexing(IndexRefreshState state) => state is IndexRefreshState.Running or IndexRefreshState.Paused;
}
