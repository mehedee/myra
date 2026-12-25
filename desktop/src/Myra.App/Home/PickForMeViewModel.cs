using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.HomeUi;

/// "Pick for Me" (macOS PickView): one suggestion from a ranked list, with Suggest Another. Ranked on this
/// computer. It only plays when the user presses Play or Resume.
public sealed partial class PickForMeViewModel : ObservableObject
{
    private readonly MainViewModel _main;
    private readonly Action? _resetFilters;
    private PickSession _session;
    private readonly Func<Task<PickSession>> _rank;
    private bool _dismissed;

    /// rank builds the session on a worker thread; it runs again after "Bring Back".
    public PickForMeViewModel(MainViewModel main, PickSession session, Func<Task<PickSession>> rank, Action? resetFilters = null)
    {
        _main = main;
        _rank = rank;
        _resetFilters = resetFilters;
        _session = session;
        Remember();
    }

    public event Action<EntertainmentTitle>? PlayRequested;
    public event Action<EntertainmentTitle>? DetailsRequested;
    public event Action? CloseRequested;

    /// IDs shown so far, newest last (for checks).
    public List<string> History { get; } = [];

    public MyraRecommendation? Current => _session.Current;
    public EntertainmentTitle? Title => Current?.Title;
    public bool HasPick => Current is not null;
    public bool IsEmpty => Current is null;
    public string Scope => _session.Scope;
    public string From => "From " + Scope;
    public string Name => Title?.DisplayName ?? "";
    public string Facts => Title is { } title ? TitleFacts.Facts(title) : "";
    public IReadOnlyList<string> Reasons => Current?.Reasons ?? [];
    public string Plot => Title?.Metadata?.Overview ?? "";
    public bool HasWrapped => HasPick && _session.HasWrapped;
    public string WrappedText => "You have seen every match. Starting again from the first.";
    public string PlayLabel => Title?.ResumeVersion is null ? "Play" : "Resume";
    public bool CanSuggestAnother => _session.CanSuggestAnother;
    public string AnotherTip => CanSuggestAnother ? "Suggest another title (Ctrl+D)" : "This is the only match";
    public string EmptyText => $"Every unwatched match from {Scope} was shown or hidden for tonight.";
    public bool CanBringBack => IsEmpty && (_dismissed || _main.Entertainment.Personal.RecommendationFeedback?.ActiveDismissals(DateTimeOffset.Now).Count > 0);
    public bool CanResetFilters => IsEmpty && _resetFilters is not null;

    [RelayCommand(CanExecute = nameof(CanSuggestAnother))]
    private void SuggestAnother()
    {
        _session.SuggestAnother();
        Refresh();
    }

    [RelayCommand]
    private void NotTonight()
    {
        if (Title is not { } title) return;
        _main.Home.NotTonight(title.Id);
        _dismissed = true;
        _session.DismissCurrent();
        Refresh();
    }

    [RelayCommand]
    private async Task BringBackAsync()
    {
        _main.Home.BringBackNotTonight();
        _dismissed = false;
        _session = await _rank();
        Refresh();
    }

    [RelayCommand]
    private void Play()
    {
        if (Title is { } title) PlayRequested?.Invoke(title);
    }

    [RelayCommand]
    private void Details()
    {
        if (Title is { } title) DetailsRequested?.Invoke(title);
    }

    [RelayCommand] private void Close() => CloseRequested?.Invoke();

    [RelayCommand]
    private void ResetFilters()
    {
        CloseRequested?.Invoke();
        _resetFilters?.Invoke();
    }

    private void Remember()
    {
        if (Current is { } current) History.Add(current.Id);
    }

    private void Refresh()
    {
        Remember();
        OnPropertyChanged(string.Empty);
        SuggestAnotherCommand.NotifyCanExecuteChanged();
    }

    /// Ranks titles for one scope. When the time of day leaves nothing, the running time is not limited.
    public static PickSession Rank(
        string scope, IReadOnlyList<EntertainmentTitle> titles, EntertainmentPersonalData personal, MyraMood? mood,
        IReadOnlyList<EntertainmentTitle> library)
    {
        var context = new TonightSession().Context(personal, mood);
        var picks = MyraRecommender.Recommend(titles, personal, context, PickSession.Limit, library);
        if (picks.Count < PickSession.Limit && mood?.MaximumMinutes() is null)
        {
            var known = picks.Select(p => p.Id).ToHashSet();
            picks.AddRange(MyraRecommender
                .Recommend(titles, personal, context with { AvailableMinutes = int.MaxValue / 2 }, PickSession.Limit, library)
                .Where(p => !known.Contains(p.Id))
                .Select(p => p with { Reasons = p.Reasons.Where(r => !r.EndsWith("fits your time", StringComparison.Ordinal)).ToList() })
                .Take(PickSession.Limit - picks.Count));
        }
        return new PickSession(scope, picks);
    }
}
