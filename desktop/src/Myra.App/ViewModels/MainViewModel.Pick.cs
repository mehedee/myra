using Myra.App.HomeUi;
using Myra.Core;

namespace Myra.App.ViewModels;

public sealed partial class MainViewModel
{
    private bool _picking;

    /// Pick for Me over any list of titles. scope names it in the window, for example "your Watchlist" or
    /// "Movies". Plays the chosen title, if one is chosen.
    public async Task PickAsync(string scope, IReadOnlyList<EntertainmentTitle> titles, MyraMood? mood = null, Action? resetFilters = null)
    {
        if (Windows is not { } windows || _picking) return;
        _picking = true;
        try
        {
            var candidates = titles.ToList();
            Task<PickSession> Rank()
            {
                var (personal, library) = (Entertainment.Personal, Entertainment.Catalogue);
                return Task.Run(() => PickForMeViewModel.Rank(scope, candidates, personal, mood, library));
            }
            var pick = new PickForMeViewModel(this, await Rank(), Rank, resetFilters);
            LastPick = pick;
            if (await windows.ShowPickAsync(pick) is { } chosen) await StartTitleAsync(chosen);
        }
        finally
        {
            _picking = false;
        }
    }
}
