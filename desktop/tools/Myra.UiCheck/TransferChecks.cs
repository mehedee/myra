using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Interactivity;
using Avalonia.VisualTree;
using Myra.App.Chrome;
using Myra.App.Controls;
using Myra.App.Pages;
using Myra.App.Views;
using Myra.App.Services;
using Myra.App.Torrents;
using Myra.App.ViewModels;
using Myra.Core;
using Myra.Core.Torrents;
using static PageCheckSupport;

/// The Transfers page and the torrent flow: the one-time consent before any networking, magnet validation, import from a
/// file or a discovery result, the Play / Download choice, the transfer controls, discovery, the badge and the toolbar commands.
/// The torrent service is isolated (loopback only) and discovery uses a stub that counts requests.
internal static class TransferChecks
{
    public static async Task RunAsync(MainWindow window, MainViewModel vm, AppServices services, string data, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var transfers = vm.Transfers;
        var service = services.Torrents;
        var handler = Handler;
        var work = Path.Combine(data, "torrent-fixtures");
        Directory.CreateDirectory(work);
        vm.Dialogs = new NullAppDialogs();
        vm.Confirm = _ => Task.FromResult(true);
        vm.Section = ShellSection.Transfers;
        await transfers.EnsureLoadedAsync();
        await pump(() => false, 150);
        var page = window.GetVisualDescendants().OfType<TransfersPage>().First();
        async Task Settle() => await pump(() => false, 150);
        string Text(string name) => Named<TextBlock>(page, name)?.Text ?? "";
        bool Shown(string name) => Named<Control>(page, name)?.IsVisible == true && Named<Control>(page, name)!.IsEffectivelyVisible;

        // ---------- Before consent ----------
        check(service.Ready && !service.HasConsent && !service.NetworkingActive && transfers.ShowEmpty, "Transfers opens its storage without consent and without networking");
        check(Shown("EmptyState") && Shown("AddBar") && Text("PrivacyHint").Contains("Networking starts only when you add a link"), "an empty Transfers page shows the add bar, the privacy hint and the empty state");
        check(vm.Availability(MyraCommand.OpenTorrentLink).IsEnabled && vm.Availability(MyraCommand.ImportTorrentFile).IsEnabled && vm.OpenTorrentLinkHandler is not null && vm.ImportTorrentFileHandler is not null,
            "the two torrent commands are enabled by the hooks");

        await ShotsAsync(window, output, "transfers-empty", pump);

        // Magnet validation errors come before any consent.
        transfers.LinkText = "magnet:?xt=urn:btih:invalid";
        await transfers.AddLinkCommand.ExecuteAsync(null);
        await Settle();
        check(transfers.Error?.Contains("valid BitTorrent identity") == true && Shown("ErrorBar") && Text("ErrorText").Contains("valid BitTorrent identity") && !transfers.ConsentSheetVisible,
            "an invalid magnet shows the identity error and no consent sheet: " + transfers.Error);
        transfers.DismissErrorCommand.Execute(null);
        check(!transfers.HasError && !Shown("ErrorBar"), "the error bar dismisses");
        transfers.LinkText = "just some words";
        await transfers.AddLinkCommand.ExecuteAsync(null);
        check(transfers.Error?.Contains("magnet link") == true, "text that is not a link says what to paste: " + transfers.Error);
        transfers.DismissErrorCommand.Execute(null);
        check(transfers.CanAddLink && Named<Button>(page, "ContinueButton")!.IsEnabled, "Continue enables with text in the add bar");
        transfers.LinkText = "";
        check(!Named<Button>(page, "ContinueButton")!.IsEnabled, "Continue is disabled for an empty add bar");

        // A valid magnet asks for consent first and starts nothing.
        transfers.LinkText = Magnet('a', "Fixture Film");
        await transfers.AddLinkCommand.ExecuteAsync(null);
        await Settle();
        check(transfers.ConsentSheetVisible && Shown("ConsentSheet") && Text("ConsentNotice") == TorrentConsent.Notice,
            "a magnet without consent opens the one-time sheet with the privacy notice");
        check(!service.HasConsent && service.Jobs.Count == 0 && !service.NetworkingActive && handler.Requests.Count == 0 && transfers.LinkText == "",
            "nothing is stored or started while the sheet is open");
        check(Text("ConsentStatus") == TorrentConsent.NotAccepted && Named<Button>(page, "ConsentAllow")!.IsVisible && Named<Button>(page, "ConsentDecline")!.IsVisible
            && !Named<Button>(page, "ConsentWithdraw")!.IsVisible, "the sheet offers Not Now and Allow and Continue");
        await ShotsAsync(window, output, "transfers-consent", pump);
        transfers.DeclineConsentCommand.Execute(null);
        await Settle();
        check(!transfers.ConsentSheetVisible && service.ConsentRequest is null && service.Jobs.Count == 0 && !service.HasConsent && !service.NetworkingActive,
            "Not Now closes the sheet and drops the link");

        // A .torrent file waits for consent the same way.
        var showFile = Path.Combine(work, "Fixture Show.torrent");
        File.WriteAllBytes(showFile, TorrentBytes("Fixture Show", [
            (["Season 1", "Fixture.Show.S01E02.mkv"], 4_000_000), (["Season 1", "Fixture.Show.S01E01.mkv"], 3_000_000), (["notes.txt"], 10)]));
        var pickCalls = 0;
        transfers.PickTorrentFile = () =>
        {
            pickCalls++;
            return Task.FromResult<string?>(showFile);
        };
        var linkRaised = 0;
        transfers.FocusLinkRequested += () => linkRaised++;
        vm.Section = ShellSection.Home;
        vm.Post(MyraCommand.OpenTorrentLink);
        check(vm.Section == ShellSection.Transfers && linkRaised == 1, "Open Torrent Link goes to Transfers and focuses the add bar");
        vm.Section = ShellSection.Home;
        vm.Post(MyraCommand.ImportTorrentFile);
        await pump(() => transfers.ConsentSheetVisible, 3000);
        check(vm.Section == ShellSection.Transfers && pickCalls == 1 && transfers.ConsentSheetVisible && service.ConsentRequest?.TorrentData is not null && service.Jobs.Count == 0,
            "Import .torrent File picks a file, goes to Transfers, and asks for consent before listing it");

        // A discovery result: no request is made until consent.
        transfers.DeclineConsentCommand.Execute(null);
        transfers.ShowTabCommand.Execute(TransfersTab.Discover);
        await Settle();
        var openResults = transfers.DiscoveryResults.Select(r => r.Title).ToList();
        check(openResults.SequenceEqual(["Big Buck Bunny", "Cosmos Laundromat", "Sintel", "Tears of Steel"]) && Shown("DiscoverPanel"), "Discover lists the four Open Movies: " + string.Join(", ", openResults));
        var chips = Named<ContentControl>(page, "ChipsHost")!.GetVisualDescendants().OfType<ToggleButton>().Select(c => Avalonia.Automation.AutomationProperties.GetName(c)).ToList();
        check(chips.SequenceEqual(["Open Movies", "Internet Archive"]), "provider chips: " + string.Join(", ", chips));
        transfers.DiscoveryQuery = "sin";
        await transfers.SearchCommand.ExecuteAsync(null);
        await Settle();
        check(transfers.DiscoveryResults.Count == 1 && transfers.DiscoveryResults[0].Title == "Sintel" && handler.Requests.Count == 0, "Open Movies filters locally without a request");
        var sintel = transfers.DiscoveryResults[0];
        handler.SintelTorrent = TorrentBytes("Sintel", [(["Sintel.mp4"], 5_000_000)]);
        await transfers.ImportDiscoveryAsync(sintel);
        await Settle();
        check(transfers.ConsentSheetVisible && handler.Requests.Count == 0 && service.Jobs.Count == 0, "Play on a discovery result asks for consent before fetching its torrent");
        transfers.DeclineConsentCommand.Execute(null);
        check(!transfers.ConsentSheetVisible && handler.Requests.Count == 0, "declining fetches nothing");

        // ---------- Consent given: import, choose ----------
        await transfers.ImportFileCommand.ExecuteAsync(null);
        await pump(() => transfers.ConsentSheetVisible, 3000);
        await transfers.GrantConsentCommand.ExecuteAsync(null);
        await Settle();
        check(service.HasConsent && !transfers.ConsentSheetVisible && File.Exists(Path.Combine(data, "TorrentData", "Consent.json")), "Allow and Continue records the consent");
        var show = service.Jobs.Single();
        check(show.Name == "Fixture Show" && transfers.SheetVisible && transfers.SheetIdentity == show.Identity, "the pending file is imported and opens the Play / Download choice");
        check(!service.NetworkingActive && service.Rows.Single().State == "Paused — ready to resume", "listing the files starts no networking");
        var files = transfers.SheetFiles.Select(f => f.Title).ToList();
        check(files.SequenceEqual(["Season 1 · Episode 1", "Season 1 · Episode 2"]) && transfers.SelectedFileIndex == transfers.SheetFiles[0].Index, "the choice lists the episodes in order and selects the first: " + string.Join(", ", files));
        check(Shown("ChoiceSheet") && Text("SheetTitle") == "Fixture Show" && Named<Button>(page, "PlayNowButton")!.IsEnabled && Named<Button>(page, "DownloadButton")!.IsEnabled, "the sheet shows Play Now and Download for the selected file");
        check(!transfers.KeepAfterWatching && Named<CheckBox>(page, "KeepAfterWatching")!.IsChecked == false, "Keep after watching starts off");
        await ShotsAsync(window, output, "transfers-choice", pump);

        // Play Now streams the chosen episode through the player hook.
        TorrentPlayback? played = null;
        transfers.PlayHandler = p =>
        {
            played = p;
            return Task.CompletedTask;
        };
        int episode1 = transfers.SheetFiles[0].Index, episode2 = transfers.SheetFiles[1].Index;
        transfers.SelectFileCommand.Execute(transfers.SheetFiles[1]);
        check(transfers.SelectedFileIndex == episode2, "choosing another file selects it");
        await transfers.PlayNowCommand.ExecuteAsync(null);
        await Settle();
        check(played is not null && played.File.Index == episode2 && played.Url.Host == "127.0.0.1" && played.Url.Scheme == "http" && !transfers.SheetVisible,
            "Play Now opens a loopback stream URL for the chosen file: " + played?.Url);
        var searchResult = played!.ToSearchResult();
        check(searchResult.CategoryId == TorrentPlayback.CategoryId && searchResult.Entry.Url == played.Url && searchResult.CategoryName == "Torrents", "the stream converts to a player search result");
        check(service.IsTorrentStream(played.Url) && service.StreamingRow?.Id == show.Id && transfers.StreamingRow is not null, "the transfer is now streaming");
        await pump(() => Named<Border>(page, "NowStreamingCard") is not null, 3000);
        check(Named<Border>(page, "NowStreamingCard") is not null && Named<ProgressBar>(page, "StreamVerifiedBar") is not null && Named<Button>(page, "KeepCopyButton")!.IsEnabled,
            "the Now Streaming card shows the verified bar and Keep a Copy");
        transfers.ShowTabCommand.Execute(TransfersTab.Transfers);
        await Settle();
        var tabState = Named<ContentControl>(page, "TabHost")!.GetVisualDescendants().OfType<RadioButton>().Select(r => $"{Avalonia.Automation.AutomationProperties.GetName(r)}={r.IsChecked}").ToList();
        check(tabState.SequenceEqual(["Transfers=True", "Discover=False"]) && Shown("TransfersScroll") && !Shown("DiscoverPanel"), "the tab control follows the tab: " + string.Join(", ", tabState));
        await ShotsAsync(window, output, "transfers", pump);

        // The player adapter: resume points, the next episode and closing, without libVLC.
        var next = (TorrentPlayback?)null;
        var adapter = new TorrentPlayerAdapter(service, p =>
        {
            next = p;
            return Task.CompletedTask;
        });
        adapter.OnPositionSaved(searchResult, 42, 100);
        check(adapter.IsTorrentStream(searchResult), "the adapter recognises a torrent stream, so Home history skips it");
        await adapter.OnPlaybackEndedAsync(searchResult, autoplay: false, () => false);
        await Settle();
        check(next is null && service.IsTorrentStream(played.Url), "the last episode with autoplay off starts nothing");
        // Episode 1 resumes where it stopped and hands over to episode 2 when it ends.
        var first = await service.PlayAsync(show.Identity, episode1);
        check(first is not null && first.ResumeSeconds == 0, "a fresh episode starts at the beginning");
        adapter.OnPositionSaved(first!.ToSearchResult(), 42, 100);
        var again = await service.PlayAsync(show.Identity, first.File.Index);
        check(again is not null && Math.Abs(again.ResumeSeconds - 42) < 0.01, "the adapter saves the resume position: " + again?.ResumeSeconds);
        await adapter.OnPlaybackEndedAsync(again!.ToSearchResult(), autoplay: true, () => true);
        await Settle();
        check(next is not null && next.File.Index == episode2, "autoplay moves to the next episode");
        adapter.OnBackToLibrary();
        await pump(() => service.Jobs.Count == 0, 5000);
        check(service.Jobs.Count == 0 && !service.IsTorrentStream(played.Url), "stopping a stream that is not kept removes the torrent and its cache");
        await Settle();
        check(transfers.StreamingRow is null && transfers.ShowEmpty, "the page shows no transfers after that");

        // ---------- Discovery with consent: Play fetches the .torrent, then the choice opens ----------
        await transfers.ImportDiscoveryAsync(sintel);
        await pump(() => service.Jobs.Count == 1, 5000);
        await Settle();
        var sintelJob = service.Jobs.SingleOrDefault();
        check(handler.Requests.Count == 1 && handler.Requests[0].AbsoluteUri == "https://webtorrent.io/torrents/sintel.torrent" && sintelJob?.Name == "Sintel",
            "with consent, Play fetches only the chosen torrent file: " + string.Join(", ", handler.Requests));
        check(transfers.SheetVisible && transfers.SheetFiles.Count == 1 && transfers.SheetFiles[0].Title == "Sintel.mp4", "the choice opens for the imported torrent");

        // Download keeps the file and starts the transfer.
        transfers.KeepAfterWatching = false;
        await transfers.DownloadCommand.ExecuteAsync(null);
        await Settle();
        sintelJob = service.Jobs.Single();
        check(sintelJob.KeepDownload && sintelJob.SelectedFileIndex == 0 && !transfers.SheetVisible, "Download selects the file and keeps it in the cache");
        check(vm.ToastMessage?.StartsWith("Download started") == true, "a toast confirms the download: " + vm.ToastMessage);
        var row = service.Rows.Single();
        check(!row.IsComplete && !row.IsPaused && row.KeepDownload, "the transfer is listed as running and kept");
        check(vm.TransfersActiveCount == 1 && vm.NavItems.First(n => n.Section == ShellSection.Transfers).Badge == 1, "the Transfers badge counts the running transfer");
        var activeButtons = Named<ContentControl>(page, "ActiveHost")!.GetVisualDescendants().OfType<Button>().Select(b => Avalonia.Automation.AutomationProperties.GetName(b)).ToList();
        check(activeButtons.Contains("Pause") && activeButtons.Contains("Cancel") && activeButtons.Contains("Turn off Keep Download") && activeButtons.Contains("Remove from list (keeps cached files)")
            && !activeButtons.Contains("Remove and delete cached files…"), "the row has Pause, Cancel, Keep and Remove, and withholds delete while kept: " + string.Join(", ", activeButtons));

        // Controls through the row buttons.
        Button RowButton(string name) => Named<ContentControl>(page, "ActiveHost")!.GetVisualDescendants().OfType<Button>().First(b => Avalonia.Automation.AutomationProperties.GetName(b) == name);
        RowButton("Pause").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => service.Rows.Single().IsPaused, 5000);
        await Settle();
        check(service.Rows.Single().IsPaused && vm.TransfersActiveCount == 0 && Named<ContentControl>(page, "ActiveHost")!.GetVisualDescendants().OfType<Button>().Any(b => Avalonia.Automation.AutomationProperties.GetName(b) == "Resume"),
            "Pause stops the transfer and the row offers Resume; the badge clears");
        RowButton("Resume").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => !service.Rows.Single().IsPaused, 5000);
        check(!service.Rows.Single().IsPaused, "Resume restarts it");
        RowButton("Cancel").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => service.Rows.Single().State.StartsWith("Cancelled"), 5000);
        await Settle();
        check(service.Rows.Single().State == "Cancelled — cached files retained" && service.Rows.Single().IsPaused, "Cancel stops networking and keeps the cached files");
        // Remove with data is refused while the download is kept.
        await transfers.RemoveAsync(sintelJob.Id, deleteData: true);
        check(service.Jobs.Count == 1 && transfers.Error?.Contains("turn off Keep Download") == true, "removing the data of a kept download is refused: " + transfers.Error);
        transfers.DismissErrorCommand.Execute(null);
        await transfers.KeepAsync(sintelJob.Id, false);
        await Settle();
        check(!service.Jobs.Single().KeepDownload && Named<ContentControl>(page, "ActiveHost")!.GetVisualDescendants().OfType<Button>().Any(b => Avalonia.Automation.AutomationProperties.GetName(b) == "Remove and delete cached files…"),
            "turning Keep off allows Remove and delete");
        await transfers.RemoveAsync(sintelJob.Id, deleteData: false);
        await Settle();
        check(service.Jobs.Count == 0 && Directory.Exists(Path.Combine(data, "TorrentCache", "Cache")), "Remove without data drops the transfer and leaves the cache");
        await transfers.ClearUnusedCacheCommand.ExecuteAsync(null);
        await Settle();
        check(transfers.Error is null && vm.ToastMessage == "Unused torrent cache cleared.", "Clear Unused Cache runs without an error");

        // ---------- Magnet with consent, search, command line ----------
        transfers.LinkText = Magnet('b', "Resolving Film");
        await transfers.AddLinkCommand.ExecuteAsync(null);
        await Settle();
        var magnetJob = service.Jobs.Single();
        check(magnetJob.Name == "Resolving Film" && magnetJob.Files.Count == 0 && transfers.SheetVisible && transfers.SheetResolving && Text("SheetState") == "Resolving metadata…",
            "a magnet with consent is listed and the choice waits for its metadata: " + Text("SheetState"));
        transfers.CloseSheetCommand.Execute(null);
        check(!transfers.SheetVisible, "Close dismisses the choice");
        vm.ToolbarSearchText = "resolving";
        check(vm.TransfersSearchText == "resolving" && transfers.ActiveRows.Count == 1, "the toolbar search narrows the Active list");
        vm.ToolbarSearchText = "nothing-matches";
        check(transfers.ActiveRows.Count == 0, "a search with no match empties the Active list");
        vm.ToolbarSearchText = "";
        var chooseButtons = Named<ContentControl>(page, "ActiveHost")!.GetVisualDescendants().OfType<Button>().Select(b => b.Content as string).ToList();
        check(chooseButtons.Contains("Choose Video…"), "a transfer without a chosen file offers Choose Video…");
        await transfers.RemoveAsync(magnetJob.Id, deleteData: false);
        await Settle();
        check(service.Jobs.Count == 0, "the unresolved magnet is removed");

        check(TransfersViewModel.IsTorrentLink(Magnet('c', "x")) && TransfersViewModel.IsTorrentLink(showFile) && !TransfersViewModel.IsTorrentLink("movie.mkv") && !TransfersViewModel.IsTorrentLink("https://example.org/x.torrent"),
            "the command line routes magnet links and local .torrent files to Transfers, and other targets to the player");
        vm.Section = ShellSection.Home;
        vm.OpenTorrentTarget(showFile);
        await pump(() => service.Jobs.Count == 1 && transfers.SheetVisible, 5000);
        check(vm.Section == ShellSection.Transfers && service.Jobs.Single().Name == "Fixture Show" && transfers.SheetVisible, "a command-line .torrent opens the Transfers flow at the choice");
        await transfers.RemoveAsync(service.Jobs.Single().Id, deleteData: false);
        vm.Section = ShellSection.Home;
        vm.OpenTorrentTarget(Magnet('d', "Opened Link"));
        await pump(() => service.Jobs.Count == 1, 5000);
        check(vm.Section == ShellSection.Transfers && service.Jobs.Single().Name == "Opened Link", "a dropped or command-line magnet opens the same flow");
        await transfers.RemoveAsync(service.Jobs.Single().Id, deleteData: false);

        // ---------- Discovery: Internet Archive through the stub, Load More and failures ----------
        transfers.ShowTabCommand.Execute(TransfersTab.Discover);
        var source = service.Discovery.AddSource("Local Index", "http://127.0.0.1:9/api", "key");
        await Settle();
        check(transfers.Providers.Select(p => p.Title).SequenceEqual(["Open Movies", "Internet Archive", "All Sources", "Local Index"]), "a Torznab source adds All Sources and its own chip");
        transfers.DiscoveryQuery = "fixture";
        await transfers.SelectProviderCommand.ExecuteAsync("all");
        await pump(() => !transfers.DiscoverySearching && transfers.DiscoveryResults.Count >= 20 && transfers.DiscoveryFailures.Count >= 1, 8000);
        await Settle();
        check(transfers.DiscoveryResults.Count == 20 && transfers.DiscoveryHasMore && Shown("LoadMoreButton"), "Internet Archive results arrive with a Load More button");
        check(transfers.DiscoveryFailures.Any(f => f.StartsWith("Local Index unavailable")) && Named<ItemsControl>(page, "FailureList")!.IsVisible, "a failing source is named in the failure list: " + string.Join("; ", transfers.DiscoveryFailures));
        check(handler.Requests.All(r => r.Host is "archive.org" or "webtorrent.io" or "127.0.0.1"), "every discovery request went to the stub: " + string.Join(", ", handler.Requests.Select(r => r.Host).Distinct()));
        await ShotsAsync(window, output, "transfers-discover", pump);
        service.Discovery.RemoveSource(source.Id);
        service.Discovery.SelectedProvider = TorrentDiscovery.OpenProvider;
        transfers.ShowTabCommand.Execute(TransfersTab.Transfers);
        transfers.DiscoveryQuery = "";
        vm.Section = ShellSection.Home;
    }
}
