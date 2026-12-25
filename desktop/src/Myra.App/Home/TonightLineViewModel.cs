using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.HomeUi;

/// The Tonight line (macOS TonightLine): what fits into the evening. Ranking runs off the UI thread on this
/// computer; nothing is sent anywhere. Changed is raised on the UI thread when the plan changes.
public sealed class TonightLineViewModel(HomeViewModel home)
{
    private IReadOnlyList<EntertainmentTitle> _filtered = [], _library = [];
    private EntertainmentPersonalData? _personal;
    private EntertainmentTitle? _resume;
    private IReadOnlyList<MyraRecommendation> _ranked = [];
    private CancellationTokenSource? _ranking;
    private ulong _shuffle;
    private DateTimeOffset? _finishBy;
    private int _unknown;

    public HomeViewModel Home => home;
    /// The clock behind the line; checks replace it.
    public Func<DateTimeOffset> Now { get; set; } = () => DateTimeOffset.Now;
    public TonightPlan Plan { get; private set; } = new(DateTimeOffset.Now);
    public bool IsRanking { get; private set; }
    public DateTimeOffset? FinishBy => _finishBy;
    public MyraMood? Mood => home.SelectedMood;
    public bool IsList => home.Settings.TonightAsList;

    public event Action? Changed;

    public string Headline => _finishBy is { } finish ? $"Tonight, done by {Clock(finish)}" : "Tonight";
    public static string Clock(DateTimeOffset date) => date.ToString("HH:mm", System.Globalization.CultureInfo.InvariantCulture);

    public bool IsEmpty => Plan.Blocks.Count == 0;
    public string EmptyTitle =>
        Plan.Blocked is not null && _finishBy is { } finish ? $"Nothing fits before {Clock(finish)}."
        : Mood is null ? "No running times yet." : "Nothing matches this mood.";
    public string EmptyDetail =>
        Plan.Blocked is { } blocked && _finishBy is not null
            ? $"{blocked.Title.DisplayName} needs {MyraRecommender.Duration(blocked.Minutes)}. It would end at {Clock(Plan.At(blocked.Minutes))}."
            : Plan.UnknownRuntime > 0
                ? $"{Plan.UnknownRuntime:N0} titles have no running time. Myra can look them up on TMDB."
                : "Try another mood, or clear the filters.";
    public bool OffersMetadata => _finishBy is null && Plan.UnknownRuntime > 0;

    /// New data from Home. Keeps the chosen finish time.
    internal void Update(
        IReadOnlyList<EntertainmentTitle> filtered, IReadOnlyList<EntertainmentTitle> library, EntertainmentPersonalData personal,
        EntertainmentTitle? resume)
    {
        (_filtered, _library, _personal, _resume) = (filtered, library, personal, resume);
        Rank();
    }

    public void SetFinishBy(DateTimeOffset? finishBy)
    {
        if (finishBy == _finishBy) return;
        _finishBy = finishBy;
        // Shows the new time at once, then ranks for it.
        Replan();
        Rank();
    }

    public void Nudge(int direction) => SetFinishBy(TonightPlanner.Nudge(Now(), _finishBy, direction));

    public void Extend() => SetFinishBy(_finishBy is { } finish ? TonightPlanner.Quarter(finish.AddMinutes(30)) : null);

    public void Shuffle()
    {
        _shuffle++;
        Rank();
    }

    public void ToggleList()
    {
        home.Settings.TonightAsList = !home.Settings.TonightAsList;
        home.SaveSettings();
        Changed?.Invoke();
    }

    /// Time moved on: a finish time that has passed is dropped and the plan is laid out again.
    public void Tick()
    {
        if (_finishBy is { } finish && finish <= Now())
        {
            _finishBy = null;
            Rank();
        }
        Replan();
    }

    private void Replan()
    {
        Plan = TonightPlanner.Plan(_resume, _ranked, Now(), _finishBy) with { UnknownRuntime = _unknown };
        Changed?.Invoke();
    }

    private void Rank()
    {
        if (_personal is not { } personal) return;
        _ranking?.Cancel();
        var cancellation = _ranking = new CancellationTokenSource();
        var (filtered, library, mood) = (_filtered, _library, Mood);
        var now = Now();
        var limit = _finishBy is { } finish ? Math.Max(1, (int)(finish - now).TotalMinutes) : TonightPlanner.LineMinutes;
        // The evening runs until 05:00, so the line stays the same after midnight.
        var seed = DiscoveryEngine.EpochDay(now.AddHours(-5)) + _shuffle;
        IsRanking = true;
        _ = Task.Run(() =>
        {
            var context = (personal.RecommendationFeedback ?? new MyraRecommendationFeedback())
                .Apply(new MyraViewingContext { Date = now, Mood = mood, Seed = seed });
            var moodLimit = mood?.MaximumMinutes() ?? TonightPlanner.LineMinutes;
            var ranked = MyraRecommender.Recommend(
                filtered, personal, context with { AvailableMinutes = Math.Min(limit, moodLimit) }, 24, library);
            // Nothing fits: rank for the whole line, so the line can name what would.
            if (ranked.Count == 0)
                ranked = MyraRecommender.Recommend(filtered, personal, context with { AvailableMinutes = moodLimit }, 24, library);
            var unknown = filtered.Count(t => !personal.Watched.Contains(t.Id) && TonightPlanner.Minutes(t) is null);
            return (ranked, unknown);
        }, cancellation.Token).ContinueWith(task => Avalonia.Threading.Dispatcher.UIThread.Post(() =>
        {
            if (cancellation.IsCancellationRequested) return;
            IsRanking = false;
            if (!task.IsCompletedSuccessfully) return;
            (_ranked, _unknown) = task.Result;
            Replan();
        }), TaskScheduler.Default);
    }
}
