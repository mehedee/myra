using Avalonia.Controls;
using Avalonia.Interactivity;
using Myra.App.HomeUi;
using Myra.App.ViewModels;

namespace Myra.App.Views;

public partial class HomeShelfView : UserControl
{
    public HomeShelfView()
    {
        InitializeComponent();
    }

    /// The ⋯ button: the card menu, built when opened so it shows the current state.
    private void OnMoreClick(object? sender, RoutedEventArgs e)
    {
        if (sender is not Button { Tag: HomeCardViewModel card } button) return;
        HomeMenus.Show(button, HomeMenus.CardItems(card.Home, card));
    }

    /// Right click, or the Menu key on a focused card.
    private void OnCardContextRequested(object? sender, ContextRequestedEventArgs e)
    {
        if (sender is not Control { DataContext: HomeCardViewModel card } control) return;
        HomeMenus.Show(control, HomeMenus.CardItems(card.Home, card), atPointer: e.TryGetPosition(control, out _));
        e.Handled = true;
    }
}
