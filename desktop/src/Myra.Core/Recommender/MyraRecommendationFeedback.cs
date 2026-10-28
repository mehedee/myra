namespace Myra.Core;

public enum MyraReaction
{
    /// "More Like This".
    Like,
    /// "Less Like This".
    Dislike,
    /// "Not Tonight": hides the title for MyraRecommendationFeedback.DismissalLifetime.
    NotTonight,
}

/// Recommendation feedback stored in personal data as "recommendationFeedback" (macOS-compatible JSON:
/// liked and disliked are arrays of title IDs, dismissed maps a title ID to a Swift date).
/// Personal data written before feedback existed has no such key; the property is then null.
public sealed class MyraRecommendationFeedback
{
    /// "Not Tonight" hides a title for about 18 hours.
    public static readonly TimeSpan DismissalLifetime = TimeSpan.FromHours(18);

    public HashSet<string> Liked { get; set; } = [];
    public HashSet<string> Disliked { get; set; } = [];
    /// "Not Tonight" dismissals; each expires after DismissalLifetime.
    public Dictionary<string, DateTimeOffset> Dismissed { get; set; } = [];

    public HashSet<string> ActiveDismissals(DateTimeOffset at) =>
        Dismissed.Where(pair => at - pair.Value < DismissalLifetime).Select(pair => pair.Key).ToHashSet();

    public MyraRecommendationFeedback Clone() => new()
    {
        Liked = [.. Liked],
        Disliked = [.. Disliked],
        Dismissed = new Dictionary<string, DateTimeOffset>(Dismissed),
    };

    /// Like and Dislike are exclusive toggles. Not Tonight records the time and drops expired entries.
    public void Apply(MyraReaction reaction, string titleId, DateTimeOffset at)
    {
        switch (reaction)
        {
            case MyraReaction.Like:
                Disliked.Remove(titleId);
                if (!Liked.Add(titleId)) Liked.Remove(titleId);
                break;
            case MyraReaction.Dislike:
                Liked.Remove(titleId);
                if (!Disliked.Add(titleId)) Disliked.Remove(titleId);
                break;
            default:
                Dismissed = Dismissed.Where(pair => at - pair.Value < DismissalLifetime).ToDictionary(pair => pair.Key, pair => pair.Value);
                Dismissed[titleId] = at;
                break;
        }
    }

    /// Import-merge: unions likes and dislikes (a title the current profile already holds in the
    /// opposite set is not flipped), and keeps the later dismissal time per title. Same order of
    /// operations as macOS, so an imported like wins over an imported dislike of the same title.
    public static MyraRecommendationFeedback Merge(MyraRecommendationFeedback? current, MyraRecommendationFeedback imported)
    {
        var result = current?.Clone() ?? new MyraRecommendationFeedback();
        result.Liked.UnionWith(imported.Liked.Where(id => !result.Disliked.Contains(id)));
        result.Disliked.UnionWith(imported.Disliked.Where(id => !result.Liked.Contains(id)));
        foreach (var (id, date) in imported.Dismissed)
            result.Dismissed[id] = result.Dismissed.TryGetValue(id, out var existing) && existing > date ? existing : date;
        return result;
    }

    /// Fills the context's feedback fields. Dismissals are evaluated at the context date.
    public MyraViewingContext Apply(MyraViewingContext context) => context with
    {
        Liked = Liked,
        Disliked = Disliked,
        Dismissed = ActiveDismissals(context.Date),
    };
}
