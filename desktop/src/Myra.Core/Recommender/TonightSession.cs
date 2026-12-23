namespace Myra.Core;

/// Tonight's pick for the Home banner: one recommendation, "Another" for the next one, "Why?" for its
/// reasons, and the ranked mood shelf. Ranking runs on this machine from the mood, the time of day, an
/// explicit or estimated time budget, viewing history, feedback and rating. No AI request is made.
///
/// Call Refresh with the titles that pass the current Home filters whenever the filters, the mood or
/// personal data change. Refresh resets the pick to the best suggestion. The clock, the time zone and the
/// novelty seed are injected, so results are reproducible in tests.
public sealed class TonightSession
{
    /// One pick plus eight mood-shelf titles.
    public const int PoolSize = 9;

    private readonly TimeProvider _clock;
    private readonly TimeZoneInfo _zone;
    private readonly Func<DateTimeOffset, ulong> _seed;
    private readonly Lock _lock = new();
    private IReadOnlyList<MyraRecommendation> _recommendations = [];
    private string _headline = "";
    private MyraMood? _mood;
    private int _index;

    /// seed defaults to the day number, so picks stay stable through an evening and change tomorrow.
    public TonightSession(TimeProvider? clock = null, TimeZoneInfo? zone = null, Func<DateTimeOffset, ulong>? seed = null)
    {
        _clock = clock ?? TimeProvider.System;
        _zone = zone ?? TimeZoneInfo.Local;
        _seed = seed ?? DaySeed;
    }

    public static ulong DaySeed(DateTimeOffset date) => DiscoveryEngine.EpochDay(date);

    /// The viewing context for the current moment and feedback. Exposed for callers that rank other lists.
    public MyraViewingContext Context(EntertainmentPersonalData personal, MyraMood? mood, int? availableMinutes = null)
    {
        var now = _clock.GetUtcNow();
        var local = TimeZoneInfo.ConvertTime(now, _zone);
        var context = new MyraViewingContext { Date = now, Zone = _zone, Mood = mood, AvailableMinutes = availableMinutes, Seed = _seed(local) };
        return (personal.RecommendationFeedback ?? new MyraRecommendationFeedback()).Apply(context);
    }

    /// Ranks filtered (the titles that pass the current Home filters) and resets the pick to the first.
    /// Runs on the calling thread: call it from a worker for large libraries. library, the whole
    /// catalogue, shapes the taste profile when the filters narrow the candidates.
    public void Refresh(IReadOnlyList<EntertainmentTitle> filtered, EntertainmentPersonalData personal, MyraMood? mood = null, int? availableMinutes = null,
        IReadOnlyList<EntertainmentTitle>? library = null)
    {
        var context = Context(personal, mood, availableMinutes);
        var recommendations = MyraRecommender.Recommend(filtered, personal, context, PoolSize, library);
        var headline = MyraRecommender.Headline(context);
        lock (_lock)
        {
            _recommendations = recommendations;
            _headline = headline;
            _mood = mood;
            _index = 0;
        }
    }

    /// "Friday evening · about 2h 40m free". Empty before the first Refresh.
    public string Headline
    {
        get { lock (_lock) return _headline; }
    }

    public MyraMood? Mood
    {
        get { lock (_lock) return _mood; }
    }

    /// All ranked suggestions, best first (at most PoolSize).
    public IReadOnlyList<MyraRecommendation> Recommendations
    {
        get { lock (_lock) return _recommendations; }
    }

    /// The suggestion on the banner. Null when nothing is eligible.
    public MyraRecommendation? Pick
    {
        get
        {
            lock (_lock) return _recommendations.Count == 0 ? null : _recommendations[_index % _recommendations.Count];
        }
    }

    /// "Another" is available when there is a second suggestion.
    public bool CanShowAnother
    {
        get { lock (_lock) return _recommendations.Count > 1; }
    }

    /// Moves to the next suggestion (wrapping to the first) and returns it.
    public MyraRecommendation? Another()
    {
        lock (_lock)
        {
            if (_recommendations.Count == 0) return null;
            if (_recommendations.Count > 1) _index = (_index + 1) % _recommendations.Count;
            return _recommendations[_index];
        }
    }

    /// "Why?": the reasons behind the current pick. Empty when there is no pick; the UI then shows
    /// WhyFallback for a pick with no reason.
    public IReadOnlyList<string> Why => Pick?.Reasons ?? [];

    public const string WhyFallback = "A well-rated unwatched title from your library.";

    public const string WhyFootnote =
        "Ranked on this device from your mood, the time of day and your viewing history. No AI request was made.";

    /// The mood shelf: the other suggestions, in rank order. Empty unless a mood is selected.
    public IReadOnlyList<MyraRecommendation> MoodShelf
    {
        get
        {
            lock (_lock)
            {
                if (_mood is null) return [];
                var pick = _recommendations.Count == 0 ? null : _recommendations[_index % _recommendations.Count];
                return _recommendations.Where(r => r.Id != pick?.Id).ToList();
            }
        }
    }

    /// Name of the mood shelf ("Cosy picks"), or null without a mood.
    public string? MoodShelfName => Mood is { } mood ? $"{mood.Title()} picks" : null;

    public const string MoodShelfSubtitle = "Ranked on this device from your mood, time and history";
}
