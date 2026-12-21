using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Threading;
using Myra.App.ViewModels;

namespace Myra.App.HomeUi;

/// DataContext: HomeCardViewModel. Hover or keyboard focus opens the expanded preview after a short delay.
public partial class PosterCard : UserControl
{
    public static readonly TimeSpan PreviewDelay = TimeSpan.FromMilliseconds(400);
    private static readonly TimeSpan CloseDelay = TimeSpan.FromMilliseconds(250);

    private readonly DispatcherTimer _open = new() { Interval = PreviewDelay };
    private readonly DispatcherTimer _close = new() { Interval = CloseDelay };

    public PosterCard()
    {
        InitializeComponent();
        _open.Tick += (_, _) => ShowPreview();
        _close.Tick += (_, _) => ClosePreview();
        CardRoot.PointerEntered += (_, _) => Arm();
        CardRoot.PointerExited += (_, _) => Disarm();
        CardRoot.ContextRequested += OnContextRequested;
        AddHandler(GotFocusEvent, (_, e) =>
        {
            if (e.NavigationMethod is NavigationMethod.Tab or NavigationMethod.Directional) Arm();
        });
        AddHandler(LostFocusEvent, (_, _) => Disarm());
        AddHandler(KeyDownEvent, (_, e) =>
        {
            if (e.Key == Key.Escape && Preview is not null)
            {
                ClosePreview();
                e.Handled = true;
            }
        });
        // A press on the card opens Details or a menu: the preview would be in the way.
        AddHandler(PointerPressedEvent, (_, _) => ClosePreview(), RoutingStrategies.Tunnel);
    }

    /// The preview popup while it is open (for checks).
    public Popup? Preview { get; private set; }

    private HomeCardViewModel? Card => DataContext as HomeCardViewModel;

    private void Arm()
    {
        _close.Stop();
        if (Preview is null) _open.Start();
    }

    private void Disarm()
    {
        _open.Stop();
        if (Preview is not null) _close.Start();
    }

    public void ShowPreview()
    {
        _open.Stop();
        if (Preview is not null || Card is not { } card) return;
        var content = new PreviewCard { DataContext = new PreviewViewModel(card.Home, card) };
        content.PointerEntered += (_, _) => _close.Stop();
        content.PointerExited += (_, _) => _close.Start();
        var popup = Preview = new Popup { PlacementTarget = CardRoot, Placement = PlacementMode.Right, Child = content };
        ((Panel)CardRoot.Parent!).Children.Add(popup);
        popup.IsOpen = true;
    }

    public void ClosePreview()
    {
        _open.Stop();
        _close.Stop();
        if (Preview is not { } popup) return;
        Preview = null;
        popup.IsOpen = false;
        (popup.Parent as Panel)?.Children.Remove(popup);
    }

    protected override void OnDetachedFromVisualTree(Avalonia.VisualTreeAttachmentEventArgs e)
    {
        ClosePreview();
        base.OnDetachedFromVisualTree(e);
    }

    protected override void OnDataContextChanged(EventArgs e)
    {
        base.OnDataContextChanged(e);
        ClosePreview();
    }

    /// The ⋯ button: the card menu, built when opened so it shows the current state.
    private void OnMoreClick(object? sender, RoutedEventArgs e)
    {
        ClosePreview();
        if (sender is Button button && Card is { } card) HomeMenus.Show(button, HomeMenus.CardItems(card.Home, card));
    }

    /// Right click, or the Menu key on a focused card.
    private void OnContextRequested(object? sender, ContextRequestedEventArgs e)
    {
        if (Card is not { } card) return;
        ClosePreview();
        HomeMenus.Show(CardRoot, HomeMenus.CardItems(card.Home, card), atPointer: e.TryGetPosition(CardRoot, out _));
        e.Handled = true;
    }
}
