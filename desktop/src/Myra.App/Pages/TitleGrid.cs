using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Templates;
using Avalonia.Layout;
using Avalonia.Styling;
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
        ItemTemplate = new FuncDataTemplate<IReadOnlyList<EntertainmentTitle>>((row, _) => Row(row), supportsRecycling: false);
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
        ItemsSource = _titles.Chunk(_columns).ToList<IReadOnlyList<EntertainmentTitle>>();
    }

    private Control Row(IReadOnlyList<EntertainmentTitle>? titles)
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal };
        if (_home is not null)
            foreach (var title in titles ?? [])
                row.Children.Add(new PosterCard { DataContext = _home.CreateCard(title) });
        return row;
    }
}
