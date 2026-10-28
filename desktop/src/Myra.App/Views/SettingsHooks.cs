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

    /// The rows of General's "Updates" group (current version and Check Now, automatic checks, last check, state, release
    /// notes, download progress, Install and Relaunch). Return a <see cref="SettingsRowList"/> for several rows; any other
    /// control is one row. When null, the group shows the version and a "not available yet" note.
    public static Func<AppServices, Control>? CreateUpdatesSettings { get; set; } = Myra.App.Updates.UpdatesSettingsView.Create;

    /// The Torrents tab. Return a <see cref="SettingsRowList"/> of the groups of the tab (Privacy, Streaming, Discovery
    /// Sources): each becomes a group of the page. Any other control is added to the page as it is. When null, the tab shows a "not available yet" note.
    public static Func<AppServices, Control>? CreateTorrentSettings { get; set; } = Myra.App.Torrents.TorrentSettingsView.Create;
}

/// A control that stands for several rows of one settings group. Settings moves each row into the group.
public sealed class SettingsRowList : StackPanel
{
    public SettingsRowList Add(Control row)
    {
        Children.Add(row);
        return this;
    }

    /// Removes the rows from this list so a group can adopt them.
    public IReadOnlyList<Control> TakeRows()
    {
        var rows = Children.ToList();
        Children.Clear();
        return rows;
    }
}
