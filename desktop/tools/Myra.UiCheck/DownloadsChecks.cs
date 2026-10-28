using Avalonia.Controls;
using Avalonia.Interactivity;
using Avalonia.VisualTree;
using Myra.App.Chrome;
using Myra.App.Pages;
using Myra.App.Views;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.Core;
using static PageCheckSupport;

/// The Downloaded page (the aria2 queue, torrent transfers and the Offline Library, with the bottom footer gone) and
/// the toolbar Downloads popover.
internal static class DownloadsChecks
{
    public static async Task RunAsync(MainWindow window, MainViewModel vm, AppServices services, string data, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var store = services.Store;
        var savedBatches = store.Batches.ToList();
        store.Batches.Clear();
        var now = DateTimeOffset.Now;
        var active = new DownloadBatch { Title = "Fixture Movie.mkv", Status = TransferStatus.Active, TotalBytes = 800_000_000, CompletedBytes = 200_000_000, DownloadSpeed = 4_000_000 };
        var paused = new DownloadBatch { Title = "Paused Series", Status = TransferStatus.Paused, TotalBytes = 100_000_000, CompletedBytes = 10_000_000 };
        var failed = new DownloadBatch { Title = "Broken Download", Status = TransferStatus.Failed, ErrorMessage = "Source unreachable", TotalBytes = 1000 };
        var finished = new DownloadBatch { Title = "Finished Film.mkv", Status = TransferStatus.Completed, TotalBytes = 50_000_000, CompletedBytes = 50_000_000, CompletedAt = now };
        var old = new DownloadBatch { Title = "Old Film.mkv", Status = TransferStatus.Completed, TotalBytes = 1000, CompletedBytes = 1000, CreatedAt = now.AddDays(-3), CompletedAt = now.AddDays(-3) };
        foreach (var batch in new[] { active, paused, failed, finished, old }) store.Batches.Add(batch);

        // A running torrent next to the HTTP downloads.
        var service = services.Torrents;
        await vm.Transfers.EnsureLoadedAsync();
        await service.ImportTorrentFileAsync(Path.Combine(data, "torrent-fixtures", "Fixture Show.torrent"));
        var show = service.Jobs.Single();
        await service.DownloadAsync(show.Identity, TorrentFileFirst(show));
        vm.Transfers.Refresh();

        vm.Dialogs = new NullAppDialogs();
        vm.Section = ShellSection.Downloads;
        await pump(() => false, 300);
        var page = window.GetVisualDescendants().OfType<DownloadsPage>().First();
        var progress = Named<ContentControl>(page, "ProgressHost")!;
        IEnumerable<string?> Texts(Control root) => root.GetVisualDescendants().OfType<TextBlock>().Where(t => t.IsEffectivelyVisible).Select(t => t.Text);

        // ---------- In Progress ----------
        check(page.Segment == DownloadsSegment.InProgress && Named<ScrollViewer>(page, "ProgressScroll")!.IsVisible && !Named<Control>(page, "OfflinePage")!.IsVisible, "Downloaded opens on In Progress");
        var rows = Texts(progress).ToList();
        check(new[] { "Fixture Movie.mkv", "Paused Series", "Broken Download", "Fixture Show" }.All(rows.Contains), "the queue and the torrent share one list: " + string.Join(", ", rows.Where(r => r is not null && r.Length > 12)));
        check(Texts(progress).Count(t => t == "HTTP") == 3 && Texts(progress).Count(t => t == "TORRENT") == 1, "rows carry an HTTP or Torrent tag");
        check(rows.Contains("Downloading") && rows.Contains("Paused") && rows.Contains("Failed") && rows.Any(r => r?.StartsWith("190") == true || r?.Contains("MB of") == true), "rows show their status pill and byte progress");
        check(rows.Contains("Source unreachable"), "a failed row shows the error");
        var buttonNames = progress.GetVisualDescendants().OfType<Button>().Select(b => Avalonia.Automation.AutomationProperties.GetName(b)).ToList();
        check(new[] { "Pause", "Cancel", "Resume", "Retry", "Remove Files…", "Delete from Queue…" }.All(buttonNames.Contains), "rows offer the controls of their status: " + string.Join(", ", buttonNames.Distinct()));
        var completedSection = Named<StackPanel>(page, "CompletedTodaySection");
        check(completedSection is not null && Texts(completedSection).Contains("Finished Film.mkv") && !Texts(page).Contains("Old Film.mkv") && Texts(completedSection).Contains("Completed Today"),
            "Completed Today lists only what finished today");
        check(window.Content is Grid { RowDefinitions.Count: 2 } && !window.GetVisualDescendants().OfType<TextBlock>().Any(t => t.Text == "Clear completed"), "the bottom download footer is gone");
        check(Named<TextBlock>(page, "StorageText")!.Text!.Contains("Saving to"), "the header shows free space and the save folder: " + Named<TextBlock>(page, "StorageText")!.Text);
        check(window.GetVisualDescendants().OfType<TextBox>().All(t => t.Watermark != "Find a downloaded title"), "the in-view search box is gone");
        check(vm.ToolbarActions.Select(a => a.Title).SequenceEqual(["Pause All", "Clear Completed"]) && vm.ToolbarActions.All(a => a.IsEnabled), "the toolbar keeps Pause All and Clear Completed");

        // The toolbar search is Offline.Query and narrows both the queue and the torrents.
        vm.ToolbarSearchText = "fixture";
        await pump(() => false, 200);
        var filtered = Texts(progress).ToList();
        check(vm.Offline.Query == "fixture" && filtered.Contains("Fixture Movie.mkv") && filtered.Contains("Fixture Show") && !filtered.Contains("Paused Series") && !Texts(page).Contains("Finished Film.mkv"),
            "the toolbar search narrows the queue and the torrents");
        vm.ToolbarSearchText = "no-such-download";
        await pump(() => false, 200);
        check(Named<StackPanel>(page, "EmptyState")!.IsVisible, "a search with no match shows the empty state");
        vm.ToolbarSearchText = "";
        await pump(() => false, 200);
        Capture(window, output, "downloads-progress.png");
        await ShotsAsync(window, output, "downloads", pump);

        // ---------- Library ----------
        page.ShowSegment(DownloadsSegment.Library);
        await pump(() => false, 300);
        check(Named<Control>(page, "OfflinePage")!.IsVisible && !Named<ScrollViewer>(page, "ProgressScroll")!.IsVisible && Texts(page).Contains("Offline Library"), "the Library segment shows the Offline Library");
        await ShotsAsync(window, output, "downloads-library", pump);
        page.ShowSegment(DownloadsSegment.InProgress);

        // ---------- Popover ----------
        vm.Section = ShellSection.Sources;
        var overview = vm.DownloadOverview;
        check(overview.HasDownloads && overview.Rows.Count == 3 && overview.Rows.Select(r => r.Tag).OrderBy(t => t).SequenceEqual(["HTTP", "HTTP", "Torrent"])
            && overview.TotalBytes > 0 && overview.Percent is > 0 and < 100 && overview.Summary.StartsWith("3 downloads · "),
            $"the overview counts the running downloads: {overview.Summary}, {overview.Rows.Count} rows");
        check(!overview.Rows.Any(r => r.Title is "Broken Download" or "Finished Film.mkv"), "failed and completed downloads are not running downloads");
        var ring = window.GetVisualDescendants().OfType<DownloadsRingButton>().First();
        await pump(() => false, 100);
        check(ring.IsVisible, "the toolbar ring shows while downloads run");
        ring.ShowPopover();
        await pump(() => ring.PopoverContent is not null, 2000);
        var popover = ring.PopoverContent!;
        var popoverText = popover.GetVisualDescendants().OfType<TextBlock>().Select(t => t.Text).ToList();
        check(popover is DownloadsPopoverView && popoverText.Contains("Downloads") && popoverText.Contains(overview.Summary) && popoverText.Contains("Fixture Movie.mkv")
            && popoverText.Contains("Fixture Show") && popoverText.Contains("HTTP") && popoverText.Contains("TORRENT"), "the popover lists every running download with its tag: " + string.Join(", ", popoverText.Where(t => t?.Length > 5)));
        check(popoverText.Any(t => t?.Contains("Paused") == true) && popoverText.Any(t => t?.Contains("MB of") == true), "popover rows show progress and a paused marker");
        popover.GetVisualDescendants().OfType<Button>().First(b => b.Name == "ShowAllDownloads").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => false, 100);
        check(vm.Section == ShellSection.Downloads, "Show All Downloads opens the Downloaded page");
        ring.HidePopover();
        var shot = new Window { Width = 380, SizeToContent = SizeToContent.Height, Content = new Border { Padding = new Avalonia.Thickness(14), Child = new DownloadsPopoverView(vm.DownloadOverview, () => { }) } };
        shot.Show();
        await pump(() => false, 200);
        await ShotsAsync(shot, output, "popover", pump);
        shot.Close();

        // ---------- Back to a quiet queue ----------
        await vm.Transfers.RemoveAsync(show.Id, deleteData: false);
        store.Batches.Clear();
        foreach (var batch in savedBatches) store.Batches.Add(batch);
        await pump(() => false, 200);
        check(!vm.DownloadOverview.HasDownloads || vm.DownloadOverview.Rows.All(r => r.Tag == "HTTP"), "the overview drops removed downloads");
        vm.Section = ShellSection.Home;
    }

    private static int TorrentFileFirst(Myra.Core.Torrents.TorrentJob job) => Myra.Core.Torrents.TorrentFile.DefaultSelection(job.Files)!.Index;
}
