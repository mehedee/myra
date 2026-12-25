using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Myra.App.Chrome;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.Views;

/// Main window: sidebar, unified toolbar, the page for the selected section, embedded player and download footer.
/// It also opens the shell's own windows (Details, Pick, choosers, collections) for the view models.
public partial class MainWindow : Window, IShellWindows
{
    private PlayerWindow? _playerWindow;

    public MainWindow()
    {
        InitializeComponent();
        KeyDown += OnKeyDown;
        // Alt+Left and Alt+Right are taken before the window's Alt access keys can swallow them.
        AddHandler(KeyDownEvent, OnNavigationKeys, Avalonia.Interactivity.RoutingStrategies.Tunnel);
        // The mouse's back and forward buttons, wherever the pointer is.
        AddHandler(PointerPressedEvent, OnNavigationButtons, Avalonia.Interactivity.RoutingStrategies.Tunnel);
    }

    private MainViewModel? ViewModel => DataContext as MainViewModel;

    public Window? OwnerWindow => this;

    protected override void OnDataContextChanged(EventArgs e)
    {
        base.OnDataContextChanged(e);
        if (ViewModel is not { } vm) return;
        vm.Windows = this;
        vm.FocusSearchRequested += Toolbar.FocusSearch;
        vm.ShowSourceDialog = category => new SourceDialog(category).ShowDialog<SourceInput?>(this);
        vm.Confirm = ConfirmAsync;
        vm.CopyText = async text =>
        {
            if (Clipboard is not null) await Clipboard.SetTextAsync(text);
        };
        vm.ShowPlayerWindow = ShowPlayerWindow;
        vm.ShowAiWorkspace = workspace => AiWorkspaceWindow.ShowAsync(this, workspace);
        vm.ShowAiSettings = () => AiSettingsWindow.ShowAsync(this, vm.Services.Ai);
        vm.CommandPosted += command =>
        {
            if (command == MyraCommand.OpenQuickly) Palette.Open(vm);
        };
        // A title page takes the focus; leaving it gives the focus back to what opened it.
        var openers = new Stack<IInputElement?>();
        vm.PropertyChanging += (_, e) =>
        {
            if (e.PropertyName == nameof(MainViewModel.TitlePage) && vm.TitlePage is null) openers.Push(FocusManager?.GetFocusedElement());
        };
        vm.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(MainViewModel.IsPlayerVisible) && vm.IsPlayerVisible) Palette.Close(restoreFocus: false);
            if (e.PropertyName != nameof(MainViewModel.TitlePage) || vm.TitlePage is not null) return;
            if (openers.TryPop(out var opener) && opener is Visual { } visual && TopLevel.GetTopLevel(visual) == this)
                Avalonia.Threading.Dispatcher.UIThread.Post(() => opener.Focus(NavigationMethod.Tab), Avalonia.Threading.DispatcherPriority.Loaded);
            openers.Clear();
        };
    }

    // ---------- IShellWindows ----------

    public Task<EntertainmentTitle?> ShowDetailsAsync(DetailViewModel details) => DetailWindow.ShowAsync(this, details);
    public async Task<EntertainmentTitle?> ShowPickAsync(Myra.App.HomeUi.PickForMeViewModel pick)
    {
        var window = new Myra.App.HomeUi.PickForMeWindow(pick);
        var chosen = await window.ShowDialog<EntertainmentTitle?>(this);
        if (window.Details is { } details && DataContext is MainViewModel main) await main.ShowDetailsAsync(details);
        return chosen;
    }
    public Task<EntertainmentVersion?> ChooseTitleVersionAsync(DetailChooserViewModel chooser) => DetailChooserWindow.ShowAsync(this, chooser);
    public Task<EntertainmentVersion?> ChooseOfflineVersionAsync(OfflineChooserViewModel chooser) => OfflineChooserWindow.ShowAsync(this, chooser);
    public Task ShowCollectionsAsync(HomeCollectionsViewModel collections) => new HomeCollectionsWindow(collections).ShowDialog(this);
    public Task<bool> ConfirmAsync(string message) => new ConfirmDialog(message).ShowDialog<bool>(this);

    /// Command-line playback keeps its own window.
    private void ShowPlayerWindow(PlayerViewModel player)
    {
        _playerWindow?.Close();
        _playerWindow = new PlayerWindow { DataContext = player };
        _playerWindow.Closed += (_, _) => _playerWindow = null;
        _playerWindow.Show();
        _playerWindow.Activate();
    }

    /// A later launch asks for Myra: the main window comes up, with an open player window above it.
    public void BringToFront()
    {
        foreach (var window in new Window?[] { this, _playerWindow })
        {
            if (window is null) continue;
            if (window.WindowState == WindowState.Minimized) window.WindowState = WindowState.Normal;
            window.Show();
            window.Activate();
        }
    }

    private void OnNavigationButtons(object? sender, PointerPressedEventArgs e)
    {
        if (ViewModel is not { IsPlayerVisible: false } vm || Palette.IsVisible) return;
        var buttons = e.GetCurrentPoint(this).Properties;
        if (!buttons.IsXButton1Pressed && !buttons.IsXButton2Pressed) return;
        vm.Post(buttons.IsXButton1Pressed ? MyraCommand.GoBack : MyraCommand.GoForward);
        e.Handled = true;
    }

    private void OnNavigationKeys(object? sender, KeyEventArgs e)
    {
        if (ViewModel is not { IsPlayerVisible: false } vm || Palette.IsVisible || e.KeyModifiers != KeyModifiers.Alt) return;
        if (MyraCommands.FromShortcut(e.Key, e.KeyModifiers) is not { } command) return;
        vm.Post(command);
        e.Handled = true;
    }

    private void OnKeyDown(object? sender, KeyEventArgs e)
    {
        if (ViewModel is not { } vm || vm.IsPlayerVisible || Palette.IsVisible) return;
        if (e.Key == Key.Escape && vm.IsTitleShown && e.Source is not TextBox)
        {
            vm.Navigator.Back();
            e.Handled = true;
        }
        else if (MyraCommands.FromShortcut(e.Key, e.KeyModifiers) is { } command)
        {
            vm.Post(command);
            e.Handled = true;
        }
        else if (e.Key == Key.Escape && vm.ShowInspector && e.Source is not TextBox)
        {
            vm.Inspector.Close();
            e.Handled = true;
        }
        else if (e.Key == Key.Back && vm.IsSources && e.Source is not TextBox)
        {
            vm.NavigateUpCommand.Execute(null);
            e.Handled = true;
        }
        else if (e.Key == Key.Enter && e.Source is ListBoxItem { DataContext: EntryViewModel entry })
        {
            vm.OpenEntryCommand.Execute(entry);
            e.Handled = true;
        }
    }

    protected override void OnClosing(WindowClosingEventArgs e)
    {
        _playerWindow?.Close();
        // Order matters for libVLC: stop while the surface exists, detach it, then dispose.
        if (ViewModel?.Player is { IsClosed: false } player)
        {
            player.StopPlayback();
            Player.ReleaseVideo();
            player.Close();
        }
        base.OnClosing(e);
    }
}
