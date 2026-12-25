using System.Diagnostics;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Threading;
using Avalonia.VisualTree;
using Myra.App.Chrome;
using Myra.App.HomeUi;
using Myra.App.Pages;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;
using static PageCheckSupport;

/// Checks for Insights, Needs Attention, Collections and the best-version rule (MYRA_QUALITY_ONLY=1).
/// The large-library part adds synthetic files to the check's own index; no file or server is read for them.
internal static class QualityChecks
{
    private const int LargeTitles = 23_448;

    public static async Task RunAsync(MainWindow window, MainViewModel vm, AppServices services, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var store = services.Entertainment;
        check(MyraCommands.FromShortcut(Key.D5, KeyModifiers.Control) == MyraCommand.ShowCollections
            && MyraCommands.FromShortcut(Key.D6, KeyModifiers.Control) == MyraCommand.ShowAttention
            && MyraCommands.FromShortcut(Key.D7, KeyModifiers.Control) == MyraCommand.ShowInsights,
            "Ctrl+5, 6 and 7 open Collections, Needs Attention and Insights");

        // Files the earlier checks do not have: two releases of one film, and a film without a year.
        var category = services.Store.Categories[0];
        GlobalSearchResult File(string name, long size) => new(category.Id, category.Name, category.RootUrl!,
            new DirectoryEntry(name, new Uri(category.RootUrl!, "Quality/" + Uri.EscapeDataString(name)), EntryKind.File, size),
            "Quality/" + name, null);
        services.Index.Upsert(
            [File("Twice Told (2001) 720p.mkv", 700), File("Twice Told (2001) 1080p.mkv", 900), File("Twice Told (2001) 1080p.remux.mkv", 5000), File("IMG_4471.mov", 10)],
            Guid.NewGuid());
        await store.ReloadAsync();
        var twice = store.Catalogue.First(t => t.Name == "Twice Told");

        // ---------- Insights ----------
        store.RecordPlayback(twice.Versions[0].Media, 5400, 6000);
        store.ToggleWatched(twice.Id);
        var insights = window.FindControl<InsightsPage>("InsightsPageHost")!;
        vm.Post(MyraCommand.ShowInsights);
        await pump(() => insights.Summary is { HasHistory: true } && !insights.IsBusy, 8000);
        check(insights.IsVisible && insights.Summary is { HoursWatched: >= 1.5, TitlesFinished: >= 1, CurrentStreakDays: >= 1 },
            $"Insights counts the watch history ({insights.Summary?.HoursWatched:0.0} h, {insights.Summary?.TitlesFinished} finished)");
        check(vm.SearchPrompt == "Search titles" && vm.SectionTitle == "Insights", "Insights has its title and search prompt");
        string? copied = null;
        var copy = vm.CopyText;
        vm.CopyText = text =>
        {
            copied = text;
            return Task.CompletedTask;
        };
        Click(Find<Button>(insights, b => b.Content as string == "Share Summary"));
        await pump(() => copied is not null, 2000);
        check(copied?.StartsWith("Myra Insights, ") == true && copied.Contains("Nothing was uploaded.") && !copied.Contains("http"),
            "Share Summary copies plain text without links");
        vm.CopyText = copy;
        await ShotsAsync(window, output, "60-insights", pump);
        insights.ShowPeriod(InsightsPeriod.LastYear);
        await pump(() => !insights.IsBusy && insights.Summary?.Period == InsightsPeriod.LastYear, 3000);
        check(insights.Summary is { HoursWatched: 0 }, "Last year shows no hours");
        insights.ShowPeriod(InsightsPeriod.ThisYear);

        // ---------- Collections ----------
        var collections = window.FindControl<CollectionsPage>("CollectionsPageHost")!;
        vm.Post(MyraCommand.ShowCollections);
        await pump(() => !collections.IsBusy && HasText(collections, "Added this week"), 8000);
        check(HasText(collections, "Unwatched 4K") && HasText(collections, "Under 30 minutes") && HasText(collections, "Series to start")
            && HasText(collections, "Personal collections"), "Collections lists the four built-in smart collections");
        check(vm.ToolbarActions.Select(a => a.Command).SequenceEqual([MyraCommand.NewSmartCollection]), "the toolbar offers New Collection");

        var dialog = new SmartCollectionDialog(store, null);
        var saved = dialog.ShowDialog<bool>(window);
        await pump(() => Find<TextBlock>(dialog, t => t.Text?.EndsWith("now") == true) is not null, 5000);
        check(Find<TextBlock>(dialog, t => t.Text?.EndsWith("now") == true) is not null, "the builder counts the matching titles");
        await ShotsAsync(dialog, output, "61-collection-builder", pump);
        var name = Find<TextBox>(dialog, _ => true)!;
        var save = Find<Button>(dialog, b => b.Content as string == "Save Collection")!;
        name.Text = "  ";
        await pump(() => !save.IsEnabled, 2000);
        check(!save.IsEnabled, "a collection needs a name");
        name.Text = "Full HD";
        var value = dialog.GetVisualDescendants().OfType<ComboBox>().Last();
        value.SelectedIndex = 1;
        Find<CheckBox>(dialog, _ => true)!.IsChecked = true;
        Click(save);
        await pump(() => saved.IsCompleted, 3000);
        var fullHd = store.SmartCollections.FirstOrDefault(c => c.Name == "Full HD");
        check(fullHd is { PinnedToHome: true } && fullHd.Rules.SequenceEqual([new SmartRule(SmartField.Quality, "1080p")]),
            "Save Collection stores the rule and the Home pin");
        if (fullHd is null) return;
        await pump(() => !collections.IsBusy && HasText(collections, "Full HD"), 5000);
        await ShotsAsync(window, output, "62-collections", pump);
        collections.Open(fullHd.Id);
        await pump(() => !collections.IsBusy && Cards(collections.Grid) > 0, 8000);
        check(Cards(collections.Grid) > 0 && HasText(collections, "Full HD"), $"an open collection shows its posters ({Cards(collections.Grid)})");
        await ShotsAsync(window, output, "63-collection-open", pump);
        collections.Open(null);

        vm.Section = ShellSection.Home;
        await pump(() => !vm.Home.IsPreparing && vm.Home.Shelves.Any(s => s.Name == "Full HD"), 8000);
        check(vm.Home.Shelves.Any(s => s.Name == "Full HD"), "a pinned smart collection is a Home row");
        store.SetSmartCollectionPinned(fullHd.Id, false);
        await pump(() => !vm.Home.IsPreparing && vm.Home.Shelves.All(s => s.Name != "Full HD"), 8000);
        check(vm.Home.Shelves.All(s => s.Name != "Full HD"), "unpinning removes the Home row");

        // ---------- Best version ----------
        twice = store.Catalogue.First(t => t.Name == "Twice Told");
        check(store.BestVersion(twice.Id, twice.Versions)?.Version.Media.Entry.Name == "Twice Told (2001) 1080p.mkv",
            "the best release is the highest resolution, then the smallest file");
        var chooser = new VersionChooserDialog(services, twice.Versions.Select(v => v.Media).Reverse().ToList());
        // Nothing was played through these releases' history, so the rule chooses.
        _ = chooser.ShowDialog<GlobalSearchResult?>(window);
        await pump(() => chooser.IsVisible && Find<ListBox>(chooser, _ => true) is not null, 3000);
        var list = Find<ListBox>(chooser, _ => true)!;
        list.SelectedIndex = list.Items.Cast<VersionChoice>().ToList().FindIndex(c => c.Media.Entry.Name.Contains("720p"));
        await pump(() => false, 100);
        var always = Find<Button>(chooser, b => (b.Content as string)?.StartsWith("Always use 720p") == true);
        check(always is not null, "the chooser offers Always use for the selected quality");
        await ShotsAsync(chooser, output, "64-version-chooser", pump);
        Click(always);
        check(store.TitleQuality(twice.Id) == "720p", "Always use saves the title's quality");
        check(store.BestVersion(twice.Id, twice.Versions) is { FollowsTitlePreference: true } choice
            && choice.Version.Media.Entry.Name.Contains("720p"), "the saved quality wins over the highest");
        chooser.Close(null);
        using (var details = new DetailViewModel(vm, twice))
        {
            check(details.HasQualityChoice && details.AlwaysUseLabel == "Always 720p", "Details shows the title's quality: " + details.AlwaysUseLabel);
            details.AlwaysUseCommand.Execute(BestVersionPicker.Highest);
            check(store.TitleQuality(twice.Id) is null && details.AlwaysUseLabel == "Highest resolution, then smallest", "Details can clear the choice");
        }
        var settings = new SettingsWindow(services.Store.Settings, services.PlayerState, services) { Width = 680, Height = 900 };
        settings.Show();
        await pump(() => false, 200);
        settings.SelectTab(SettingsTab.Playback);
        await pump(() => false, 200);
        check(HasText(settings, "Preferred quality"), "Settings > Playback has the preferred quality");
        await ShotsAsync(settings, output, "65-settings-versions", pump);
        settings.Close();

        // ---------- Needs Attention ----------
        var attention = window.FindControl<AttentionPage>("AttentionPageHost")!;
        vm.Post(MyraCommand.ShowAttention);
        await pump(() => !attention.IsBusy && attention.Items.Count > 0, 8000);
        check(attention.Items.Any(i => i.DisplayName == "IMG 4471" && !i.IsConfident) && attention.Items.Any(i => i.Kind == AttentionKind.Duplicate),
            $"Needs Attention lists unmatched and duplicate titles ({attention.Items.Count})");
        await ShotsAsync(window, output, "66-attention", pump);
        var target = attention.Items.First(i => i.Kind == AttentionKind.Unmatched && i.DisplayName.StartsWith("Twice Told"));
        await attention.AcceptAsync(target);
        await pump(() => !attention.IsBusy, 8000);
        check(store.Personal.MatchCorrections.Count >= 3 && vm.ToastMessage?.StartsWith("Accepted Twice Told") == true,
            "Accept saves a correction for every file of the title: " + vm.ToastMessage);
        check(attention.Items.Any(i => i.TitleId == target.TitleId && i.Guess is null && i.Note.StartsWith("Confirmed by you")),
            "an accepted title is not offered again");
        attention.ShowKind(AttentionKind.Duplicate);
        await ShotsAsync(window, output, "67-attention-duplicates", pump);
        attention.ShowKind(AttentionKind.Unmatched);

        // ---------- A large library ----------
        var files = Enumerable.Range(1, LargeTitles)
            .Select(i => File($"Archive Film {i:00000} ({1950 + i % 70}) {(i % 3 == 0 ? "2160p" : "720p")}.mkv", 1000 + i)).ToList();
        services.Index.Upsert(files, Guid.NewGuid());
        await store.ReloadAsync();
        var timer = Stopwatch.StartNew();
        await pump(() => !attention.IsBusy && attention.Items.Count > LargeTitles, 60000);
        var rows = attention.List.GetRealizedContainers().Count();
        check(attention.Items.Count > LargeTitles && rows is > 0 and < 60,
            $"{attention.Items.Count:N0} items build {rows} rows ({timer.ElapsedMilliseconds:N0} ms to show)");
        check(vm.ConfidentMatchCount > LargeTitles, $"{vm.ConfidentMatchCount:N0} confident matches are offered in bulk");
        attention.List.ScrollIntoView(attention.Items.Count(i => i.Kind == AttentionKind.Unmatched) - 1);
        await pump(() => false, 200);
        check(attention.List.GetRealizedContainers().Count() < 60, $"scrolling to the end keeps the rows bounded ({attention.List.GetRealizedContainers().Count()})");

        timer.Restart();
        vm.Post(MyraCommand.AcceptConfidentMatches);
        await pump(() => vm.ToastMessage?.Contains("confident match") == true, 120000);
        check(vm.ToastMessage?.StartsWith($"Accepted {LargeTitles:N0}") == true || vm.ToastMessage?.Contains("confident matches") == true,
            $"the bulk action reports what it saved in {timer.ElapsedMilliseconds:N0} ms: {vm.ToastMessage}");
        await pump(() => !attention.IsBusy && vm.ConfidentMatchCount == 0, 60000);

        vm.Post(MyraCommand.ShowCollections);
        await pump(() => !collections.IsBusy, 30000);
        collections.Open(SmartCollectionRules.Defaults()[2].Id);
        await pump(() => !collections.IsBusy && Cards(collections.Grid) > 0, 30000);
        var cards = Cards(collections.Grid);
        check(cards is > 0 and < 200 && HasText(collections, "Added this week"), $"a collection of {LargeTitles:N0}+ titles builds {cards} cards");
        await ShotsAsync(window, output, "68-collection-large", pump);
        collections.Open(null);
        vm.Section = ShellSection.Home;
    }

    private static int Cards(Control root) => root.GetVisualDescendants().OfType<PosterCard>().Count();

    private static bool HasText(Visual root, string text) =>
        root.GetVisualDescendants().OfType<TextBlock>().Any(t => t.IsEffectivelyVisible && t.Text?.Contains(text) == true);

    private static T? Find<T>(Visual root, Func<T, bool> match) where T : Control => root.GetVisualDescendants().OfType<T>().FirstOrDefault(match);

    private static void Click(Button? button)
    {
        button?.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        Dispatcher.UIThread.RunJobs();
    }
}
