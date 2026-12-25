using System.Text.Json;
using System.Text.Json.Serialization;

namespace Myra.Core;

/// Readers for optional preferences in the personal profile. A value of the wrong shape is skipped, so it can
/// never make the watchlist, the history and the rest of the profile unreadable.
internal sealed class LenientStringConverter : JsonConverter<string>
{
    public override string? Read(ref Utf8JsonReader reader, Type type, JsonSerializerOptions options)
    {
        using var document = JsonDocument.ParseValue(ref reader);
        return document.RootElement.ValueKind == JsonValueKind.String ? document.RootElement.GetString() : null;
    }

    public override void Write(Utf8JsonWriter writer, string value, JsonSerializerOptions options) => writer.WriteStringValue(value);
}

internal sealed class LenientStringMapConverter : JsonConverter<Dictionary<string, string>>
{
    private const int Maximum = 100_000;

    public override Dictionary<string, string>? Read(ref Utf8JsonReader reader, Type type, JsonSerializerOptions options)
    {
        using var document = JsonDocument.ParseValue(ref reader);
        if (document.RootElement.ValueKind != JsonValueKind.Object) return null;
        var values = new Dictionary<string, string>();
        foreach (var member in document.RootElement.EnumerateObject())
            if (member.Value.ValueKind == JsonValueKind.String && values.Count < Maximum) values[member.Name] = member.Value.GetString()!;
        return values;
    }

    public override void Write(Utf8JsonWriter writer, Dictionary<string, string> value, JsonSerializerOptions options) =>
        JsonSerializer.Serialize(writer, value, options);
}

internal sealed class LenientSmartCollectionsConverter : JsonConverter<List<SmartCollection>>
{
    public override List<SmartCollection>? Read(ref Utf8JsonReader reader, Type type, JsonSerializerOptions options)
    {
        using var document = JsonDocument.ParseValue(ref reader);
        if (document.RootElement.ValueKind != JsonValueKind.Array) return null;
        var collections = new List<SmartCollection>();
        foreach (var element in document.RootElement.EnumerateArray())
        {
            SmartCollection? collection;
            try
            {
                collection = element.Deserialize<SmartCollection>(options);
            }
            catch (JsonException)
            {
                continue;
            }
            // A collection without one of its rules would show other titles than the user chose: skip it whole.
            if (collection is { Name.Length: <= 200, Rules: not null } && collection.Rules.All(r => r is { Field: not null, Op: not null, Value: not null })
                && collections.Count < SmartCollectionRules.MaximumCollections)
                collections.Add(collection);
        }
        return collections;
    }

    public override void Write(Utf8JsonWriter writer, List<SmartCollection> value, JsonSerializerOptions options) =>
        JsonSerializer.Serialize(writer, value, options);
}
