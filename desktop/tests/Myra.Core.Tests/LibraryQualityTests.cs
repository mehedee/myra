using System.Text.Json;
using System.Text.Json.Nodes;

namespace Myra.Core.Tests;

/// Builds versions and titles in memory (ported from LibraryQualityFixtures.swift).
internal static class QualityFixture
{
    private static readonly Uri Root = new("https://media.example/Movies/");

    public static EntertainmentVersion Version(
        string name, int? season = null, int? episode = null, DateTimeOffset? discovered = null, long? size = 1000) =>
        new(new GlobalSearchResult(Guid.NewGuid(), "Movies", Root,
            new DirectoryEntry(name, new Uri(Root, Uri.EscapeDataString(name)), EntryKind.File, size), name, null),
            discovered ?? DateTimeOffset.FromUnixTimeSeconds(1_700_000_000))
        {
            Season = season,
            Episode = episode,
        };

    public static EntertainmentMetadata Metadata(
        string title = "Title", string? year = null, bool poster = true, string[]? genres = null, string language = "en",
        int? runtime = null, double rating = 7.5) => new()
        {
            ProviderId = 1,
            Title = title,
            PosterUrl = poster ? new Uri("https://img.example/p.jpg") : null,
            Rating = rating,
            VoteCount = 100,
            ReleaseDate = year is null ? null : year + "-01-01",
            Genres = genres ?? [],
            Language = language,
            RuntimeMinutes = runtime,
        };

    public static EntertainmentTitle Title(
        string name, EntertainmentVersion[] versions, EntertainmentKind kind = EntertainmentKind.Movie,
        EntertainmentMetadata? metadata = null, string? year = null) =>
        new(EntertainmentGrouping.TitleId(kind, name, year), name, year, kind, versions) { Metadata = metadata };
}

/// Smart collections, the best-version rule and Needs Attention (ported from LibraryQualityTests.swift),
/// and the way the profile stores them.
public class LibraryQualityTests
{
    private static readonly DateTimeOffset Now = DateTimeOffset.FromUnixTimeSeconds(1_750_000_000);
    private static readonly HashSet<string> Nothing = [];

    private static List<EntertainmentTitle> Sample() =>
    [
        QualityFixture.Title("Sintel", [QualityFixture.Version("Sintel.2160p.mkv")],
            metadata: QualityFixture.Metadata(genres: ["Animation"], runtime: 15)),
        QualityFixture.Title("Heist", [QualityFixture.Version("Heist.1080p.mkv")],
            metadata: QualityFixture.Metadata(genres: ["Thriller"], runtime: 110)),
        QualityFixture.Title("Show", [QualityFixture.Version("Show.S01E01.720p.mkv", 1, 1)], EntertainmentKind.Series,
            QualityFixture.Metadata(language: "ko", runtime: 45, rating: 8.4)),
    ];

    private static IEnumerable<string> Matching(IReadOnlyList<EntertainmentTitle> titles, params SmartRule[] rules) =>
        SmartCollectionRules.Titles(rules, titles, Nothing, Now).Select(t => t.Name);

    [Fact]
    public void RuleValidityRequiresFieldOperatorsAndNumbers()
    {
        Assert.True(new SmartRule(SmartField.Quality, "2160p").IsValid);
        Assert.False(new SmartRule(SmartField.Watched, "yes", SmartOperator.AtLeast).IsValid);
        Assert.False(new SmartRule(SmartField.Runtime, "long", SmartOperator.Under).IsValid);
        Assert.False(new SmartRule(SmartField.Genre, "  ").IsValid);
        Assert.False(new SmartRule { Field = "director", Op = "is", Value = "x" }.IsValid);
    }

    [Fact]
    public void CollectionValidityNeedsNameAndCompleteRules()
    {
        var collection = new SmartCollection { Name = "Four K", Rules = [new(SmartField.Quality, "2160p")] };
        Assert.True(SmartCollectionRules.IsValid(collection));
        collection.Name = "   ";
        Assert.False(SmartCollectionRules.IsValid(collection));
        collection.Name = "Empty";
        collection.Rules = [];
        Assert.False(SmartCollectionRules.IsValid(collection));
    }

    [Fact]
    public void QualityAndWatchedRulesCombineWithAnd()
    {
        var titles = Sample();
        SmartRule[] rules = [new(SmartField.Quality, "2160p"), new(SmartField.Watched, "no")];
        Assert.Equal(["Sintel"], Matching(titles, rules));
        Assert.Empty(SmartCollectionRules.Titles(rules, titles, new HashSet<string> { titles[0].Id }, Now));
    }

    [Fact]
    public void SinglePassShelvesMatchPerCollectionMatching()
    {
        var titles = Sample();
        List<SmartCollection> collections =
        [
            new() { Name = "Unwatched 4K", Rules = [new(SmartField.Quality, "2160p"), new(SmartField.Watched, "no")] },
            new() { Name = "Under 30 minutes", Rules = [new(SmartField.Runtime, "30", SmartOperator.Under)] },
            new() { Name = "Empty" },
        ];
        var watched = new HashSet<string> { titles[1].Id };
        var shelves = SmartCollectionRules.Shelves(collections, titles, watched, Now);
        Assert.Equal(collections.Select(c => c.Id), shelves.Select(s => s.Collection.Id));
        foreach (var (shelf, collection) in shelves.Zip(collections))
            Assert.Equal(SmartCollectionRules.Titles(collection.Rules, titles, watched, Now).Select(t => t.Id), shelf.Titles.Select(t => t.Id));
        Assert.Empty(shelves[2].Titles);
    }

    [Fact]
    public void RulesMatchFourKRuntimeLanguageGenreRatingAndAge()
    {
        var fourK = QualityFixture.Title("Film", [QualityFixture.Version("Film.4K.mkv")]);
        Assert.Equal(["Film"], Matching([fourK], new SmartRule(SmartField.Quality, "2160p")));
        var titles = Sample();
        Assert.Equal(["Sintel"], Matching(titles, new SmartRule(SmartField.Runtime, "30", SmartOperator.Under)));
        Assert.Equal(["Heist"], Matching(titles, new SmartRule(SmartField.Runtime, "100", SmartOperator.AtLeast)));
        Assert.Equal(["Show"], Matching(titles, new SmartRule(SmartField.Language, "KO")));
        Assert.Equal(["Heist", "Show"], Matching(titles, new SmartRule(SmartField.Genre, "animation", SmartOperator.IsNot)));

        var recent = QualityFixture.Title("New", [QualityFixture.Version("New.mkv", discovered: Now.AddDays(-3))],
            metadata: QualityFixture.Metadata(rating: 6));
        var old = QualityFixture.Title("Old", [QualityFixture.Version("Old.mkv", discovered: Now.AddDays(-90))],
            metadata: QualityFixture.Metadata(rating: 9));
        Assert.Equal(["New"], Matching([recent, old], new SmartRule(SmartField.Added, "7")));
        Assert.Equal(["Old"], Matching([recent, old], new SmartRule(SmartField.Rating, "8")));
        Assert.Empty(Matching(titles));
    }

    [Fact]
    public void DefaultsArePinnedAndValid()
    {
        var defaults = SmartCollectionRules.Defaults();
        Assert.Equal(["Unwatched 4K", "Under 30 minutes"], defaults.Where(c => c.PinnedToHome).Select(c => c.Name));
        Assert.All(defaults, c => Assert.True(SmartCollectionRules.IsValid(c)));
        Assert.Equal(defaults.Count, defaults.Select(c => c.Id).Distinct().Count());
    }

    [Fact]
    public void SmartCollectionsUseTheMacFormat()
    {
        var collection = new SmartCollection
        {
            Name = "Family", PinnedToHome = true,
            Rules = [new(SmartField.Genre, "Family"), new(SmartField.Runtime, "120", SmartOperator.AtLeast)],
        };
        var json = JsonNode.Parse(JsonSerializer.Serialize(collection, SwiftJson.Options))!.AsObject();
        Assert.Equal(["id", "name", "rules", "pinnedToHome"], json.Select(p => p.Key));
        Assert.Equal("atLeast", (string)json["rules"]![1]!["op"]!);
        Assert.Equal(["field", "op", "value"], json["rules"]![0]!.AsObject().Select(p => p.Key));
        var decoded = JsonSerializer.Deserialize<SmartCollection>(json.ToJsonString(), SwiftJson.Options)!;
        Assert.Equal(collection.Rules, decoded.Rules);
        Assert.Equal(collection.Id, decoded.Id);
    }

    // ---------- Best version ----------

    private static BestVersionChoice? Choose(string[] names, string? title = null, string? preferred = null) =>
        BestVersionPicker.Choose(names.Select(n => QualityFixture.Version(n)).ToList(), title, preferred);

    [Fact]
    public void HighestQualityThenSmallestFile()
    {
        var choice = Choose(["Film.720p.mkv", "Film.2160p.mkv", "Film.1080p.mkv"])!;
        Assert.Equal("Film.2160p.mkv", choice.Version.Media.Entry.Name);
        Assert.Contains("Highest quality available, 2160p", choice.Reason);
        Assert.False(choice.FollowsTitlePreference);

        List<EntertainmentVersion> sized =
        [
            QualityFixture.Version("Film.1080p.remux.mkv", size: 9000), QualityFixture.Version("Film.1080p.unknown.mkv", size: null),
            QualityFixture.Version("Film.1080p.web.mkv", size: 3000), QualityFixture.Version("Film.720p.mkv", size: 10),
        ];
        Assert.Equal(
            ["Film.1080p.web.mkv", "Film.1080p.remux.mkv", "Film.1080p.unknown.mkv", "Film.720p.mkv"],
            BestVersionPicker.Ranked(sized).Select(v => v.Media.Entry.Name));
    }

    [Fact]
    public void TitlePreferenceWinsOverTheGlobalOne()
    {
        var global = Choose(["Film.2160p.mkv", "Film.1080p.mkv"], preferred: "1080p")!;
        Assert.Equal("Matches your preferred 1080p", global.Reason);
        Assert.Equal("Film.1080p.mkv", global.Version.Media.Entry.Name);
        var title = Choose(["Film.2160p.mkv", "Film.1080p.mkv"], "2160p", "1080p")!;
        Assert.Equal("Film.2160p.mkv", title.Version.Media.Entry.Name);
        Assert.True(title.FollowsTitlePreference);
        Assert.Equal("Always use 2160p for this title", title.Reason);
    }

    [Fact]
    public void MissingPreferredQualityFallsBackBelowThenAbove()
    {
        var below = Choose(["Film.480p.mkv", "Film.720p.mkv", "Film.2160p.mkv"], preferred: "1080p")!;
        Assert.Equal("Film.720p.mkv", below.Version.Media.Entry.Name);
        Assert.Equal("No 1080p release as preferred. Using 720p, the closest available.", below.Reason);
        Assert.Equal("Film.2160p.mkv", Choose(["Film.2160p.mkv", "Film.4K.Remux.mkv"], "720p")!.Version.Media.Entry.Name);
        var untagged = Choose(["zeta.mkv", "alpha.mkv"])!;
        Assert.Equal("zeta.mkv", untagged.Version.Media.Entry.Name);
        Assert.Contains("not tagged", untagged.Reason);
        Assert.Null(Choose([], "1080p"));
    }

    // ---------- Needs Attention ----------

    [Fact]
    public void UnmatchedGuessesAreConfidentOnlyWithAYear()
    {
        var withYear = QualityFixture.Title("Hero", [QualityFixture.Version("Hero.2018.1080p.mkv")], year: "2018");
        var without = QualityFixture.Title("Spring", [QualityFixture.Version("spring.mp4")]);
        var items = AttentionAnalysis.Items([withYear, without]);
        Assert.Equal([AttentionKind.Unmatched, AttentionKind.Unmatched], items.Select(i => i.Kind));
        Assert.Equal(60, items.Single(i => i.DisplayName == "Spring").Guess!.Confidence);
        var confident = Assert.Single(AttentionAnalysis.ConfidentItems(items));
        Assert.Equal("Hero", confident.DisplayName);
        Assert.Equal("2018", confident.Guess!.Year);

        var corrections = withYear.Versions.ToDictionary(v => v.Id, _ => new EntertainmentMatchCorrection("Hero", "2018", EntertainmentKind.Movie));
        var waiting = Assert.Single(AttentionAnalysis.Items([withYear], corrections));
        Assert.Null(waiting.Guess);
        Assert.False(waiting.IsConfident);
    }

    [Fact]
    public void WrongMatchMissingPosterAndDuplicatesAreReported()
    {
        var wrong = QualityFixture.Title("Charge", [QualityFixture.Version("Charge (2022).mkv")],
            metadata: QualityFixture.Metadata("Charge", "2017"), year: "2022");
        var item = Assert.Single(AttentionAnalysis.Items([wrong]));
        Assert.Equal(AttentionKind.WrongMatch, item.Kind);
        Assert.Equal("2017", item.Guess!.Year);
        Assert.False(item.IsConfident);

        var bare = QualityFixture.Title("Safar", [QualityFixture.Version("Safar (2020).mkv")],
            metadata: QualityFixture.Metadata(poster: false), year: "2020");
        Assert.Equal(AttentionKind.MissingPoster, Assert.Single(AttentionAnalysis.Items([bare])).Kind);

        var twice = QualityFixture.Title("Sintel",
            [QualityFixture.Version("Sintel.2160p.mkv"), QualityFixture.Version("Sintel.1080p.mkv")],
            metadata: QualityFixture.Metadata(year: "2010"), year: "2010");
        var duplicate = Assert.Single(AttentionAnalysis.Items([twice]));
        Assert.Equal(AttentionKind.Duplicate, duplicate.Kind);
        Assert.Contains("2160p and 1080p", duplicate.Note);

        var episodes = QualityFixture.Title("Show",
            [QualityFixture.Version("Show.S01E01.mkv", 1, 1), QualityFixture.Version("Show.S01E02.mkv", 1, 2)],
            EntertainmentKind.Series, QualityFixture.Metadata());
        Assert.Empty(AttentionAnalysis.Items([episodes]));
    }

    [Fact]
    public void ItemsAreOrderedByKindThenName()
    {
        var items = AttentionAnalysis.Items(
        [
            QualityFixture.Title("Zed", [QualityFixture.Version("zed.mkv")]),
            QualityFixture.Title("Alpha", [QualityFixture.Version("alpha.mkv")]),
        ]);
        Assert.Equal(["Alpha", "Zed"], items.Select(i => i.DisplayName));
    }

    // ---------- Stored data ----------

    private static EntertainmentStore Reopen(StoreFixture fixture) =>
        new(() => fixture.Index, fixture.PersonalPath, new InMemorySecretStore(), automaticEnrichment: false);

    [Fact]
    public void CollectionsAndQualityChoicesPersist()
    {
        using var fixture = new StoreFixture();
        var store = fixture.Store;
        Assert.Equal(4, store.SmartCollections.Count);
        store.ToggleWatchlist("movie|a|2000");
        Assert.Null(JsonNode.Parse(File.ReadAllText(fixture.PersonalPath))!["smartCollections"]);

        var added = new SmartCollection { Name = "  Family  ", Rules = [new(SmartField.Genre, "Family")] };
        Assert.True(store.SaveSmartCollection(added));
        Assert.False(store.SaveSmartCollection(new SmartCollection { Name = "No rules" }));
        Assert.True(store.DeleteSmartCollection(SmartCollectionRules.Defaults()[2].Id));
        Assert.True(store.SetSmartCollectionPinned(added.Id, true));
        Assert.True(store.SetTitleQuality("movie|a|2000", "1080p"));
        Assert.True(store.SetPreferredQuality("720p"));

        var reopened = Reopen(fixture);
        Assert.Equal(4, reopened.SmartCollections.Count);
        var family = reopened.SmartCollections.Single(c => c.Id == added.Id);
        Assert.Equal("Family", family.Name);
        Assert.True(family.PinnedToHome);
        Assert.Equal("1080p", reopened.TitleQuality("movie|a|2000"));
        Assert.Equal("720p", reopened.PreferredQuality);

        Assert.True(reopened.SetTitleQuality("movie|a|2000", null));
        Assert.True(reopened.SetPreferredQuality(BestVersionPicker.Highest));
        var json = JsonNode.Parse(File.ReadAllText(fixture.PersonalPath))!;
        Assert.Null(json["titleQualities"]);
        Assert.Null(json["preferences"]!["preferredQuality"]);
    }

    [Fact]
    public void AnUnknownRuleIsKeptAndDoesNotBlockTheLibrary()
    {
        using var fixture = new StoreFixture();
        File.WriteAllText(fixture.PersonalPath, """
            {"schemaVersion":1,"watchlist":[],"watched":[],"collections":[],"followed":[],"knownEpisodeIDs":[],"matchCorrections":{},
             "preferences":{"notifications":false,"laterKey":7},"history":{},
             "smartCollections":[{"id":"5A1B0000-0000-4000-8000-0000000000AA","name":"Later","pinnedToHome":true,
               "rules":[{"field":"director","op":"is","value":"x"}]}]}
            """);
        var store = Reopen(fixture);
        Assert.True(store.CanWrite);
        Assert.True(store.ToggleWatchlist("movie|a|2000"));
        var json = JsonNode.Parse(File.ReadAllText(fixture.PersonalPath))!;
        Assert.Equal("director", (string)json["smartCollections"]![0]!["rules"]![0]!["field"]!);
        Assert.Equal(7, (int)json["preferences"]!["laterKey"]!);
    }

    [Fact]
    public void ImportKeepsCurrentChoicesAndAddsNewCollections()
    {
        var mine = new SmartCollection { Name = "Mine", Rules = [new(SmartField.Watched, "no")] };
        var theirs = new SmartCollection { Name = "Theirs", Rules = [new(SmartField.Watched, "yes")] };
        var current = new EntertainmentPersonalData { TitleQualities = new() { ["a"] = "720p" } };
        var incoming = new EntertainmentPersonalData
        {
            SmartCollections = [theirs], TitleQualities = new() { ["a"] = "1080p", ["b"] = "2160p" },
            Preferences = new() { PreferredQuality = "1080p" },
        };
        var overDefaults = EntertainmentStore.Merge(current, incoming);
        Assert.Equal(["Theirs"], overDefaults.SmartCollections!.Select(c => c.Name));
        Assert.Equal("720p", overDefaults.TitleQualities!["a"]);
        Assert.Equal("2160p", overDefaults.TitleQualities["b"]);
        Assert.Equal("1080p", overDefaults.Preferences.PreferredQuality);

        current.SmartCollections = [mine];
        Assert.Equal(["Mine", "Theirs"], EntertainmentStore.Merge(current, incoming).SmartCollections!.Select(c => c.Name));
    }

    [Fact]
    public void AWrongValueInANewFieldNeverHidesTheLibrary()
    {
        using var fixture = new StoreFixture();
        File.WriteAllText(fixture.PersonalPath, """
            {"schemaVersion":1,"watchlist":["movie|hero|2018"],"watched":[],"collections":[],"followed":[],"knownEpisodeIDs":[],
             "matchCorrections":{},"history":{},"preferences":{"notifications":true,"preferredQuality":5},
             "titleQualities":{"a":"720p","b":null,"c":7},
             "smartCollections":[null,3,{"name":"No rule","rules":[null]},{"name":"Kept","rules":[]}]}
            """);
        var store = new EntertainmentStore(() => fixture.Index, fixture.PersonalPath, new InMemorySecretStore(), automaticEnrichment: false);
        Assert.True(store.CanWrite, store.ErrorMessage);
        Assert.Equal(["movie|hero|2018"], store.Personal.Watchlist);
        Assert.True(store.Personal.Preferences.Notifications);
        Assert.Null(store.PreferredQuality);
        Assert.Equal(["a"], store.Personal.TitleQualities!.Keys);
        Assert.Equal(["Kept"], store.SmartCollections.Select(c => c.Name));
        Assert.True(store.SetTitleQuality("d", "1080p"));
    }

    [Fact]
    public async Task ATitleThatKeepsFilesKeepsItsChoices()
    {
        using var fixture = new StoreFixture();
        fixture.SetCatalogue([QualityFixture.Title("a", [QualityFixture.Version("Hero 2018 1080p.mkv"), QualityFixture.Version("Hero 2018 720p.mkv")])]);
        var store = fixture.Store;
        var hero = Assert.Single(store.Catalogue);
        store.SetThumb(hero.Id, MyraThumb.Up);
        Assert.True(await store.CorrectMatchAsync([hero.Versions[0].Id], "Other", "2001", EntertainmentKind.Movie));
        Assert.Equal([hero.Id], store.Personal.Thumbs!.Keys);
        Assert.True(await store.CorrectMatchAsync([hero.Versions[1].Id], "Other", "2001", EntertainmentKind.Movie));
        Assert.Equal([EntertainmentGrouping.TitleId(EntertainmentKind.Movie, "Other", "2001")], store.Personal.Thumbs!.Keys);
    }

    [Fact]
    public void AThumbAndItsProfileRecordAreSavedAsOneUnit()
    {
        using var fixture = new StoreFixture();
        var store = fixture.Store;
        store.SetThumb("movie|a|", MyraThumb.Up);
        // The profile cannot be replaced, as when another program holds it: the change is refused as a whole.
        var saved = File.ReadAllText(fixture.PersonalPath);
        File.Delete(fixture.PersonalPath);
        Directory.CreateDirectory(Path.Combine(fixture.PersonalPath, "held"));
        Assert.False(store.SetThumb("movie|a|", MyraThumb.Down));
        Assert.NotNull(store.ErrorMessage);
        Directory.Delete(fixture.PersonalPath, true);
        File.WriteAllText(fixture.PersonalPath, saved);

        var next = new EntertainmentStore(() => fixture.Index, fixture.PersonalPath, new InMemorySecretStore(), automaticEnrichment: false);
        Assert.Equal("up", next.Personal.Thumbs!["movie|a|"]);
        Assert.Equal(["movie|a|"], next.Personal.RecommendationFeedback!.Liked);
        Assert.True(store.SetThumb("movie|a|", MyraThumb.Down));

        // The same rule when the thumbs file is the one that is held: nothing waits for the next start.
        saved = File.ReadAllText(store.DiscoveryPath);
        File.Delete(store.DiscoveryPath);
        Directory.CreateDirectory(Path.Combine(store.DiscoveryPath, "held"));
        Assert.False(store.SetThumb("movie|a|", MyraThumb.Up));
        Assert.Empty(Directory.GetFiles(Path.GetDirectoryName(fixture.PersonalPath)!, "*.restore-*"));
        Directory.Delete(store.DiscoveryPath, true);
        File.WriteAllText(store.DiscoveryPath, saved);
        next = new EntertainmentStore(() => fixture.Index, fixture.PersonalPath, new InMemorySecretStore(), automaticEnrichment: false);
        Assert.Equal("down", next.Personal.Thumbs!["movie|a|"]);
        Assert.Equal(["movie|a|"], next.Personal.RecommendationFeedback!.Disliked);
    }

    [Fact]
    public async Task AcceptingMatchesSavesCorrectionsAndMovesTheTitleData()
    {
        using var fixture = new StoreFixture();
        fixture.SetCatalogue(
        [
            QualityFixture.Title("a", [QualityFixture.Version("Hero 2018.mkv")]),
            QualityFixture.Title("b", [QualityFixture.Version("Spring 2019.mkv")]),
        ]);
        var store = fixture.Store;
        var hero = store.Catalogue.Single(t => t.Name == "Hero");
        var spring = store.Catalogue.Single(t => t.Name == "Spring");
        store.ToggleWatchlist(hero.Id);
        store.SetTitleQuality(hero.Id, "1080p");
        store.SetThumb(hero.Id, MyraThumb.Down);

        var accepted = await store.AcceptMatchesAsync(
        [
            (hero.Id, new AttentionGuess("Hero Returns", "2018", EntertainmentKind.Movie, 95)),
            (spring.Id, new AttentionGuess("Spring", "2019", EntertainmentKind.Movie, 95)),
            ("movie|gone|", new AttentionGuess("Gone", null, EntertainmentKind.Movie, 95)),
        ]);

        Assert.Equal(2, accepted);
        var renamed = EntertainmentGrouping.TitleId(EntertainmentKind.Movie, "Hero Returns", "2018");
        Assert.Contains(renamed, store.Personal.Watchlist);
        Assert.Equal("1080p", store.TitleQuality(renamed));
        Assert.Equal([renamed], store.Personal.Thumbs!.Keys);
        Assert.Equal([renamed], store.Personal.RecommendationFeedback!.Disliked);
        Assert.Equal(2, store.Personal.MatchCorrections.Count);
        Assert.Contains(store.Catalogue, t => t.Id == renamed);
    }
}
