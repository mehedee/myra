using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.ApplicationLifetimes;
using Avalonia.Platform;
using Avalonia.Threading;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;

namespace Myra.App.Services;

/// The tray icon (the macOS menu bar item): now playing, indexing and downloads, Open Myra, Pause or
/// Resume Indexing and Quit. Off by default. It never keeps the app running: closing the window quits.
/// A desktop without a tray shows nothing, and everything else works.
public sealed class TrayController : IDisposable
{
    private readonly MainViewModel _main;
    private readonly Action _open, _quit;
    private readonly DispatcherTimer _timer = new() { Interval = TimeSpan.FromSeconds(2) };
    private TrayIcon? _icon;
    private bool _disposed;

    public NativeMenuItem Playing { get; } = new() { IsEnabled = false };
    public NativeMenuItem Indexing { get; } = new() { IsEnabled = false };
    public NativeMenuItem Downloading { get; } = new() { IsEnabled = false };
    public NativeMenuItem OpenItem { get; } = new("Open Myra");
    public NativeMenuItem PauseItem { get; } = new();
    public NativeMenuItem QuitItem { get; } = new("Quit Myra");
    public NativeMenu Menu { get; } = [];
    public bool IsShown => _icon is not null;

    public TrayController(MainViewModel main, Action open, Action quit)
    {
        _main = main;
        _open = open;
        _quit = quit;
        foreach (var item in new NativeMenuItemBase[]
                     { Playing, Indexing, Downloading, new NativeMenuItemSeparator(), OpenItem, PauseItem, new NativeMenuItemSeparator(), QuitItem })
            Menu.Items.Add(item);
        OpenItem.Click += (_, _) => _open();
        PauseItem.Click += (_, _) =>
        {
            _main.TogglePauseIndexingCommand.Execute(null);
            Refresh();
        };
        QuitItem.Click += (_, _) => _quit();
        _timer.Tick += (_, _) => Refresh();
        _main.Store.Settings.PropertyChanged += OnSettingChanged;
        Apply();
    }

    public static TrayController Attach(IClassicDesktopStyleApplicationLifetime desktop, MainViewModel main)
    {
        var tray = new TrayController(main, () => (desktop.MainWindow as MainWindow)?.BringToFront(), () => desktop.Shutdown());
        desktop.Exit += (_, _) =>
        {
            main.StopAutomation();
            tray.Dispose();
        };
        return tray;
    }

    private void OnSettingChanged(object? sender, System.ComponentModel.PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(AppSettings.TrayIcon)) Apply();
    }

    private void Apply()
    {
        if (_disposed || !_main.Store.Settings.TrayIcon)
        {
            Remove();
            return;
        }
        if (_icon is not null) return;
        Refresh();
        try
        {
            using var stream = AssetLoader.Open(new Uri("avares://Myra/Assets/Myra.ico"));
            _icon = new TrayIcon { Icon = new WindowIcon(stream), Menu = Menu, ToolTipText = "Myra", IsVisible = true };
            _icon.Clicked += (_, _) => _open();
            if (Application.Current is { } app) TrayIcon.SetIcons(app, [_icon]);
            Refresh();
            _timer.Start();
        }
        catch (Exception error)
        {
            // A tray is optional: a desktop that cannot make one must not stop Myra.
            System.Diagnostics.Trace.TraceWarning("Myra tray icon unavailable: " + error.Message);
            Remove();
        }
    }

    public void Refresh()
    {
        var player = _main.IsPlayerVisible ? _main.Player : null;
        Playing.Header = TrayText.Playing(player?.Current?.Entry.Name, player?.State == PlayerState.Paused);
        var index = _main.Services.IndexRefresh;
        Indexing.Header = TrayText.Indexing(index.State, _main.IndexProgress.MatchesFound);
        var speed = _main.Downloads.DownloadSpeed;
        Downloading.Header = TrayText.Downloads(
            _main.Store.Batches.Count(b => b.Status == TransferStatus.Active), speed > 0 ? Format.Bytes(speed) : null);
        PauseItem.Header = TrayText.IndexingAction(index.State);
        PauseItem.IsEnabled = TrayText.CanToggleIndexing(index.State);
        if (_icon is not null) _icon.ToolTipText = "Myra · " + Indexing.Header;
    }

    private void Remove()
    {
        _timer.Stop();
        if (_icon is null) return;
        if (Application.Current is { } app) TrayIcon.SetIcons(app, []);
        _icon.IsVisible = false;
        _icon.Dispose();
        _icon = null;
    }

    public void Dispose()
    {
        _disposed = true;
        _main.Store.Settings.PropertyChanged -= OnSettingChanged;
        Remove();
    }
}
