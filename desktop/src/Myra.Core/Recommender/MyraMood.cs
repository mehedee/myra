using System.Globalization;

namespace Myra.Core;

/// Mood presets offered on Home. Each maps to deterministic genre and runtime rules, so
/// recommendations work without a language model. Names match the macOS raw values.
public enum MyraMood
{
    Cosy,
    Thrilling,
    Funny,
    MindBending,
    FeelGood,
    Short,
    Background,
    Learn,
}

public static class MyraMoods
{
    /// The eight presets in Home order.
    public static IReadOnlyList<MyraMood> All { get; } = Enum.GetValues<MyraMood>();

    public static string Title(this MyraMood mood) => mood switch
    {
        MyraMood.Cosy => "Cosy",
        MyraMood.Thrilling => "Thrilling",
        MyraMood.Funny => "Funny",
        MyraMood.MindBending => "Mind-bending",
        MyraMood.FeelGood => "Feel-good",
        MyraMood.Short => "Something short",
        MyraMood.Background => "Background",
        _ => "Learn something",
    };

    /// The macOS raw value (camelCase); stable for settings and cached mood tags.
    public static string RawValue(this MyraMood mood) => mood switch
    {
        MyraMood.MindBending => "mindBending",
        MyraMood.FeelGood => "feelGood",
        _ => mood.ToString().ToLowerInvariant(),
    };

    public static IReadOnlySet<string> PreferredGenres(this MyraMood mood) => mood switch
    {
        MyraMood.Cosy => CosyGenres,
        MyraMood.Thrilling => ThrillingGenres,
        MyraMood.Funny => FunnyGenres,
        MyraMood.MindBending => MindBendingGenres,
        MyraMood.FeelGood => FeelGoodGenres,
        MyraMood.Background => BackgroundGenres,
        MyraMood.Learn => LearnGenres,
        _ => NoGenres,
    };

    public static IReadOnlySet<string> AvoidedGenres(this MyraMood mood) => mood switch
    {
        MyraMood.Cosy or MyraMood.FeelGood => ["horror", "war", "thriller"],
        MyraMood.Funny => ["horror", "war"],
        MyraMood.Background => ["mystery", "thriller"],
        _ => NoGenres,
    };

    public static IReadOnlyList<string> Keywords(this MyraMood mood) => mood switch
    {
        MyraMood.Cosy => ["heartwarming", "gentle", "charming", "friendship", "holiday"],
        MyraMood.Thrilling => ["chase", "heist", "survival", "suspense", "escape"],
        MyraMood.Funny => ["comedy", "hilarious", "satire", "quirky"],
        MyraMood.MindBending => ["time", "reality", "memory", "twist", "dimension"],
        MyraMood.FeelGood => ["uplifting", "joy", "dream", "family", "friendship"],
        MyraMood.Learn => ["true story", "history", "nature", "science", "biography"],
        _ => [],
    };

    /// "Something short" is an explicit 95-minute budget; other moods have none.
    public static int? MaximumMinutes(this MyraMood mood) => mood == MyraMood.Short ? 95 : null;

    private static readonly HashSet<string> NoGenres = [];
    private static readonly HashSet<string> CosyGenres = ["family", "animation", "romance", "comedy"];
    private static readonly HashSet<string> ThrillingGenres = ["thriller", "action", "crime", "horror", "adventure"];
    private static readonly HashSet<string> FunnyGenres = ["comedy", "animation"];
    private static readonly HashSet<string> MindBendingGenres = ["science fiction", "mystery", "thriller", "fantasy"];
    private static readonly HashSet<string> FeelGoodGenres = ["comedy", "family", "romance", "music", "adventure"];
    private static readonly HashSet<string> BackgroundGenres = ["comedy", "documentary", "reality", "animation"];
    private static readonly HashSet<string> LearnGenres = ["documentary", "history"];
}

public enum MyraDayPart
{
    Morning,
    Afternoon,
    Evening,
    LateNight,
}

public static class MyraDayParts
{
    /// 05–11 morning, 12–16 afternoon, 17–21 evening, otherwise late night.
    public static MyraDayPart From(DateTimeOffset date, TimeZoneInfo? zone = null) =>
        TimeZoneInfo.ConvertTime(date, zone ?? TimeZoneInfo.Local).Hour switch
        {
            >= 5 and < 12 => MyraDayPart.Morning,
            >= 12 and < 17 => MyraDayPart.Afternoon,
            >= 17 and < 22 => MyraDayPart.Evening,
            _ => MyraDayPart.LateNight,
        };

    public static string Title(this MyraDayPart part) => part switch
    {
        MyraDayPart.Morning => "morning",
        MyraDayPart.Afternoon => "afternoon",
        MyraDayPart.Evening => "evening",
        _ => "late night",
    };
}

/// Everything the recommender knows about the moment. All values are local; nothing here is sent
/// to a model. Pass Date, Zone and Seed explicitly for reproducible results.
public sealed record MyraViewingContext
{
    public DateTimeOffset Date { get; init; } = DateTimeOffset.Now;
    /// The user's time zone for time of day and weekday. Local by default.
    public TimeZoneInfo Zone { get; init; } = TimeZoneInfo.Local;
    public MyraMood? Mood { get; init; }
    /// Explicit minutes the user has. When null, a budget is inferred from the time of day.
    public int? AvailableMinutes { get; init; }
    public IReadOnlySet<string> AvoidGenres { get; init; } = new HashSet<string>();
    public IReadOnlySet<string> Languages { get; init; } = new HashSet<string>();
    public EntertainmentKind? Kind { get; init; }
    public IReadOnlySet<string> Liked { get; init; } = new HashSet<string>();
    public IReadOnlySet<string> Disliked { get; init; } = new HashSet<string>();
    /// Titles dismissed with "Not Tonight"; excluded for this context only.
    public IReadOnlySet<string> Dismissed { get; init; } = new HashSet<string>();
    /// Cached interpretive mood tags per title ID, lower-cased.
    public IReadOnlyDictionary<string, IReadOnlyList<string>> MoodTags { get; init; } = new Dictionary<string, IReadOnlyList<string>>();
    /// Varies novelty jitter so "Another" can rotate results deterministically.
    public ulong Seed { get; init; }
    /// Turns the seeded novelty term off (shared golden fixtures).
    public bool Jitter { get; init; } = true;

    public MyraDayPart DayPart => MyraDayParts.From(Date, Zone);

    public DateTimeOffset LocalDate => TimeZoneInfo.ConvertTime(Date, Zone);

    public bool IsWeekend => LocalDate.DayOfWeek is DayOfWeek.Saturday or DayOfWeek.Sunday;

    /// The explicit budget, else a conservative guess: weeknight late nights are short (110 minutes);
    /// weekend late nights and weeknight evenings get 160; other times have no budget.
    public (int Minutes, bool Explicit)? EffectiveMinutes
    {
        get
        {
            if (AvailableMinutes is > 0) return (AvailableMinutes.Value, true);
            if (Mood?.MaximumMinutes() is { } moodLimit) return (moodLimit, true);
            return (DayPart, IsWeekend) switch
            {
                (MyraDayPart.LateNight, false) => (110, false),
                (MyraDayPart.LateNight, true) or (MyraDayPart.Evening, false) => (160, false),
                _ => null,
            };
        }
    }
}

public sealed record MyraRecommendation(EntertainmentTitle Title, double Score, IReadOnlyList<string> Reasons)
{
    public string Id => Title.Id;

    /// The first two reasons joined for the Tonight banner line.
    public string BannerReason => string.Join(" · ", Reasons.Take(2));
}

internal static class MyraFormat
{
    public static string Duration(int minutes) => minutes >= 60
        ? string.Create(CultureInfo.InvariantCulture, $"{minutes / 60}h {minutes % 60}m")
        : string.Create(CultureInfo.InvariantCulture, $"{minutes}m");
}
