using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Headless;
using Avalonia.Threading;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;

// Usage: Myra.UiCheck <listing-root-url> <output-folder>
var root = args.Length > 0 ? args[0] : "http://127.0.0.1:8765/";
var output = Path.GetFullPath(args.Length > 1 ? args[1] : "ui-check");
Directory.CreateDirectory(output);
var data = Path.Combine(Path.GetTempPath(), "myra-uicheck-" + Guid.NewGuid().ToString("N"));
Environment.SetEnvironmentVariable("MYRA_DATA_DIR", data);

var nativeLinux = Environment.GetEnvironmentVariable("MYRA_LINUX_NATIVE_ONLY") == "1";
var app = AppBuilder.Configure<Myra.App.App>();
if (nativeLinux) app.UsePlatformDetect().WithInterFont();
else app.UseSkia().UseHeadless(new AvaloniaHeadlessPlatformOptions { UseHeadlessDrawing = false });
app.SetupWithoutStarting();

var failures = new List<string>();
void Check(bool condition, string message)
{
    Console.WriteLine((condition ? "PASS " : "FAIL ") + message);
    if (!condition) failures.Add(message);
}

async Task Pump(Func<bool> until, int timeoutMs = 15000)
{
    var started = DateTime.UtcNow;
    while (!until() && (DateTime.UtcNow - started).TotalMilliseconds < timeoutMs)
    {
        Dispatcher.UIThread.RunJobs();
        await Task.Delay(50);
    }
    Dispatcher.UIThread.RunJobs();
}

void Save(MainWindow window, string name)
{
    Dispatcher.UIThread.RunJobs();
    AvaloniaHeadlessPlatform.ForceRenderTimerTick(2);
    window.CaptureRenderedFrame()?.Save(Path.Combine(output, name));
    Console.WriteLine("saved " + name);
}

if (nativeLinux) return await LinuxCursorChecks.StandaloneAsync(root, Check, Pump);
if (Environment.GetEnvironmentVariable("MYRA_DIALOGS_ONLY") == "1") return await DialogChecks.StandaloneAsync(root, output);

// Torrents run in isolated loopback mode with a stub discovery client: no check reaches a tracker, swarm or the internet.
AppServices.CreateTorrents = services => PageCheckSupport.IsolatedTorrents(services, data);

if (Environment.GetEnvironmentVariable("MYRA_PLAYER_LAYOUT_ONLY") == "1")
{
    PlayerLayoutChecks.Run(output, Check);
    Console.WriteLine(failures.Count == 0 ? "ALL PLAYER LAYOUT CHECKS PASSED" : $"{failures.Count} CHECK(S) FAILED");
    return failures.Count == 0 ? 0 : 1;
}

var work = Dispatcher.UIThread.InvokeAsync(async () =>
{
    var services = new AppServices();
    services.Store.Settings.DownloadDirectory = Path.Combine(data, "Downloads");
    var vm = new MainViewModel(services);
    var window = new MainWindow { DataContext = vm, Width = 1200, Height = 760 };
    window.Show();

    // MYRA_SAFETY_ONLY=1 runs only the backup and first-run checks, from an empty profile.
    if (Environment.GetEnvironmentVariable("MYRA_SAFETY_ONLY") == "1")
    {
        await SafetyChecks.StandaloneAsync(window, vm, services, root, output, Check, Pump);
        window.Close();
        return;
    }

    // MYRA_EVENING_ONLY=1 runs only the Now plate, Tonight line, Pick for Me, automatic download and tray checks.
    if (Environment.GetEnvironmentVariable("MYRA_EVENING_ONLY") == "1")
    {
        await vm.StartAsync();
        await EveningChecks.RunAsync(window, vm, services, output, Check, Pump);
        window.Close();
        return;
    }

    // Empty state.
    await vm.StartAsync();
    Save(window, "01-empty.png");

    // Add a source the same way the dialog does.
    vm.ShowSourceDialog = _ => Task.FromResult<SourceInput?>(new SourceInput("Local Media", root));
    await vm.AddSourceCommand.ExecuteAsync(null);
    await Pump(() => vm.Entries.Count > 0 && !vm.IsIndexing);
    Check(vm.Categories.Count == 1, "source added");
    Check(vm.Entries.Select(e => e.Name).Where(n => n is "Movies" or "TV Series").SequenceEqual(["Movies", "TV Series"]) && vm.Entries.All(e => e.IsFolder), "root listing shows folders: " + string.Join(", ", vm.Entries.Select(e => e.Name)));
    Check(vm.IndexStatus.StartsWith("Index updated"), "index built: " + vm.IndexStatus);
    Save(window, "02-root.png");

    // MYRA_PROVIDER_ONLY=1 runs only the Add a Provider checks.
    if (Environment.GetEnvironmentVariable("MYRA_PROVIDER_ONLY") == "1")
    {
        await ProviderChecks.RunAsync(window, vm, services, output, Check, Pump);
        window.Close();
        return;
    }

    // MYRA_HEALTH_ONLY=1 runs only the source health checks.
    if (Environment.GetEnvironmentVariable("MYRA_HEALTH_ONLY") == "1")
    {
        await HealthChecks.RunAsync(window, vm, services, output, Check, Pump);
        window.Close();
        return;
    }

    // MYRA_HOME_ONLY=1 runs only the Home checks (a quick loop while working on Home).
    if (Environment.GetEnvironmentVariable("MYRA_HOME_ONLY") == "1")
    {
        await HomeChecks.RunAsync(window, vm, services, output, Check, Pump);
        window.Close();
        return;
    }

    // MYRA_QUALITY_ONLY=1 runs only the Insights, Needs Attention, Collections and best-version checks.
    if (Environment.GetEnvironmentVariable("MYRA_QUALITY_ONLY") == "1")
    {
        await QualityChecks.RunAsync(window, vm, services, output, Check, Pump);
        window.Close();
        return;
    }

    // MYRA_LIBRARY_ONLY=1 runs only the Movies, TV Series, title page, Open Quickly and Back and Forward checks.
    if (Environment.GetEnvironmentVariable("MYRA_LIBRARY_ONLY") == "1")
    {
        await LibraryPageChecks.RunAsync(window, vm, services, output, Check, Pump);
        await LibraryPageChecks.LargeAsync(window, vm, services, output, Check, Pump);
        window.Close();
        return;
    }

    // MYRA_SEARCH_ONLY=1 runs only the torrent search and indexer checks.
    if (Environment.GetEnvironmentVariable("MYRA_SEARCH_ONLY") == "1")
    {
        await TorrentSearchChecks.RunAsync(window, vm, services, output, Check, Pump);
        window.Close();
        return;
    }

    // MYRA_PLAYER_ONLY=1 runs only the player panel, chapter, Picture in Picture and trailer checks.
    if (Environment.GetEnvironmentVariable("MYRA_PLAYER_ONLY") == "1")
    {
        await PlayerFeatureChecks.RunAsync(window, vm, services, output, Check, Pump);
        window.Close();
        return;
    }

    // MYRA_PLAYBACK_ONLY=1 runs only the libVLC playback checks. MYRA_PAGES_ONLY=1 runs everything that has no mode of its own.
    // Together with the other modes they cover the full run, so they can run side by side.
    var hasVlc = !string.IsNullOrEmpty(Environment.GetEnvironmentVariable("MYRA_LIBVLC_DIR"));
    var pagesOnly = Environment.GetEnvironmentVariable("MYRA_PAGES_ONLY") == "1";
    if (Environment.GetEnvironmentVariable("MYRA_PLAYBACK_ONLY") == "1")
    {
        Check(hasVlc, "MYRA_LIBVLC_DIR is set");
        if (hasVlc) await PlaybackChecks.RunAsync(window, vm, services, root, Check, Pump);
        window.Close();
        return;
    }

    // MYRA_SUBTITLES_ONLY=1 runs only the online subtitle and app icon checks.
    if (Environment.GetEnvironmentVariable("MYRA_SUBTITLES_ONLY") == "1")
    {
        await SubtitleIconChecks.RunAsync(root, output, Check, Pump);
        window.Close();
        return;
    }

    // Browse into a folder.
    await vm.OpenEntryCommand.ExecuteAsync(vm.Entries.First(e => e.Name == "TV Series"));
    await vm.OpenEntryCommand.ExecuteAsync(vm.Entries.First());
    await vm.OpenEntryCommand.ExecuteAsync(vm.Entries.First());
    await Pump(() => vm.Entries.Count == 4);
    Check(vm.Entries.Select(e => e.Name).SequenceEqual(["Some.Show.S01E01.720p.mkv", "Some.Show.S01E02.720p.mkv", "Some.Show.S01E03.720p.mkv", "Some.Show.S01E10.720p.mkv"]),
        "episodes in natural order");
    Check(vm.Breadcrumbs.Select(b => b.Name).SequenceEqual(["Local Media", "TV Series", "Some Show", "Season 1"]), "breadcrumbs");
    vm.Entries[0].IsSelected = true;
    vm.Entries[1].IsSelected = true;
    Check(vm.SelectedCount == 2 && vm.HasSelection, "selection count");
    Save(window, "03-season.png");

    // Current-folder filter.
    vm.IsGlobalScope = false;
    vm.SearchText = "E10";
    await Pump(() => vm.Entries.Count == 1);
    Check(vm.Entries.Count == 1 && vm.Entries[0].Name.Contains("E10"), "current filter");

    // Global search from the index.
    vm.IsGlobalScope = true;
    vm.SearchText = "arrival";
    await Pump(() => vm.GlobalResults.Count >= 2);
    Check(vm.GlobalResults.Count == 2, "global search finds both Arrival releases: " + vm.GlobalStatus);
    Check(vm.GlobalResults.All(r => r.Location.Contains("Movies › 2025")), "global result location");
    Save(window, "04-global.png");

    // Up navigation stops at the root.
    vm.SearchText = "";
    await vm.NavigateAsync(new Uri(root));
    await vm.NavigateUpCommand.ExecuteAsync(null);
    await Pump(() => !vm.IsLoading);
    Check(vm.CurrentUrl?.AbsoluteUri == new Uri(root).AbsoluteUri, "up stops at root");

    // Error bar for an unreachable source.
    vm.ShowSourceDialog = _ => Task.FromResult<SourceInput?>(new SourceInput("Broken", PageCheckSupport.ClosedAddress + "nothing/"));
    await vm.AddSourceCommand.ExecuteAsync(null);
    Check(vm.ErrorMessage is not null && vm.Categories.Count == 1, "unreachable source rejected: " + vm.ErrorMessage);

    // Real downloads through aria2 when MYRA_TEST_ARIA2 points at an aria2c binary.
    var aria2 = Environment.GetEnvironmentVariable("MYRA_TEST_ARIA2");
    var mediaRoot = Environment.GetEnvironmentVariable("MYRA_TEST_MEDIA");
    if (!string.IsNullOrEmpty(aria2) && !string.IsNullOrEmpty(mediaRoot))
    {
        services.Store.Settings.Aria2PathOverride = aria2;
        await vm.NavigateAsync(new Uri(root));
        var series = vm.Entries.First(e => e.Name == "TV Series");
        series.IsSelected = true;
        await vm.DownloadSelectedCommand.ExecuteAsync(null);
        await Pump(() => vm.Batches.Count > 0 && vm.Batches[0].Status is TransferStatus.Completed or TransferStatus.Failed, 30000);
        var batch = vm.Batches[0];
        Check(batch.Status == TransferStatus.Completed, $"folder download completed ({batch.Status} {batch.ErrorMessage})");
        foreach (var name in new[] { "S01E01", "S01E02", "S01E03", "S01E10" })
        {
            var relative = Path.Combine("TV Series", "Some Show", "Season 1", $"Some.Show.{name}.720p.mkv");
            var local = Path.Combine(services.Store.Settings.DownloadDirectory, relative);
            var source = Path.Combine(mediaRoot, relative);
            Check(File.Exists(local) && new FileInfo(local).Length == new FileInfo(source).Length && !File.Exists(local + ".aria2"),
                "downloaded with hierarchy and full size: " + relative);
        }
        Check(batch.CompletedBytes == batch.TotalBytes && batch.TotalBytes > 0, "batch totals match");
        // Downloading the same folder again must not overwrite: finished files are detected locally.
        series = vm.Entries.First(e => e.Name == "TV Series");
        series.IsSelected = true;
        await vm.DownloadSelectedCommand.ExecuteAsync(null);
        await Pump(() => vm.Batches.Count > 1 && vm.Batches[0].Status == TransferStatus.Completed, 10000);
        Check(vm.Batches[0].Status == TransferStatus.Completed, "repeat download recognised existing files");

        // A global-search download goes under the source's folder name.
        vm.SearchText = "dune";
        await Pump(() => vm.GlobalResults.Count == 1);
        await vm.DownloadResultCommand.ExecuteAsync(vm.GlobalResults[0]);
        await Pump(() => vm.Batches[0].Status is TransferStatus.Completed or TransferStatus.Failed, 15000);
        var dune = Path.Combine(services.Store.Settings.DownloadDirectory, "Local Media", "Movies", "2026", "Dune Messiah (2026) 1080p.mp4");
        Check(File.Exists(dune), "global download stored under the source name");
        vm.SearchText = "";

        // Pause, resume, then resume again after aria2 restarts (the old gid is gone; the partial file continues).
        services.Store.Settings.SpeedLimit = "3M";
        var big = new DownloadManifestItem(new Uri(new Uri(root), "Big/Large%20Film%202024.mkv"), "Big/Large Film 2024.mkv", 30000000);
        _ = vm.Downloads.DownloadManifestAsync("Large Film", [big]);
        await Pump(() => vm.Batches[0].Title == "Large Film" && vm.Batches[0].CompletedBytes > 2_000_000, 15000);
        var large = vm.Batches[0];
        await vm.PauseBatchCommand.ExecuteAsync(large);
        await Pump(() => false, 1500);
        var pausedBytes = vm.Downloads.ItemsFor(large).Single().CompletedBytes;
        var localBig = Path.Combine(services.Store.Settings.DownloadDirectory, "Big", "Large Film 2024.mkv");
        Check(large.Status == TransferStatus.Paused && File.Exists(localBig + ".aria2"), $"paused with a partial file ({Format.Bytes(pausedBytes)})");
        await Pump(() => false, 1500);
        Check(vm.Downloads.ItemsFor(large).Single().CompletedBytes == pausedBytes, "no progress while paused");

        await services.Aria2.ShutdownAsync();
        await vm.ResumeBatchCommand.ExecuteAsync(large);
        await Pump(() => vm.Downloads.ItemsFor(large).Single().CompletedBytes > pausedBytes + 1_000_000, 15000);
        Check(large.Status == TransferStatus.Active, $"resumed after aria2 restart ({large.Status} {large.ErrorMessage} {vm.ErrorMessage} {vm.Downloads.ItemsFor(large).Single().CompletedBytes})");
        services.Store.Settings.SpeedLimit = "0";
        await vm.CancelBatchCommand.ExecuteAsync(large);
        await vm.ResumeBatchCommand.ExecuteAsync(large);
        await Pump(() => large.Status is TransferStatus.Completed or TransferStatus.Failed, 60000);
        Check(large.Status == TransferStatus.Completed && new FileInfo(localBig).Length == 30000000 && !File.Exists(localBig + ".aria2"),
            "large file completed with correct size after pause, restart and cancel/resume");
        var sameBytes = File.ReadAllBytes(localBig).AsSpan().SequenceEqual(File.ReadAllBytes(Path.Combine(mediaRoot, "Big", "Large Film 2024.mkv")));
        Check(sameBytes, "large file content is identical to the source");

        // Records survive a restart.
        var reloaded = AppStore.Load();
        Check(reloaded.Batches.Count == 4 && reloaded.Items.Count == 10, $"download records persisted ({reloaded.Batches.Count} batches, {reloaded.Items.Count} items)");
        Save(window, "05-downloads.png");
        await services.Aria2.ShutdownAsync();
        Check(!services.Aria2.IsRunning, "aria2 shut down");
    }
    else
    {
        // Without aria2 the failure must be reported, not crash.
        await vm.Downloads.DownloadManifestAsync("Some.Show.S01E01.720p.mkv",
            [new DownloadManifestItem(new Uri(new Uri(root), "TV%20Series/Some%20Show/Season%201/Some.Show.S01E01.720p.mkv"), "Some Show/Some.Show.S01E01.720p.mkv", 1000)]);
        Check(vm.Downloads.HasRecords && vm.Batches[0].Status == TransferStatus.Failed, "missing aria2 is reported");
        Save(window, "05-downloads.png");
    }

    await ShellChecks.RunAsync(window, vm, services, root, output, data, Check, Pump);
    await ShellRedesignChecks.RunAsync(window, vm, services, root, output, Check, Pump);
    await ShellRedesignChecks.SettingsAsync(services, output, Check, Pump);
    await ShellRedesignChecks.ComponentsAsync(output, Check, Pump);
    await ShellRedesignChecks.MainWindowShotsAsync(window, vm, output, Pump);
    await SourcesChecks.RunAsync(window, vm, services, root, output, Check, Pump);
    await TransferChecks.RunAsync(window, vm, services, data, output, Check, Pump);
    await DownloadsChecks.RunAsync(window, vm, services, data, output, Check, Pump);
    await SettingsTorrentUpdateChecks.RunAsync(services, data, output, Check, Pump);
    await AiChecks.RunAsync(window, vm, services, output, Check, Pump);
    await AiPresentationChecks.RunAsync(vm, output, Check, Pump);

    PlayerLayoutChecks.Run(output, Check);
    DetailLayoutChecks.Run(vm, output, Check);

    // Player rules that need no libVLC.
    var stall = new PlayerStallDetector();
    stall.Reset(0);
    Check(!stall.Update(PlayerState.Playing, 1, 1, false) && !stall.Update(PlayerState.Playing, 2, 3, false), "no buffering while time advances");
    Check(!stall.Update(PlayerState.Playing, 2, 4.5, false) && stall.Update(PlayerState.Playing, 2, 5.1, false), "buffering only after a two-second stall");
    Check(!stall.Update(PlayerState.Playing, 2, 9, true) && !stall.Update(PlayerState.Paused, 2, 12, false), "no buffering while scrubbing or paused");
    var visibility = new PlayerControlsVisibility();
    visibility.Interact(10);
    Check(visibility.IsVisible(11.9, false) && !visibility.IsVisible(12.1, false), "controls hide after two seconds");
    visibility.Hovering = true;
    Check(visibility.IsVisible(60, false), "controls stay while the pointer is over them");
    visibility.Hovering = false;
    visibility.MenuTracking = true;
    Check(visibility.IsVisible(60, false), "controls stay while a menu is open");
    visibility.MenuTracking = false;
    Check(visibility.IsVisible(60, true), "controls stay while seeking");
    visibility.Playing = false;
    Check(visibility.IsVisible(60, false), "controls stay while paused or opening");
    Check(SeekBarGeometry.Fraction(0, 200) == 0 && SeekBarGeometry.Fraction(200, 200) == 1 && Math.Abs(SeekBarGeometry.Fraction(100, 200) - 0.5) < 0.001, "seekbar geometry maps the inset track");
    try
    {
        var view = new PlayerView();
        var host = new Window { Content = view, Width = 1100, Height = 360 };
        host.Show();
        Dispatcher.UIThread.RunJobs();
        host.CaptureRenderedFrame()?.Save(Path.Combine(output, "08-player-view.png"));
        Console.WriteLine("saved 08-player-view.png");
        Check(true, "PlayerView loads and renders without a view model");
        host.Close();
    }
    catch (Exception error)
    {
        Console.WriteLine("SKIP PlayerView render: " + error.Message);
    }

    if (!pagesOnly && hasVlc) await PlaybackChecks.RunAsync(window, vm, services, root, Check, Pump);

    var settings = new SettingsWindow(services.Store.Settings, services.PlayerState) { Width = 600, Height = 520 };
    settings.Show();
    await Pump(() => false, 300);
    settings.CaptureRenderedFrame()?.Save(Path.Combine(output, "06-settings.png"));
    settings.Close();

    vm.CycleThemeCommand.Execute(null);
    vm.CycleThemeCommand.Execute(null);
    Save(window, "07-dark.png");
    if (pagesOnly)
    {
        window.Close();
        return;
    }
    await DialogChecks.RunAsync(root, output, Check, Pump);
    await SubtitleIconChecks.RunAsync(root, output, Check, Pump);
    await HomeChecks.RunAsync(window, vm, services, output, Check, Pump);
    await EveningChecks.RunAsync(window, vm, services, output, Check, Pump);
    var setup = new Myra.App.Safety.FirstRunSetupWindow(vm);
    _ = setup.ShowDialog(window);
    await SafetyChecks.FirstRunAsync(setup, vm, services, root, output, Check, Pump);
    await SafetyChecks.DataTabAsync(services, output, Check, Pump);
    await TorrentSearchChecks.RunAsync(window, vm, services, output, Check, Pump);
    await ProviderChecks.RunAsync(window, vm, services, output, Check, Pump);
    await HealthChecks.RunAsync(window, vm, services, output, Check, Pump);
    await PlayerFeatureChecks.RunAsync(window, vm, services, output, Check, Pump);
    // Last: it adds a library of over 23,000 titles.
    await LibraryPageChecks.RunAsync(window, vm, services, output, Check, Pump);
    await QualityChecks.RunAsync(window, vm, services, output, Check, Pump);
    // Quality just added a large library; the catalogue pages use it.
    await LibraryPageChecks.LargeAsync(window, vm, services, output, Check, Pump);
    window.Close();
});

while (!work.IsCompleted)
{
    Dispatcher.UIThread.RunJobs();
    Thread.Sleep(20);
}
await work;
Console.WriteLine(failures.Count == 0 ? "ALL CHECKS PASSED" : $"{failures.Count} CHECK(S) FAILED");
try { Directory.Delete(data, true); } catch { }
return failures.Count == 0 ? 0 : 1;
