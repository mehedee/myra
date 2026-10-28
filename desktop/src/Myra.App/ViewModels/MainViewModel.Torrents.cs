using CommunityToolkit.Mvvm.ComponentModel;
using Myra.App.Chrome;
using Myra.App.Torrents;
using Myra.Core;
using Myra.Core.Torrents;

namespace Myra.App.ViewModels;

// Torrent hooks of the shell: the two torrent commands, the toolbar Downloads summary, command-line and dropped
// links, and playing a torrent stream in the existing player.
public sealed partial class MainViewModel
{
    /// Running aria2 batches and torrent transfers. The toolbar ring and the Downloads popover show it.
    [ObservableProperty] private DownloadOverview _downloadOverview = DownloadOverview.Empty;

    private void InitializeTorrents()
    {
        OpenTorrentLinkHandler = () => Transfers.FocusLink();
        ImportTorrentFileHandler = () => _ = Transfers.ImportFileCommand.ExecuteAsync(null);
        RefreshDownloadOverview();
    }

    internal void RefreshDownloadOverview() => DownloadOverview = DownloadOverview.Make(Batches, Transfers.Rows);

    /// A magnet link or .torrent file from the command line or a drop opens the Transfers flow: the one-time consent
    /// when needed, then the Play / Download choice. Fire-and-forget: a failure becomes an error message.
    public async void OpenTorrentTarget(string target)
    {
        try
        {
            await Transfers.OpenLinkAsync(target);
        }
        catch (Exception error)
        {
            ErrorMessage = $"Cannot open \"{target}\": {error.Message}";
        }
    }

    /// Plays a torrent stream (a loopback address) in the embedded player, at the saved position.
    public Task PlayTorrentAsync(TorrentPlayback playback)
    {
        var result = playback.ToSearchResult();
        PlaybackSequence sequence;
        try
        {
            sequence = new PlaybackSequence(result, [], null);
        }
        catch (Exception error)
        {
            ErrorMessage = "Cannot play this torrent file: " + error.Message;
            return Task.CompletedTask;
        }
        OpenPlayer(result, sequence, playback.ResumeSeconds >= 5 ? playback.ResumeSeconds : null);
        return Task.CompletedTask;
    }
}
