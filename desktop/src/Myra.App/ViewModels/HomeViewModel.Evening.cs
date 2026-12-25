using Avalonia.Media;
using Myra.App.HomeUi;
using Myra.Core;

namespace Myra.App.ViewModels;

/// The Tonight line, the movable sections, the Browse tiles and the scope of Pick for Me.
public sealed partial class HomeViewModel
{
    private TonightLineViewModel? _line;
    public TonightLineViewModel Line => _line ??= new TonightLineViewModel(this);

    internal AppSettings Settings => _main.Store.Settings;
    internal void SaveSettings()
    {
        try
        {
            _main.Store.Save();
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            _main.ShowToast("Myra could not save the setting: " + error.Message);
        }
    }

    /// The movable sections in the user's order, and the ones turned off.
    public IReadOnlyList<HomeSection> Sections => Store.HomeCategoryPreferences.ArrangedSections();
    public bool IsSectionHidden(string id) => Store.HomeCategoryPreferences.HiddenSections.Contains(id);

    public void SetSectionHidden(string id, bool hidden)
    {
        Expedite();
        Store.SetHomeSectionHidden(id, hidden);
    }

    public bool ShowsTonightLine => ShowTonight && !IsSectionHidden(HomeSection.Tonight.Id);

    /// Raised after sections were moved, shown or hidden.
    public event EventHandler? SectionsChanged;

    private string _sectionState = "";

    /// Applies the section choices, which change no title.
    private void RefreshSections()
    {
        var preferences = Store.HomeCategoryPreferences;
        var state = string.Join(',', preferences.ArrangedSections().Select(s => s.Id)) + "|" + string.Join(',', preferences.HiddenSections.Order());
        if (state == _sectionState) return;
        _sectionState = state;
        OnPropertyChanged(nameof(ShowsTonightLine));
        SectionsChanged?.Invoke(this, EventArgs.Empty);
    }

    public void BringBackNotTonight()
    {
        Expedite();
        Store.BringBackNotTonight();
    }

    /// Opens the page of one category, from its Browse tile.
    public void OpenCategory(string id)
    {
        var category = _prepared.Categories.FirstOrDefault(c => c.Arranged.Id == id);
        if (category is null) return;
        OpenBrowse("automatic|" + id, category.Name,
            _ => _prepared.Categories.FirstOrDefault(c => c.Arranged.Id == id)?.Titles ?? []);
    }

    /// Pick for Me in what is on screen: the Watchlist, a category page, or Home with its filters.
    private Task PickForCurrentViewAsync(HomeCatalogueFilter prepared)
    {
        if (_main.Section == ShellSection.Personal)
            return _main.PickAsync("your Watchlist", Store.Catalogue.Where(InWatchlist).ToList(), SelectedMood);
        if (Browse is { } browse) return _main.PickAsync(browse.Heading, browse.Results, SelectedMood);
        var scope = SelectedMood is { } mood ? $"{mood.Title().ToLowerInvariant()} titles in your library" : "your library";
        if (prepared != new HomeCatalogueFilter()) scope += ", with your filters";
        return _main.PickAsync(scope, _prepared.Filtered, SelectedMood, Reset);
    }

    /// The colour of each category tile, as on macOS.
    internal static IBrush TileBrush(string categoryId)
    {
        var hue = categoryId switch
        {
            "english-movies" => 0.54, "hindi-movies" => 0.95, "anime" => 0.99, "tv-series" => 0.58, "korean-series" => 0.75,
            "documentaries" => 0.36, "kids-and-family" => 0.10, _ => 0.49,
        };
        return new Avalonia.Media.Immutable.ImmutableSolidColorBrush(new HsvColor(1, hue * 360, 0.64, 0.45).ToRgb());
    }
}
