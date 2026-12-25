using Avalonia.Controls;
using Avalonia.VisualTree;
using Myra.App.Pages;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;
using static PageCheckSupport;

/// Source health on the Sources cards, with one healthy and one failing loopback source.
internal static class HealthChecks
{
    public static async Task RunAsync(MainWindow window, MainViewModel vm, AppServices services, string output,
        Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        using var good = new ProviderChecks.PageServer();
        using var bad = new ProviderChecks.PageServer();
        good.Folder("/Cinema/", "Good.Film.2022.mkv");
        bad.Folder("/Archive/", "Saved.Film.2019.mkv");
        var added = new[]
        {
            new Category { Name = "Cinema", RootUrlString = good.Url + "Cinema/" },
            new Category { Name = "Archive", RootUrlString = bad.Url + "Archive/" },
        };
        var refresh = services.IndexRefresh;
        var policy = refresh.RetryPolicy;
        refresh.RetryPolicy = new IndexRetryPolicy(TimeSpan.FromSeconds(90), 2, TimeSpan.FromMinutes(30));
        await pump(() => !vm.IsIndexing, 30000);
        foreach (var category in added) vm.Categories.Add(category);
        services.Store.Save();

        async Task Refresh()
        {
            vm.RefreshIndexNowCommand.Execute(null);
            await pump(() => !vm.IsIndexing, 30000);
            await pump(() => false, 200);
        }

        vm.Section = ShellSection.Sources;
        await pump(() => false, 200);
        var page = window.GetVisualDescendants().OfType<SourcesPage>().First();
        page.ShowSources();
        SourceCard Card(string name) => window.GetVisualDescendants().OfType<SourceCard>().First(c => c.Summary.Name == name);
        string Health(string name) => Named<TextBlock>(Card(name), "SourceHealth")?.Text ?? "";

        await Refresh();
        check(Health("Cinema").StartsWith("Checked just now") && Health("Archive").StartsWith("Checked just now"),
            "health: both sources are checked: " + Health("Cinema") + " / " + Health("Archive"));

        bad.Down = true;
        await Refresh();
        check(Health("Cinema").StartsWith("Checked"), "health: the healthy source stays healthy");
        check(Card("Archive").Summary.Status == SourceStatus.Unavailable && Health("Archive").StartsWith("Retries in 2 min. ") && Health("Archive").Contains("503"),
            "health: the failing source shows its error and next retry: " + Health("Archive"));
        check(Card("Archive").Summary.TitleCount == 1, "health: a failing source keeps its saved title");
        await ShotsAsync(window, output, "health-sources", pump);

        // A manual refresh runs before the backoff has passed.
        bad.Down = false;
        await Refresh();
        check(Health("Archive").StartsWith("Checked just now"), "health: manual Refresh always checks: " + Health("Archive"));

        // The automatic retry recovers a source without any action.
        refresh.RetryPolicy = new IndexRetryPolicy(TimeSpan.FromSeconds(1), 2, TimeSpan.FromMinutes(30));
        bad.Down = true;
        await Refresh();
        bad.Down = false;
        await pump(() => !vm.IsIndexing && Health("Archive").StartsWith("Checked"), 20000);
        check(Health("Archive").StartsWith("Checked"), "health: the automatic retry recovers the source: " + Health("Archive"));

        refresh.RetryPolicy = policy;
        foreach (var category in added) vm.Categories.Remove(category);
        services.Store.Save();
        vm.RefreshIndex(manual: false, IndexRefreshMode.Selected, []);
        await pump(() => !vm.IsIndexing, 30000);
    }
}
