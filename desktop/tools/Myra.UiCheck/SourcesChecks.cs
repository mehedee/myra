using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Interactivity;
using Avalonia.VisualTree;
using Myra.App.Pages;
using Myra.App.Views;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.Core;
using static PageCheckSupport;

/// The macOS 4.0.0 Sources page: source cards, Browse header and bar, file table or grid, Global search with the
/// Fuzzy toggle, and the inspector. Every earlier source, browse, search and inspector feature must still work.
internal static class SourcesChecks
{
    public static async Task RunAsync(MainWindow window, MainViewModel vm, AppServices services, string root, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        vm.Dialogs = new NullAppDialogs();
        vm.SearchText = "";
        vm.IsGlobalScope = false;
        vm.Section = ShellSection.Sources;
        await pump(() => false, 200);
        var page = window.GetVisualDescendants().OfType<SourcesPage>().First();

        // ---------- Source cards ----------
        page.ShowSources();
        await pump(() => false, 100);
        var cards = window.GetVisualDescendants().OfType<SourceCard>().ToList();
        check(cards.Count == 1 && cards[0].Summary is { Name: "Local Media", Status: SourceStatus.Indexed, TitleCount: > 0, MediaCount: > 0 },
            "the Sources grid has one indexed source card: " + string.Join(", ", cards.Select(c => c.Summary)));
        check(window.GetVisualDescendants().OfType<AddSourceCard>().Count() == 1, "the grid ends with the dashed Add Source card");
        check(Named<TextBlock>(page, "SourcesCaption")!.Text!.StartsWith("1 source •") && Named<TextBlock>(page, "SourcesCaption")!.Text!.EndsWith("in the local index"),
            "the caption counts sources and videos: " + Named<TextBlock>(page, "SourcesCaption")!.Text);
        check(Named<TextBlock>(page, "SourcesHint")!.Text == "Select a source to browse its folders." && !page.ShowingBrowser, "with no source open, only the grid and a hint show");
        var menu = cards[0].ContextMenu!.Items.OfType<MenuItem>().Select(i => i.Header as string).ToList();
        check(menu.SequenceEqual(["Edit Source…", "Delete Source…"]), "a source card offers Edit Source and Delete Source: " + string.Join(", ", menu));
        check(SourceSummaries.ScanAge(null, DateTimeOffset.Now) == "never" && SourceSummaries.ScanAge(DateTimeOffset.Now.AddMinutes(-4), DateTimeOffset.Now) == "4 min"
            && SourceSummaries.ScanAge(DateTimeOffset.Now.AddHours(-2), DateTimeOffset.Now) == "2 hr" && SourceSummaries.ScanAge(DateTimeOffset.Now.AddDays(-2), DateTimeOffset.Now) == "2 days",
            "the since-scan age reads now, min, hr and days");
        check(SourceSummaries.Host("file:///home/me/Videos/") == "This PC" && SourceSummaries.Host("http://nas.local/h5ai/") == "nas.local", "a local folder is 'This PC', a remote source shows its host");

        // ---------- Browse a source ----------
        cards[0].RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => vm.Entries.Count > 0 && !vm.IsLoading, 8000);
        check(page.ShowingBrowser && Named<TextBlock>(page, "BrowseTitle")!.Text == "Browse", "clicking a source card opens Browse");
        var crumbs = Named<StackPanel>(page, "Crumbs")!.Children.OfType<Button>().Select(b => b.Content as string).ToList();
        check(crumbs.SequenceEqual(["Sources", "Local Media"]), "the crumbs read Sources › Local Media: " + string.Join(" › ", crumbs));
        check(vm.Entries.Select(e => e.Name).Contains("Movies") && !page.GridLayout && Named<Border>(page, "TablePanel")!.IsVisible, "the file table is the default layout");
        await vm.NavigateAsync(new Uri(new Uri(root), "TV%20Series/Some%20Show/Season%201/"));
        await pump(() => vm.Entries.Count == 4 && !vm.IsLoading, 8000);
        var qualityTags = window.GetVisualDescendants().OfType<TextBlock>().Where(t => t.Text == "720P" && t.IsEffectivelyVisible).ToList();
        check(qualityTags.Count == 4, $"each episode shows its Quality tag ({qualityTags.Count})");
        check(Named<TextBlock>(page, "CountText")!.Text == "4 of 4 items", "the browse bar counts the items: " + Named<TextBlock>(page, "CountText")!.Text);
        var headers = page.GetVisualDescendants().OfType<Button>().Select(b => b.Content as string).Where(t => t is "Name" or "Modified" or "Name ▲" or "Modified ▲").ToList();
        check(headers.Count == 2, "the table header has sortable Name and Modified columns: " + string.Join(", ", headers));
        var downloadSelected = Named<Button>(page, "DownloadSelectedButton")!;
        check(!downloadSelected.IsEnabled, "Download Selected is disabled until a file is selected");
        vm.Entries[0].IsSelected = true;
        check(downloadSelected.IsEnabled && vm.SelectedCount == 1, "Download Selected enables with a selection");
        vm.ClearSelectionCommand.Execute(null);
        Capture(window, output, "sources-list.png");
        await ShotsAsync(window, output, "sources", pump);

        // ---------- Layout: list and grid ----------
        var layout = Named<ContentControl>(page, "LayoutHost")!;
        layout.GetVisualDescendants().OfType<RadioButton>().First(r => Avalonia.Automation.AutomationProperties.GetName(r) == "Grid").IsChecked = true;
        await pump(() => false, 100);
        check(page.GridLayout && Named<ScrollViewer>(page, "ThumbnailScroll")!.IsVisible && !Named<Border>(page, "TablePanel")!.IsVisible, "the Grid layout shows thumbnail cards");
        Capture(window, output, "sources-grid.png");
        layout.GetVisualDescendants().OfType<RadioButton>().First(r => Avalonia.Automation.AutomationProperties.GetName(r) == "List").IsChecked = true;
        await pump(() => false, 100);
        check(!page.GridLayout && Named<Border>(page, "TablePanel")!.IsVisible, "the List layout returns to the table");
        check(File.ReadAllText(Path.Combine(AppPaths.DataDirectory, "SourceLayout.txt")).Trim() == "list", "the layout choice is saved");

        // ---------- Current-folder filter and empty states ----------
        vm.IsGlobalScope = false;
        vm.SearchText = "E10";
        await pump(() => vm.Entries.Count == 1, 3000);
        check(vm.Entries.Count == 1, "the toolbar search filters the open folder");
        vm.SearchText = "zzzz-none";
        await pump(() => vm.Entries.Count == 0, 3000);
        check(Named<StackPanel>(page, "BrowserEmpty")!.IsVisible && Named<TextBlock>(page, "BrowserEmptyTitle")!.Text == "No Matches", "no match shows the No Matches state");
        vm.SearchText = "";
        await pump(() => vm.Entries.Count == 4, 3000);

        // ---------- Inspector ----------
        await vm.OpenEntryCommand.ExecuteAsync(vm.Entries[0]);
        await pump(() => vm.Inspector.MetadataError is not null && !vm.Inspector.IsProbing, 15000);
        check(vm.ShowInspector && Named<Border>(window, "InspectorPanel")!.IsVisible && vm.Inspector.Selected?.Entry.Name == vm.Entries[0].Name, "clicking a video opens the inspector over the browser");
        vm.Inspector.Close();

        // ---------- Global search ----------
        vm.IsGlobalScope = true;
        vm.SearchText = "arrival";
        await pump(() => vm.GlobalResults.Count >= 2, 8000);
        check(vm.GlobalResults.Count == 2 && Named<TextBlock>(page, "BrowseTitle")!.Text == "Search Results" && !Named<ScrollViewer>(page, "SourceScroll")!.IsVisible,
            "Global search shows Search Results in place of the source grid");
        var fuzzy = Named<ToggleButton>(page, "FuzzyToggle")!;
        check(fuzzy.IsVisible && fuzzy.IsChecked == true && Named<TextBlock>(page, "CountText")!.Text!.StartsWith("2 matching videos"), "Fuzzy is on and the count reads matching videos: " + Named<TextBlock>(page, "CountText")!.Text);
        var scope = Named<ContentControl>(page, "ScopeHost")!.GetVisualDescendants().OfType<RadioButton>().ToList();
        check(scope.Count == 2 && scope.First(s => Avalonia.Automation.AutomationProperties.GetName(s) == "All sources").IsChecked == true, "the scope control shows All sources selected");
        vm.InspectResultCommand.Execute(vm.GlobalResults[0]);
        check(vm.ShowInspector, "a Global result opens the inspector");
        Capture(window, output, "sources-global.png");
        vm.Inspector.Close();
        vm.SearchText = "";
        await pump(() => false, 150);
        check(Named<ScrollViewer>(page, "SourceScroll")!.IsVisible && page.ShowingBrowser, "clearing Global search brings the grid and the browser back");

        // ---------- Back to the grid ----------
        Named<Button>(page, "BackToSources")!.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => false, 100);
        check(!page.ShowingBrowser, "the Sources crumb shows the grid alone");
        vm.IsGlobalScope = true;
        vm.Section = ShellSection.Home;
    }
}
