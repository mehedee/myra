using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Templates;
using Avalonia.Input;
using Avalonia.Layout;
using Avalonia.Styling;
using Avalonia.VisualTree;
using Myra.App.HomeUi;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.Pages;

/// A poster grid for any number of titles. The list is virtualized by rows, so only the cards on screen
/// exist, however large the library is.
public sealed class TitleGrid : ListBox
{
    /// A poster card and its trailing space.
    public const double CellWidth = 164;

    private IReadOnlyList<EntertainmentTitle> _titles = [];
    private HomeViewModel? _home;
    private int _columns = 1;

    protected override Type StyleKeyOverride => typeof(ListBox);

    public TitleGrid()
    {
        Background = Avalonia.Media.Brushes.Transparent;
        ScrollViewer.SetHorizontalScrollBarVisibility(this, Avalonia.Controls.Primitives.ScrollBarVisibility.Disabled);
        ItemTemplate = new FuncDataTemplate<Span>((row, _) => Row(row), supportsRecycling: false);
        // Tab reaches every poster, not only the first.
        KeyboardNavigation.SetTabNavigation(this, KeyboardNavigationMode.Continue);
        Styles.Add(new Style(x => x.OfType<ListBoxItem>())
        {
            Setters = { new Setter(ListBoxItem.PaddingProperty, new Thickness(0, 0, 0, 10)), new Setter(ListBoxItem.FocusableProperty, false) },
        });
        Styles.Add(new Style(x => x.OfType<ListBoxItem>().Class(":selected").Template().Name("PART_ContentPresenter"))
        {
            Setters = { new Setter(Avalonia.Controls.Presenters.ContentPresenter.BackgroundProperty, Avalonia.Media.Brushes.Transparent) },
        });
    }

    public void Show(HomeViewModel home, IReadOnlyList<EntertainmentTitle> titles)
    {
        // The same titles in the same order (a watchlist or progress change): update the cards that exist and
        // keep the scroll position and the focused poster.
        if (ReferenceEquals(home, _home) && titles.Count == _titles.Count && titles.Select(t => t.Id).SequenceEqual(_titles.Select(t => t.Id)))
        {
            _titles = titles;
            foreach (var card in this.GetVisualDescendants().OfType<PosterCard>().ToList())
            {
                if (card.DataContext is not HomeCardViewModel shown) continue;
                var index = card.Tag is int at ? at : -1;
                if (index < 0 || index >= titles.Count) continue;
                var next = home.CreateCard(titles[index]);
                if (shown.ShowsSameAs(next)) shown.Title = next.Title;
                else
                {
                    var focused = card.IsKeyboardFocusWithin;
                    card.DataContext = next;
                    if (focused) Avalonia.Threading.Dispatcher.UIThread.Post(() => card.FocusTile(), Avalonia.Threading.DispatcherPriority.Loaded);
                }
            }
            return;
        }
        _home = home;
        _titles = titles;
        Chunk();
    }

    protected override void OnSizeChanged(SizeChangedEventArgs e)
    {
        base.OnSizeChanged(e);
        var columns = Columns(e.NewSize.Width);
        if (columns == _columns) return;
        _columns = columns;
        Chunk();
    }

    private static int Columns(double width) => Math.Max(1, (int)(width / CellWidth));

    private void Chunk()
    {
        if (Bounds.Width > 0) _columns = Columns(Bounds.Width);
        ItemsSource = Enumerable.Range(0, (_titles.Count + _columns - 1) / _columns)
            .Select(r => new Span(r * _columns, Math.Min(_columns, _titles.Count - r * _columns))).ToList();
    }

    /// One row: a position in the list, so a row built later shows the latest titles.
    private sealed record Span(int Start, int Count);

    private Control Row(Span? span)
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal };
        if (_home is not null)
            for (var index = span?.Start ?? 0; index < (span?.Start + span?.Count ?? 0) && index < _titles.Count; index++)
                row.Children.Add(new PosterCard { DataContext = _home.CreateCard(_titles[index]), Tag = index });
        return row;
    }
}
