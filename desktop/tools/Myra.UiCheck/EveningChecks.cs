using Avalonia.Automation;
using Avalonia.Controls;
using Avalonia.Headless;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.VisualTree;
using Myra.App.HomeUi;
using Myra.App.Pages;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;

/// The Now plate, the Tonight line, Home sections, Pick for Me, automatic downloads and the tray icon.
/// MYRA_EVENING_ONLY=1 runs only these, from an empty profile. Everything comes from a local fixture library.
internal static class EveningChecks
{
    private static T? Named<T>(Avalonia.Visual root, string name) where T : Control => PageCheckSupport.Named<T>(root, name);

    public static async Task RunAsync(
        MainWindow window, MainViewModel vm, AppServices services, string output, Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var home = vm.Home;
        var store = services.Entertainment;
        var settings = services.Store.Settings;
        var (width, height) = (window.Width, window.Height);
        window.Width = 1400;
        window.Height = 1000;
        vm.Section = ShellSection.Home;
        vm.ToolbarSearchText = "";
        home.Browse = null;

        if (store.Catalogue.Count == 0)
        {
            await pump(() => home.IsReady, 5000);
            await PageCheckSupport.ShotsAsync(window, output, "90-home-empty", pump);
            check(home.IsCatalogueEmpty && !home.ShowsTonightLine, "an empty library shows the welcome text and no Tonight line");
        }

        using var library = new HomeChecks.FakeLibrary(Enumerable.Range(0, 6).Select(i => HomeChecks.Png(i * 55 + 20)).ToArray());
        vm.ShowSourceDialog = _ => Task.FromResult<SourceInput?>(new SourceInput("Evening Library", library.Root.AbsoluteUri));
        await vm.AddSourceCommand.ExecuteAsync(null);
        await pump(() => !vm.IsIndexing && vm.Categories.Any(c => c.Name == "Evening Library"), 20000);
        await store.ReloadAsync();
        vm.Section = ShellSection.Home;
        foreach (var id in store.Personal.Watched.ToList()) store.ToggleWatched(id);
        await store.ClearUpNextAsync();
        store.BringBackNotTonight();
        store.ResetHomeCategories();
        home.ResetCommand.Execute(null);
        home.Schedule();
        await pump(() => !home.IsPreparing && home.TitleCount >= 19, 15000);
        await home.WaitForProjectionAsync();
        var homeView = window.GetVisualDescendants().OfType<HomeView>().First();
        var scroller = Named<ScrollViewer>(homeView, "Scroller")!;
        scroller.Offset = default;
        await pump(() => false, 400);

        // After other checks the same names are indexed from a second source, so a title only has to include this one.
        bool Local(EntertainmentVersion v) => v.Media.CategoryName == "Evening Library";
        var films = home.Filtered.Where(t => t.Kind == EntertainmentKind.Movie && t.Versions.Any(Local)).Take(5)
            .Select(t => t with { Versions = t.Versions.Where(Local).ToList(), Metadata = null }).ToList();

        // ---------- Without resume: the pick, and a line that does not know any running time ----------
        var banner = homeView.GetVisualDescendants().OfType<TonightBanner>().First();
        var line = homeView.GetVisualDescendants().OfType<TonightLineView>().First();
        var model = home.Line;
        check(home.Tonight is { IsPick: true, HasPick: true } && Named<TextBlock>(banner, "Eyebrow")!.Text!.StartsWith("A GOOD ONE FOR NOW"),
            "with nothing unfinished the plate shows a good one for now");
        model.Update(films, films, store.Personal, null);
        await pump(() => !model.IsRanking, 5000);
        await pump(() => false, 150);
        check(line.IsEffectivelyVisible && Named<TextBlock>(line, "TonightEmptyTitle")?.Text == "No running times yet."
            && Named<Button>(line, "TonightMetadataButton") is { IsEffectivelyVisible: true } && !store.IsEnriching,
            "without running times the line says so and offers Update Metadata, which has not run");
        await PageCheckSupport.ShotsAsync(window, output, "91-home-no-resume", pump);

        // ---------- The line with running times ----------
        var clock = new DateTimeOffset(DateTime.Today.AddHours(19).AddMinutes(9));
        model.Now = () => clock;
        int[] runtimes = [80, 45, 60, 40, 200];
        var timed = films.Select((t, i) => t with { Metadata = new EntertainmentMetadata { Title = t.DisplayName, RuntimeMinutes = runtimes[i], Rating = 7, VoteCount = 100 } }).ToList();
        async Task Plan(IReadOnlyList<EntertainmentTitle> titles)
        {
            model.Update(titles, titles, store.Personal, null);
            await pump(() => !model.IsRanking, 5000);
            await pump(() => false, 150);
        }
        await Plan(timed);
        List<Button> Blocks() => line.GetVisualDescendants().OfType<Button>().Where(b => b.Classes.Contains("tonightBlock")).ToList();
        var blocks = Blocks();
        var scale = Named<Canvas>(line, "TonightCanvas")!.Bounds.Width / TonightPlanner.LineMinutes;
        check(blocks.Count is >= 2 and <= 4 && model.Plan.EndMinute <= TonightPlanner.LineMinutes
            && blocks.Zip(model.Plan.Blocks).All(p => Math.Abs(p.First.Width - (p.Second.Minutes * scale - 3)) < 1),
            $"the line lays {blocks.Count} titles end to end, each as wide as its minutes");
        check(line.BlockItems(model.Plan.Blocks[0]).OfType<MenuItem>().Select(i => i.Header as string).Take(3).SequenceEqual(["Play", "Details", "Not Tonight"]),
            "a block has a menu with Play, Details and Not Tonight");

        var pictures = line.GetVisualDescendants().OfType<ArtworkView>().ToList();
        model.Now = () => clock.AddMinutes(1);
        model.Tick();
        await pump(() => false, 100);
        check(Blocks().SequenceEqual(blocks) && line.GetVisualDescendants().OfType<ArtworkView>().SequenceEqual(pictures)
            && AutomationProperties.GetName(blocks[0])!.EndsWith("ends " + TonightLineViewModel.Clock(model.Plan.At(model.Plan.Blocks[0].End))),
            "the clock moves the times and keeps every picture, so nothing is loaded again");
        model.Now = () => clock;
        model.Tick();

        var handle = Named<Button>(line, "FinishHandle")!;
        check(handle.Content as string == "Finish any time" && handle.Focusable, "the finish handle starts at any time and takes the keyboard");
        void Press(Key key)
        {
            handle.Focus(NavigationMethod.Tab);
            handle.RaiseEvent(new KeyEventArgs { RoutedEvent = InputElement.KeyDownEvent, Key = key });
        }
        var times = TonightPlanner.FinishTimes(clock);
        Press(Key.Left);
        check(model.FinishBy == times[^1], "Left sets the latest finish time");
        Press(Key.Left);
        check(model.FinishBy == times[^2] && handle.Content as string == $"Finish by {times[^2]:HH:mm}"
            && Named<TextBlock>(line, "TonightHeadline")!.Text == $"Tonight, done by {times[^2]:HH:mm}", "Left again moves a quarter hour earlier and the heading says so");
        Press(Key.Delete);
        check(model.FinishBy is null, "Delete means any time");
        model.SetFinishBy(times[^4]);
        await pump(() => !model.IsRanking, 5000);
        await pump(() => false, 150);
        check(model.Plan.Blocks.Count > 0 && model.Plan.Blocks.All(b => model.Plan.At(b.End) <= times[^4]), "nothing on the line ends after the finish time");
        await PageCheckSupport.ShotsAsync(window, output, "92-tonight-line", pump);

        model.SetFinishBy(times[0]);
        await Plan([timed[^1]]);
        check(Named<TextBlock>(line, "TonightEmptyTitle")?.Text == $"Nothing fits before {times[0]:HH:mm}."
            && Named<TextBlock>(line, "TonightEmptyDetail")!.Text!.Contains(timed[^1].DisplayName) && Named<Button>(line, "ExtendButton") is not null,
            "when nothing fits the line names the shortest title and offers 30 more minutes");
        model.SetFinishBy(null);
        await Plan(timed);
        model.ToggleList();
        await pump(() => false, 200);
        check(settings.TonightAsList && Named<StackPanel>(line, "TonightList") is { } list
            && list.Children.OfType<Grid>().Count() == model.Plan.Blocks.Count && Named<ComboBox>(line, "FinishByPicker") is not null,
            "the list view shows the same titles with a Finish by picker, and is remembered");
        var rowsBefore = line.GetVisualDescendants().OfType<ArtworkView>().ToList();
        model.Tick();
        await pump(() => false, 100);
        check(rowsBefore.Count > 0 && line.GetVisualDescendants().OfType<ArtworkView>().SequenceEqual(rowsBefore), "the list keeps its rows when the clock moves");
        await PageCheckSupport.ShotsAsync(window, output, "93-tonight-list", pump);
        model.ToggleList();
        model.Now = () => DateTimeOffset.Now;

        // ---------- Sections and Browse ----------
        var host = Named<StackPanel>(homeView, "SectionHost")!;
        string[] Order() => host.Children.Select(c => c.Name!["Section_".Length..]).ToArray();
        check(Order().SequenceEqual(HomeSection.Movable.Select(s => s.Id)), "sections start in the order Home had before: " + string.Join(", ", Order()));
        store.MoveHomeSection("browse", -1);
        store.SetHomeSectionHidden("recent", true);
        await pump(() => Order()[1] == "browse" && !home.IsPreparing && home.Shelves.All(s => s.Section != "recent"), 5000);
        check(Order()[1] == "browse" && home.Shelves.All(s => s.Name != "Recently Added"), "a moved section moves on Home and a hidden one is gone");
        home.SetSectionHidden("tonight", true);
        await pump(() => !line.IsEffectivelyVisible, 3000);
        check(!line.IsEffectivelyVisible && banner.IsEffectivelyVisible, "Hide This Line removes the line and keeps the plate");
        using (var customise = home.CreateCustomise())
        {
            check(customise.Sections.Count == HomeSection.Movable.Count + 1 && !customise.Sections[0].CanMove && !customise.Sections[0].IsShown,
                "Customise Home lists the sections, with Tonight as a switch only");
            customise.RestoreDefaultsCommand.Execute(null);
        }
        await pump(() => line.IsEffectivelyVisible && Order()[1] == "recommended", 5000);
        check(line.IsEffectivelyVisible && Order().SequenceEqual(HomeSection.Movable.Select(s => s.Id)), "Restore Defaults brings every section back");

        await home.WaitForProjectionAsync();
        // Which categories exist depends on the metadata earlier checks left, so the first tile is used.
        var chip = home.BrowseChips[0];
        var tile = Named<ItemsControl>(homeView, "BrowseList")!.GetVisualDescendants().OfType<Button>().First(b => chip.Id.Equals(b.Tag));
        tile.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => home.Browse is not null, 3000);
        check(home.Browse is { } page && page.Heading == chip.Name && page.Results.Count > 0,
            $"a Browse tile opens the page of its category: {chip.Name}, {home.Browse?.Results.Count} titles");
        home.Browse = null;

        // ---------- With resume ----------
        var media = films[0].Versions[0].Media;
        store.RecordPlayback(media, 1800, 6000, DateTimeOffset.Now.AddMinutes(-5));
        services.Index.SavePlaybackPosition(media.Entry.Url, 1800, 6000);
        await pump(() => home.Tonight.IsResume, 8000);
        await home.WaitForProjectionAsync();
        await pump(() => false, 300);
        check(Named<TextBlock>(banner, "Eyebrow")!.Text == "PICK UP WHERE YOU LEFT OFF" && home.Tonight.TitleId == films[0].Id
            && Named<Button>(banner, "AnotherButton")!.IsVisible == false && Named<ProgressBar>(banner, "ResumeProgress") is { IsEffectivelyVisible: true }
            && Named<TextBlock>(banner, "TimingText")!.Text!.StartsWith("1h 10m left · ends "),
            "an unfinished title takes the plate with its progress and end time: " + Named<TextBlock>(banner, "TimingText")!.Text);
        check(model.Plan.Blocks.FirstOrDefault() is { IsResume: true, Minutes: 70 }, "the line starts with what is left to watch");
        await PageCheckSupport.ShotsAsync(window, output, "94-home-resume", pump);
        window.Width = window.MinWidth;
        window.Height = window.MinHeight + 240;
        await pump(() => false, 500);
        var frame = Named<Border>(banner, "BannerFrame")!;
        check(frame.Bounds.Width < 760 && frame.Bounds.Height < 460 && Named<Button>(banner, "PlayButton")!.IsEffectivelyVisible,
            $"the plate fits the smallest window ({frame.Bounds.Width:0}×{frame.Bounds.Height:0})");
        await PageCheckSupport.ShotsAsync(window, output, "95-home-narrow", pump);
        window.Width = 1400;
        window.Height = 1000;

        await PickAsync(window, vm, store, output, check, pump);
        await DownloadsAsync(window, vm, services, library.Root, output, check, pump);
        Tray(vm, check);

        await store.ClearUpNextAsync();
        (window.Width, window.Height) = (width, height);
        vm.Section = ShellSection.Home;
    }

    private static async Task PickAsync(
        MainWindow window, MainViewModel vm, EntertainmentStore store, string output, Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        PickForMeWindow? Open() => window.OwnedWindows.OfType<PickForMeWindow>().FirstOrDefault();
        var task = vm.Home.PickSomethingCommand.ExecuteAsync(null);
        await pump(() => Open() is not null, 5000);
        var dialog = Open()!;
        var pick = dialog.Pick;
        await pump(() => false, 300);
        check(pick.HasPick && dialog.Find<TextBlock>("PickScope")?.Text == "From your library" && pick.Reasons.Count > 0,
            "Pick for Me names where the pick comes from and why");
        await PageCheckSupport.ShotsAsync(dialog, output, "96-pick", pump);
        void CtrlD() => dialog.KeyPress(Key.D, RawInputModifiers.Control, PhysicalKey.D, "d");
        var seen = new List<string> { pick.Title!.Id };
        for (var i = 0; i < 120 && !pick.HasWrapped; i++)
        {
            CtrlD();
            await pump(() => false, 10);
            if (!pick.HasWrapped) seen.Add(pick.Title!.Id);
        }
        check(seen.Count > 2 && seen.Distinct().Count() == seen.Count && pick.HasWrapped && pick.Title!.Id == seen[0],
            $"Ctrl+D shows all {seen.Count} matches once, then starts again");
        await pump(() => dialog.Find<TextBlock>("PickWrapped") is not null, 2000);
        check(dialog.Find<TextBlock>("PickWrapped")?.Text == "You have seen every match. Starting again from the first.", "it says when it wrapped");
        var dropped = pick.Title!.Id;
        pick.NotTonightCommand.Execute(null);
        check(pick.Title!.Id != dropped && store.Personal.RecommendationFeedback!.Dismissed.ContainsKey(dropped), "Not Tonight drops the title and saves it");
        dialog.KeyPress(Key.Escape, RawInputModifiers.None, PhysicalKey.Escape, null);
        await pump(() => task.IsCompleted, 3000);
        check(Open() is null && !vm.IsPlayerVisible, "Escape closes the pick without playing");
        vm.Home.BringBackNotTonight();

        foreach (var id in store.Personal.Watchlist.ToList()) store.ToggleWatchlist(id);
        var wanted = store.Catalogue.Where(t => t.Kind == EntertainmentKind.Movie && !store.Personal.Watched.Contains(t.Id)).Take(2).ToList();
        foreach (var title in wanted) store.ToggleWatchlist(title.Id);
        vm.Section = ShellSection.Personal;
        await vm.Home.WaitForProjectionAsync();
        task = vm.Home.PickSomethingCommand.ExecuteAsync(null);
        await pump(() => Open() is not null, 5000);
        check(Open()!.Pick is { Scope: "your Watchlist" } watch && wanted.Any(t => t.Id == watch.Title?.Id), "on the Watchlist page it picks from the Watchlist");
        Open()!.Close();
        await pump(() => task.IsCompleted, 3000);
        vm.Section = ShellSection.Home;
        foreach (var title in wanted) store.ToggleWatchlist(title.Id);
    }

    private static async Task DownloadsAsync(
        MainWindow window, MainViewModel vm, AppServices services, Uri library, string output, Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var settings = services.Store.Settings;
        var queue = vm.Automatic;
        check(!settings.AutomaticDownloads, "automatic downloads start off");
        // The testkit keeps aria2c off PATH and names it here.
        if (Environment.GetEnvironmentVariable("MYRA_TEST_ARIA2") is { Length: > 0 } aria2) settings.Aria2PathOverride = aria2;
        // A window that opens in two hours, so nothing starts by itself.
        var now = DateTimeOffset.Now;
        settings.OffPeakStartMinute = (now.Hour * 60 + 120) % 1440;
        settings.OffPeakEndMinute = (now.Hour * 60 + 180) % 1440;
        settings.AutomaticDownloads = true;
        var media = services.Entertainment.Catalogue.SelectMany(t => t.Versions)
            .Where(v => v.Media.CategoryName == "Evening Library" && v.Media.RelativePath.StartsWith("Series/", StringComparison.Ordinal)).ToList();
        check(media.Count >= 2, $"the fixture series are indexed: {media.Count} episodes");
        var candidates = media.Take(2).Select(v => AutomaticDownloadCandidate.Make("Alpha Station", v.Media, now.AddMinutes(-3))!).ToList();
        queue.Enqueue(candidates, enabled: true);
        await vm.TickAutomaticAsync();
        check(queue.Items.Count == 2 && queue.Items.All(i => i.Status == AutomaticDownloadStatus.Pending), "outside the off-peak window new episodes wait");

        vm.Section = ShellSection.Downloads;
        await pump(() => window.GetVisualDescendants().OfType<DownloadsPage>().Any(p => p.IsEffectivelyVisible), 3000);
        var page = window.GetVisualDescendants().OfType<DownloadsPage>().First();
        page.ShowSegment(DownloadsSegment.Scheduled);
        await pump(() => false, 300);
        check(Named<TextBlock>(page, "ScheduledNote")!.Text!.Contains("off-peak window") && Named<Control>(page, "ScheduledList") is not null,
            "the Downloads page lists the scheduled episodes");
        await PageCheckSupport.ShotsAsync(window, output, "97-scheduled", pump);
        List<Button> Actions(string name) => page.GetVisualDescendants().OfType<Button>().Where(b => b.Content as string == name).ToList();
        check(Actions("Run now").Count == 2 && Actions("Skip").Count == 2, "each waiting episode has Run now and Skip");
        Actions("Skip")[1].RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => Actions("Skip").Count == 1, 3000);
        check(queue.Items.Count(i => i.Status == AutomaticDownloadStatus.Skipped) == 1, "Skip skips one episode");
        Actions("Run now")[0].RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => queue.Items.Any(i => i.Status == AutomaticDownloadStatus.Finished), 20000);
        var finished = queue.Items.FirstOrDefault(i => i.Status == AutomaticDownloadStatus.Finished);
        check(finished is not null && File.Exists(Path.Combine(settings.DownloadDirectory, finished.RelativePath)),
            "Run now downloads through the ordinary queue into the chosen folder: " + string.Join(", ", queue.Items.Select(i => $"{i.Status} {i.Message}")));
        queue.Enqueue(candidates, enabled: true);
        check(queue.Items.Count == 2 && new AutomaticDownloadQueue(Path.Combine(AppPaths.DataDirectory, AutomaticDownloadQueue.FileName)).Items.Count == 2,
            "an episode is never queued twice, also after a restart");

        settings.AutomaticDownloads = false;
        await pump(() => Named<TextBlock>(page, "ScheduledNote")!.Text!.StartsWith("Automatic downloads are off."), 3000);
        check(Named<TextBlock>(page, "ScheduledNote")!.Text!.StartsWith("Automatic downloads are off."), "with the switch off the page says how to turn it on");
        page.ShowSegment(DownloadsSegment.InProgress);
    }

    private static void Tray(MainViewModel vm, Action<bool, string> check)
    {
        var settings = vm.Store.Settings;
        using var tray = new TrayController(vm, () => { }, () => { });
        check(!settings.TrayIcon && !tray.IsShown, "the tray icon starts off");
        settings.TrayIcon = true;
        tray.Refresh();
        check(tray.Playing.Header == "Nothing playing" && tray.Downloading.Header!.EndsWith("downloads") && tray.PauseItem.Header == "Pause Indexing"
            && !tray.PauseItem.IsEnabled && tray.OpenItem.Header == "Open Myra" && tray.QuitItem.Header == "Quit Myra",
            $"the tray menu: {tray.Playing.Header} / {tray.Indexing.Header} / {tray.Downloading.Header}");
        settings.TrayIcon = false;
        check(!tray.IsShown, "turning it off removes the icon");
    }
}
