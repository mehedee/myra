using Avalonia.Controls;
using Avalonia.Interactivity;

namespace Myra.App.HomeUi;

public partial class UpNextRow : UserControl
{
    public UpNextRow()
    {
        InitializeComponent();
    }

    /// Up Next options: Clear Up Next…, disabled (with its reason) when there is nothing to clear.
    public List<Control> MenuItems()
    {
        var up = (UpNextViewModel)DataContext!;
        var clear = new MenuItem { Header = up.ClearMenuLabel, Command = up.Home.ClearUpNextCommand, Foreground = Avalonia.Media.Brushes.IndianRed };
        if (!up.CanClear) ToolTip.SetTip(clear, up.ClearTooltip);
        return [clear];
    }

    private void OnMenuClick(object? sender, RoutedEventArgs e)
    {
        if (sender is Control anchor && DataContext is UpNextViewModel) HomeMenus.Show(anchor, MenuItems());
    }

    private void OnTileContextRequested(object? sender, ContextRequestedEventArgs e)
    {
        if (sender is not Control { DataContext: UpNextTileViewModel tile } control) return;
        HomeMenus.Show(control, HomeMenus.UpNextItems(tile.Home, tile), atPointer: e.TryGetPosition(control, out _));
        e.Handled = true;
    }
}
