namespace Myra.Core;

public enum MyraThumb
{
    Down,
    Up,
    Love,
}

/// Thumbs feedback. Older data (liked, disliked, star ratings) is read, never rewritten.
public static class MyraThumbs
{
    public static string RawValue(this MyraThumb thumb) => thumb switch
    {
        MyraThumb.Down => "down",
        MyraThumb.Up => "up",
        _ => "love",
    };

    public static MyraThumb? Parse(string? value) => value switch
    {
        "down" => MyraThumb.Down,
        "up" => MyraThumb.Up,
        "love" => MyraThumb.Love,
        _ => null,
    };

    /// An explicit thumb, else the older liked and disliked sets.
    public static MyraThumb? Chosen(EntertainmentPersonalData personal, string titleId)
    {
        if (Parse(personal.Thumbs?.GetValueOrDefault(titleId)) is { } thumb) return thumb;
        if (personal.RecommendationFeedback?.Liked.Contains(titleId) == true) return MyraThumb.Up;
        return personal.RecommendationFeedback?.Disliked.Contains(titleId) == true ? MyraThumb.Down : null;
    }

    /// Stars: 1 or 2 down, 4 up, 5 love; 3 gives no thumb.
    public static MyraThumb? FromStars(double stars) => stars switch
    {
        <= 2 => MyraThumb.Down,
        4 => MyraThumb.Up,
        5 => MyraThumb.Love,
        _ => null,
    };

    public static MyraThumb? Effective(EntertainmentPersonalData personal, string titleId) =>
        Chosen(personal, titleId)
        ?? (personal.Ratings is { } ratings && ratings.TryGetValue(titleId, out var stars) ? FromStars(stars) : null);

    /// Changes personal data in place (see EntertainmentStore.SetThumb, which saves it).
    internal static void Write(EntertainmentPersonalData data, string titleId, MyraThumb? thumb)
    {
        var feedback = data.RecommendationFeedback ??= new MyraRecommendationFeedback();
        feedback.Liked.Remove(titleId);
        feedback.Disliked.Remove(titleId);
        if (thumb is not { } value)
        {
            data.Thumbs?.Remove(titleId);
            return;
        }
        (data.Thumbs ??= [])[titleId] = value.RawValue();
        (value == MyraThumb.Down ? feedback.Disliked : feedback.Liked).Add(titleId);
    }
}
