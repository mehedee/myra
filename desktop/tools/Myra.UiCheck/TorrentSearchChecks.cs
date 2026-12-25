using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Interactivity;
using Avalonia.VisualTree;
using Myra.App.Pages;
using Myra.App.Services;
using Myra.App.Torrents;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core.Torrents;
using static PageCheckSupport;

/// Checks for the torrent Search tab, the indexer settings and Add Search Indexer (MYRA_SEARCH_ONLY=1).
/// Every request is answered by the stub handler.
internal static class TorrentSearchChecks
{
    public static async Task RunAsync(MainWindow window, MainViewModel vm, AppServices services, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        var transfers = vm.Transfers;
        var service = services.Torrents;
        var discovery = service.Discovery;
        var handler = Handler;
        var start = handler.Requests.Count;
        int Sent(string host) => handler.Requests.Skip(start).Count(u => u.Host == host);
        vm.Dialogs = new NullAppDialogs();
        vm.Section = ShellSection.Transfers;
        await transfers.EnsureLoadedAsync();
        transfers.ShowTabCommand.Execute(TransfersTab.Discover);
        await pump(() => false, 250);
        var page = window.GetVisualDescendants().OfType<TransfersPage>().First();
        async Task Settle() => await pump(() => false, 180);
        var view = Named<ContentControl>(page, "DiscoverPanel")!;
        IEnumerable<T> All<T>(Avalonia.Visual? root = null) where T : Control => (root ?? view).GetVisualDescendants().OfType<T>().Where(c => c.IsEffectivelyVisible);
        bool Says(string text, Avalonia.Visual? root = null) => All<TextBlock>(root).Any(t => t.Text?.Contains(text) == true);
        Button Act(string name) => All<Button>().First(b => b.Content as string == name || Avalonia.Automation.AutomationProperties.GetName(b) == name);
        void Click(Button button) => button.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        ToggleButton Chip(string name) => All<ToggleButton>().First(c => Avalonia.Automation.AutomationProperties.GetName(c) == name);
        List<string> Rows() => ((IEnumerable<TorrentSearchResult>?)Named<ListBox>(view, "SearchResults")!.ItemsSource ?? []).Select(r => r.Title).ToList();
        async Task Search(string query)
        {
            Named<TextBox>(view, "SearchBox")!.Text = query;
            await Settle();
            Click(Act("Search"));
            await pump(() => transfers.Search.Phase == TorrentSearchPhase.Done, 8000);
            await Settle();
        }

        check(Says("Search from inside Myra") && Sent("index.example") + Sent("archive.org") == 0, "the Search tab starts idle and sends nothing");
        var jackett = discovery.AddSource("Jackett", "https://index.example/api", "SECRETKEY");
        var prowlarr = discovery.AddSource("Prowlarr", "https://down.example/api", "SECRETKEY");
        await Settle();
        Named<TextBox>(view, "SearchBox")!.Text = "s";
        await Settle();
        Click(Act("Search"));
        await Settle();
        check(Says("Type at least two characters") && Sent("index.example") == 0, "a one-letter search is refused without a request");

        await Search("Sintel");
        var titles = Rows();
        check(titles.Contains("Sintel 2010 1080p BluRay") && titles.Contains("Sintel") && titles.Count >= 22,
            $"results of Jackett, Internet Archive and Blender are merged ({titles.Count})");
        check(titles[0] == "Sintel 2010 1080p BluRay", "the best seeded result comes first: " + titles[0]);
        check(Says("Prowlarr did not respond. Showing results from 3 of 4 indexers.") && Says("Prowlarr: The indexer returned HTTP 500."), "the failed indexer is named with its reason");
        check(Chip("Prowlarr · offline").IsChecked == true && Named<Button>(view, "CancelSearchButton")!.IsVisible == false, "its chip says offline");
        check(!All<TextBlock>().Any(t => t.Text?.Contains("SECRET") == true), "no key or passkey is shown");
        await ShotsAsync(window, output, "torrent-search", pump);

        string? copied = null;
        var copy = vm.CopyText;
        vm.CopyText = text =>
        {
            copied = text;
            return Task.CompletedTask;
        };
        Click(All<Button>().First(b => Avalonia.Automation.AutomationProperties.GetName(b) == "Copy magnet link"));
        await pump(() => copied is not null, 2000);
        check(copied?.StartsWith("magnet:?xt=urn:btih:" + new string('e', 40)) == true && !copied.Contains("SECRET") && vm.ToastMessage == "Magnet link copied.",
            "Copy magnet link copies the hash link without the passkey");
        vm.CopyText = copy;

        var asked = Sent("index.example") + Sent("down.example") + Sent("archive.org");
        Click(Chip("720p"));
        await Settle();
        check(Rows().Count == 1 && Rows()[0].Contains("720p"), "the 720p filter keeps one release");
        Click(Chip("720p"));
        Named<ComboBox>(view, "MinimumSeeders")!.SelectedIndex = 5;
        Click(Chip("480p"));
        await Settle();
        check(Rows().Count == 0 && Says("No matches for “Sintel”"), "filters that match nothing say so");
        Click(Act("Reset filters"));
        await Settle();
        check(Rows().Count == titles.Count && Sent("index.example") + Sent("down.example") + Sent("archive.org") == asked, "Reset filters restores the list without a request");

        var before = (Sent("index.example"), Sent("down.example"));
        Click(Act("Retry"));
        await pump(() => Sent("down.example") > before.Item2 && transfers.Search.Phase == TorrentSearchPhase.Done, 8000);
        await Settle();
        check(Sent("index.example") == before.Item1 && Sent("down.example") == before.Item2 + 1, "Retry asks only the failed indexer");

        await Search("many");
        var realized = Named<ListBox>(view, "SearchResults")!.GetVisualDescendants().OfType<ListBoxItem>().Count();
        check(Rows().Count > 100 && realized is > 0 and < 40, $"{Rows().Count} results build {realized} rows");

        Click(Act("Manage indexers…"));
        await Settle();
        check(SettingsWindow.NextTab == SettingsTab.Torrents, "Manage indexers opens Settings on Torrents");

        // ---------- Settings: indexers and Add Search Indexer ----------
        var settings = new SettingsWindow(services.Store.Settings, services.PlayerState, services) { Width = 680, Height = 900 };
        settings.Show();
        await pump(() => false, 250);
        check(settings.SelectedTab == SettingsTab.Torrents && SettingsWindow.NextTab == SettingsTab.General, "the tab request is used once");
        check(Says("Reachable", settings) && Says("Offline", settings) && Says("index.example/api", settings), "each indexer shows its address and last health");
        Named<Button>(settings, "AddTorznab")!.BringIntoView();
        await ShotsAsync(settings, output, "torrent-indexers", pump);

        var requests = handler.Requests.Count;
        Click(Named<Button>(settings, "AddTorznab")!);
        await pump(() => settings.OwnedWindows.OfType<AddIndexerDialog>().Any(), 3000);
        var dialog = settings.OwnedWindows.OfType<AddIndexerDialog>().First();
        await Settle();
        TextBox Box(string name) => Named<TextBox>(dialog, name)!;
        Button In(string content) => dialog.GetVisualDescendants().OfType<Button>().First(b => b.Content as string == content);
        string Message() => Named<TextBlock>(dialog, "TorznabError")!.Text ?? "";
        Click(In("Use local Prowlarr"));
        check(Box("TorznabName").Text == "Prowlarr" && Box("TorznabEndpoint").Text == AddIndexerDialog.ProwlarrUrl && Box("TorznabKey").Text is null or "", "a preset fills the name and the local address only");
        Click(In("Add Indexer"));
        check(Message() == "An indexer with this name or address already exists.", "a duplicate name is refused: " + Message());
        Box("TorznabName").Text = "Second";
        Box("TorznabEndpoint").Text = "http://public.example/api";
        Click(In("Add Indexer"));
        check(Message().StartsWith("Use an HTTPS address"), "plain HTTP to another computer is refused");
        Box("TorznabEndpoint").Text = "https://index.example/second";
        Click(In("Test connection"));
        check(Message() == "Enter the API key from your indexer." && handler.Requests.Count == requests, "Test needs a key and sends nothing without one");
        Box("TorznabKey").Text = "SECRETKEY";
        Click(In("Test connection"));
        await pump(() => Message().StartsWith("Connected"), 5000);
        check(Message().Contains("capabilities: search, movies") && handler.Requests.Count == requests + 1, "Test connection asks once and reports: " + Message());
        await ShotsAsync(dialog, output, "torrent-add-indexer", pump);
        Click(In("Add Indexer"));
        await pump(() => !settings.OwnedWindows.OfType<AddIndexerDialog>().Any(), 3000);
        await Settle();
        var second = discovery.Sources.SingleOrDefault(s => s.Name == "Second");
        check(second is not null && services.Secrets.Read(second.SecretName) == "SECRETKEY" && Says("Second", settings) && !Says("SECRET", settings),
            "Add Indexer lists it and keeps the key in the secret store only");
        var toggle = settings.GetVisualDescendants().OfType<ToggleSwitch>().First(t => Avalonia.Automation.AutomationProperties.GetName(t) == "Second");
        toggle.IsChecked = false;
        await Settle();
        check(discovery.Indexers.First(i => i.Name == "Second").Enabled == false, "the switch turns an indexer off");
        settings.Close();

        foreach (var source in discovery.Sources) discovery.RemoveSource(source.Id);
        check(services.Secrets.Read(jackett.SecretName) == "" && services.Secrets.Read(prowlarr.SecretName) == "", "removing indexers deletes their keys");
        discovery.SetEnabled(TorrentIndexer.InternetArchiveId, false);
        discovery.SetEnabled(TorrentIndexer.BlenderId, false);
        await Settle();
        check(Says("No indexers turned on") && Rows().Count == 0 && !Says("did not respond"), "with every indexer off the tab says what to do");
        await ShotsAsync(window, output, "torrent-search-off", pump);
        discovery.SetEnabled(TorrentIndexer.InternetArchiveId, true);
        discovery.SetEnabled(TorrentIndexer.BlenderId, true);
        transfers.ShowTabCommand.Execute(TransfersTab.Transfers);
        vm.Section = ShellSection.Home;
    }
}
