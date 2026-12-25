using Avalonia;
using Avalonia.Automation;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Layout;
using Avalonia.Media;
using Myra.App.Chrome;
using Myra.App.Controls;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.Pages;

/// The Movies or TV Series page: heading and count, one row of filters, and the virtualized poster grid.
public sealed class CataloguePage : LibraryPage
{
    public EntertainmentKind Kind { get; set; }

    private CatalogueViewModel _model = null!;
    private readonly TextBlock _count = new() { VerticalAlignment = VerticalAlignment.Bottom, Margin = new Thickness(0, 0, 0, 3) };
    private readonly Button _category = new();
    private readonly List<(string Facet, Button Button)> _facets = [];
    private readonly ToggleButton _watched = new() { Classes = { "chip" } };
    private readonly Button _pick = new() { Name = "CataloguePick", Content = "Pick for Me", VerticalAlignment = VerticalAlignment.Bottom };
    private readonly Button _more = new() { Content = "More" };
    private readonly Button _clear = new() { Classes = { "link" }, VerticalAlignment = VerticalAlignment.Center };
    private readonly ComboBox _sort = new() { MinWidth = 140 };
    private readonly Button _direction = new();
    private readonly TitleGrid _grid = new();
    private readonly ContentControl _empty = new() { IsVisible = false, VerticalAlignment = VerticalAlignment.Top };
    private bool _rendering;

    public TitleGrid Grid => _grid;

    protected override bool IsShown(MainViewModel main) =>
        Kind == EntertainmentKind.Movie ? main.IsMoviesPage : main.IsSeriesPage;

    protected override void Attach()
    {
        _model = Kind == EntertainmentKind.Movie ? Main.Movies : Main.Series;
        var heading = Text(_model.Heading, 24, FontWeight.Bold);
        _count.Classes.Add("muted");
        _count.Name = "CatalogueCount";
        var header = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12, Children = { heading, _count, _pick } };
        ToolTip.SetTip(_pick, "One suggestion from the titles on this page");
        _pick.Click += (_, _) => Main.Post(MyraCommand.PickSomething);

        var filters = new WrapPanel { ItemSpacing = 5, LineSpacing = 8, Name = "CatalogueFilters" };
        _category.Name = "CategoryFilter";
        _category.Click += (_, _) => ShowCategories();
        filters.Children.Add(_category);
        foreach (var facet in _model.Facets)
        {
            var button = new Button { Name = facet + "Filter" };
            button.Flyout = FacetFlyout(facet);
            _facets.Add((facet, button));
            filters.Children.Add(button);
        }
        _watched.Name = "HideWatchedFilter";
        _watched.IsCheckedChanged += (_, _) =>
        {
            if (!_rendering) _model.HideWatched = _watched.IsChecked == true;
        };
        filters.Children.Add(_watched);
        _more.Name = "MoreFilters";
        _more.Click += (_, _) => ShowMore();
        filters.Children.Add(_more);
        _clear.Name = "ClearCatalogueFilters";
        _clear.Click += (_, _) => _model.ClearFilters();
        filters.Children.Add(_clear);

        _sort.ItemsSource = _model.Sorts;
        _sort.SelectedItem = _model.Sort;
        _sort.Name = "CatalogueSort";
        AutomationProperties.SetName(_sort, "Sort by");
        _sort.SelectionChanged += (_, _) =>
        {
            if (!_rendering && _sort.SelectedItem is CatalogueSort sort) _model.Sort = sort;
        };
        _direction.Click += (_, _) => _model.IsReversed = !_model.IsReversed;
        AutomationProperties.SetName(_direction, "Reverse sort direction");
        ToolTip.SetTip(_direction, "Reverse the sort direction");
        var sorting = new StackPanel
        {
            Orientation = Orientation.Horizontal, Spacing = 6, HorizontalAlignment = HorizontalAlignment.Right,
            VerticalAlignment = VerticalAlignment.Top, Children = { _sort, _direction },
        };

        var row = new Avalonia.Controls.Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto"), ColumnSpacing = 8 };
        Avalonia.Controls.Grid.SetColumn(sorting, 1);
        row.Children.Add(filters);
        row.Children.Add(sorting);

        var top = new StackPanel { Spacing = 12, Margin = new Thickness(0, 0, 0, 14), Children = { header, row } };
        var body = new Panel { Children = { _grid, _empty } };
        var dock = new DockPanel { Margin = new Thickness(26, 14, 10, 0) };
        DockPanel.SetDock(top, Dock.Top);
        dock.Children.Add(top);
        dock.Children.Add(body);
        Content = dock;
        _model.Updated += Render;
    }

    protected override Task RefreshAsync() => _model.ReloadAsync();

    private void Render()
    {
        _rendering = true;
        try
        {
            _count.Text = _model.CountText;
            var chip = _model.Chips.FirstOrDefault(c => c.Id == _model.Chip);
            _category.Content = Dropdown(chip?.Label ?? "All Categories");
            _category.IsVisible = _model.Chips.Count > 1 || _model.Chip != CatalogueViewModel.AllCategories;
            foreach (var (facet, button) in _facets)
            {
                button.Content = Dropdown(_model.FacetLabel(facet));
                AutomationProperties.SetName(button, _model.FacetLabel(facet));
            }
            _watched.IsChecked = _model.HideWatched;
            _watched.Content = _model.HideWatched ? "✓ Hide watched" : "Hide watched";
            _clear.IsVisible = _model.ActiveCount > 0;
            _clear.Content = $"Clear {_model.ActiveCount}";
            _sort.SelectedItem = _model.Sort;
            _direction.Content = _model.IsReversed ? "↑" : "↓";

            _pick.IsEnabled = _model.Results.Count > 0;
            _grid.Show(Main.Home, _model.Results);
            _grid.IsVisible = _model.Results.Count > 0;
            _empty.IsVisible = _model.Results.Count == 0;
            _empty.Content = _model.Results.Count > 0 ? null : _model.Total == 0
                ? Empty("IconMovie", "Nothing here yet", "Titles appear here when your sources have them.")
                : Empty("IconSearch", "No matches", "Try removing a filter.");
        }
        finally
        {
            _rendering = false;
        }
    }

    private static StackPanel Dropdown(string label)
    {
        var chevron = ShellIcon.Create("IconChevronDown", 9);
        chevron.Opacity = 0.6;
        return new StackPanel
        {
            Orientation = Orientation.Horizontal, Spacing = 6,
            Children = { new TextBlock { Text = label, MaxWidth = 180, TextTrimming = TextTrimming.CharacterEllipsis }, chevron },
        };
    }

    private void ShowCategories()
    {
        var menu = new MenuFlyout();
        void Add(string id, string header)
        {
            var item = new MenuItem { Header = header, ToggleType = MenuItemToggleType.Radio, IsChecked = _model.Chip == id };
            item.Click += (_, _) => _model.Chip = id;
            menu.Items.Add(item);
        }
        Add(CatalogueViewModel.AllCategories, "All Categories");
        foreach (var chip in _model.Chips) Add(chip.Id, $"{chip.Label} ({chip.Count:N0})");
        menu.ShowAt(_category);
    }

    /// A searchable list of checkboxes with counts, built when it opens so it matches the library.
    private Flyout FacetFlyout(string facet)
    {
        var search = new TextBox { Watermark = "Search " + facet.ToLowerInvariant(), Name = "FacetSearch" };
        var options = new ListBox { MaxHeight = 320, Name = "FacetOptions" };
        options.ItemTemplate = new Avalonia.Controls.Templates.FuncDataTemplate<(string Value, string Label, int Count)>((option, _) =>
        {
            var box = new CheckBox { Content = $"{option.Label}  ({option.Count:N0})", IsChecked = _model.Selected(facet).Contains(option.Value) };
            box.IsCheckedChanged += (_, _) => _model.Toggle(facet, option.Value, box.IsChecked == true);
            return box;
        }, supportsRecycling: false);
        void Fill() => options.ItemsSource = _model.Options(facet)
            .Where(o => o.Label.Contains(search.Text ?? "", StringComparison.CurrentCultureIgnoreCase)).ToList();
        search.TextChanged += (_, _) => Fill();
        var flyout = new Flyout
        {
            Placement = PlacementMode.BottomEdgeAlignedLeft,
            Content = new StackPanel { Width = 250, Spacing = 8, Children = { search, options } },
        };
        flyout.Opening += (_, _) =>
        {
            search.Text = "";
            Fill();
        };
        return flyout;
    }

    private void ShowMore()
    {
        var menu = new MenuFlyout();
        void Group(string header, IReadOnlyList<CatalogueChoice> choices, CatalogueChoice current, Action<CatalogueChoice> choose)
        {
            var group = new MenuItem { Header = header };
            foreach (var choice in choices)
            {
                var item = new MenuItem { Header = choice.Label, ToggleType = MenuItemToggleType.Radio, IsChecked = choice == current };
                item.Click += (_, _) => choose(choice);
                group.Items.Add(item);
            }
            menu.Items.Add(group);
        }
        Group("TMDB Rating", CatalogueViewModel.RatingChoices, _model.Rating, c => _model.Rating = c);
        Group("Runtime", CatalogueViewModel.RuntimeChoices, _model.Runtime, c => _model.Runtime = c);
        Group("Released", CatalogueViewModel.ReleasedChoices, _model.Released, c => _model.Released = c);
        menu.Items.Add(new Separator());
        var clear = new MenuItem { Header = "Clear These Filters", IsEnabled = _model.ActiveCount > 0 };
        clear.Click += (_, _) => _model.ClearFilters();
        menu.Items.Add(clear);
        menu.ShowAt(_more);
    }
}
