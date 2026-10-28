using Avalonia.Controls;
using Myra.App.Controls;

namespace Myra.App.Views;

// Torrents: the groups from SettingsHooks.CreateTorrentSettings (Privacy, Streaming, Discovery Sources), or a note when no hook is set.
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
        if (hooked is SettingsRowList groups)
        {
            // The hook returns whole groups: each becomes a group of the page.
            foreach (var group in groups.TakeRows()) page.Children.Add(group);
            return;
        }
        if (hooked is not null)
        {
            page.Children.Add(hooked);
            return;
        }
        var placeholder = new SettingsGroup("Torrents",
            "Torrent networking stays off until you agree to the privacy notice and add a link. Peers and trackers can see your IP address.");
        placeholder.Add(new SettingsRow("Torrent support", "Not available in this build", new StatusPill("Not available")));
        page.Children.Add(placeholder);
    }
}
