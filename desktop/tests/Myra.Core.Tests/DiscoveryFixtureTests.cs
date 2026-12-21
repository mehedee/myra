using System.Globalization;
using System.Text.Json;

namespace Myra.Core.Tests;

/// Golden tests: every case in the shared Discovery v2 fixtures (desktop/docs/discovery-v2/spec.md).
public class DiscoveryFixtureTests
{
    private const double Tolerance = 0.00005;
    private static readonly JsonSerializerOptions Web = new(JsonSerializerDefaults.Web);

    private static JsonElement Load(string file) =>
        JsonDocument.Parse(File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "Fixtures", "discovery-v2", file))).RootElement.Clone();

    private static readonly JsonElement Cases = Load("cases.json");
    private static readonly DateTimeOffset Now = Date(Load("personal.json").GetProperty("now"));
    private static readonly List<EntertainmentTitle> Library = LoadLibrary();
    private static readonly EntertainmentPersonalData Personal = LoadPersonal();

    private static DateTimeOffset Date(JsonElement value) =>
        DateTimeOffset.Parse(value.GetString()!, CultureInfo.InvariantCulture, DateTimeStyles.AdjustToUniversal);

    private static string Text(JsonElement element, string name) => element.GetProperty(name).GetString()!;
    private static List<string> Strings(JsonElement array) => array.EnumerateArray().Select(e => e.GetString()!).ToList();
    private static IEnumerable<JsonElement> Each(string name) => Cases.GetProperty(name).EnumerateArray();
    private static List<string> Ids(IEnumerable<EntertainmentTitle> titles) => titles.Select(t => t.Id).ToList();
    private static EntertainmentTitle Title(string id) => Library.Single(t => t.Id == id);
    private static DiscoveryEngine Engine() => new(Library, Personal, Now);

    private static void Close(double expected, double actual, string what) =>
        Assert.True(Math.Abs(expected - actual) <= Tolerance, $"{what}: expected {expected}, got {actual}");

    /// Fixture metadata names the TMDB id "tmdbId"; the cache payload calls it providerID.
    private static List<EntertainmentTitle> LoadLibrary() => Load("library.json").GetProperty("titles").EnumerateArray().Select(t =>
    {
        var id = Text(t, "id");
        var discovered = Date(t.GetProperty("addedAt"));
        var versions = t.GetProperty("versions").EnumerateArray().Select(v =>
        {
            var quality = Text(v, "quality");
            var name = $"{id}.{(quality == "SD" ? "480p" : quality)}.mkv";
            var root = new Uri($"https://media.example/{Uri.EscapeDataString(Text(v, "source"))}/");
            var media = new GlobalSearchResult(Guid.Empty, Text(v, "source"), root,
                new DirectoryEntry(name, new Uri(root, name), EntryKind.File), name, null);
            return new EntertainmentVersion(media, discovered);
        }).ToList();
        var json = t.GetProperty("metadata");
        var metadata = json.ValueKind == JsonValueKind.Null
            ? null
            : json.Deserialize<EntertainmentMetadata>(Web)! with { ProviderId = json.GetProperty("tmdbId").GetInt32() };
        var kind = Text(t, "kind") == "movie" ? EntertainmentKind.Movie : EntertainmentKind.Series;
        return new EntertainmentTitle(id, Text(t, "name"), null, kind, versions) { Metadata = metadata };
    }).ToList();

    private static EntertainmentPersonalData LoadPersonal()
    {
        var json = Load("personal.json");
        var feedback = json.GetProperty("recommendationFeedback");
        var data = new EntertainmentPersonalData
        {
            Watched = [.. Strings(json.GetProperty("watched"))],
            Thumbs = json.GetProperty("thumbs").Deserialize<Dictionary<string, string>>(),
            Ratings = json.GetProperty("ratings").Deserialize<Dictionary<string, double>>(),
            RecommendationFeedback = new MyraRecommendationFeedback
            {
                Liked = [.. Strings(feedback.GetProperty("liked"))],
                Disliked = [.. Strings(feedback.GetProperty("disliked"))],
                Dismissed = feedback.GetProperty("dismissed").EnumerateObject().ToDictionary(p => p.Name, p => Date(p.Value)),
            },
        };
        // History is stored per file: each fixture record belongs to the title's first version.
        foreach (var record in json.GetProperty("history").EnumerateArray())
        {
            var version = Library.Single(t => t.Id == Text(record, "titleId")).Versions[0];
            data.History[version.Id] = new EntertainmentPlaybackRecord(
                record.GetProperty("seconds").GetDouble(), record.GetProperty("duration").GetDouble(), Date(record.GetProperty("updated")));
        }
        return data;
    }

    [Fact]
    public void EveryCaseGroupIsCovered() => Assert.Equal(
        [
            "activeDismissals", "effectiveThumbs", "effectiveWatched", "excluded", "filters", "fixtureVersion", "jitter",
            "jitterVectors", "moodPicks", "moreLikeThis", "now", "personalScore", "rows", "seeds", "similarity", "sorts",
            "tasteAffinity", "tasteProfile", "timeZone", "tolerance", "trailerUrls",
        ],
        Cases.EnumerateObject().Select(p => p.Name).Order(StringComparer.Ordinal).ToList());

    [Fact]
    public void FeedbackWatchedAndExclusions()
    {
        var engine = Engine();
        Assert.Equal(
            Cases.GetProperty("effectiveThumbs").EnumerateObject().Select(p => $"{p.Name}={p.Value.GetString()}").Order(StringComparer.Ordinal),
            engine.EffectiveThumbs.Select(p => $"{p.Key}={p.Value.RawValue()}").Order(StringComparer.Ordinal));
        Assert.Equal(Strings(Cases.GetProperty("activeDismissals")), engine.ActiveDismissals.Order(StringComparer.Ordinal));
        Assert.Equal(Strings(Cases.GetProperty("effectiveWatched")), engine.EffectiveWatched.Order(StringComparer.Ordinal));
        Assert.Equal(Strings(Cases.GetProperty("excluded")), Ids(Library.Where(t => engine.IsExcluded(t.Id))).Order(StringComparer.Ordinal));
    }

    [Fact]
    public void TasteProfileAndAffinity()
    {
        var engine = Engine();
        var profile = engine.TasteProfile;
        var expected = Cases.GetProperty("tasteProfile").EnumerateObject().ToList();
        Assert.Equal(expected.Select(p => p.Name).Order(StringComparer.Ordinal), profile.Keys.Order(StringComparer.Ordinal));
        foreach (var entry in expected) Close(entry.Value.GetDouble(), profile[entry.Name], entry.Name);
        foreach (var entry in Each("tasteAffinity"))
            Close(entry.GetProperty("value").GetDouble(), engine.Taste(Title(Text(entry, "id"))), "taste " + Text(entry, "id"));
    }

    [Fact]
    public void SimilarityPairs()
    {
        var engine = Engine();
        foreach (var pair in Each("similarity"))
            Close(pair.GetProperty("value").GetDouble(), engine.Similarity(Title(Text(pair, "a")), Title(Text(pair, "b"))),
                Text(pair, "a") + "/" + Text(pair, "b"));
    }

    [Fact]
    public void PersonalScoreAndMatchForEveryTitle()
    {
        var engine = Engine();
        Assert.Equal(Library.Count, Each("personalScore").Count());
        foreach (var entry in Each("personalScore"))
        {
            var title = Title(Text(entry, "id"));
            Close(entry.GetProperty("score").GetDouble(), engine.PersonalScore(title), title.Id);
            Assert.Equal((title.Id, entry.GetProperty("match").GetInt32()), (title.Id, engine.Match(title)));
        }
    }

    [Fact]
    public void SeedsAndRows()
    {
        var engine = Engine();
        Assert.Equal(Strings(Cases.GetProperty("seeds")), engine.Seeds());
        foreach (var set in Each("rows"))
        {
            var rows = engine.Rows(set.GetProperty("rowLength").GetInt32(), set.GetProperty("minRowItems").GetInt32());
            var expected = set.GetProperty("rows").EnumerateArray().Select(row => $"{Text(row, "id")}|{Text(row, "title")}|" + string.Join(';',
                row.GetProperty("items").EnumerateArray().Select(i => $"{Text(i, "id")},{i.GetProperty("match").GetInt32()},{Text(i, "reason")}")));
            var actual = rows.Select(row => $"{row.Id}|{row.Title}|" + string.Join(';', row.Items.Select(i => $"{i.Id},{i.Match},{i.Reason}")));
            Assert.Equal(expected.ToList(), actual.ToList());
        }
    }

    [Fact]
    public void TheFeatureIndexFindsTheSameClosestTitleAsAFullScan()
    {
        var engine = Engine();
        foreach (var title in Library) Assert.Equal(engine.ClosestPositiveByScan(title), engine.ClosestPositive(title));
    }

    [Fact]
    public void MoreLikeThis()
    {
        var engine = Engine();
        foreach (var entry in Each("moreLikeThis"))
            Assert.Equal(Strings(entry.GetProperty("items")), Ids(engine.MoreLikeThis(Text(entry, "id"))));
    }

    [Fact]
    public void MoodPicks()
    {
        foreach (var entry in Each("moodPicks"))
        {
            var mood = MyraMoods.All.Single(m => m.RawValue() == Text(entry, "mood"));
            var minutes = entry.GetProperty("availableMinutes");
            var context = new MyraViewingContext
            {
                Date = Now, Zone = TimeZoneInfo.Utc, Mood = mood, Jitter = false, Seed = entry.GetProperty("seed").GetUInt64(),
                AvailableMinutes = minutes.ValueKind == JsonValueKind.Null ? null : minutes.GetInt32(),
            };
            var picks = MyraRecommender.Recommend(Library, Personal, context);
            var expected = entry.GetProperty("items").EnumerateArray().ToList();
            Assert.Equal(expected.Select(i => Text(i, "id")), picks.Select(p => p.Id));
            foreach (var (item, pick) in expected.Zip(picks)) Close(item.GetProperty("score").GetDouble(), pick.Score, pick.Id);
        }
    }

    [Fact]
    public void Sorts()
    {
        var engine = Engine();
        foreach (var entry in Each("sorts"))
        {
            var key = Enum.Parse<DiscoverySortKey>(Text(entry, "key"), ignoreCase: true);
            var reverse = entry.GetProperty("reverse").GetBoolean();
            var actual = Ids(engine.Sort(Library, key, reverse));
            var expected = Strings(entry.GetProperty("ids"));
            Assert.True(expected.SequenceEqual(actual), $"{key} reverse={reverse}: {string.Join(',', actual)}");
        }
    }

    [Fact]
    public void Filters()
    {
        var engine = Engine();
        foreach (var entry in Each("filters"))
        {
            var json = entry.GetProperty("filter");
            // "kind", "genre" and so on are the shared facet names.
            List<string>? List(string name) => json.TryGetProperty(name, out var v) ? Strings(v) : null;
            int? Number(string name) => json.TryGetProperty(name, out var v) ? v.GetInt32() : null;
            var filter = new DiscoveryFilter
            {
                Kinds = List("kind")?.Select(k => Enum.Parse<EntertainmentKind>(k, ignoreCase: true)).ToList(),
                Genres = List("genre"), Languages = List("language"), Qualities = List("quality"), Sources = List("source"),
                YearFrom = Number("yearFrom"), YearTo = Number("yearTo"), RuntimeMin = Number("runtimeMin"), RuntimeMax = Number("runtimeMax"),
                MinimumRating = json.TryGetProperty("minRating", out var rating) ? rating.GetDouble() : null,
                UnwatchedOnly = json.TryGetProperty("unwatchedOnly", out var unwatched) && unwatched.GetBoolean(),
            };
            var key = Enum.Parse<DiscoverySortKey>(Text(entry, "sort"), ignoreCase: true);
            var actual = Ids(engine.Sort(engine.Filter(Library, filter), key));
            var expected = Strings(entry.GetProperty("ids"));
            Assert.True(expected.SequenceEqual(actual), $"{Text(entry, "name")}: {string.Join(',', actual)}");
        }
    }

    [Fact]
    public void JitterVectorsAndTrailerUrls()
    {
        foreach (var entry in Each("jitterVectors"))
            Assert.Equal(entry.GetProperty("value").GetUInt64(),
                DiscoveryEngine.Jitter(Text(entry, "id"), entry.GetProperty("seed").GetUInt64()) % 1000);
        // The "android" form is for Android TV; this edition opens the web address.
        foreach (var entry in Each("trailerUrls"))
            Assert.Equal(Text(entry, "web"), Title(Text(entry, "id")).Metadata!.TrailerUrl);
    }
}
