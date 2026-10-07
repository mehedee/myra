using System.Runtime.InteropServices;
using Avalonia;
using Avalonia.Controls.ApplicationLifetimes;
using Avalonia.Markup.Xaml;
using Avalonia.Styling;
using Avalonia.Threading;
using SamBD.App.Services;
using SamBD.App.ViewModels;
using SamBD.App.Views;
using SamBD.Core;

namespace SamBD.App;

public partial class App : Application
{
    private PosixSignalRegistration[]? _signals;

    public override void Initialize() => AvaloniaXamlLoader.Load(this);

    /// Builds the secondary windows and dialogs. Switch to the real implementation in one place:
    /// <c>services => new AppDialogs(services)</c>.
    public static Func<AppServices, IAppDialogs> CreateDialogs { get; set; } = _ => new NullAppDialogs();

    public override void OnFrameworkInitializationCompleted()
    {
        if (ApplicationLifetime is IClassicDesktopStyleApplicationLifetime desktop)
        {
            var services = new AppServices();
            ApplyTheme(services.Store.Settings.Theme);
            var main = new MainViewModel(services, CreateDialogs(services));
            desktop.MainWindow = new MainWindow { DataContext = main };
            desktop.ShutdownRequested += (_, _) => services.Shutdown();
            // Logout, systemd and `kill` send SIGTERM; shut down through the normal path so state is saved.
            _signals =
            [
                PosixSignalRegistration.Create(PosixSignal.SIGTERM, OnSignal),
                PosixSignalRegistration.Create(PosixSignal.SIGINT, OnSignal),
            ];

            void OnSignal(PosixSignalContext context)
            {
                context.Cancel = true;
                Dispatcher.UIThread.Post(() => desktop.Shutdown());
            }
            _ = main.StartAsync();
            // "SamBD.exe <video URL or file>" plays it straight away, e.g. from "Open with".
            if (desktop.Args?.FirstOrDefault() is { } target) main.PlayTarget(target);
        }
        base.OnFrameworkInitializationCompleted();
    }

    public static void ApplyTheme(AppThemeMode mode)
    {
        if (Current is null) return;
        Current.RequestedThemeVariant = mode switch
        {
            AppThemeMode.Light => ThemeVariant.Light,
            AppThemeMode.Dark => ThemeVariant.Dark,
            _ => ThemeVariant.Default,
        };
    }
}
