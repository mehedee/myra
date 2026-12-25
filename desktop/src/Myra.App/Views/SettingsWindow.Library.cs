using Avalonia.Controls;
using Myra.App.Controls;
using Myra.Core;

namespace Myra.App.Views;

// Library: the index (mode, Index Management) and the Personal Library.
public partial class SettingsWindow
{
    private static readonly (IndexingMode Mode, string Label)[] IndexingChoices =
        [(IndexingMode.Balanced, "Balanced"), (IndexingMode.LowImpact, "Low impact")];

    private void BuildLibrary()
    {
        var page = Page(SettingsTab.Library);
        var settings = _settings;

        var providers = new SettingsGroup("Providers", "Choose folders from one or more servers. Manage saved directories in Sources.");
        var add = new Button { Name = "AddProviderButton", Content = "Add a Provider", Classes = { "accent" }, IsEnabled = _services is not null };
        add.Click += async (_, _) =>
        {
            if (Owner?.DataContext is ViewModels.MainViewModel main)
                await new ProviderWindow(main.AddProvider).ShowDialog(this);
        };
        providers.Add(new SettingsRow("Web directories", "Apache, h5ai or a page linking to directories", add));
        page.Children.Add(providers);

        var index = new SettingsGroup("Library index",
            "Balanced scans two folders at a time. Low Impact scans one; playback also reduces concurrency. "
            + "Home loads your saved library first. Only due folders are checked automatically, using their daily, weekly, or manual schedule.");
        index.Add(new SettingsRow("Indexing", "How hard the scheduled refresh works", SettingsSelect.Create("Indexing",
            IndexingChoices.Select(c => new SettingsOption<IndexingMode>(c.Mode, c.Label)).ToList(), settings.IndexingMode, mode => settings.IndexingMode = mode)));
        var management = new Button { Content = "Open…" };
        management.IsEnabled = _services is not null;
        management.Click += async (_, _) =>
        {
            if (_services is not null) await new IndexManagementWindow(_services).ShowDialog(this);
        };
        index.Add(new SettingsRow("Index Management", "Choose folders, schedules and full rescans", management));
        page.Children.Add(index);

        var personal = new SettingsGroup("Personal Library",
            "Export or import your watchlist, collections, history and playback positions as a macOS-compatible JSON file.");
        var export = new Button { Content = "Export / Import…", IsEnabled = _services is not null };
        export.Click += async (_, _) =>
        {
            if (_services is not null) await new PersonalLibraryDialog(_services).ShowDialog(this);
        };
        personal.Add(new SettingsRow("Personal Library", "Watchlist, collections and history", export));
        page.Children.Add(personal);
    }
}
