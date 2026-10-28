using Avalonia.Threading;
using Myra.App.ViewModels;
using Myra.Core;
using Myra.Core.Torrents;

namespace Myra.App.Torrents;

/// Connects the player to the torrent service through the player's public events (macOS: TorrentController's playback
/// hooks). The player is not changed: resume points, the next episode and the end of a stream all arrive as events.
///
/// * PositionSaved: the service keeps the resume position of a torrent file (RecordProgress).
/// * PlaybackEnded: the service clears that position and, with Autoplay on, starts the next episode.
/// * BackToLibraryRequested: Stop, Back to Library or the last video finishing. The service forgets a stream that is
///   neither kept nor downloading (PlayerClosedAsync).
///
/// The handlers are public so checks can drive them without libVLC.
public sealed class TorrentPlayerAdapter(TorrentService service, Func<TorrentPlayback, Task> play)
{
    private int _advancing;

    /// True for a stream this service owns. The loopback URL is temporary, so such media stays out of Home history.
    public bool IsTorrentStream(GlobalSearchResult media) => service.IsTorrentStream(media.Entry.Url);

    public void Attach(PlayerViewModel player)
    {
        player.PositionSaved += (media, seconds, duration, _) => OnPositionSaved(media, seconds, duration);
        player.PlaybackEnded += media => _ = OnPlaybackEndedAsync(media, player.Autoplay, () => player.Current is null);
        player.BackToLibraryRequested += OnBackToLibrary;
        // Changed fires on a worker thread; the card text is updated on the UI thread.
        service.Changed += (_, _) => Dispatcher.UIThread.Post(() => UpdateBufferingCard(player));
        player.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(PlayerViewModel.IsBuffering)) UpdateBufferingCard(player);
        };
    }

    /// Shows the stream's verified percentage, peers and speed while a torrent stream buffers (macOS buffering card).
    public void UpdateBufferingCard(PlayerViewModel player)
    {
        var (title, detail) = player.Current is { } media && IsTorrentStream(media)
            ? PlayerBufferingPresentation.Card(service.StreamingRow)
            : (PlayerViewModel.DefaultBufferingTitle, PlayerViewModel.DefaultBufferingDetail);
        player.BufferingTitle = title;
        player.BufferingDetail = detail;
    }

    public void OnPositionSaved(GlobalSearchResult media, double seconds, double duration)
    {
        if (IsTorrentStream(media)) service.RecordProgress(media.Entry.Url, seconds, duration);
    }

    /// A stream reached its end. playerIsDetached tells whether the player already went back to the library.
    public async Task OnPlaybackEndedAsync(GlobalSearchResult media, bool autoplay, Func<bool> playerIsDetached)
    {
        var url = media.Entry.Url;
        if (!service.IsTorrentStream(url)) return;
        Interlocked.Increment(ref _advancing);
        TorrentPlayback? next = null;
        try
        {
            next = await service.PlaybackEndedAsync(url, autoplay);
        }
        finally
        {
            Interlocked.Decrement(ref _advancing);
        }
        if (next is not null) await play(next);
        // The player already went back to the library while the service decided: close the stream now.
        else if (playerIsDetached()) await service.PlayerClosedAsync();
    }

    /// Stop or Back to Library. The player also closes right after a file ends; while the next episode is being
    /// chosen, the stream stays.
    public void OnBackToLibrary()
    {
        if (Volatile.Read(ref _advancing) == 0) _ = service.PlayerClosedAsync();
    }
}
