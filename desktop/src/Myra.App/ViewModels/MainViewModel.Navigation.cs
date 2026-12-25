using System.ComponentModel;
using System.Globalization;
using System.Runtime.CompilerServices;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Myra.App.Chrome;
using Myra.App.HomeUi;
using Myra.Core;

namespace Myra.App.ViewModels;

// Back and Forward, the Movies and TV Series pages, and title pages inside the window.
public sealed partial class MainViewModel
{
    public ShellNavigator Navigator { get; } = new(nameof(ShellSection.Home));

    private CatalogueViewModel? _movies, _series;
    /// The Movies and TV Series pages keep their own filters while Myra is open.
    public CatalogueViewModel Movies => _movies ??= new CatalogueViewModel(this, EntertainmentKind.Movie);
    public CatalogueViewModel Series => _series ??= new CatalogueViewModel(this, EntertainmentKind.Series);

    /// The title page over the current page, or null.
    [ObservableProperty] [NotifyPropertyChangedFor(nameof(IsTitleShown), nameof(IsTitleHidden), nameof(ShowPageTitle))]
    private TitlePageViewModel? _titlePage;

    public bool IsTitleShown => TitlePage is not null;
    public bool IsTitleHidden => TitlePage is null;
    public bool IsMoviesPage => Section == ShellSection.Movies;
    public bool IsSeriesPage => Section == ShellSection.Series;
    /// Movies and TV Series show their own heading, and a title page shows the title.
    public bool ShowPageTitle => !IsTitleShown && Section is not (ShellSection.Movies or ShellSection.Series);

    public bool CanGoBack => !IsPlayerVisible && Navigator.CanGoBack;
    public bool CanGoForward => !IsPlayerVisible && Navigator.CanGoForward;

    private bool _applyingRoute;

    private void InitializeNavigation()
    {
        Navigator.Changed += ApplyRoute;
        Home.PropertyChanged += OnBrowseRouteChanged;
        PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(IsPlayerVisible)) NotifyHistory();
        };
    }

    [RelayCommand] private void GoBack() => Post(MyraCommand.GoBack);
    [RelayCommand] private void GoForward() => Post(MyraCommand.GoForward);

    /// A sidebar or menu choice: it also leaves a title page or See All of the same section.
    public void GoToSection(ShellSection section)
    {
        if (Section != section) Section = section;
        else Navigator.Open(ShellRoute.Section(section.ToString()));
    }

    partial void OnSectionChanged(ShellSection oldValue, ShellSection newValue)
    {
        OnPropertyChanged(nameof(IsMoviesPage));
        OnPropertyChanged(nameof(IsSeriesPage));
        OnPropertyChanged(nameof(ShowPageTitle));
        if (!_applyingRoute) Navigator.Open(ShellRoute.Section(newValue.ToString()));
    }

    /// Home's See All opens and closes through its own property; history follows it.
    private void OnBrowseRouteChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName != nameof(HomeViewModel.Browse) || _applyingRoute) return;
        if (Home.Browse is { } browse)
            Navigator.Open(ShellRoute.SeeAll(RuntimeHelpers.GetHashCode(browse).ToString(CultureInfo.InvariantCulture), browse));
        else if (Navigator.Current.Kind == ShellRouteKind.SeeAll) Navigator.Back();
    }

    /// Opens See All for a list made outside Home (Open Quickly's categories).
    public void ShowSeeAll(string key, string heading, IReadOnlyList<string> titleIds)
    {
        GoToSection(ShellSection.Home);
        var ids = titleIds.ToHashSet();
        Home.Browse = new BrowseViewModel(Home, Store, key, heading,
            _ => Entertainment.Catalogue.Where(t => ids.Contains(t.Id)).ToList(), Home.Engine);
    }

    private void ApplyRoute()
    {
        _applyingRoute = true;
        try
        {
            Section = Enum.Parse<ShellSection>(Navigator.Section);
            var browse = Navigator.Base.Payload as BrowseViewModel;
            if (!ReferenceEquals(Home.Browse, browse))
            {
                Home.Browse = browse;
                // Leaving stopped its sort, and the library may have changed since.
                browse?.Refresh(Home.Engine);
            }
            ShowTitleRoute(Navigator.Current);
        }
        finally
        {
            _applyingRoute = false;
        }
        NotifyHistory();
    }

    private void ShowTitleRoute(ShellRoute route)
    {
        if (route.Kind == ShellRouteKind.Title && TitlePage?.TitleId == route.Value) return;
        var leaving = TitlePage;
        TitlePage = route is { Kind: ShellRouteKind.Title, Payload: EntertainmentTitle title } ? OpenTitlePage(title) : null;
        leaving?.Dispose();
    }

    private TitlePageViewModel OpenTitlePage(EntertainmentTitle title)
    {
        var details = new DetailViewModel(this, title) { CanAskAi = true };
        details.PlayRequested += chosen => _ = StartTitleAsync(chosen);
        details.CloseRequested += () => Navigator.Back();
        details.AiRequested += feature => _ = OpenAiAsync(feature, details.Title);
        return new TitlePageViewModel(this, details);
    }

    private void NotifyHistory()
    {
        OnPropertyChanged(nameof(CanGoBack));
        OnPropertyChanged(nameof(CanGoForward));
        UpdateToolbarAvailability();
    }

    /// Typing a search on a title page shows the page it searches.
    private void LeaveTitleForSearch()
    {
        if (TitlePage is null) return;
        while (Navigator.Current.Kind == ShellRouteKind.Title && Navigator.CanGoBack) Navigator.Back();
    }
}
