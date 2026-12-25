using System.Net;
using System.Net.Sockets;
using System.Text;
using Avalonia.Controls;
using Avalonia.Interactivity;
using Avalonia.VisualTree;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;

/// Add a Provider against two loopback listing servers: discovery, selection, exclusions, verify, save and index.
internal static class ProviderChecks
{
    /// A loopback server that serves fixed HTML pages by path.
    internal sealed class PageServer : IDisposable
    {
        private readonly HttpListener _listener = new();
        public Dictionary<string, string> Pages { get; } = [];
        public List<string> Requests { get; } = [];
        public Uri Url { get; }
        public bool Down { get; set; }

        public PageServer()
        {
            var probe = new TcpListener(IPAddress.Loopback, 0);
            probe.Start();
            var port = ((IPEndPoint)probe.LocalEndpoint).Port;
            probe.Stop();
            Url = new Uri($"http://127.0.0.1:{port}/");
            _listener.Prefixes.Add(Url.AbsoluteUri);
            _listener.Start();
            _ = Task.Run(async () =>
            {
                while (_listener.IsListening)
                {
                    try
                    {
                        var context = await _listener.GetContextAsync();
                        var path = context.Request.Url!.AbsolutePath;
                        lock (Requests) Requests.Add(path);
                        var found = Pages.TryGetValue(path, out var page) && !Down;
                        context.Response.StatusCode = found ? 200 : Down ? 503 : 404;
                        context.Response.ContentType = "text/html";
                        var body = Encoding.UTF8.GetBytes(found ? page! : "");
                        context.Response.ContentLength64 = body.Length;
                        await context.Response.OutputStream.WriteAsync(body);
                        context.Response.Close();
                    }
                    catch (Exception error) when (error is HttpListenerException or ObjectDisposedException or InvalidOperationException or IOException)
                    {
                    }
                }
            });
        }

        public void Folder(string path, params string[] hrefs) => Pages[path] =
            "<h1>Index of " + path + "</h1><a href=\"../\">Parent Directory</a>" + string.Concat(hrefs.Select(h => $"<a href=\"{h}\">{Uri.UnescapeDataString(h.TrimEnd('/'))}</a>"));

        public void Dispose() => _listener.Close();
    }

    public static async Task RunAsync(MainWindow window, MainViewModel vm, AppServices services, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        using var portal = new PageServer();
        using var media = new PageServer();
        portal.Pages["/"] = $"""
            <h1>Our servers</h1>
            <a href="/Documentaries/">Documentaries</a>
            <a href="{media.Url}Films/">Films</a>
            <a href="{media.Url}Shows/">Shows</a>
            """;
        portal.Folder("/Documentaries/", "Nature.Film.2020.mkv");
        media.Folder("/Films/", "1999/", "Trailers/", "Kept.Movie.2021.mkv");
        media.Folder("/Films/1999/", "Old.Movie.1999.mkv");
        media.Folder("/Films/Trailers/", "Teaser.2021.mkv");
        media.Folder("/Shows/", "Pilot.S01E01.mkv");

        await pump(() => !vm.IsIndexing, 30000);
        var before = vm.Categories.Select(c => c.Id).ToHashSet();

        var settings = new SettingsWindow(services.Store.Settings, services.PlayerState, services);
        settings.Show(window);
        settings.SelectTab(SettingsTab.Library);
        await pump(() => false, 100);
        check(PageCheckSupport.Named<Button>(settings, "AddProviderButton") is { IsEnabled: true }
              && settings.GroupTitles(SettingsTab.Library)[0] == "Providers", "settings: Library offers Add a Provider");
        await PageCheckSupport.ShotsAsync(settings, output, "provider-settings", pump);
        settings.Close();

        var dialog = new ProviderWindow(vm.AddProvider);
        dialog.Show(window);
        await pump(() => false, 100);
        T Find<T>(string name) where T : Control => PageCheckSupport.Named<T>(dialog, name)!;
        void Click(Control control) => control.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        async Task Settle()
        {
            await pump(() => dialog.Job.IsCompleted, 20000);
            await pump(() => false, 100);
        }
        CheckBox? Box(string name) => dialog.GetVisualDescendants().OfType<CheckBox>()
            .FirstOrDefault(b => Avalonia.Automation.AutomationProperties.GetName(b) == name);
        Button? Browse(string name) => dialog.GetVisualDescendants().OfType<Button>()
            .FirstOrDefault(b => Avalonia.Automation.AutomationProperties.GetName(b) == "Browse " + name);

        var address = Find<TextBox>("ProviderAddress");
        check(!Find<Button>("ProviderNext").IsEnabled, "provider: Discover needs an address");
        address.Text = "https://user:secret@example.invalid/";
        await pump(() => false, 60);
        Click(Find<Button>("ProviderNext"));
        await Settle();
        check(Find<TextBlock>("ProviderProblem") is { IsVisible: true } bad && bad.Text!.Contains("not a valid HTTP URL"),
            "provider: an address with credentials is refused");

        address.Text = portal.Url.AbsoluteUri;
        await pump(() => false, 60);
        Click(Find<Button>("ProviderNext"));
        await Settle();
        check(Box("Documentaries") is not null && Box("Films") is null, "provider: this server's folders come first");
        dialog.GetVisualDescendants().OfType<RadioButton>()
            .First(b => Avalonia.Automation.AutomationProperties.GetName(b)?.StartsWith("Other servers") == true).IsChecked = true;
        await pump(() => false, 100);
        check(Box("Films") is not null && Box("Shows") is not null, "provider: folders of the linked server are listed");
        check(!media.Requests.Any(), "provider: discovery contacts only the typed address");

        Click(Browse("Films")!);
        await Settle();
        check(Box("1999") is not null && Box("Trailers") is not null, "provider: expanding a folder loads its subfolders");
        Click(Box("Films")!);
        await pump(() => false, 60);
        Click(Box("Trailers")!);
        await pump(() => false, 60);
        check(Box("Films")!.IsChecked is null, "provider: a partly excluded folder shows as mixed");
        check(Find<TextBlock>("ProviderCount").Text == "1 directory · 1 server", "provider: count " + Find<TextBlock>("ProviderCount").Text);
        await PageCheckSupport.ShotsAsync(dialog, output, "provider-pick", pump);

        Click(Find<Button>("ProviderNext"));
        await pump(() => false, 100);
        var review = dialog.GetVisualDescendants().OfType<SelectableTextBlock>().Select(t => t.Text).ToList();
        check(review.SequenceEqual(["/Films/", "Exclude /Films/Trailers/"]), "provider: review lists the exclusion: " + string.Join(", ", review));
        await PageCheckSupport.ShotsAsync(dialog, output, "provider-review", pump);

        // One failing folder saves nothing.
        media.Down = true;
        Click(Find<Button>("ProviderNext"));
        await Settle();
        check(vm.Categories.Count == before.Count && Find<TextBlock>("ProviderProblem").Text!.Contains("503"),
            "provider: a failed check saves no source");
        await PageCheckSupport.ShotsAsync(dialog, output, "provider-error", pump);
        media.Down = false;
        media.Requests.Clear();

        var closed = false;
        dialog.Closed += (_, _) => closed = true;
        Click(Find<Button>("ProviderNext"));
        await Settle();
        await pump(() => !vm.IsIndexing, 30000);
        var added = vm.Categories.Where(c => !before.Contains(c.Id)).ToList();
        check(closed && added.Count == 1 && added[0].ExcludedDirectories == media.Url + "Films/Trailers/",
            "provider: the verified source is saved with its exclusion");
        var names = services.Index.Inventory().Where(v => added.Any(c => c.Id == v.Media.CategoryId)).Select(v => v.Media.Entry.Name).Order().ToList();
        check(names.SequenceEqual(["Kept.Movie.2021.mkv", "Old.Movie.1999.mkv"]), "provider: indexed without the excluded folder: " + string.Join(", ", names));
        check(!media.Requests.Contains("/Films/Trailers/"), "provider: the excluded folder is never requested");
        check(AppStore.Load(services.Store.FilePath).Categories.Any(c => c.ExcludedDirectories is not null), "provider: the exclusion survives a restart");

        foreach (var category in added) vm.Categories.Remove(category);
        services.Store.Save();
        vm.RefreshIndex(manual: false, IndexRefreshMode.Selected, []);
        await pump(() => !vm.IsIndexing, 30000);
    }
}
