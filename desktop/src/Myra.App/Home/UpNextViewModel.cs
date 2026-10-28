using System.Collections.ObjectModel;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.HomeUi;

/// Anything on Home that stands for a title: a poster card or an Up Next tile.
public interface IHomeTitleItem
{
    EntertainmentTitle Title { get; }
}

/// One Up Next tile (macOS HomeStillCard): a 16:9 still with the title, a progress bar and a line such as
/// "S1, E2 · 1h 5m left". Every displayed value is computed once, off the UI thread.
public sealed class UpNextTileViewModel : IHomeTitleItem
{
    private sealed record Display(string Id, string DisplayName, string Subtitle, double? Progress, Uri? PosterUrl);

    private readonly Display _display;

    public UpNextTileViewModel(HomeViewModel home, UpNextTile tile)
    {
        Home = home;
        Title = tile.Title;
        _display = new Display(tile.Id, tile.DisplayName, tile.Subtitle, tile.Progress, tile.Title.PosterUrl);
    }

    public HomeViewModel Home { get; }
    public EntertainmentTitle Title { get; internal set; }
    public string DisplayName => _display.DisplayName;
    public string Subtitle => _display.Subtitle;
    public bool HasProgress => _display.Progress is not null;
    /// Percent for the progress bar.
    public double ProgressPercent => (_display.Progress ?? 0) * 100;
    public IReadOnlyList<ArtworkCandidate> Artwork => ArtworkResolver.PosterCandidates(Title);
    public string ResumeLabel => "Resume " + DisplayName;
    public bool ShowsSameAs(UpNextTileViewModel other) => _display == other._display;
}

/// The Up Next row: wide tiles for unfinished movies and episodes, newest first. It replaces Continue
/// Watching. Clear Up Next keeps the confirmation of the old Clear button.
public sealed partial class UpNextViewModel(HomeViewModel home) : ObservableObject
{
    public ObservableCollection<UpNextTileViewModel> Tiles { get; } = [];
    public HomeViewModel Home => home;
    public string Name => UpNext.Name;
    public string Subtitle => UpNext.Subtitle;
    public string ClearMenuLabel => UpNext.ClearMenuLabel;
    public int Count => Tiles.Count;
    public bool HasTiles => Tiles.Count > 0;

    /// Keeps tile instances whose displayed values did not change, so their stills are not reloaded.
    internal void Update(IReadOnlyList<UpNextTileViewModel> wanted)
    {
        for (var i = 0; i < wanted.Count; i++)
        {
            if (i >= Tiles.Count) Tiles.Add(wanted[i]);
            else if (ReferenceEquals(Tiles[i], wanted[i])) continue;
            else if (Tiles[i].ShowsSameAs(wanted[i])) Tiles[i].Title = wanted[i].Title;
            else Tiles[i] = wanted[i];
        }
        while (Tiles.Count > wanted.Count) Tiles.RemoveAt(Tiles.Count - 1);
        OnPropertyChanged(nameof(Count));
        OnPropertyChanged(nameof(HasTiles));
    }

    /// Whether Clear Up Next is available, for the menu item and its tooltip.
    public bool CanClear => home.ClearUpNextCommand.CanExecute(null);
    public string ClearTooltip => home.ClearUpNextCommand.CanExecute(null) ? "" : "Nothing to clear, or Up Next is being cleared.";
    internal void RefreshClear()
    {
        OnPropertyChanged(nameof(CanClear));
        OnPropertyChanged(nameof(ClearTooltip));
    }
}
