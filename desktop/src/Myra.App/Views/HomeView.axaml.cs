using System.Collections.ObjectModel;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Templates;
using Avalonia.Data;
using Avalonia.Threading;
using Avalonia.Interactivity;
using Avalonia.VisualTree;
using Myra.App.Controls;
using Myra.App.HomeUi;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.Views;

public partial class HomeView : UserControl
{
    private HomeViewModel? _home;
    private ChipBar<MyraMood>? _moods;

    public HomeView()
    {
        InitializeComponent();
        TmdbLink.Click += (_, _) => ShellLinks.Open("https://www.themoviedb.org");
        DataContextChanged += (_, _) => Attach(DataContext as HomeViewModel);
    }

    /// The "In the mood for" chips (for checks).
    public ChipBar<MyraMood>? Moods => _moods;

    /// The Customise Home sheet while it is open.
    public CustomiseHomeWindow? CustomiseWindow { get; private set; }

    private void Attach(HomeViewModel? home)
    {
        if (_home is not null)
        {
            _home.CustomiseRequested -= OnCustomiseRequested;
            _home.PropertyChanged -= OnHomeChanged;
            _home.SectionsChanged -= OnSectionsChanged;
            _home.Shelves.CollectionChanged -= OnShelvesChanged;
        }
        _home = home;
        _moods = null;
        MoodHost.Child = null;
        if (home is null) return;
        home.CustomiseRequested += OnCustomiseRequested;
        home.PropertyChanged += OnHomeChanged;
        home.SectionsChanged += OnSectionsChanged;
        home.Shelves.CollectionChanged += OnShelvesChanged;
        ArrangeSections();
        FillShelves();
        // One chip per mood; the chosen one is filled with the accent. Choosing it again clears it.
        _moods = new ChipBar<MyraMood>(home.Moods.Select(m => new ChipItem<MyraMood>(m, m.Title())), m => home.SelectedMood == m, home.ToggleMood);
        MoodHost.Child = _moods;
    }

    private void OnHomeChanged(object? sender, System.ComponentModel.PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(HomeViewModel.SelectedMood)) _moods?.Refresh();
    }

    private readonly Dictionary<string, ObservableCollection<HomeShelfViewModel>> _rows = [];
    private bool _filling;

    private void OnSectionsChanged(object? sender, EventArgs e)
    {
        ArrangeSections();
        _home?.Schedule();
    }

    private void OnShelvesChanged(object? sender, System.Collections.Specialized.NotifyCollectionChangedEventArgs e)
    {
        // The list is rebuilt item by item: sort it into the sections once, afterwards.
        if (_filling) return;
        _filling = true;
        Dispatcher.UIThread.Post(() =>
        {
            _filling = false;
            FillShelves();
        });
    }

    private void FillShelves()
    {
        if (_home is null) return;
        foreach (var (id, rows) in _rows)
        {
            var wanted = _home.Shelves.Where(s => s.Section == id).ToList();
            if (rows.SequenceEqual(wanted)) continue;
            rows.Clear();
            foreach (var shelf in wanted) rows.Add(shelf);
        }
    }

    /// Puts the sections in the user's order and hides the ones turned off.
    private void ArrangeSections()
    {
        if (_home is null) return;
        var index = 0;
        foreach (var section in _home.Sections)
        {
            var view = SectionView(section.Id);
            var at = SectionHost.Children.IndexOf(view);
            if (at < 0) SectionHost.Children.Insert(index, view);
            else if (at != index) SectionHost.Children.Move(at, index);
            view.IsVisible = !_home.IsSectionHidden(section.Id);
            index++;
        }
    }

    private Control SectionView(string id)
    {
        if (SectionHost.Children.FirstOrDefault(c => c.Name == "Section_" + id) is { } existing) return existing;
        var rows = _rows[id] = [];
        var list = new ItemsControl
        {
            ItemsSource = rows,
            ItemTemplate = new FuncDataTemplate<HomeShelfViewModel>((_, _) => new HomeShelfView()),
        };
        list.Bind(IsVisibleProperty, new Binding(nameof(HomeViewModel.HasCatalogue)));
        return new StackPanel { Name = "Section_" + id, Children = { list } };
    }

    private void OnCustomiseRequested(object? sender, EventArgs e)
    {
        if (_home is null || CustomiseWindow is not null) return;
        var window = CustomiseWindow = new CustomiseHomeWindow(_home.CreateCustomise());
        window.Closed += (_, _) => CustomiseWindow = null;
        if (TopLevel.GetTopLevel(this) is Window owner) _ = window.ShowDialog(owner);
        else window.Show();
    }

    /// A Browse tile opens the page of its category.
    private void OnBrowseClick(object? sender, RoutedEventArgs e)
    {
        if (sender is Control { Tag: string id }) _home?.OpenCategory(id);
    }

    public bool ScrollToShelf(string anchorId)
    {
        var shelf = this.GetVisualDescendants().OfType<HomeShelfView>().FirstOrDefault(v => (v.DataContext as HomeShelfViewModel)?.AnchorId == anchorId);
        if (shelf?.TranslatePoint(new Point(0, 0), PageContent) is not { } point) return false;
        Scroller.Offset = new Vector(Scroller.Offset.X, Math.Max(0, point.Y + 8));
        return true;
    }
}
