using Myra.Core;

namespace Myra.App.ViewModels;

/// Launch arguments and links from later launches. A link only opens or plays; torrents keep their consent step.
public partial class MainViewModel
{
    public async Task OpenLinkAsync(LinkRequest link)
    {
        try
        {
            switch (link.Kind)
            {
                case LinkKind.Play:
                    PlayTarget(link.Target);
                    break;
                case LinkKind.Torrent:
                    OpenTorrentTarget(link.Target);
                    break;
                case LinkKind.Title:
                    await OpenTitleAsync(link.Target);
                    break;
                case LinkKind.Ignored:
                    ErrorMessage = "Myra cannot open this link.";
                    break;
            }
        }
        catch (Exception error)
        {
            ErrorMessage = "Myra could not open this link: " + error.Message;
        }
    }

    private async Task OpenTitleAsync(string token)
    {
        EntertainmentTitle? Find() => Entertainment.Catalogue.FirstOrDefault(t => LinkRequest.TitleToken(t.Id) == token);
        var title = Find();
        if (title is null)
        {
            // A cold start: the catalogue may still be loading.
            await Entertainment.ReloadAsync();
            title = Find();
        }
        if (title is null) ErrorMessage = "That title is no longer in your library.";
        else await StartTitleAsync(title);
    }
}
