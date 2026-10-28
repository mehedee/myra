using Avalonia;
using Avalonia.Controls;
using Myra.App.Controls;
using Myra.Core;

namespace Myra.App.Views;

// Downloads: location, the aria2 engine and performance.
public partial class SettingsWindow
{
    /// aria2 speed values: 0 is unlimited.
    private static readonly (string Value, string Label)[] SpeedLimits =
        [("0", "Unlimited"), ("500K", "500 KB/s"), ("1M", "1 MB/s"), ("2M", "2 MB/s"), ("5M", "5 MB/s"), ("10M", "10 MB/s"), ("20M", "20 MB/s")];

    private void BuildDownloads()
    {
        var page = Page(SettingsTab.Downloads);
        var settings = _settings;

        // Location
        var location = new SettingsGroup("Location");
        var chooser = new StackPanel { Orientation = Avalonia.Layout.Orientation.Horizontal, Spacing = 8 };
        var folder = new TextBox { Text = settings.DownloadDirectory, Width = 240, Classes = { "search" } };
        OnText(folder, text => settings.DownloadDirectory = text);
        var browse = new Button { Content = "Choose…", Name = "BrowseDownloads" };
        browse.Click += async (_, _) =>
        {
            if (await PickFolder("Download folder") is { } path)
            {
                settings.DownloadDirectory = path;
                folder.Text = path;
            }
        };
        chooser.Children.Add(folder);
        chooser.Children.Add(browse);
        location.Add(new SettingsRow("Save downloads to", "Folders keep the source hierarchy", chooser));

        var aria2Status = new StatusPill();
        var aria2Row = new SettingsRow("aria2", null, aria2Status);
        void RefreshAria2()
        {
            try
            {
                var path = Aria2Controller.DiscoverExecutable(settings.Aria2PathOverride);
                aria2Row.Detail = path + (string.IsNullOrWhiteSpace(settings.Aria2PathOverride) ? " · detected automatically" : "");
                aria2Status.Text = "Ready";
                aria2Status.Variant = StatusPillStyle.Ok;
            }
            catch (Aria2Exception)
            {
                aria2Row.Detail = OperatingSystem.IsWindows() ? "Not found. Choose aria2c.exe below." : "Not found. Install it with your package manager, or choose aria2c below.";
                aria2Status.Text = "Missing";
                aria2Status.Variant = StatusPillStyle.Err;
            }
        }
        location.Add(aria2Row);
        var aria2Chooser = new StackPanel { Orientation = Avalonia.Layout.Orientation.Horizontal, Spacing = 8 };
        var aria2Box = new TextBox { Text = settings.Aria2PathOverride, Watermark = "Found automatically", Width = 240, Classes = { "search" } };
        OnText(aria2Box, text =>
        {
            settings.Aria2PathOverride = text;
            RefreshAria2();
        });
        var browseAria2 = new Button { Content = "Browse…", Name = "BrowseAria2" };
        browseAria2.Click += async (_, _) =>
        {
            if (await PickExecutable("aria2c") is { } path) aria2Box.Text = path;
        };
        aria2Chooser.Children.Add(aria2Box);
        aria2Chooser.Children.Add(browseAria2);
        location.Add(new SettingsRow(OperatingSystem.IsWindows() ? "aria2c.exe path" : "aria2c path", "Leave empty to detect it automatically", aria2Chooser));
        RefreshAria2();
        var open = new Button { Content = "Open" };
        open.Click += (_, _) => Myra.App.Services.Shell.Reveal(settings.DownloadDirectory);
        location.Add(new SettingsRow("Download folder", "Show it in the file manager", open));
        page.Children.Add(location);

        // Performance
        var performance = new SettingsGroup("Performance",
            "Changes apply immediately. Parallel downloads applies after aria2 restarts (restart Myra).");
        performance.Add(new SettingsRow("Simultaneous files", null, SettingsSelect.Create("Simultaneous files",
            SettingsSelect.Numbers(Enumerable.Range(1, 20)), settings.ConcurrentDownloads, value => settings.ConcurrentDownloads = value)));
        performance.Add(new SettingsRow("Connections per file", null, SettingsSelect.Create("Connections per file",
            SettingsSelect.Numbers(Enumerable.Range(1, 16)), settings.ConnectionsPerFile, value => settings.ConnectionsPerFile = value)));
        performance.Add(new SettingsRow("Split count", null, SettingsSelect.Create("Split count",
            SettingsSelect.Numbers(Enumerable.Range(1, 16)), settings.SplitCount, value => settings.SplitCount = value)));
        performance.Add(new SettingsRow("Retry count", null, SettingsSelect.Create("Retry count",
            SettingsSelect.Numbers(Enumerable.Range(1, 20)), settings.RetryCount, value => settings.RetryCount = value)));
        performance.Add(new SettingsRow("Speed limit", "Per file", SettingsSelect.Create("Speed limit",
            SpeedLimits.Select(s => new SettingsOption<string>(s.Value, s.Label)).ToList(), settings.SpeedLimit, value => settings.SpeedLimit = value)));
        page.Children.Add(performance);
    }
}
