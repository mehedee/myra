using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Threading;
using Avalonia.VisualTree;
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
            if (!_returning && e.NavigationMethod is NavigationMethod.Tab or NavigationMethod.Directional) Arm();
        });
        AddHandler(LostFocusEvent, (_, _) => Disarm());
        AddHandler(KeyDownEvent, (_, e) =>
        {
            if (e.Key == Key.B && e.KeyModifiers == KeyModifiers.None && Card is { } card)
            {
                card.Home.ToggleWatchlistCommand.Execute(card);
                e.Handled = true;
            }
            else if (e.Key == Key.Escape && Preview is not null)
            {
                ClosePreview();
                e.Handled = true;
            }
            else if (e.Key == Key.Down && e.KeyModifiers == KeyModifiers.None && e.Source is Visual source && CardRoot.IsVisualAncestorOf(source))
                e.Handled = EnterPreview(source as InputElement);
        });
        // A press on the card opens Details or a menu: the preview would be in the way.
        AddHandler(PointerPressedEvent, (_, _) => ClosePreview(), RoutingStrategies.Tunnel);
    }

    /// The preview popup while it is open (for checks).
    public Popup? Preview { get; private set; }

    private HomeCardViewModel? Card => DataContext as HomeCardViewModel;

    /// Puts keyboard focus back on the poster.
    internal void FocusTile() => CardRoot.GetVisualDescendants().OfType<Button>().FirstOrDefault()?.Focus(NavigationMethod.Tab);

    private void Arm()
    {
        _close.Stop();
        if (Preview is null) _open.Start();
    }

    private void Disarm()
    {
        _open.Stop();
        if (Preview is { Child: { IsKeyboardFocusWithin: false } }) _close.Start();
    }

    /// The card button to return to, and a guard so returning does not open the preview again.
    private InputElement? _origin;
    private bool _returning;

    private static List<Button> PreviewButtons(Visual preview) => preview.GetVisualDescendants().OfType<Button>()
        .Where(b => b.Focusable && b.IsEffectivelyVisible && b.IsEffectivelyEnabled).ToList();

    /// Down on a focused card moves into its preview, opening it first.
    private bool EnterPreview(InputElement? origin)
    {
        ShowPreview();
        if (Preview?.Child is not Control content) return false;
        _origin = origin;
        _close.Stop();
        // The popup has no buttons to focus until it is laid out.
        content.UpdateLayout();
        if (PreviewButtons(content).FirstOrDefault()?.Focus(NavigationMethod.Directional) != true)
            Dispatcher.UIThread.Post(() => PreviewButtons(content).FirstOrDefault()?.Focus(NavigationMethod.Directional), DispatcherPriority.Loaded);
        return true;
    }

    /// Escape returns to the card. Tab past either end of the preview closes it and moves on from the card.
    private void OnPreviewKeyDown(object? sender, KeyEventArgs e)
    {
        if (sender is not Control content) return;
        NavigationDirection? onward = null;
        if (e.Key == Key.Tab)
        {
            var buttons = PreviewButtons(content);
            var back = e.KeyModifiers.HasFlag(KeyModifiers.Shift);
            var focused = TopLevel.GetTopLevel(content)?.FocusManager?.GetFocusedElement();
            var index = buttons.FindIndex(b => ReferenceEquals(b, focused));
            var next = index + (back ? -1 : 1);
            e.Handled = true;
            if (next >= 0 && next < buttons.Count)
            {
                buttons[next].Focus(NavigationMethod.Tab);
                return;
            }
            onward = back ? NavigationDirection.Previous : NavigationDirection.Next;
        }
        else if (e.Key != Key.Escape) return;
        e.Handled = true;
        var origin = _origin ?? CardRoot.GetVisualDescendants().OfType<Button>().First();
        _returning = true;
        ClosePreview();
        // Shift+Tab off the start lands on the card itself; Tab off the end goes to what follows it.
        origin.Focus(NavigationMethod.Directional);
        if (onward == NavigationDirection.Next)
            KeyboardNavigationHandler.GetNext(origin, NavigationDirection.Next)?.Focus(NavigationMethod.Tab);
        _returning = false;
    }

    public void ShowPreview()
    {
        _open.Stop();
        if (Preview is not null || Card is not { } card) return;
        var content = new PreviewCard { DataContext = new PreviewViewModel(card.Home, card) };
        content.PointerEntered += (_, _) => _close.Stop();
        content.PointerExited += (_, _) =>
        {
            if (!content.IsKeyboardFocusWithin) _close.Start();
        };
        content.AddHandler(KeyDownEvent, OnPreviewKeyDown);
        content.AddHandler(GotFocusEvent, (_, _) => _close.Stop());
        // Focus that leaves the preview for somewhere else (not back to the card) closes it.
        content.AddHandler(LostFocusEvent, (_, _) => Dispatcher.UIThread.Post(() =>
        {
            if (ReferenceEquals(Preview?.Child, content) && !content.IsKeyboardFocusWithin && !IsKeyboardFocusWithin) _close.Start();
        }));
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
