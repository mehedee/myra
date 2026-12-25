using System.Diagnostics;
using System.Runtime.InteropServices;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Headless;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Styling;
using Avalonia.Threading;
using Avalonia.VisualTree;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;

/// The player's options panel, chapters, finish time, hiding controls, Picture in Picture and trailers.
/// MYRA_PLAYER_ONLY=1 runs only these. Playback needs MYRA_LIBVLC_DIR and ffmpeg (for the chapter fixture).
internal static class PlayerFeatureChecks
{
    [DllImport("libc")]
    private static extern int setenv(string name, string value, int overwrite);

    private static T? Find<T>(Visual root, string name) where T : Control =>
        root.GetVisualDescendants().OfType<T>().FirstOrDefault(c => c.Name == name);

    private static void Click(Button button) => button.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));

    /// A 60-second clip with the chapters Intro (5-20 s), Act One (20-40 s) and Credits (40-60 s).
    private static string? MakeChapterClip(string folder, string name)
    {
        var metadata = Path.Combine(folder, "chapters.txt");
        var text = ";FFMETADATA1\n";
        foreach (var (title, start, end) in new[] { ("Cold Open", 0, 5), ("Intro", 5, 20), ("Act One", 20, 40), ("Credits", 40, 60) })
            text += $"[CHAPTER]\nTIMEBASE=1/1\nSTART={start}\nEND={end}\ntitle={title}\n";
        File.WriteAllText(metadata, text);
        var path = Path.Combine(folder, name);
        var start64 = new ProcessStartInfo("ffmpeg") { RedirectStandardError = true };
        foreach (var argument in new[] { "-loglevel", "error", "-y", "-f", "lavfi", "-i", "testsrc=size=320x180:rate=12", "-i", metadata,
                     "-map_metadata", "1", "-map_chapters", "1", "-t", "60",
                     "-pix_fmt", "yuv420p", path })
            start64.ArgumentList.Add(argument);
        // The test kit's libraries must not reach the system's ffmpeg.
        start64.Environment.Remove("LD_LIBRARY_PATH");
        using var process = Process.Start(start64)!;
        process.WaitForExit(60_000);
        return process.ExitCode == 0 && File.Exists(path) ? path : null;
    }

    public static async Task RunAsync(MainWindow window, MainViewModel vm, AppServices services, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        await TrailersAsync(vm, services, output, check, pump);
        if (string.IsNullOrEmpty(Environment.GetEnvironmentVariable("MYRA_LIBVLC_DIR")))
        {
            Console.WriteLine("SKIP player feature playback: MYRA_LIBVLC_DIR is not set");
            return;
        }
        // libVLC draws with OpenGL into its own window. On WSL, unloading the GPU driver at Stop crashes the process,
        // so the check asks Mesa for software drawing. Native code does not see Environment.SetEnvironmentVariable.
        if (OperatingSystem.IsLinux()) setenv("LIBGL_ALWAYS_SOFTWARE", "1", 0);
        var folder = Directory.CreateTempSubdirectory("myra-player-check-").FullName;
        try
        {
            await PlayerAsync(window, vm, services, output, folder, check, pump);
        }
        finally
        {
            Directory.Delete(folder, true);
        }
    }

    private static async Task PlayerAsync(MainWindow window, MainViewModel vm, AppServices services, string output, string folder,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var first = MakeChapterClip(folder, "Chapter.Show.S01E01.mkv");
        check(first is not null, "chapter fixture was made with ffmpeg");
        if (first is null) return;
        var second = Path.Combine(folder, "Chapter.Show.S01E02.mkv");
        File.Copy(first, second);
        var state = services.PlayerState;
        var (volume, speed, skipping) = (state.Volume, state.Speed, state.AutomaticSkipping);
        state.Speed = 1;
        state.AutomaticSkipping = false;

        var root = new Uri(folder + Path.DirectorySeparatorChar);
        GlobalSearchResult Media(string path) => new(Guid.NewGuid(), "Fixture", root,
            new DirectoryEntry(Path.GetFileName(path), new Uri(path), EntryKind.File), Path.GetFileName(path), null);
        var media = Media(first);
        vm.ShowPlayer = null;
        var view = window.FindControl<PlayerView>("Player")!;
        window.Width = 1200;
        window.Height = 760;
        await vm.StartChosenAsync(media);
        var player = vm.Player!;
        await pump(() => player.State == PlayerState.Playing && player.Chapters.Count > 0 && player.IsSeekable && player.Duration > 0, 15000);
        check(player.State == PlayerState.Playing, $"the fixture plays ({player.State}) {player.ErrorMessage} {vm.ErrorMessage}");
        if (player.State != PlayerState.Playing) return;
        if (!player.HasNext)
        {
            // The queue comes from the folder; the check builds it when the fixture was opened as a single file.
            player.Load(media, new PlaybackSequence(media, [Media(second).Entry], null), resume: false);
            await pump(() => player.State == PlayerState.Playing && player.Chapters.Count > 0 && player.IsSeekable, 15000);
        }
        var overlay = view.FindControl<Grid>("OverlayRoot")!;
        var chrome = view.FindControl<Grid>("Chrome")!;
        var panel = view.FindControl<PlayerPanel>("Panel")!;

        // ---------- Chapters and Skip Intro ----------
        check(player.Chapters.Select(c => c.Name).SequenceEqual(["Cold Open", "Intro", "Act One", "Credits"])
              && player.Chapters[1] is { StartSeconds: > 4.9 and < 5.1, DurationSeconds: > 14 },
            "chapters carry names and times: " + string.Join(", ", player.Chapters.Select(c => $"{c.Name}@{c.StartSeconds}")));
        check(player.ChapterBreaks.Count == 3, "the seek bar is cut at three chapter starts");
        player.SeekTo(8);
        await pump(() => player.ActiveSkip is not null, 3000);
        check(player.ActiveSkip is { Label: "Skip Intro", End: > 19 and < 21 }, "an intro chapter offers Skip Intro");
        player.SkipCommand.Execute(null);
        await pump(() => player.Position >= 19.5 && player.ActiveSkip is null, 4000);
        check(player.Position >= 19.5 && player.ActiveSkip is null, $"Skip Intro jumps to the chapter's end ({player.Position:0.0})");
        player.NextChapterCommand.Execute(null);
        await pump(() => player.Position >= 39.5, 4000);
        check(player.Position is >= 39.5 and < 45, $"next chapter ({player.Position:0.0})");
        player.PreviousChapterCommand.Execute(null);
        await pump(() => player.Position < 39, 4000);
        check(player.Position is >= 19.5 and < 30, $"previous chapter ({player.Position:0.0})");
        // Manual markers keep working and come before the chapter.
        PlayerMarkers.Set(state, media, new PlayerSkipMarkers(new PlayerSkipRange(6, 30)), series: true, player.Duration);
        player.SeekTo(8);
        await pump(() => player.ActiveSkip?.End == 30, 3000);
        check(player.ActiveSkip is { Label: "Skip Intro", End: 30 }, "a manual intro marker overrides the chapter");
        state.AutomaticSkipping = true;
        await pump(() => player.Position >= 29.5, 4000);
        check(player.Position >= 29.5, "automatic skipping jumps over the marked intro");
        state.AutomaticSkipping = false;
        PlayerMarkers.Clear(state, media, series: true);

        // ---------- Finish time and subtitle timing ----------
        player.SeekTo(1);
        await pump(() => player.FinishText.StartsWith("ends at "), 3000);
        check(player.FinishText.StartsWith("ends at "), "the finish time shows: " + player.FinishText);
        var expected = PlayerFinishTime.Label(player.Position, player.Duration, 4, DateTime.Now);
        player.SetSpeed(4);
        check(player.FinishText == expected || player.FinishText == PlayerFinishTime.Label(player.Position, player.Duration, 4, DateTime.Now.AddSeconds(1)),
            $"the finish time follows the speed ({player.FinishText})");
        player.SetSpeed(1);
        player.ShiftSubtitleDelay(0.1);
        player.ShiftSubtitleDelay(0.1);
        check(player.SubtitleDelay == 0.2 && player.MediaPlayer.SpuDelay == 200_000, $"subtitle timing moves in 100 ms steps ({player.MediaPlayer.SpuDelay})");
        check(PlayerPersonalState.Load().SubtitleSync?.ContainsValue(200) == true, "subtitle timing is saved for the title");

        // ---------- Previous and Next episode ----------
        check(player.IsPlayingEpisode && player.HasNext && !player.HasPrevious && player.ShowNavigation && player.NextLabel.StartsWith("Next episode"),
            "an episode offers Previous and Next episode");
        player.NextCommand.Execute(null);
        await pump(() => player.Title.Contains("S01E02") && player.State == PlayerState.Playing && player.IsSeekable, 15000);
        check(player.Title.Contains("S01E02") && player.HasPrevious, "Next episode plays episode 2");
        check(player.SubtitleDelay == 0.2, "the next episode keeps the title's subtitle timing");
        player.ResetSubtitleDelay();
        check(PlayerPersonalState.Load().SubtitleSync is null, "Reset forgets the timing");
        player.PreviousCommand.Execute(null);
        await pump(() => player.Title.Contains("S01E01") && player.State == PlayerState.Playing && player.Chapters.Count > 0 && player.IsSeekable, 15000);

        // ---------- The panel ----------
        var size = view.FindControl<LibVLCSharp.Avalonia.VideoView>("Video")!.Bounds.Size;
        var overlayWindow = TopLevel.GetTopLevel(overlay) as Window;
        check(overlayWindow is not null && overlayWindow != window, "the controls are drawn in the window over the video");
        void Shot(string name)
        {
            Dispatcher.UIThread.RunJobs();
            AvaloniaHeadlessPlatform.ForceRenderTimerTick(2);
            overlayWindow?.CaptureRenderedFrame()?.Save(Path.Combine(output, name));
            Console.WriteLine("saved " + name);
        }
        var expectations = new (PlayerTab Tab, string Control)[]
        {
            (PlayerTab.Subtitles, "SubtitleEarlier"), (PlayerTab.Audio, "AudioLater"), (PlayerTab.Picture, "Aspect16:9"),
            (PlayerTab.Chapters, "NextChapter"), (PlayerTab.Markers, "SaveMarkers"), (PlayerTab.Playback, "RepeatToggle"),
        };
        foreach (var (tab, control) in expectations)
        {
            player.ShowTabCommand.Execute(tab);
            await pump(() => false, 200);
            check(panel.IsVisible && Find<Control>(panel, control) is not null, $"the {tab} tab shows {control}");
            Shot($"p1-panel-{tab}.png".ToLowerInvariant());
        }
        check(view.FindControl<LibVLCSharp.Avalonia.VideoView>("Video")!.Bounds.Size == size, "the panel floats: the picture keeps its size");
        check(panel.Bounds.Width == 360 && panel.Bounds.Height > 250, $"the panel has room ({panel.Bounds.Size})");
        player.ShowTabCommand.Execute(PlayerTab.Picture);
        await pump(() => false, 200);
        Find<Control>(panel, "Crop4:3")!.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => false, 200);
        check(player.Crop == "4:3" && Find<Avalonia.Controls.Primitives.ToggleButton>(panel, "Crop4:3")!.IsChecked == true, "a Crop choice applies and stays selected");
        await pump(() => false, 100);
        player.ShowTabCommand.Execute(PlayerTab.Markers);
        await pump(() => false, 200);
        Find<CheckBox>(panel, "MarkersIntro")!.IsChecked = true;
        Find<NumericUpDown>(panel, "MarkersIntroStart")!.Value = 2;
        Find<NumericUpDown>(panel, "MarkersIntroEnd")!.Value = 12;
        Find<CheckBox>(panel, "MarkersSeries")!.IsChecked = false;
        Click(Find<Button>(panel, "SaveMarkers")!);
        check(PlayerMarkers.Current(state, media).Intro == new PlayerSkipRange(2, 12), "the Markers tab saves an intro range");
        Click(Find<Button>(panel, "ClearMarkers")!);
        check(PlayerMarkers.Current(state, media).Intro is null, "the Markers tab clears it");

        player.ShowTabCommand.Execute(PlayerTab.Episodes);
        await pump(() => false, 300);
        check(vm.Queue.IsOpen && vm.Queue.Files.Count == 2 && panel.IsVisible, $"the Episodes tab lists the folder's files ({vm.Queue.Files.Count})");
        Shot("p1-panel-episodes.png");
        vm.Queue.CloseCommand.Execute(null);
        check(player.OpenTab is null, "closing the list closes the panel");

        // ---------- Escape, one step at a time ----------
        var fullscreen = new List<bool>();
        void Record(bool enter) => fullscreen.Add(enter);
        player.FullscreenChangeRequested += Record;
        player.ToggleFullscreenCommand.Execute(null);
        await pump(() => player.IsFullscreen, 2000);
        player.OpenTab = PlayerTab.Audio;
        check(player.HandleShortcut(Key.Escape, KeyModifiers.None) && player.OpenTab is null && player.IsFullscreen, "first Escape closes the panel");
        check(player.HandleShortcut(Key.Escape, KeyModifiers.None), "second Escape is handled");
        await pump(() => !player.IsFullscreen, 3000);
        check(!player.IsFullscreen && player.Current is not null, "second Escape leaves fullscreen and keeps playing");
        player.FullscreenChangeRequested -= Record;

        // ---------- Controls hide in the window ----------
        await pump(() => !player.ControlsVisible, 5000);
        check(!player.IsFullscreen && !player.ControlsVisible && !chrome.IsVisible, "header and controls hide in the window while playing");
        player.NoteInteraction();
        check(chrome.IsVisible, "they come back on activity");
        player.PlayPauseCommand.Execute(null);
        await pump(() => player.State == PlayerState.Paused, 3000);
        await pump(() => false, 2600);
        check(player.ControlsVisible && chrome.IsVisible, "they stay while paused");
        Shot("p2-player.png");
        window.Width = 700;
        window.Height = 440;
        await pump(() => false, 500);
        player.OpenTab = PlayerTab.Subtitles;
        await pump(() => false, 300);
        check(panel.Bounds.Height > 300, $"in a low window the panel covers the bars ({panel.Bounds.Height:0})");
        Shot("p2-player-small.png");
        player.OpenTab = null;
        window.Width = 1200;
        window.Height = 760;
        player.PlayPauseCommand.Execute(null);
        await pump(() => player.State == PlayerState.Playing, 3000);

        // ---------- Picture in Picture ----------
        player.SeekTo(30);
        await pump(() => player.Position >= 30, 3000);
        var opened = player.MediaPlayer.Media;
        var mrl = opened?.Mrl;
        player.TogglePictureInPictureCommand.Execute(null);
        await pump(() => player.IsPictureInPicture, 2000);
        var floating = view.PictureInPicture;
        check(player.IsPictureInPicture && floating is { IsVisible: true, Topmost: true } && !vm.IsPlayerVisible && vm.ShowBrowserArea,
            "Picture in Picture floats a window on top and shows the library");
        var before = player.Position;
        await pump(() => player.Position > before + 1, 5000);
        check(player.State == PlayerState.Playing && player.Position > before + 1 && player.MediaPlayer.Media?.Mrl == mrl && player.Current?.Entry.Url == media.Entry.Url,
            $"playback continues without a restart ({before:0.0} to {player.Position:0.0})");
        if (floating is not null)
        {
            Dispatcher.UIThread.RunJobs();
            AvaloniaHeadlessPlatform.ForceRenderTimerTick(2);
            floating.CaptureRenderedFrame()?.Save(Path.Combine(output, "p3-picture-in-picture.png"));
            Find<Button>(floating, "PictureInPictureReturn")!.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        }
        await pump(() => !player.IsPictureInPicture, 2000);
        check(!player.IsPictureInPicture && vm.IsPlayerVisible && view.PictureInPicture is null && player.Position > before,
            "Return brings the player back at the same place");
        await pump(() => TopLevel.GetTopLevel(overlay) is Window { IsVisible: true }, 2000);
        check(TopLevel.GetTopLevel(overlay) is Window { IsVisible: true } shown && shown != window, "the controls over the video come back too");
        player.TogglePictureInPictureCommand.Execute(null);
        await pump(() => player.IsPictureInPicture, 2000);
        check(player.HandleShortcut(Key.Escape, KeyModifiers.None) && !player.IsPictureInPicture && player.Current is not null,
            "Escape returns from Picture in Picture");
        player.TogglePictureInPictureCommand.Execute(null);
        await pump(() => player.IsPictureInPicture, 2000);
        view.PictureInPicture?.Close();
        await pump(() => player.Current is null, 3000);
        check(player.Current is null && !player.IsPictureInPicture && !vm.IsPlayerVisible, "closing the floating window ends playback");

        (state.Volume, state.Speed, state.AutomaticSkipping) = (volume, speed, skipping);
        state.Markers.Clear();
    }

    private static async Task TrailersAsync(MainViewModel vm, AppServices services, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var opened = new List<string>();
        var browser = DetailViewModel.OpenTrailerLink;
        DetailViewModel.OpenTrailerLink = opened.Add;
        var variant = Application.Current!.RequestedThemeVariant;
        var saved = services.Secrets.Read(SecretNames.TmdbReadToken);
        services.Secrets.Save(SecretNames.TmdbReadToken, "");
        try
        {
            var media = new GlobalSearchResult(Guid.NewGuid(), "Movies", new Uri("http://127.0.0.1:9/"),
                new DirectoryEntry("Trailer.Fixture.2020.mkv", new Uri("http://127.0.0.1:9/Trailer.Fixture.2020.mkv"), EntryKind.File),
                "Trailer.Fixture.2020.mkv", null);
            var title = EntertainmentGrouping.Group([new EntertainmentVersion(media, DateTimeOffset.UnixEpoch)]).Single();
            var history = services.Entertainment.Personal.History.Count;

            using (var stored = new DetailViewModel(vm, title with { Metadata = new EntertainmentMetadata { ProviderId = 7, TrailerKey = "official-1" } }))
            {
                await stored.PlayTrailerCommand.ExecuteAsync(null);
                check(opened.SequenceEqual(["https://www.youtube.com/watch?v=official-1"]), "a stored trailer opens in the browser");
            }
            using var details = new DetailViewModel(vm, title);
            var window = new DetailWindow(details) { Width = 900, Height = 700 };
            window.Show();
            await pump(() => details.InsightsTask.IsCompleted, 5000);
            var button = Find<Button>(window, "DetailTrailer");
            check(button is { IsVisible: true, IsEnabled: true }, "Details offers Trailer before any link is stored");
            // The title is not in the catalogue here, so the lookup answers "none" without any request.
            await details.PlayTrailerCommand.ExecuteAsync(null);
            check(opened.Count == 1 && details.TrailerMessage == "No trailer was found for this title." && details.CanSearchTrailer,
                "a missing trailer says so and offers a search: " + details.TrailerMessage);
            foreach (var theme in new[] { ThemeVariant.Light, ThemeVariant.Dark })
            {
                Application.Current!.RequestedThemeVariant = theme;
                await pump(() => false, 200);
                AvaloniaHeadlessPlatform.ForceRenderTimerTick(2);
                window.CaptureRenderedFrame()?.Save(Path.Combine(output, $"p4-trailer-{theme.ToString()!.ToLowerInvariant()}.png"));
            }
            details.SearchTrailerCommand.Execute(null);
            check(opened.Count == 2 && opened[1].StartsWith("https://www.youtube.com/results?search_query="), "Search YouTube opens a search");
            check(services.Entertainment.Personal.History.Count == history, "trailers leave watch history unchanged");
            window.Close();
        }
        finally
        {
            services.Secrets.Save(SecretNames.TmdbReadToken, saved);
            Application.Current!.RequestedThemeVariant = variant;
            DetailViewModel.OpenTrailerLink = browser;
        }
    }
}
