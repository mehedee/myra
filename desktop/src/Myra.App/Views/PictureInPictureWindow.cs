using System.ComponentModel;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Styling;
using Avalonia.Threading;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.Views;

/// The small always-on-top player. It takes over the native video window of the same playback; its controls sit
/// below the video, because nothing drawn by Avalonia can cover a native window.
public sealed class PictureInPictureWindow : Window
{
    private const double BarHeight = 46;
    private readonly PlayerViewModel _vm;
    private readonly Button _playPause = new() { MinWidth = 70 };
    private readonly TextBlock _notice = new() { FontSize = 11, TextWrapping = TextWrapping.Wrap, MaxLines = 2, VerticalAlignment = VerticalAlignment.Center };
    private readonly DispatcherTimer _fit;
    private readonly DispatcherTimer _clamp;
    private IntPtr _surface;
    private IntPtr _home;
    private bool _returned;

    /// The window manager or the viewer closed this window.
    public event Action? ClosedByUser;

    public PictureInPictureWindow(PlayerViewModel vm)
    {
        _vm = vm;
        DataContext = vm;
        Title = "Myra: Picture in Picture";
        Width = 480;
        Height = 270 + BarHeight;
        MinWidth = 320;
        MinHeight = 180 + BarHeight;
        Topmost = true;
        ShowInTaskbar = true;
        Background = Brushes.Black;
        RequestedThemeVariant = ThemeVariant.Dark;

        var back = new Button { Name = "PictureInPictureReturn", Content = "Return to player" };
        back.Click += (_, _) => _vm.LeavePictureInPicture();
        _playPause.Name = "PictureInPicturePlayPause";
        _playPause.Command = vm.PlayPauseCommand;
        var bar = new Grid { ColumnDefinitions = new ColumnDefinitions("Auto,*,Auto"), ColumnSpacing = 8, Margin = new Thickness(8, 0) };
        bar.Children.Add(_playPause);
        Grid.SetColumn(_notice, 1);
        bar.Children.Add(_notice);
        Grid.SetColumn(back, 2);
        bar.Children.Add(back);
        var root = new Grid { RowDefinitions = new RowDefinitions($"*,{BarHeight}") };
        var barHost = new Border { Child = bar, Background = new SolidColorBrush(Color.Parse("#181818")) };
        Grid.SetRow(barHost, 1);
        root.Children.Add(barHost);
        Content = root;

        // Avalonia may resize the hidden native window after a layout pass, so the fit is re-applied.
        _fit = new DispatcherTimer(TimeSpan.FromMilliseconds(500), DispatcherPriority.Background, (_, _) => Fit());
        // Clamp once the move or resize has ended, so the window does not fight the pointer.
        _clamp = new DispatcherTimer(TimeSpan.FromMilliseconds(350), DispatcherPriority.Background, (_, _) =>
        {
            _clamp!.Stop();
            KeepOnScreen();
        });
        _clamp.Stop();
        PositionChanged += (_, _) => Restart(_clamp);
        Resized += (_, _) =>
        {
            Fit();
            Restart(_clamp);
        };
        vm.PropertyChanged += OnViewModelChanged;
        UpdateText();
    }

    private static void Restart(DispatcherTimer timer)
    {
        timer.Stop();
        timer.Start();
    }

    /// The text shown when the desktop may not keep this window on top.
    public string? TopmostNotice { get; private set; }

    protected override void OnOpened(EventArgs e)
    {
        base.OnOpened(e);
        TopmostNotice = PictureInPictureRules.TopmostNotice(OperatingSystem.IsLinux(), Environment.GetEnvironmentVariable("WAYLAND_DISPLAY"),
            Environment.GetEnvironmentVariable("XDG_SESSION_TYPE"), NativeVideoSurface.WindowManagerSupportsAbove());
        _notice.Text = TopmostNotice;
        if (TopmostNotice is not null) _vm.RaiseNotice(TopmostNotice);
        if (Screens.ScreenFromWindow(this) is { } screen)
        {
            var area = screen.WorkingArea;
            var size = PixelSize.FromSize(ClientSize, screen.Scaling);
            Position = new PixelPoint(area.Right - size.Width - 24, area.Bottom - size.Height - 56);
        }
        _fit.Start();
    }

    /// Takes the video. The window has to exist on the display server first, so it retries for a moment.
    public void TakeSurface(IntPtr surface, Action failed, int attempt = 0)
    {
        if (surface == IntPtr.Zero) return;
        if (_home == IntPtr.Zero)
        {
            _surface = surface;
            _home = NativeVideoSurface.Parent(surface);
        }
        DispatcherTimer.RunOnce(() =>
        {
            if (_returned) return;
            if (Fit()) return;
            if (attempt < 10) TakeSurface(surface, failed, attempt + 1);
            else failed();
        }, TimeSpan.FromMilliseconds(60));
    }

    private bool Fit()
    {
        if (_returned || _surface == IntPtr.Zero || TryGetPlatformHandle()?.Handle is not { } handle) return false;
        var video = new Size(ClientSize.Width, Math.Max(1, ClientSize.Height - BarHeight));
        return NativeVideoSurface.Move(_surface, handle, (int)(video.Width * RenderScaling), (int)(video.Height * RenderScaling));
    }

    /// Gives the video back to the player. Must run while both windows still exist.
    public void ReturnSurface()
    {
        if (_returned) return;
        _returned = true;
        _fit.Stop();
        _clamp.Stop();
        _vm.PropertyChanged -= OnViewModelChanged;
        if (_surface == IntPtr.Zero || _home == IntPtr.Zero) return;
        var (width, height) = NativeVideoSurface.Size(_home);
        NativeVideoSurface.Move(_surface, _home, width, height);
    }

    private void KeepOnScreen()
    {
        if (Screens.ScreenFromWindow(this) is not { } screen) return;
        var frame = PixelSize.FromSize(FrameSize ?? ClientSize, screen.Scaling);
        var area = screen.WorkingArea;
        var (x, y) = PictureInPictureRules.Clamp(new ScreenBox(Position.X, Position.Y, frame.Width, frame.Height),
            new ScreenBox(area.X, area.Y, area.Width, area.Height));
        if (x != Position.X || y != Position.Y) Position = new PixelPoint(x, y);
    }

    private void OnViewModelChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(PlayerViewModel.IsPlaying)) UpdateText();
        if (e.PropertyName == nameof(PlayerViewModel.State)) UpdateText();
    }

    private void UpdateText() => _playPause.Content = _vm.IsPlaying ? "Pause" : "Play";

    protected override void OnKeyDown(KeyEventArgs e)
    {
        base.OnKeyDown(e);
        if (e.Handled || e.Key is Key.F or Key.F11) return;
        if (_vm.HandleShortcut(e.Key, e.KeyModifiers)) e.Handled = true;
    }

    protected override void OnClosing(WindowClosingEventArgs e)
    {
        var byUser = !_returned;
        // The video window must leave before this window is destroyed, or it is destroyed with it.
        ReturnSurface();
        base.OnClosing(e);
        // After this close has finished: the handler closes windows and stops playback.
        if (byUser) Dispatcher.UIThread.Post(() => ClosedByUser?.Invoke());
    }
}
