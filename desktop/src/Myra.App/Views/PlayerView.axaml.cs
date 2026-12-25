using System.ComponentModel;
using System.Runtime.InteropServices;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.LogicalTree;
using Avalonia.Layout;
using Avalonia.Platform.Storage;
using Avalonia.Reactive;
using Avalonia.Threading;
using Myra.App.ViewModels;

namespace Myra.App.Views;

/// Reusable player surface: header, video, options menus, transport and volume.
/// Put it in any host (the main window, or PlayerWindow) and set DataContext to a PlayerViewModel.
/// Hosts handle PlayerViewModel.BackToLibraryRequested; the view handles fullscreen, keys and menus itself.
public partial class PlayerView : UserControl
{
    private readonly DispatcherTimer _cursorWatch;
    private readonly Dictionary<Control, object> _tooltips = [];
    private PlayerViewModel? _vm;
    private TopLevel? _topLevel;
    private Window? _window;
    private IDisposable? _windowStateSubscription;
    private WindowState _stateBeforeFullscreen = WindowState.Normal;
    private bool _windowIsFullscreen;
    private PictureInPictureWindow? _pictureInPicture;
    private bool _pickingFile;
    private bool? _wideControls;
    private bool _attachScheduled;
    private bool _attached;
    private bool _lastEffectivelyVisible;
    private PixelPoint _lastCursor;
    private IntPtr _cursorDisplay;

    public PlayerView()
    {
        InitializeComponent();
        Panel.LoadSubtitleFile = () => _ = LoadSubtitleFileAsync();
        Controls.GetObservable(BoundsProperty).Subscribe(new AnonymousObserver<Rect>(_ => PlaceSkipButton()));
        OverlayRoot.GetObservable(BoundsProperty).Subscribe(new AnonymousObserver<Rect>(bounds => PlacePanel(bounds.Height)));

        SeekBar.ScrubStarted += () =>
        {
            if (_vm is { } vm) vm.IsScrubbing = true;
        };
        SeekBar.ScrubChanged += value =>
        {
            if (_vm is { } vm) vm.ScrubPosition = value;
        };
        SeekBar.ScrubCommitted += value =>
        {
            if (_vm is not { } vm) return;
            vm.SeekToFraction(value);
            vm.IsScrubbing = false;
        };

        // Tunnel so shortcuts work even after a button or slider took focus.
        AddHandler(KeyDownEvent, OnKeyDown, RoutingStrategies.Tunnel);
        OverlayRoot.AddHandler(KeyDownEvent, OnKeyDown, RoutingStrategies.Tunnel);
        foreach (var surface in new Control[] { this, OverlayRoot })
        {
            surface.AddHandler(PointerMovedEvent, (_, _) => _vm?.NoteInteraction(), RoutingStrategies.Tunnel);
            surface.AddHandler(PointerPressedEvent, (_, _) => _vm?.NoteInteraction(), RoutingStrategies.Tunnel);
            surface.AddHandler(PointerWheelChangedEvent, (_, _) => _vm?.NoteInteraction(), RoutingStrategies.Tunnel);
        }
        foreach (var chrome in new Control[] { Header, Controls, Panel })
        {
            chrome.PointerEntered += (_, _) => _vm?.HoverControls(true);
            chrome.PointerExited += (_, _) => _vm?.HoverControls(false);
        }
        // A click on the video closes the panel; double-clicking it toggles fullscreen.
        OverlayRoot.PointerPressed += (_, e) =>
        {
            if (e.Source == OverlayRoot && _vm is { OpenTab: not null } vm) vm.OpenTab = null;
        };
        OverlayRoot.DoubleTapped += (_, e) =>
        {
            if (e.Source == OverlayRoot) _vm?.ToggleFullscreenCommand.Execute(null);
        };
        Video.DoubleTapped += (_, _) => _vm?.ToggleFullscreenCommand.Execute(null);

        // The native video surface swallows pointer-move events, so watch the cursor directly. In a window only
        // movement over the player counts.
        _cursorWatch = new DispatcherTimer(TimeSpan.FromMilliseconds(250), DispatcherPriority.Background, (_, _) =>
        {
            if (_vm is not { Current: not null } vm || !IsEffectivelyVisible || !TryGetCursor(out var cursor)) return;
            if (cursor != _lastCursor && _lastCursor != default && (vm.IsFullscreen || IsOverPlayer(cursor))) vm.NoteInteraction();
            _lastCursor = cursor;
        });
        ControlRow.GetObservable(BoundsProperty).Subscribe(new AnonymousObserver<Rect>(bounds => ArrangeControls(bounds.Width)));
        // Visibility can change through any ancestor (the host hides the whole player), so watch it per layout pass.
        LayoutUpdated += (_, _) =>
        {
            if (_lastEffectivelyVisible == IsEffectivelyVisible) return;
            _lastEffectivelyVisible = IsEffectivelyVisible;
            SyncVideoSurface();
        };
    }

    // ---------- View model binding ----------

    protected override void OnDataContextChanged(EventArgs e)
    {
        base.OnDataContextChanged(e);
        if (_vm is { } old)
        {
            old.PropertyChanged -= OnViewModelChanged;
            old.FullscreenChangeRequested -= OnFullscreenRequested;
            old.PictureInPictureRequested -= OnPictureInPictureRequested;
            old.CancelMenu = null;
            LeavePictureInPicture(old);
        }
        _vm = DataContext as PlayerViewModel;
        // The overlay is a window of its own, so it does not inherit this control's DataContext.
        // Header and Controls must keep inheriting it (from this view, or from OverlayRoot in fullscreen):
        // a local DataContext set here, while Avalonia is still passing the new value down the tree,
        // leaves their compiled bindings with a null source, so every control shows its default.
        OverlayRoot.DataContext = _vm;
        Panel.Bind(_vm);
        if (_vm is not { } vm) return;
        vm.PropertyChanged += OnViewModelChanged;
        vm.FullscreenChangeRequested += OnFullscreenRequested;
        vm.PictureInPictureRequested += OnPictureInPictureRequested;
        vm.WaitForVideoSurface();
        ApplyFullscreen(vm.IsFullscreen);
        ApplyVisibility(vm.ControlsVisible);
        SyncVideoSurface();
    }

    private void OnViewModelChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (_vm is not { } vm) return;
        switch (e.PropertyName)
        {
            case nameof(PlayerViewModel.IsFullscreen):
                ApplyFullscreen(vm.IsFullscreen);
                break;
            case nameof(PlayerViewModel.ControlsVisible):
                ApplyVisibility(vm.ControlsVisible);
                break;
            case nameof(PlayerViewModel.OpenTab):
                PlacePanel(OverlayRoot.Bounds.Height);
                if (vm.OpenTab is null) Focus();
                break;
        }
    }

    protected override void OnAttachedToVisualTree(VisualTreeAttachmentEventArgs e)
    {
        base.OnAttachedToVisualTree(e);
        _attached = true;
        _topLevel = TopLevel.GetTopLevel(this);
        _topLevel?.AddHandler(KeyDownEvent, OnKeyDown, RoutingStrategies.Tunnel);
        _window = _topLevel as Window;
        if (!_docked && _topLevel?.TryGetPlatformHandle()?.HandleDescriptor == "XID" && NativeVideoSurface.LacksCompositor())
            DockControls();
        if (_window is not null)
        {
            _windowIsFullscreen = _window.WindowState == WindowState.FullScreen;
            _windowStateSubscription = _window.GetObservable(Window.WindowStateProperty)
                .Subscribe(new AnonymousObserver<WindowState>(OnWindowStateChanged));
        }
        _cursorWatch.Start();
        SyncVideoSurface();
    }

    protected override void OnDetachedFromVisualTree(VisualTreeAttachmentEventArgs e)
    {
        _attached = false;
        _cursorWatch.Stop();
        if (_cursorDisplay != IntPtr.Zero)
        {
            XCloseDisplay(_cursorDisplay);
            _cursorDisplay = IntPtr.Zero;
        }
        _lastCursor = default;
        _topLevel?.RemoveHandler(KeyDownEvent, OnKeyDown);
        _windowStateSubscription?.Dispose();
        _windowStateSubscription = null;
        _topLevel = null;
        _window = null;
        ReleaseVideo();
        base.OnDetachedFromVisualTree(e);
    }

    // ---------- Video surface ----------

    /// VideoView passes its native window to libVLC only when MediaPlayer is assigned, and the native
    /// window exists only after the first layout. So assign it once visible, check, and retry if needed.
    /// Playback starts only once libVLC has the surface; otherwise it opens a separate window.
    private void SyncVideoSurface()
    {
        if (_vm is not { IsClosed: false } vm) return;
        if (!_attached || !IsEffectivelyVisible)
        {
            if (Video.MediaPlayer is not null && vm.Current is null)
            {
                vm.WaitForVideoSurface();
                Video.MediaPlayer = null;
            }
            return;
        }
        if (_attachScheduled) return;
        _attachScheduled = true;
        AttachVideo(attempt: 0);
    }

    private void AttachVideo(int attempt)
    {
        Dispatcher.UIThread.Post(() =>
        {
            if (_vm is not { IsClosed: false } vm || !IsEffectivelyVisible || !_attached)
            {
                _attachScheduled = false;
                return;
            }
            Video.MediaPlayer = null;
            Video.MediaPlayer = vm.MediaPlayer;
            if (vm.HasVideoSurface || attempt >= 40)
            {
                _attachScheduled = false;
                vm.VideoSurfaceReady();
            }
            else
            {
                DispatcherTimer.RunOnce(() => AttachVideo(attempt + 1), TimeSpan.FromMilliseconds(50));
            }
        }, DispatcherPriority.Background);
    }

    /// Detaches the video surface from libVLC. A window host calls this after stopping playback and before
    /// the player is disposed: detaching makes a native call, which must not reach a disposed player.
    public void ReleaseVideo()
    {
        if (_vm is { } playing) LeavePictureInPicture(playing);
        if (_vm is { IsClosed: false } vm) vm.WaitForVideoSurface();
        Video.MediaPlayer = null;
        _attachScheduled = false;
    }

    // ---------- Fullscreen ----------

    private void OnFullscreenRequested(bool enter)
    {
        if (_window is null)
        {
            _vm?.NotifyFullscreenChanged(false);
            return;
        }
        if (enter)
        {
            if (_window.WindowState != WindowState.FullScreen) _stateBeforeFullscreen = _window.WindowState;
            _window.WindowState = WindowState.FullScreen;
        }
        else
        {
            _window.WindowState = _stateBeforeFullscreen == WindowState.FullScreen ? WindowState.Normal : _stateBeforeFullscreen;
        }
    }

    private void OnWindowStateChanged(WindowState state)
    {
        var fullscreen = state == WindowState.FullScreen;
        if (fullscreen == _windowIsFullscreen) return;
        _windowIsFullscreen = fullscreen;
        _vm?.NotifyFullscreenChanged(fullscreen);
    }

    private void ApplyFullscreen(bool fullscreen) => SetTooltipsEnabled(!fullscreen);

    /// Header, controls, panel and pointer hide together after a moment, in a window and in fullscreen.
    private void ApplyVisibility(bool visible)
    {
        Chrome.IsVisible = visible;
        OverlayRoot.Cursor = visible ? Cursor.Default : new Cursor(StandardCursorType.None);
        PlaceSkipButton();
        FitDockedVideo();
        if (visible && !_docked && _window is { IsActive: true } && TopLevel.GetTopLevel(OverlayRoot) is Window overlay && overlay != _window)
            NativeVideoSurface.Raise(overlay.TryGetPlatformHandle()?.Handle ?? IntPtr.Zero);
    }

    // ---------- X11 without a compositor ----------

    private bool _docked;

    /// Moves header, controls and panel into the player's own window and gives the video the space between them.
    /// Decided once, before the overlay window exists.
    private void DockControls()
    {
        _docked = true;
        OverlayRoot.Children.Remove(Chrome);
        ((Grid)Video.Parent!).Children.Add(Chrome);
        // The overlay window no longer passes these on.
        Chrome.AddHandler(KeyDownEvent, OnKeyDown, RoutingStrategies.Tunnel);
        foreach (var control in new Control[] { Header, Controls, Panel })
            control.GetObservable(BoundsProperty).Subscribe(new AnonymousObserver<Rect>(_ => FitDockedVideo()));
        Panel.GetObservable(IsVisibleProperty).Subscribe(new AnonymousObserver<bool>(_ => FitDockedVideo()));
    }

    private void FitDockedVideo()
    {
        if (!_docked) return;
        Video.Margin = !Chrome.IsVisible ? default : new Thickness(0, Header.Bounds.Height,
            Panel.IsVisible ? Panel.Width + Panel.Margin.Left + Panel.Margin.Right : 0,
            Controls.Bounds.Height + Controls.Margin.Top + Controls.Margin.Bottom);
    }

    private void PlaceSkipButton() =>
        SkipButton.Margin = new Thickness(16, 16, 24, Chrome.IsVisible ? Controls.Bounds.Height + Controls.Margin.Bottom + 8 : 24);

    /// The panel stays between the bars; in a low window it covers them so its list stays usable.
    private void PlacePanel(double height)
    {
        var low = height < 640;
        Grid.SetRow(Panel, low ? 0 : 1);
        Grid.SetRowSpan(Panel, low ? 3 : 1);
        Panel.ZIndex = 1;
        // Skip Intro is drawn after the chrome, so it would lie on top of a panel that covers the bars.
        SkipButton.ZIndex = low && _vm?.OpenTab is not null ? -1 : 0;
    }

    private bool IsOverPlayer(PixelPoint cursor)
    {
        if (_window is null || !_window.IsActive && !OverlayIsActive) return false;
        var start = this.PointToScreen(default);
        var end = this.PointToScreen(new Point(Bounds.Width, Bounds.Height));
        return cursor.X >= start.X && cursor.X < end.X && cursor.Y >= start.Y && cursor.Y < end.Y;
    }

    private bool OverlayIsActive => TopLevel.GetTopLevel(OverlayRoot) is Window { IsActive: true };

    // ---------- Picture in Picture ----------

    private Window? _hiddenOverlay;

    /// The floating window while Picture in Picture is on.
    public PictureInPictureWindow? PictureInPicture => _pictureInPicture;

    private void OnPictureInPictureRequested(bool enter)
    {
        if (_vm is not { } vm) return;
        if (!enter)
        {
            LeavePictureInPicture(vm);
            return;
        }
        if (_pictureInPicture is not null) return;
        if (!NativeVideoSurface.Supported)
        {
            vm.RaiseNotice("Picture in Picture is not available on this system.");
            return;
        }
        var surface = OperatingSystem.IsWindows() ? vm.MediaPlayer.Hwnd : (IntPtr)vm.MediaPlayer.XWindow;
        var window = new PictureInPictureWindow(vm);
        _pictureInPicture = window;
        // Closing the floating window ends playback, the same as closing the player.
        window.ClosedByUser += () =>
        {
            if (_pictureInPicture != window) return;
            LeavePictureInPicture(vm);
            vm.BackToLibraryCommand.Execute(null);
        };
        window.Show();
        window.TakeSurface(surface, () =>
        {
            vm.RaiseNotice("Myra could not move the video into Picture in Picture.");
            LeavePictureInPicture(vm);
        });
        // A separate player window would show an empty player behind the floating video. Its overlay window is
        // hidden first and shown again by hand: hiding the owner alone loses it for good.
        if (_window is PlayerWindow host)
        {
            _hiddenOverlay = TopLevel.GetTopLevel(OverlayRoot) is Window overlay && overlay != host ? overlay : null;
            _hiddenOverlay?.Hide();
            host.Hide();
        }
        vm.IsPictureInPicture = true;
    }

    private void LeavePictureInPicture(PlayerViewModel vm)
    {
        if (_pictureInPicture is not { } window) return;
        _pictureInPicture = null;
        window.ReturnSurface();
        window.Close();
        if (_window is PlayerWindow host)
        {
            host.Show();
            _hiddenOverlay?.Show(host);
            _hiddenOverlay = null;
        }
        vm.IsPictureInPicture = false;
        if (!vm.IsClosed && vm.Current is not null)
        {
            _window?.Activate();
            Focus();
        }
    }

    /// Hover tooltips are off only in fullscreen; accessibility names stay (AutomationProperties.Name).
    private void SetTooltipsEnabled(bool enabled)
    {
        SeekBar.AllowTooltips = enabled;
        if (enabled)
        {
            foreach (var (control, tip) in _tooltips) ToolTip.SetTip(control, tip);
            _tooltips.Clear();
            return;
        }
        foreach (var root in new Control[] { Header, Controls })
            foreach (var control in root.GetSelfAndLogicalDescendants().OfType<Control>())
                if (ToolTip.GetTip(control) is { } tip && !_tooltips.ContainsKey(control))
                {
                    _tooltips[control] = tip;
                    ToolTip.SetTip(control, null);
                }
        ToolTip.SetTip(SeekBar, null);
    }

    private bool TryGetCursor(out PixelPoint point)
    {
        point = default;
        if (OperatingSystem.IsWindows())
        {
            if (!GetCursorPos(out var native)) return false;
            point = new PixelPoint(native.X, native.Y);
            return true;
        }
        if (!OperatingSystem.IsLinux()) return false;
        // Linux playback uses X11, including XWayland. Use a separate connection on the UI
        // thread because the native video surface can consume Avalonia pointer events.
        if (_cursorDisplay == IntPtr.Zero) _cursorDisplay = XOpenDisplay(IntPtr.Zero);
        if (_cursorDisplay == IntPtr.Zero || XQueryPointer(_cursorDisplay,
            XDefaultRootWindow(_cursorDisplay), out _, out _, out var x, out var y,
            out _, out _, out _) == 0) return false;
        point = new PixelPoint(x, y);
        return true;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct NativePoint
    {
        public int X;
        public int Y;
    }

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool GetCursorPos(out NativePoint point);

    [DllImport("libX11.so.6")]
    private static extern IntPtr XOpenDisplay(IntPtr name);

    [DllImport("libX11.so.6")]
    private static extern int XCloseDisplay(IntPtr display);

    [DllImport("libX11.so.6")]
    private static extern nuint XDefaultRootWindow(IntPtr display);

    [DllImport("libX11.so.6")]
    private static extern int XQueryPointer(IntPtr display, nuint window, out nuint root,
        out nuint child, out int rootX, out int rootY, out int windowX, out int windowY,
        out uint mask);

    // ---------- Keyboard ----------

    private void OnKeyDown(object? sender, KeyEventArgs e)
    {
        if (e.Handled || _vm is not { } vm || !IsEffectivelyVisible || _pickingFile) return;
        // Text fields, lists and menus keep their own keys; Escape still steps back.
        if (e.Source is MenuItem or ComboBoxItem || e.Source is ComboBox { IsDropDownOpen: true }) return;
        if (e.Key != Key.Escape && e.Source is TextBox or ComboBox) return;
        if (vm.HandleShortcut(e.Key, e.KeyModifiers)) e.Handled = true;
    }

    private async Task LoadSubtitleFileAsync()
    {
        if (TopLevel.GetTopLevel(this) is not { } top || _vm is not { } vm) return;
        vm.SetMenuTracking(true);
        _pickingFile = true;
        try
        {
            var files = await top.StorageProvider.OpenFilePickerAsync(new FilePickerOpenOptions
            {
                Title = "Load subtitles",
                FileTypeFilter = [new FilePickerFileType("Subtitles") { Patterns = ["*.srt", "*.ass", "*.ssa", "*.vtt", "*.sub"] }],
            });
            if (files.FirstOrDefault()?.TryGetLocalPath() is { } path) vm.LoadSubtitleFile(path);
        }
        finally
        {
            _pickingFile = false;
            vm.SetMenuTracking(false);
            Focus();
        }
    }

    // ---------- Layout ----------

    /// Tiling window managers often make the player narrow; then stack the control groups.
    private void ArrangeControls(double width)
    {
        // Reserve a full row for secondary actions, including at small window sizes.
        var wide = width >= 760;
        if (_wideControls == wide) return;
        _wideControls = wide;
        Place(TransportGroup, 0, 0, wide ? 1 : 3, wide ? HorizontalAlignment.Left : HorizontalAlignment.Center);
        Place(VolumeGroup, wide ? 0 : 1, wide ? 2 : 0, wide ? 1 : 3, wide ? HorizontalAlignment.Right : HorizontalAlignment.Center);
        Place(OptionsGroup, wide ? 1 : 2, 0, 3, HorizontalAlignment.Center);
        ControlRow.RowDefinitions = RowDefinitions.Parse(wide ? "Auto,Auto" : "Auto,Auto,Auto");
        OptionsGroup.MaxWidth = Math.Max(200, width - 100);
    }

    private static void Place(Control control, int row, int column, int span, HorizontalAlignment alignment)
    {
        Grid.SetRow(control, row);
        Grid.SetColumn(control, column);
        Grid.SetColumnSpan(control, span);
        control.HorizontalAlignment = alignment;
    }
}
