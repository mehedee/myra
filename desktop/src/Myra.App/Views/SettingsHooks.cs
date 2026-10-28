using Avalonia.Controls;
using Myra.App.Services;

namespace Myra.App.Views;

/// Extension points that other parts of the app plug into Settings. Set them before the Settings window opens
/// (App.OnFrameworkInitializationCompleted is the place). Each hook builds a control that Settings shows
/// inside its own group. When a hook is null, Settings shows a note instead.
public static class SettingsHooks
{
    /// Builds the AI settings control. Discovery shows it in the "Myra AI" group, or a "not available" note when null.
    public static Func<AppServices, Control>? CreateAiSettings { get; set; }

    /// Hook for the updater worker: General shows this control in the "Updates" group (automatic checks,
    /// current version, Check Now). When null, the group shows the version and a "not available yet" note.
    public static Func<AppServices, Control>? CreateUpdatesSettings { get; set; }

    /// Hook for the torrent worker: the Torrents tab shows this control (enable networking, cache limits,
    /// seeding, sources). When null, the tab shows a "not available yet" note.
    public static Func<AppServices, Control>? CreateTorrentSettings { get; set; }
}
