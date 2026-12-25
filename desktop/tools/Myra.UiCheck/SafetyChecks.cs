using Avalonia.Controls;
using Avalonia.VisualTree;
using Myra.App.Safety;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;

/// Data tab (backups, restore, undo, storage and cleanup) and the first-run setup, on the isolated
/// check profile. MYRA_SAFETY_ONLY=1 runs only these, starting from a new, empty profile.
internal static class SafetyChecks
{
    public static async Task StandaloneAsync(MainWindow window, MainViewModel vm, AppServices services, string root, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        check(services.IsNewProfile, "an empty data folder is a new profile");
        var shown = 0;
        FirstRunSetupWindow? setup = null;
        vm.ShowFirstRunSetup = () =>
        {
            shown++;
            setup = new FirstRunSetupWindow(vm);
            return setup.ShowDialog(window);
        };
        var start = vm.StartAsync();
        await pump(() => setup is { IsVisible: true }, 10000);
        check(shown == 1 && setup is { IsVisible: true }, "first run shows the setup for a new profile without sources");
        await FirstRunAsync(setup!, vm, services, root, output, check, pump);
        await start;
        await vm.SafetyTask;
        check(services.Backups.Records().Count == 1 && services.Backups.Records()[0].Manifest.Kind == BackupKind.Daily,
            "the daily backup ran at launch: " + services.Backups.Message);
        check(File.Exists(AppPaths.StorePath) && !SetupCheck.IsNewProfile(AppPaths.DataDirectory),
            "closing the setup makes this an existing profile, so it is not shown again");
        check(!new AppServices().IsNewProfile, "a later start does not count as a new profile");
        await DataTabAsync(services, output, check, pump);
    }

    /// Skip, the source step through the Add Source command, and the setup check.
    public static async Task FirstRunAsync(FirstRunSetupWindow setup, MainViewModel vm, AppServices services, string root, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        Button Named(string name) => setup.GetVisualDescendants().OfType<Button>().First(b => b.Name == name);
        void Click(string name) => Named(name).RaiseEvent(new Avalonia.Interactivity.RoutedEventArgs(Button.ClickEvent));

        await pump(() => false, 200);
        check(Named("SetupSkip").IsVisible, "the setup can be skipped from the first step");
        await PageCheckSupport.ShotsAsync(setup, output, "safety-setup-welcome", pump);
        Click("SetupNext");
        await pump(() => false, 120);
        check(setup.CurrentStep == FirstRunSetupWindow.Step.Source && !Named("SetupNext").IsEnabled, "Continue waits for a source");

        var sources = vm.Categories.Count;
        setup.PickSource = () => Task.FromResult<SourceInput?>(null);
        await setup.AddSourceAsync();
        check(vm.Categories.Count == sources && Named("SetupAddSource").IsEnabled, "cancelling Add Source changes nothing");
        setup.PickSource = () => Task.FromResult<SourceInput?>(new SourceInput("Setup Films", new Uri(new Uri(root), "Movies/").AbsoluteUri));
        await setup.AddSourceAsync();
        await pump(() => false, 200);
        check(vm.Categories.Count == sources + 1 && Named("SetupNext").IsEnabled, "Add Source adds the folder and unlocks Continue: " + vm.ErrorMessage);
        await PageCheckSupport.ShotsAsync(setup, output, "safety-setup-source", pump);
        Click("SetupNext");
        await pump(() => false, 120);
        await PageCheckSupport.ShotsAsync(setup, output, "safety-setup-metadata", pump);
        Click("SetupNext");
        await pump(() => false, 200);
        check(setup.CurrentStep == FirstRunSetupWindow.Step.Check && setup.Results.Count == 4
              && setup.Results.Take(2).All(r => r.Status == SetupStatus.Ok) && setup.Results[3].Status == SetupStatus.Warning,
            "setup check: " + string.Join(" | ", setup.Results.Select(r => $"{r.Title} {r.Status}")));
        await PageCheckSupport.ShotsAsync(setup, output, "safety-setup-check", pump);
        Click("SetupNext");
        await pump(() => !setup.IsVisible, 3000);
        check(!setup.IsVisible, "Open Myra closes the setup");
    }

    public static async Task DataTabAsync(AppServices services, string output, Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var backups = services.Backups;
        var personal = services.Entertainment;
        var window = new SettingsWindow(services.Store.Settings, services.PlayerState, services) { Width = 680, Height = 900 };
        var confirmed = false;
        var questions = new List<string>();
        window.ConfirmData = question =>
        {
            questions.Add(question);
            return Task.FromResult(confirmed);
        };
        window.Show();
        window.SelectTab(SettingsTab.Data);

        T? Named<T>(string name) where T : Control => window.GetVisualDescendants().OfType<T>().FirstOrDefault(c => c.Name == name);
        List<Button> All(string name) => window.GetVisualDescendants().OfType<Button>().Where(b => b.Name == name).ToList();
        void Click(Button button) => button.RaiseEvent(new Avalonia.Interactivity.RoutedEventArgs(Button.ClickEvent));
        async Task Settle()
        {
            await pump(() => !backups.IsWorking, 15000);
            await pump(() => false, 100);
            await pump(() => window.DataRefresh.IsCompleted, 15000);
            await pump(() => false, 200);
        }

        await Settle();
        check(window.GroupTitles(SettingsTab.Data).SequenceEqual(["Safety net", "Restore points", "Storage"]), "the Data tab has its three groups");

        personal.ToggleWatchlist("movie|kept|2020");
        var before = backups.Records().Count;
        await pump(() => false, 50);
        Click(Named<Button>("BackUpNow")!);
        await Settle();
        check(backups.Records().Count == before + 1 && backups.Records()[0].Manifest is { Kind: BackupKind.Manual, HasPersonal: true, HasDatabase: true },
            "Back Up Now adds a restore point: " + backups.Message);
        check(All("Restore").Count == before + 1, "each backup has a Restore button");

        personal.ToggleWatchlist("movie|kept|2020");
        personal.ToggleWatchlist("movie|other|2024");
        Click(All("Restore")[0]);
        await Settle();
        check(questions.Count == 1 && personal.Personal.Watchlist.Contains("movie|other|2024"), "declining the question restores nothing");
        confirmed = true;
        Click(All("Restore")[0]);
        await Settle();
        check(personal.Personal.Watchlist.SetEquals(["movie|kept|2020"]), "Restore brings the watchlist back: " + backups.Message);
        check(Named<Button>("UndoRestore") is not null, "Undo appears after a restore");
        await PageCheckSupport.ShotsAsync(window, output, "safety-data", pump);
        Click(Named<Button>("UndoRestore")!);
        await Settle();
        check(personal.Personal.Watchlist.SetEquals(["movie|other|2024"]), "Undo returns to the state before the restore");

        var cache = AppPaths.IndexPath + ".home-cache";
        File.WriteAllBytes(cache, new byte[2000]);
        window.SelectTab(SettingsTab.General);
        window.SelectTab(SettingsTab.Data);
        await Settle();
        var reclaim = Named<Button>("ReclaimSpace");
        check(reclaim is { IsEnabled: true }, "Reclaim Space is offered when there is a cache");
        var records = backups.Records().Count;
        Click(reclaim!);
        await Settle();
        check(!File.Exists(cache) && File.Exists(AppPaths.IndexPath) && File.Exists(personal.StoragePath) && backups.Records().Count == records,
            "cleanup removes the cache and keeps the index, personal data and backups: " + backups.Message);

        Named<StackPanel>("StorageRows")!.BringIntoView();
        await pump(() => false, 200);
        await PageCheckSupport.ShotsAsync(window, output, "safety-data-storage", pump);
        window.Close();
    }
}
