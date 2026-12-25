using Avalonia.Input;
using Myra.App.ViewModels;

namespace Myra.App.Chrome;

/// Section-aware shell commands (macOS Shell/MyraCommands.swift). The More menu, the toolbar buttons and the
/// keyboard shortcuts all post the same command through <see cref="MainViewModel.Post"/>, so they enable
/// and disable together. Playback commands are not here: the player owns its own keys.
public enum MyraCommand
{
    ShowHome,
    ShowSources,
    ShowDownloads,
    ShowTransfers,
    AddSource,
    OpenTorrentLink,
    ImportTorrentFile,
    RefreshLibrary,
    Find,
    PauseAllDownloads,
    ResumeAllDownloads,
    ClearCompletedDownloads,
    /// Toolbar actions on Home. The Home page performs them.
    PickSomething,
    AskMyra,
    ShowSettings,
    ShowCollections,
    ShowAttention,
    ShowInsights,
    NewSmartCollection,
    AcceptConfidentMatches,
    ShowMovies,
    ShowSeries,
    GoBack,
    GoForward,
    /// The window shows the Open Quickly panel.
    OpenQuickly,
}

/// Live state the menus need to decide which items can act right now.
public sealed record MyraCommandContext
{
    public bool IsPlayingMedia { get; init; }
    public bool HasActiveDownloads { get; init; }
    public bool HasPausedDownloads { get; init; }
    public bool HasCompletedDownloads { get; init; }
    public bool HasSources { get; init; } = true;
    /// The Torrents worker sets <see cref="MainViewModel.OpenTorrentLinkHandler"/>; until then the torrent commands are disabled.
    public bool TorrentsAvailable { get; init; }
    public ShellSection CurrentSection { get; init; } = ShellSection.Home;
    public bool HasConfidentMatches { get; init; }
    public bool CanGoBack { get; init; }
    public bool CanGoForward { get; init; }
}

public readonly record struct MyraCommandAvailability(bool IsEnabled, string? Reason = null)
{
    public static MyraCommandAvailability Enabled => new(true);
    public static MyraCommandAvailability Disabled(string reason) => new(false, reason);
}

public static class MyraCommands
{
    public static MyraCommandAvailability Availability(MyraCommand command, MyraCommandContext context) => command switch
    {
        MyraCommand.AddSource => context.CurrentSection == ShellSection.Sources
            ? MyraCommandAvailability.Enabled : MyraCommandAvailability.Disabled("Open Sources to add a source."),
        MyraCommand.Find => context.CurrentSection is ShellSection.Home or ShellSection.Sources or ShellSection.Downloads or ShellSection.Transfers or ShellSection.Personal
            or ShellSection.Collections or ShellSection.Attention or ShellSection.Insights or ShellSection.Movies or ShellSection.Series
            ? MyraCommandAvailability.Enabled : MyraCommandAvailability.Disabled("Find is available on Home, Sources and Downloaded."),
        MyraCommand.RefreshLibrary => context.HasSources
            ? MyraCommandAvailability.Enabled : MyraCommandAvailability.Disabled("Add a source to build your library."),
        MyraCommand.PickSomething when context.CurrentSection is ShellSection.Movies or ShellSection.Series => MyraCommandAvailability.Enabled,
        MyraCommand.PickSomething or MyraCommand.AskMyra => context.CurrentSection is ShellSection.Home or ShellSection.Personal
            ? MyraCommandAvailability.Enabled : MyraCommandAvailability.Disabled("Open Home to use this action."),
        MyraCommand.PauseAllDownloads => context.HasActiveDownloads
            ? MyraCommandAvailability.Enabled : MyraCommandAvailability.Disabled("No downloads are running."),
        MyraCommand.ResumeAllDownloads => context.HasPausedDownloads
            ? MyraCommandAvailability.Enabled : MyraCommandAvailability.Disabled("No downloads are paused."),
        MyraCommand.ClearCompletedDownloads => context.HasCompletedDownloads
            ? MyraCommandAvailability.Enabled : MyraCommandAvailability.Disabled("No completed downloads to clear."),
        MyraCommand.OpenTorrentLink or MyraCommand.ImportTorrentFile => context.TorrentsAvailable
            ? MyraCommandAvailability.Enabled : MyraCommandAvailability.Disabled("Torrent transfers are not available yet."),
        MyraCommand.NewSmartCollection => context.CurrentSection == ShellSection.Collections
            ? MyraCommandAvailability.Enabled : MyraCommandAvailability.Disabled("Open Collections to add one."),
        MyraCommand.AcceptConfidentMatches => context is { CurrentSection: ShellSection.Attention, HasConfidentMatches: true }
            ? MyraCommandAvailability.Enabled : MyraCommandAvailability.Disabled("No confident matches to accept."),
        MyraCommand.GoBack => context is { CanGoBack: true, IsPlayingMedia: false }
            ? MyraCommandAvailability.Enabled : MyraCommandAvailability.Disabled("There is no page to go back to."),
        MyraCommand.GoForward => context is { CanGoForward: true, IsPlayingMedia: false }
            ? MyraCommandAvailability.Enabled : MyraCommandAvailability.Disabled("There is no page to go forward to."),
        MyraCommand.OpenQuickly => context.IsPlayingMedia
            ? MyraCommandAvailability.Disabled("Close the player first.") : MyraCommandAvailability.Enabled,
        _ => MyraCommandAvailability.Enabled,
    };

    /// Windows keyboard shortcuts for the macOS key equivalents (Command becomes Control).
    public static MyraCommand? FromShortcut(Key key, KeyModifiers modifiers)
    {
        if (modifiers == KeyModifiers.Control)
            return key switch
            {
                Key.D1 or Key.NumPad1 => MyraCommand.ShowHome,
                Key.D2 or Key.NumPad2 => MyraCommand.ShowSources,
                Key.D3 or Key.NumPad3 => MyraCommand.ShowDownloads,
                Key.D4 or Key.NumPad4 => MyraCommand.ShowTransfers,
                Key.D5 or Key.NumPad5 => MyraCommand.ShowCollections,
                Key.D6 or Key.NumPad6 => MyraCommand.ShowAttention,
                Key.D7 or Key.NumPad7 => MyraCommand.ShowInsights,
                Key.N => MyraCommand.AddSource,
                Key.L => MyraCommand.OpenTorrentLink,
                Key.O => MyraCommand.ImportTorrentFile,
                Key.R => MyraCommand.RefreshLibrary,
                Key.F => MyraCommand.Find,
                Key.OemComma => MyraCommand.ShowSettings,
                Key.K => MyraCommand.OpenQuickly,
                Key.OemOpenBrackets => MyraCommand.GoBack,
                Key.OemCloseBrackets => MyraCommand.GoForward,
                _ => null,
            };
        if (modifiers == KeyModifiers.Alt && key == Key.Left) return MyraCommand.GoBack;
        if (modifiers == KeyModifiers.Alt && key == Key.Right) return MyraCommand.GoForward;
        if (modifiers == (KeyModifiers.Control | KeyModifiers.Shift) && key == Key.K) return MyraCommand.ClearCompletedDownloads;
        return null;
    }

    public static string Title(MyraCommand command) => command switch
    {
        MyraCommand.ShowHome => "Home",
        MyraCommand.ShowSources => "Sources",
        MyraCommand.ShowDownloads => "Downloaded",
        MyraCommand.ShowTransfers => "Transfers",
        MyraCommand.ShowCollections => "Collections",
        MyraCommand.ShowAttention => "Needs Attention",
        MyraCommand.ShowInsights => "Insights",
        MyraCommand.NewSmartCollection => "New Collection…",
        MyraCommand.AcceptConfidentMatches => "Accept Confident Matches",
        MyraCommand.AddSource => "Add Source…",
        MyraCommand.OpenTorrentLink => "Open Torrent Link…",
        MyraCommand.ImportTorrentFile => "Import .torrent File…",
        MyraCommand.RefreshLibrary => "Refresh Library",
        MyraCommand.Find => "Find",
        MyraCommand.PauseAllDownloads => "Pause All",
        MyraCommand.ResumeAllDownloads => "Resume All",
        MyraCommand.ClearCompletedDownloads => "Clear Completed",
        MyraCommand.PickSomething => "Pick for Me",
        MyraCommand.AskMyra => "Ask Myra…",
        MyraCommand.ShowMovies => "Movies",
        MyraCommand.ShowSeries => "TV Series",
        MyraCommand.GoBack => "Back",
        MyraCommand.GoForward => "Forward",
        MyraCommand.OpenQuickly => "Open Quickly…",
        _ => "Settings…",
    };

}

/// Sidebar badge counts. The sidebar hides a badge whose count is zero (macOS ShellBadges).
public static class ShellBadges
{
    /// Downloads that are waiting or running. Paused and finished batches are not counted.
    public static int Downloads(IEnumerable<Myra.Core.DownloadBatch> batches) =>
        batches.Count(b => b.Status is Myra.Core.TransferStatus.Active or Myra.Core.TransferStatus.Queued or Myra.Core.TransferStatus.Preparing);
}
