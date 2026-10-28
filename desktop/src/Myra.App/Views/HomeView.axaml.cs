using Avalonia;
using Avalonia.Controls;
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
        }
        _home = home;
        _moods = null;
        MoodHost.Child = null;
        if (home is null) return;
        home.CustomiseRequested += OnCustomiseRequested;
        home.PropertyChanged += OnHomeChanged;
        // One chip per mood; the chosen one is filled with the accent. Choosing it again clears it.
        _moods = new ChipBar<MyraMood>(home.Moods.Select(m => new ChipItem<MyraMood>(m, m.Title())), m => home.SelectedMood == m, home.ToggleMood);
        MoodHost.Child = _moods;
    }

    private void OnHomeChanged(object? sender, System.ComponentModel.PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(HomeViewModel.SelectedMood)) _moods?.Refresh();
    }

    private void OnCustomiseRequested(object? sender, EventArgs e)
    {
        if (_home is null || CustomiseWindow is not null) return;
        var window = CustomiseWindow = new CustomiseHomeWindow(_home.CreateCustomise());
        window.Closed += (_, _) => CustomiseWindow = null;
        if (TopLevel.GetTopLevel(this) is Window owner) _ = window.ShowDialog(owner);
        else window.Show();
    }

    /// Scrolls the page so the chosen automatic shelf is at the top.
    private void OnBrowseClick(object? sender, RoutedEventArgs e)
    {
        if (sender is Control { Tag: string id }) ScrollToShelf(id);
    }

    public bool ScrollToShelf(string anchorId)
    {
        var shelf = this.GetVisualDescendants().OfType<HomeShelfView>().FirstOrDefault(v => (v.DataContext as HomeShelfViewModel)?.AnchorId == anchorId);
        if (shelf?.TranslatePoint(new Point(0, 0), PageContent) is not { } point) return false;
        Scroller.Offset = new Vector(Scroller.Offset.X, Math.Max(0, point.Y + 8));
        return true;
    }
}
