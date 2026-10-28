using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.ApplicationLifetimes;
using Avalonia.Threading;
using Myra.App.Controls;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core.Updates;

namespace Myra.App.Updates;

/// The rows of the General tab's Updates group: version and Check Now, automatic daily checks, last check, state with
/// the release notes link and download progress, and Install and Relaunch behind a confirmation.
public static class UpdatesSettingsView
{
    /// Asks before installing. Checks replace it.
    public static Func<Window, Task<bool>> Confirm { get; set; } = owner =>
        new ConfirmDialog("Install the update and relaunch Myra? Myra closes, installs the new version and opens again. Your library, sources, credentials and downloads are kept.")
            .ShowDialog<bool>(owner);

    /// Closes Myra after the helper started. Checks replace it.
    public static Action ShutdownApp { get; set; } = () =>
    {
        if (Application.Current?.ApplicationLifetime is IClassicDesktopStyleApplicationLifetime desktop) desktop.Shutdown();
    };

    public static Control Create(AppServices services) => Create(services.Updates);

    public static SettingsRowList Create(WindowsUpdateService service)
    {
        var model = new UpdatesSettingsModel(service, AboutAttribution.Version);
        var rows = new SettingsRowList { Name = "UpdatesRows" };

        var check = new Button { Content = "Check Now", Name = "CheckNow" };
        var versionRow = new SettingsRow("Current version", "Myra " + model.CurrentVersion, check);
        var automatic = new SettingsToggleRow("Automatically check for updates", model.AutomaticChecks, on => service.SetAutomaticChecks(on),
            "Checks once a day while Myra runs. It never installs on its own.");
        var last = new SettingsRow("Last checked", model.LastChecked);
        var progress = new ProgressBar { IsIndeterminate = true, Height = 4, Width = 140, Name = "UpdateProgress", IsVisible = false };
        var download = new Button { Content = "Download", Name = "DownloadUpdate" };
        var install = new Button { Content = "Install and Relaunch", Classes = { "accent" }, Name = "InstallUpdate" };
        var notes = new Button { Content = "Release notes", Classes = { "link" }, Name = "ReleaseNotes" };
        var pill = new StatusPill { Name = "UpdateState", VerticalAlignment = Avalonia.Layout.VerticalAlignment.Center };
        var statusRow = new SettingsRow("Update status", null, pill);
        // The state text can be long (an error, or a version and a hint), so it wraps on its own line under the pill.
        var message = SettingsInlineMessage.Create(model.Status);
        message.Name = "UpdateStatus";
        message.Margin = new Thickness(12, 0, 12, 9);
        var actions = new StackPanel { Orientation = Avalonia.Layout.Orientation.Horizontal, Spacing = 8, Children = { notes, progress, download, install } };
        var actionRow = new SettingsRow("Update", null, actions) { Name = "UpdateActions" };
        rows.Add(versionRow);
        rows.Add(automatic);
        rows.Add(last);
        rows.Add(statusRow);
        rows.Add(message);
        rows.Add(actionRow);

        string? notesUrl = null;
        notes.Click += (_, _) =>
        {
            if (notesUrl is not null) ShellLinks.Open(notesUrl);
        };

        void Refresh()
        {
            check.IsEnabled = model.CanCheck;
            ToolTip.SetTip(check, model.CheckReason);
            ToolTip.SetShowOnDisabled(check, true);
            last.Detail = model.LastChecked;
            message.Text = model.Status;
            if (model.IsWarning) message.Bind(TextBlock.ForegroundProperty, message.GetResourceObservable("MyraWarnBrush"));
            else message.ClearValue(TextBlock.ForegroundProperty);
            actionRow.Detail = model.Version is { Length: > 0 } version ? "Version " + version : null;
            actionRow.IsVisible = model.CanDownload || model.CanInstall || model.State == UpdateState.Downloading || model.ReleaseNotesUrl is not null;
            pill.Text = model.StateName;
            pill.Variant = model.State switch
            {
                UpdateState.Available or UpdateState.Ready => StatusPillStyle.Ok,
                UpdateState.Checking or UpdateState.Downloading or UpdateState.Installing => StatusPillStyle.Live,
                UpdateState.Error => StatusPillStyle.Err,
                _ => model.ChecksEnabled ? StatusPillStyle.Neutral : StatusPillStyle.Warn,
            };
            notesUrl = model.ReleaseNotesUrl;
            notes.IsVisible = notesUrl is not null;
            progress.IsVisible = model.State == UpdateState.Downloading;
            download.IsVisible = model.CanDownload;
            install.IsVisible = model.CanInstall;
            automatic.Switch.IsChecked = model.AutomaticChecks;
        }

        check.Click += async (_, _) =>
        {
            await service.CheckNowAsync();
            Refresh();
        };
        download.Click += async (_, _) =>
        {
            await service.DownloadAsync();
            Refresh();
        };
        install.Click += async (_, _) =>
        {
            if (TopLevel.GetTopLevel(install) is not Window owner || !await Confirm(owner)) return;
            try
            {
                service.InstallAndRelaunch(AppContext.BaseDirectory);
            }
            catch (Exception)
            {
                // The updater keeps the reason in Error; the status row shows it.
                Refresh();
                return;
            }
            ShutdownApp();
        };
        model.Changed += Refresh;
        // Settings moves the rows into its group, so the status row, which stays on screen, starts and stops the watch.
        statusRow.AttachedToVisualTree += (_, _) => model.Watch(post => Dispatcher.UIThread.Post(post));
        statusRow.DetachedFromVisualTree += (_, _) => model.Unwatch();
        Refresh();
        return rows;
    }
}
