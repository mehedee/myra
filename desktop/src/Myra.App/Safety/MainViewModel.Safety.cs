using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.ApplicationLifetimes;
using Myra.App.Safety;
using Myra.Core;

namespace Myra.App.ViewModels;

// Launch work for the safety features: first-run setup and the daily backup.
public sealed partial class MainViewModel
{
    /// Shows the first-run setup. When null, the setup window opens over the desktop main window.
    public Func<Task>? ShowFirstRunSetup { get; set; }

    /// The launch work started by StartAsync (checks await it).
    public Task SafetyTask { get; private set; } = Task.CompletedTask;

    public bool NeedsFirstRun => SetupCheck.NeedsFirstRun(Categories.Count, _services.IsNewProfile);

    private async Task StartSafetyAsync()
    {
        var backup = RunDailyBackupAsync();
        if (NeedsFirstRun) await (ShowFirstRunSetup ?? ShowFirstRunWindowAsync)();
        await backup;
    }

    private async Task RunDailyBackupAsync()
    {
        if (!await _services.Backups.RunDailyIfDueAsync()) ErrorMessage = _services.Backups.Message;
    }

    private async Task ShowFirstRunWindowAsync()
    {
        if (Application.Current?.ApplicationLifetime is not IClassicDesktopStyleApplicationLifetime { MainWindow: { } owner }
            || owner.DataContext != this) return;
        if (!owner.IsVisible)
        {
            var opened = new TaskCompletionSource();
            owner.Opened += (_, _) => opened.TrySetResult();
            await opened.Task;
        }
        await new FirstRunSetupWindow(this).ShowDialog(owner);
    }
}
