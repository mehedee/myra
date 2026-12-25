using Avalonia.Controls;
using Avalonia.Input;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;

/// Embedded playback through libVLC. Needs MYRA_LIBVLC_DIR and a source at the listing root.
internal static class PlaybackChecks
{
    public static async Task RunAsync(MainWindow window, MainViewModel vm, AppServices services, string root,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        // These checks drive the player model with dummy video output. Native window behavior
        // is checked separately; the real view would confirm fullscreen synchronously here.
        PlayerViewModel? player = null;
        var closed = 0;
        vm.ShowPlayer = p =>
        {
            if (player != p) p.BackToLibraryRequested += () => closed++;
            player = p;
            p.VideoSurfaceReady();
        };
        vm.SearchText = "";
        await vm.NavigateAsync(new Uri(new Uri(root), "TV%20Series/Some%20Show/Season%201/"));
        await vm.Play(vm.Entries[0].Entry);
        window.FindControl<PlayerView>("Player")!.DataContext = null;
        player?.VideoSurfaceReady();
        check(player is not null, "player opened " + vm.ErrorMessage);
        if (player is null) throw new InvalidOperationException("player did not open");
        await pump(() => player!.State == PlayerState.Playing && player.Duration > 0, 10000);
        check(player!.State == PlayerState.Playing && player.Duration is > 2 and < 4, $"episode 1 plays ({player.State}, {player.Duration:0.0}s) {player.ErrorMessage}");
        check(!player.HasPrevious && player.HasNext, "first episode has only a next neighbour");
        // The test plays the window's part: it confirms fullscreen changes the player asks for.
        var requests = new List<bool>();
        player.FullscreenChangeRequested += requests.Add;
        player.ToggleFullscreenCommand.Execute(null);
        player.ExitFullscreenCommand.Execute(null);
        check(requests.SequenceEqual([true]), "an exit during the enter transition is queued, not sent: " + string.Join(", ", requests));
        player.NotifyFullscreenChanged(true);
        check(requests.SequenceEqual([true, false]), "the queued exit runs once the window has entered fullscreen");
        player.NotifyFullscreenChanged(false);
        check(!player.IsFullscreen, "fullscreen ended");
        player.ToggleFullscreenCommand.Execute(null);
        player.NotifyFullscreenChanged(true);
        check(player.IsFullscreen, "fullscreen entered");
        await pump(() => player.Title.Contains("S01E02") && player.State == PlayerState.Playing, 10000);
        check(player.Title.Contains("S01E02") && player.State == PlayerState.Playing, "auto-next moved to episode 2: " + player.Title);
        check(player.IsFullscreen, "automatic episode change keeps fullscreen");
        player.NotifyFullscreenChanged(false);
        requests.Clear();
        player.NextCommand.Execute(null);
        await pump(() => player.Title.Contains("S01E03") && player.State == PlayerState.Playing, 5000);
        player.NextCommand.Execute(null);
        await pump(() => player.Title.Contains("S01E10") && player.State == PlayerState.Playing, 5000);
        check(player.Title.Contains("S01E10") && !player.HasNext, "natural order: E03 then E10, which is last");
        player.PreviousCommand.Execute(null);
        await pump(() => player.Title.Contains("S01E03"), 5000);
        check(player.Title.Contains("S01E03"), "previous goes back to E03");
        player.Repeat = true;
        await pump(() => false, 4500);
        check(player.Title.Contains("S01E03") && player.State == PlayerState.Playing, "repeat keeps the same episode");
        player.Repeat = false;
        player.NextCommand.Execute(null);
        await pump(() => player.Title.Contains("S01E10") && player.State == PlayerState.Playing, 5000);
        await pump(() => closed > 0, 8000);
        check(closed == 1, "last episode finishes and returns to the library");
        // The finished episode raises the thumb question. Dismiss it, so later checks start without a card.
        check(vm.PostPlay is not null, "the last episode finishing in the player asks for a thumb");
        vm.PostPlay?.DismissCommand.Execute(null);

        // English audio and subtitles are chosen over French defaults.
        await vm.NavigateAsync(new Uri(new Uri(root), "Tracks/"));
        await vm.Play(vm.Entries.First(e => e.Name == "TrackDefaults.mkv").Entry);
        await pump(() => player.State == PlayerState.Playing && player.AudioTracks.Count >= 2 && player.SubtitleTracks.Count >= 2, 10000);
        await pump(() => false, 800);
        check(player.SelectedAudio?.Name.Contains("English", StringComparison.OrdinalIgnoreCase) == true,
            $"English audio selected: {player.SelectedAudio?.Name} of [{string.Join(", ", player.AudioTracks)}]");
        check(player.SelectedSubtitle?.Name.Contains("English", StringComparison.OrdinalIgnoreCase) == true,
            $"English subtitles selected: {player.SelectedSubtitle?.Name} of [{string.Join(", ", player.SubtitleTracks)}]");
        var french = player.AudioTracks.First(t => t.Name.Contains("French", StringComparison.OrdinalIgnoreCase));
        player.SelectedAudio = french;
        await pump(() => false, 1200);
        check(player.MediaPlayer.AudioTrack == french.Id, "manual audio choice is kept");

        // Resume position.
        await vm.Play(vm.Entries.First(e => e.Name.StartsWith("Long Clip")).Entry);
        await pump(() => player.State == PlayerState.Playing && player.Duration > 15, 10000);
        player.SeekTo(9);
        await pump(() => false, 6000);
        await vm.Play(vm.Entries.First(e => e.Name == "TrackDefaults.mkv").Entry);
        await pump(() => player.Title == "TrackDefaults" && player.State == PlayerState.Playing, 10000);
        await vm.Play(vm.Entries.First(e => e.Name.StartsWith("Long Clip")).Entry);
        await pump(() => player.Title.StartsWith("Long Clip") && player.State == PlayerState.Playing && player.IsSeekable, 10000);
        check(player.ResumePosition is >= 9, $"resume prompt offers the saved position ({player.ResumePosition:0.0}s)");
        player.ResumeSavedPositionCommand.Execute(null);
        await pump(() => player.Position >= 9, 5000);
        check(player.Position >= 9 && player.ResumePosition is null, $"Resume jumps to the saved position ({player.Position:0.0}s)");
        // Start over on a title page: from the beginning, without asking again about the position just refused.
        var clip = vm.Entries.First(e => e.Name.StartsWith("Long Clip")).Entry;
        await vm.Play(vm.Entries.First(e => e.Name == "TrackDefaults.mkv").Entry);
        await pump(() => player.Title == "TrackDefaults" && player.State == PlayerState.Playing, 10000);
        var watched = new EntertainmentVersion(new GlobalSearchResult(services.Store.Categories[0].Id, "Local Media", new Uri(new Uri(root), "Tracks/"), clip, clip.Name, null),
            DateTimeOffset.Now) { ProgressSeconds = 9, Duration = 60 };
        await vm.StartTitleAsync(new EntertainmentTitle("movie|long clip", "Long Clip", null, EntertainmentKind.Movie, [watched]), resume: false);
        await pump(() => player.Title.StartsWith("Long Clip") && player.State == PlayerState.Playing && player.IsSeekable, 10000);
        await pump(() => false, 500);
        check(services.Index.PlaybackPosition(clip.Url) is >= 5 && player.ResumePosition is null && player.Position < 6,
            $"Start over begins at the start and does not offer Resume ({player.Position:0.0}s)");
        // The in-window player stays open while it plays, which hides the pages the later checks use.
        check(vm.IsPlayerVisible && !vm.ShowBrowserArea, "the in-window player covers the library while it plays");
        player.BackToLibraryCommand.Execute(null);
        check(!vm.IsPlayerVisible && vm.ShowBrowserArea, "Back to Library shows the library again");
        // Command-line playback ("Myra.exe <url>") builds its queue from the URL's folder.
        // Command-line playback uses its own player window.
        vm.ShowPlayerWindow = p =>
        {
            player = p;
            p.VideoSurfaceReady();
            p.FullscreenChangeRequested += requests.Add;
        };
        vm.PlayTarget(new Uri(new Uri(root), "TV%20Series/Some%20Show/Season%201/Some.Show.S01E02.720p.mkv").AbsoluteUri);
        await pump(() => player.Title.Contains("S01E02") && player.State == PlayerState.Playing, 10000);
        check(player.Title.Contains("S01E02") && player.HasPrevious && player.HasNext, "command-line URL plays with its folder as the queue");
        // A three-second episode cannot exercise a sixty-second seek. Use the long fixture.
        var longEntry = vm.Entries.First(e => e.Name.StartsWith("Long Clip")).Entry;
        var longMedia = new GlobalSearchResult(services.Store.Categories[0].Id, "Local Media",
            new Uri(new Uri(root), "Tracks/"), longEntry, longEntry.Name, null);
        player.Load(longMedia, new PlaybackSequence(longMedia, [longEntry], null), resume: false);
        await pump(() => player.State == PlayerState.Playing && player.Duration > 45 && player.IsSeekable, 10000);
        player.ChangeVolume(30);
        check(player.Volume == 100 && player.MediaPlayer.Volume <= 100, "volume is capped at 100");
        check(player.HandleShortcut(Key.Down, KeyModifiers.None) && player.Volume == 95, "Down lowers the volume by 5");
        var before = player.Position;
        check(player.HandleShortcut(Key.Right, KeyModifiers.Shift) && player.Position > before + 40, "Shift+Right seeks far forward (60 seconds, within the clip)");
        check(player.HandleShortcut(Key.Left, KeyModifiers.Alt), "Alt+Left seeks 3 seconds");
        check(player.HandleShortcut(Key.Space, KeyModifiers.None), "Space is handled");
        await pump(() => player.State == PlayerState.Paused, 3000);
        check(player.State == PlayerState.Paused, "Space pauses and Pause stays in playback");
        player.HandleShortcut(Key.Space, KeyModifiers.None);
        var requested = 0;
        player.OnlineSubtitlesRequested += _ => requested++;
        player.FindOnlineSubtitles();
        check(requested == 1, "Find Online Subtitles raises OnlineSubtitlesRequested");
        // Back to Library from fullscreen first leaves fullscreen, then returns to the library.
        var returned = 0;
        player.BackToLibraryRequested += () => returned++;
        player.ToggleFullscreenCommand.Execute(null);
        player.NotifyFullscreenChanged(true);
        player.BackToLibraryCommand.Execute(null);
        check(returned == 0 && requests.Count > 0 && requests.Last() == false, "Back to Library asks to leave fullscreen first");
        player.NotifyFullscreenChanged(false);
        check(returned == 1 && player.Current is null && !player.IsClosed, "Back to Library returns after fullscreen ends and keeps the player reusable");
        player.Close();
        check(player.IsClosed, "player closed");
    }
}
