using System.Text.Json;
using System.Text.Json.Serialization;

namespace Myra.Core;

/// The user's choices for automatic Home shelves (Customise Home). Stored inside personal data as
/// "homeCategories". Every field decodes with a default, so personal data written before this type
/// existed, or with a field missing or corrupt, still loads.
[JsonConverter(typeof(HomeCategoryPreferencesConverter))]
public sealed class HomeCategoryPreferences : IEquatable<HomeCategoryPreferences>
{
    public const int CurrentVersion = 1;

    public int Version { get; set; } = CurrentVersion;
    /// Category ids in the user's chosen order. Categories not listed keep their default order after these.
    public List<string> Order { get; set; } = [];
    public HashSet<string> Hidden { get; set; } = [];
    public HashSet<string> Pinned { get; set; } = [];

    public HomeCategoryPreferences Clone() => new() { Version = Version, Order = [.. Order], Hidden = [.. Hidden], Pinned = [.. Pinned] };

    public void SetHidden(string id, bool isHidden)
    {
        if (isHidden) Hidden.Add(id);
        else Hidden.Remove(id);
    }

    public void SetPinned(string id, bool isPinned)
    {
        if (isPinned) Pinned.Add(id);
        else Pinned.Remove(id);
    }

    /// Stores a full order, typically the ids from the arranged list after a drag. Duplicates are dropped.
    public void SetOrder(IEnumerable<string> ids)
    {
        var seen = new HashSet<string>();
        Order = ids.Where(seen.Add).ToList();
    }

    /// Moves one category to destination within currentIds, the ids in their current arrangement.
    public void Move(string id, int destination, IReadOnlyList<string> currentIds)
    {
        var ids = currentIds.Where(other => other != id).ToList();
        ids.Insert(Math.Min(Math.Max(destination, 0), ids.Count), id);
        SetOrder(ids);
    }

    /// Applies pins and order to categories. Pinned categories come first, then the rest.
    /// Hidden categories are kept so a settings screen can show and restore them.
    public List<ArrangedHomeCategory> Arrange(IReadOnlyList<HomeCategory> categories)
    {
        var rank = new Dictionary<string, int>();
        for (var index = 0; index < Order.Count; index++) rank.TryAdd(Order[index], index);
        return categories.Select((category, offset) => (category, offset))
            .OrderBy(item => Pinned.Contains(item.category.Id) ? 0 : 1)
            .ThenBy(item => rank.TryGetValue(item.category.Id, out var value) ? value : Order.Count + item.offset)
            .ThenBy(item => item.offset)
            .Select(item => new ArrangedHomeCategory(item.category, Pinned.Contains(item.category.Id), Hidden.Contains(item.category.Id)))
            .ToList();
    }

    public bool Equals(HomeCategoryPreferences? other) => other is not null && Version == other.Version
        && Order.SequenceEqual(other.Order) && Hidden.SetEquals(other.Hidden) && Pinned.SetEquals(other.Pinned);

    public override bool Equals(object? obj) => Equals(obj as HomeCategoryPreferences);

    public override int GetHashCode() => HashCode.Combine(Version, Order.Count, Hidden.Count, Pinned.Count);
}

/// Reads each field on its own, so a wrong type for one field falls back to its default (as the macOS
/// decoder does) instead of failing the whole personal file.
internal sealed class HomeCategoryPreferencesConverter : JsonConverter<HomeCategoryPreferences>
{
    public override HomeCategoryPreferences Read(ref Utf8JsonReader reader, Type typeToConvert, JsonSerializerOptions options)
    {
        using var document = JsonDocument.ParseValue(ref reader);
        var result = new HomeCategoryPreferences();
        if (document.RootElement.ValueKind != JsonValueKind.Object) return result;
        var root = document.RootElement;
        if (root.TryGetProperty("version", out var version) && version.ValueKind == JsonValueKind.Number && version.TryGetInt32(out var number))
            result.Version = number;
        if (Strings(root, "order") is { } order) result.SetOrder(order);
        if (Strings(root, "hidden") is { } hidden) result.Hidden = [.. hidden];
        if (Strings(root, "pinned") is { } pinned) result.Pinned = [.. pinned];
        return result;
    }

    /// The array's strings, or null when the field is missing or not an array of strings.
    private static List<string>? Strings(JsonElement root, string name)
    {
        if (!root.TryGetProperty(name, out var array) || array.ValueKind != JsonValueKind.Array) return null;
        var values = new List<string>();
        foreach (var item in array.EnumerateArray())
        {
            if (item.ValueKind != JsonValueKind.String) return null;
            values.Add(item.GetString()!);
        }
        return values;
    }

    public override void Write(Utf8JsonWriter writer, HomeCategoryPreferences value, JsonSerializerOptions options)
    {
        writer.WriteStartObject();
        writer.WriteNumber("version", value.Version);
        writer.WriteStartArray("order");
        foreach (var id in value.Order) writer.WriteStringValue(id);
        writer.WriteEndArray();
        writer.WriteStartArray("hidden");
        foreach (var id in value.Hidden.Order(StringComparer.Ordinal)) writer.WriteStringValue(id);
        writer.WriteEndArray();
        writer.WriteStartArray("pinned");
        foreach (var id in value.Pinned.Order(StringComparer.Ordinal)) writer.WriteStringValue(id);
        writer.WriteEndArray();
        writer.WriteEndObject();
    }
}
