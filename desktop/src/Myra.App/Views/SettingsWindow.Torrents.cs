using Avalonia.Controls;
using Myra.App.Controls;

namespace Myra.App.Views;

// Torrents: a placeholder until the torrent worker supplies SettingsHooks.CreateTorrentSettings.
public partial class SettingsWindow
{
    private void BuildTorrents()
    {
        var page = Page(SettingsTab.Torrents);
        Control? hooked = null;
        if (_services is not null)
        {
            try
            {
                hooked = SettingsHooks.CreateTorrentSettings?.Invoke(_services);
            }
            catch (Exception ex) when (ex is InvalidOperationException or ArgumentException)
            {
                hooked = SettingsInlineMessage.Create("Torrent settings could not be shown: " + ex.Message, warning: true);
            }
        }
        var group = new SettingsGroup("Torrents", hooked is null
            ? "When torrent support arrives, networking will stay off until you turn it on. Peers and trackers can see your IP address."
            : null);
        if (hooked is not null) group.Add(hooked);
        else group.Add(new SettingsRow("Torrent support", "Not available in this build yet", new StatusPill("Not available")));
        page.Children.Add(group);
    }
}
