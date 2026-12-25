using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Platform.Storage;
using Myra.App.Controls;
using Myra.App.Services;
using Myra.Core;

namespace Myra.App.Views;

/// Settings tabs in display order (macOS MyraSettingsTab, with Discovery for credentials and AI).
public enum SettingsTab
{
    General,
    Library,
    Downloads,
    Playback,
    Discovery,
    Torrents,
    Data,
}

/// Settings window: seven tabs of grouped rows and one shared Save Settings action.
/// Changes to values apply as they are made, as on macOS. Save Settings also stores typed credentials and
/// writes everything to disk; Close does the same, so closing never loses an edit.
public partial class SettingsWindow : Window
{
    private static readonly (SettingsTab Tab, string Title, string Icon)[] TabInfo =
    [
        (SettingsTab.General, "General", "IconSettings"),
        (SettingsTab.Library, "Library", "IconStack"),
        (SettingsTab.Downloads, "Downloads", "IconDownload"),
        (SettingsTab.Playback, "Playback", "IconPlay"),
        (SettingsTab.Discovery, "Discovery", "IconSparkles"),
        (SettingsTab.Torrents, "Torrents", "IconTransfers"),
        (SettingsTab.Data, "Data", "IconShield"),
    ];

    private readonly AppSettings _settings;
    private readonly PlayerPersonalState _player;
    private readonly AppServices? _services;
    private readonly Dictionary<SettingsTab, StackPanel> _pages = [];
    private readonly Dictionary<SettingsTab, RadioButton> _tabs = [];
    /// Work done by Save Settings, in addition to the settings file: typed credentials. Each returns an error message, or null.
    private readonly List<Func<string?>> _pendingSaves = [];

    public SettingsWindow() : this(new AppSettings(), new PlayerPersonalState())
    {
    }

    public SettingsWindow(AppSettings settings, PlayerPersonalState player, AppServices? services = null)
    {
        InitializeComponent();
        _settings = settings;
        _player = player;
        _services = services;
        DataContext = settings;

        foreach (var (tab, title, icon) in TabInfo)
        {
            var page = new StackPanel { IsVisible = false };
            _pages[tab] = page;
            TabPages.Children.Add(page);
            var button = new RadioButton
            {
                Name = "Tab_" + tab,
                GroupName = "SettingsTabs",
                Classes = { "settingsTab" },
                Content = new StackPanel
                {
                    Spacing = 4,
                    Children =
                    {
                        new PathIcon { Data = ShellIcon.Geometry(icon), Width = 20, Height = 20, HorizontalAlignment = HorizontalAlignment.Center },
                        new TextBlock { Text = title, FontSize = 11, HorizontalAlignment = HorizontalAlignment.Center },
                    },
                },
            };
            Avalonia.Automation.AutomationProperties.SetName(button, title);
            button.IsCheckedChanged += (_, _) =>
            {
                if (button.IsChecked == true) ShowTab(tab);
            };
            _tabs[tab] = button;
            TabStrip.Children.Add(button);
        }

        BuildGeneral();
        BuildLibrary();
        BuildDownloads();
        BuildPlayback();
        BuildDiscovery();
        BuildTorrents();
        BuildData();
        SelectTab(NextTab);
        NextTab = SettingsTab.General;

        SaveButton.Click += (_, _) => Save();
        CloseButton.Click += (_, _) => Close();
        // Every close path (Close, the X button, Alt+F4) saves typed credentials too. A failed save keeps the
        // window open once to show the error; closing again leaves without saving.
        Closing += (_, e) =>
        {
            if (_closeSaveFailed || Save()) return;
            _closeSaveFailed = true;
            e.Cancel = true;
        };
    }

    private bool _closeSaveFailed;

    /// The tab the next Settings window opens on (a page's "Manage…" link).
    public static SettingsTab NextTab { get; set; } = SettingsTab.General;

    /// The tab on screen.
    public SettingsTab SelectedTab { get; private set; }

    public IReadOnlyList<SettingsTab> Tabs => TabInfo.Select(t => t.Tab).ToList();

    /// The groups of one tab, in order, for checks.
    public IReadOnlyList<string> GroupTitles(SettingsTab tab) =>
        _pages[tab].Children.OfType<SettingsGroup>().Select(g => g.Title).ToList();

    public void SelectTab(SettingsTab tab)
    {
        _tabs[tab].IsChecked = true;
        ShowTab(tab);
    }

    private void ShowTab(SettingsTab tab)
    {
        SelectedTab = tab;
        foreach (var (key, page) in _pages) page.IsVisible = key == tab;
    }

    /// The shared Save Settings action: typed credentials, settings, player preferences. Returns true when all succeeded.
    public bool Save()
    {
        var errors = _pendingSaves.Select(save => save()).OfType<string>().ToList();
        var persistError = Persist();
        if (persistError is not null) errors.Add(persistError);
        SaveStatus.Text = errors.Count == 0 ? "Settings saved." : string.Join(" ", errors);
        return errors.Count == 0;
    }

    /// Writes the settings file and the player preferences. Returns an error message, or null.
    private string? Persist()
    {
        try
        {
            _player.Save();
            _settings.Clamp();
            if (_services is not null)
            {
                _services.Store.Save();
                _services.IndexRefresh.Mode = _settings.IndexingMode;
            }
            return null;
        }
        catch (IOException ex)
        {
            return "Could not save settings: " + ex.Message;
        }
    }

    // ---------- Shared builders ----------

    private StackPanel Page(SettingsTab tab) => _pages[tab];

    private static SettingsRow TextRow(string title, string? detail, string? watermark, string value, Action<string> changed, out TextBox box, double width = 240)
    {
        box = new TextBox { Text = value, Watermark = watermark, Width = width, Classes = { "search" } };
        var field = box;
        OnText(field, changed);
        return new SettingsRow(title, detail, box);
    }

    /// Runs <paramref name="changed"/> as soon as the box text changes. TextChanged is deferred, so Save Settings could miss a fresh edit.
    private static void OnText(TextBox box, Action<string> changed) =>
        box.PropertyChanged += (_, e) =>
        {
            if (e.Property == TextBox.TextProperty) changed(box.Text ?? "");
        };

    private static TextBox Secret(string watermark, double width = 240) =>
        new() { PasswordChar = '•', Watermark = watermark, Width = width, Classes = { "search" } };

    private static Button LinkRow(string text, string url) => AppDialog.LinkButton(text, url);

    private async Task<string?> PickFolder(string title)
    {
        var folders = await StorageProvider.OpenFolderPickerAsync(new FolderPickerOpenOptions { Title = title });
        return folders.FirstOrDefault()?.TryGetLocalPath();
    }

    private async Task<string?> PickExecutable(string name)
    {
        var files = await StorageProvider.OpenFilePickerAsync(new FilePickerOpenOptions
        {
            Title = $"Locate {name}",
            FileTypeFilter = OperatingSystem.IsWindows()
                ? [new FilePickerFileType("Programs") { Patterns = [$"{name}.exe"] }]
                : null,
        });
        return files.FirstOrDefault()?.TryGetLocalPath();
    }

    private static TextBlock InlineStatus() => new()
    {
        Classes = { "rowDetail" },
        TextWrapping = Avalonia.Media.TextWrapping.Wrap,
        TextTrimming = Avalonia.Media.TextTrimming.None,
        IsVisible = false,
        Margin = new Thickness(12, 9),
    };
}
