using System.Globalization;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace Myra.Core;

/// A field a smart collection can test.
public enum SmartField
{
    Kind,
    Quality,
    Watched,
    Language,
    Genre,
    Runtime,
    Rating,
    Added,
}

public enum SmartOperator
{
    Is,
    IsNot,
    Under,
    AtLeast,
    Within,
}

/// One row of the builder. Field and operator are stored as text so a rule written by a newer edition
/// never makes the profile unreadable: an unknown rule is kept, and matches nothing.
public sealed record SmartRule
{
    public string Field { get; init; } = "";
    public string Op { get; init; } = "";
    public string Value { get; init; } = "";

    public SmartRule() { }

    public SmartRule(SmartField field, string value, SmartOperator? op = null)
    {
        Field = Raw(field);
        Op = Raw(op ?? Operators(field)[0]);
        Value = value;
    }

    public static string Raw<T>(T value) where T : struct, Enum => JsonNamingPolicy.CamelCase.ConvertName(value.ToString());

    private static T? Parsed<T>(string raw) where T : struct, Enum
    {
        foreach (var value in Enum.GetValues<T>())
            if (string.Equals(Raw(value), raw, StringComparison.Ordinal)) return value;
        return null;
    }

    [JsonIgnore] public SmartField? ParsedField => Parsed<SmartField>(this.Field);
    [JsonIgnore] public SmartOperator? ParsedOp => Parsed<SmartOperator>(Op);

    public static IReadOnlyList<SmartOperator> Operators(SmartField field) => field switch
    {
        SmartField.Watched => [SmartOperator.Is],
        SmartField.Runtime => [SmartOperator.Under, SmartOperator.AtLeast],
        SmartField.Rating => [SmartOperator.AtLeast],
        SmartField.Added => [SmartOperator.Within],
        _ => [SmartOperator.Is, SmartOperator.IsNot],
    };

    /// Fixed choices offered by the builder. Language and genre come from the library instead.
    public static IReadOnlyList<string> FixedValues(SmartField field) => field switch
    {
        SmartField.Kind => ["movie", "series"],
        SmartField.Quality => ["2160p", "1080p", "720p"],
        SmartField.Watched => ["yes", "no"],
        SmartField.Runtime => ["30", "60", "90", "120"],
        SmartField.Rating => ["6", "7", "7.5", "8"],
        SmartField.Added => ["7", "30", "90", "365"],
        _ => [],
    };

    public static string FieldTitle(SmartField field) => field == SmartField.Kind ? "Type" : field.ToString();

    public static string OperatorTitle(SmartOperator op) => op switch
    {
        SmartOperator.Is => "is",
        SmartOperator.IsNot => "is not",
        SmartOperator.Under => "is under",
        SmartOperator.AtLeast => "is at least",
        _ => "was added in the last (days)",
    };

    /// Operators must belong to the field, and numeric fields need a number.
    [JsonIgnore]
    public bool IsValid
    {
        get
        {
            if (ParsedField is not { } subject || ParsedOp is not { } op || !Operators(subject).Contains(op)) return false;
            var trimmed = (Value ?? "").Trim();
            if (trimmed.Length is 0 or > 80) return false;
            return subject is not (SmartField.Runtime or SmartField.Rating or SmartField.Added)
                || double.TryParse(trimmed, NumberStyles.Float, CultureInfo.InvariantCulture, out var number) && double.IsFinite(number);
        }
    }

    [JsonIgnore]
    public string Summary => ParsedField == SmartField.Added && ParsedOp == SmartOperator.Within
        ? $"Added in the last {Value} days"
        : $"{(ParsedField is { } f ? FieldTitle(f) : this.Field)} {(ParsedOp is { } o ? OperatorTitle(o) : Op)} {Value}";
}

/// A saved rule set that updates itself whenever the library changes. Stored as the Mac stores it.
public sealed class SmartCollection
{
    public Guid Id { get; set; } = Guid.NewGuid();
    public string Name { get; set; } = "";
    public List<SmartRule> Rules { get; set; } = [];
    /// Pinned collections appear as shelves on Home.
    public bool PinnedToHome { get; set; }
    [JsonExtensionData] public Dictionary<string, JsonElement>? OtherData { get; set; }

    public SmartCollection Clone() => new()
    {
        Id = Id,
        Name = Name,
        Rules = [.. Rules],
        PinnedToHome = PinnedToHome,
        OtherData = OtherData is null ? null : new Dictionary<string, JsonElement>(OtherData),
    };
}

/// The facts a rule can test, read once per title.
public sealed record SmartTitleFacts(
    EntertainmentKind Kind, IReadOnlySet<string> Qualities, bool Watched, string? Language, IReadOnlySet<string> Genres,
    int? RuntimeMinutes, double? Rating, DateTimeOffset Added)
{
    public static SmartTitleFacts Of(EntertainmentTitle title, bool watched)
    {
        var qualities = new HashSet<string>(StringComparer.Ordinal);
        foreach (var version in title.Versions)
            foreach (var token in MediaIdentity.Quality(version.Media.Entry.Name).Split(" · "))
                if (BestVersionPicker.Resolution(token) is { } label) qualities.Add(label);
        var metadata = title.Metadata;
        return new(title.Kind, qualities, watched, metadata?.Language.ToLowerInvariant(),
            (metadata?.Genres ?? []).Select(g => g.ToLowerInvariant()).ToHashSet(StringComparer.Ordinal),
            metadata?.RuntimeMinutes, metadata?.Rating, title.FirstDiscovered);
    }
}

/// A pinned smart collection with its matching titles.
public sealed record SmartShelf(SmartCollection Collection, IReadOnlyList<EntertainmentTitle> Titles);

/// Rule evaluation and the built-in collections. Pure: no storage, no UI.
public static class SmartCollectionRules
{
    public const int MaximumRules = 10;
    public const int MaximumCollections = 200;

    /// The two collections pinned to Home, plus two more.
    public static List<SmartCollection> Defaults() =>
    [
        Default(1, "Unwatched 4K", true, new(SmartField.Quality, "2160p"), new(SmartField.Watched, "no")),
        Default(2, "Under 30 minutes", true, new SmartRule(SmartField.Runtime, "30", SmartOperator.Under)),
        Default(3, "Added this week", false, new SmartRule(SmartField.Added, "7")),
        Default(4, "Series to start", false, new(SmartField.Kind, "series"), new(SmartField.Watched, "no")),
    ];

    private static SmartCollection Default(int number, string name, bool pinned, params SmartRule[] rules) => new()
    {
        Id = new Guid($"5A1B0000-0000-4000-8000-{number:D12}"),
        Name = name,
        Rules = [.. rules],
        PinnedToHome = pinned,
    };

    public static bool IsValid(SmartCollection collection)
    {
        var name = collection.Name.Trim();
        return name.Length is > 0 and <= 200 && collection.Rules.Count is > 0 and <= MaximumRules
            && collection.Rules.All(r => r.IsValid);
    }

    public static bool Matches(SmartRule rule, SmartTitleFacts facts, DateTimeOffset now)
    {
        if (rule.ParsedField is not { } field || rule.ParsedOp is not { } op) return false;
        var value = (rule.Value ?? "").Trim();
        var lowered = value.ToLowerInvariant();
        bool Either(bool same) => op == SmartOperator.IsNot ? !same : same;
        bool Number(out double number) => double.TryParse(value, NumberStyles.Float, CultureInfo.InvariantCulture, out number);
        switch (field)
        {
            case SmartField.Kind: return Either(EntertainmentGrouping.KindKey(facts.Kind) == lowered);
            case SmartField.Quality: return Either(facts.Qualities.Contains(BestVersionPicker.Resolution(lowered) ?? lowered));
            case SmartField.Watched: return facts.Watched == (lowered == "yes");
            case SmartField.Language: return Either(facts.Language == lowered);
            case SmartField.Genre: return Either(facts.Genres.Contains(lowered));
            case SmartField.Runtime:
                if (facts.RuntimeMinutes is not { } minutes || !int.TryParse(value, CultureInfo.InvariantCulture, out var limit)) return false;
                return op == SmartOperator.Under ? minutes < limit : minutes >= limit;
            case SmartField.Rating: return facts.Rating is { } rating && Number(out var minimum) && rating >= minimum;
            default:
                return int.TryParse(value, CultureInfo.InvariantCulture, out var days) && (now - facts.Added).TotalSeconds <= days * 86_400d;
        }
    }

    /// Titles matching every rule. A collection without rules matches nothing.
    public static List<EntertainmentTitle> Titles(
        IReadOnlyList<SmartRule> rules, IReadOnlyList<EntertainmentTitle> titles, IReadOnlySet<string> watched, DateTimeOffset now) =>
        rules.Count == 0 ? [] : titles.Where(title =>
        {
            var facts = SmartTitleFacts.Of(title, watched.Contains(title.Id));
            return rules.All(rule => Matches(rule, facts, now));
        }).ToList();

    /// Every collection in one pass over the titles, reading each title's facts once.
    public static List<SmartShelf> Shelves(
        IReadOnlyList<SmartCollection> collections, IReadOnlyList<EntertainmentTitle> titles, IReadOnlySet<string> watched,
        DateTimeOffset now)
    {
        var hits = collections.Select(_ => new List<EntertainmentTitle>()).ToList();
        if (collections.Count > 0)
            foreach (var title in titles)
            {
                var facts = SmartTitleFacts.Of(title, watched.Contains(title.Id));
                for (var i = 0; i < collections.Count; i++)
                    if (collections[i].Rules.Count > 0 && collections[i].Rules.All(rule => Matches(rule, facts, now)))
                        hits[i].Add(title);
            }
        return collections.Select((c, i) => new SmartShelf(c, hits[i])).ToList();
    }

    public static string Summary(IReadOnlyList<SmartRule> rules) => string.Join(" · ", rules.Select(r => r.Summary));
}
