using Myra.App.HomeUi;
using Myra.Core;

namespace Myra.App.ViewModels;

public sealed partial class MainViewModel
{
    /// Pick for Me over any list of titles. scope names it in the window, for example "your Watchlist" or
    /// "Movies". Plays the chosen title, if one is chosen.
    public async Task PickAsync(string scope, IReadOnlyList<EntertainmentTitle> titles, MyraMood? mood = null, Action? resetFilters = null)
    {
        if (Windows is not { } windows) return;
        var candidates = titles.ToList();
        var pick = new PickForMeViewModel(this,
            () => PickForMeViewModel.Rank(scope, candidates, Entertainment.Personal, mood, Entertainment.Catalogue), resetFilters);
        LastPick = pick;
        if (await windows.ShowPickAsync(pick) is { } chosen) await StartTitleAsync(chosen);
    }
}
