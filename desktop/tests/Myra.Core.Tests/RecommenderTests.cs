using System.Diagnostics;
using System.Text.Json;
using System.Text.Json.Nodes;
using static Myra.Core.Tests.RecommenderFixtures;

namespace Myra.Core.Tests;

/// Tonight's pick, mood shelves and feedback (ported from MyraRecommenderTests.swift).
public class RecommenderTests
{
    /// Wednesday 2026-10-21 at the given UTC hour.
    private static DateTimeOffset At(int hour, int day = 21) => new(2026, 10, day, hour, 0, 0, TimeSpan.Zero);

    private static MyraViewingContext Context(int hour, MyraMood? mood = null, int? minutes = null, ulong seed = 0, int day = 21) => new()
    {
        Date = At(hour, day), Zone = TimeZoneInfo.Utc, Mood = mood, AvailableMinutes = minutes, Seed = seed,
    };

    private static IReadOnlyList<EntertainmentTitle> Library =>
    [
        Title("paddington", ["Family", "Comedy"], 95, overview: "A heartwarming bear"),
        Title("hereditary", ["Horror", "Drama"], 127, 7.3),
        Title("arrival", ["Science Fiction", "Drama"], 116, 8.2),
        Title("oppenheimer", ["Drama", "History"], 180, 8.4),
        Title("unknown", ["Comedy"], null),
        Title("amelie", ["Comedy", "Romance"], 122, language: "fr"),
    ];

    private static List<string> Ids(IEnumerable<MyraRecommendation> results) => results.Select(r => r.Id).ToList();

    [Fact]
    public void FixtureDateIsAWednesdayEvening()
    {
        Assert.Equal(DayOfWeek.Wednesday, At(19).DayOfWeek);
        Assert.Equal(MyraDayPart.Evening, Context(19).DayPart);
        Assert.False(Context(19).IsWeekend);
        Assert.True(Context(19, day: 24).IsWeekend);
    }

    [Fact]
    public void RecommendationsAreGroundedAndExcludeWatchedDislikedDismissed()
    {
        var personal = new EntertainmentPersonalData { Watched = ["arrival"] };
        var context = Context(15) with { Disliked = new HashSet<string> { "hereditary" }, Dismissed = new HashSet<string> { "amelie" } };
        var results = MyraRecommender.Recommend(Library, personal, context);
        var ids = Ids(results).ToHashSet();
        Assert.True(ids.IsSubsetOf(Library.Select(t => t.Id)));
        Assert.DoesNotContain("arrival", ids);
        Assert.DoesNotContain("hereditary", ids);
        Assert.DoesNotContain("amelie", ids);
    }

    [Fact]
    public void ExplicitBudgetIsNeverExceededAndUnknownRuntimesAreExcluded()
    {
        var results = MyraRecommender.Recommend(Library, new EntertainmentPersonalData(), Context(15, minutes: 120), 20);
        Assert.NotEmpty(results);
        foreach (var result in results)
        {
            var runtime = AiContext.Runtime(result.Title);
            Assert.NotNull(runtime);
            Assert.True(runtime <= 120);
        }
        Assert.DoesNotContain("unknown", Ids(results));
    }

    [Fact]
    public void SomethingShortIsAnExplicitNinetyFiveMinuteBudget()
    {
        var context = Context(15, MyraMood.Short);
        Assert.Equal((95, true), context.EffectiveMinutes);
        var ids = Ids(MyraRecommender.Recommend(Library, new EntertainmentPersonalData(), context, 20));
        Assert.Equal(["paddington"], ids);
    }

    [Fact]
    public void WeeknightLateNightInfersShortBudget()
    {
        var context = Context(23);
        Assert.Equal(MyraDayPart.LateNight, context.DayPart);
        Assert.Equal((110, false), context.EffectiveMinutes);
        var ids = Ids(MyraRecommender.Recommend(Library, new EntertainmentPersonalData(), context, 20));
        Assert.DoesNotContain("oppenheimer", ids);
        Assert.Contains("unknown", ids);
    }

    [Fact]
    public void BudgetEstimatesFollowTheTimeOfDay()
    {
        Assert.Equal((160, false), Context(23, day: 24).EffectiveMinutes);
        Assert.Equal((160, false), Context(19).EffectiveMinutes);
        Assert.Null(Context(19, day: 24).EffectiveMinutes);
        Assert.Null(Context(9).EffectiveMinutes);
        Assert.Equal((45, true), Context(23, minutes: 45).EffectiveMinutes);
    }

    [Fact]
    public void CosyMoodRanksFamilyComedyAboveHorror()
    {
        var ids = Ids(MyraRecommender.Recommend(Library, new EntertainmentPersonalData(), Context(19, MyraMood.Cosy), 20));
        Assert.Equal("paddington", ids.First());
        if (ids.IndexOf("hereditary") is var horror and >= 0) Assert.True(horror > ids.IndexOf("paddington"));
    }

    [Fact]
    public void AvoidedGenresAndLanguageAreHardConstraints()
    {
        var context = Context(19) with { AvoidGenres = new HashSet<string> { "drama" }, Languages = new HashSet<string> { "en" } };
        var results = MyraRecommender.Recommend(Library, new EntertainmentPersonalData(), context, 20);
        Assert.NotEmpty(results);
        foreach (var result in results)
        {
            Assert.DoesNotContain("Drama", result.Title.Metadata!.Genres);
            Assert.Equal("en", result.Title.Metadata.Language);
        }
    }

    [Fact]
    public void KindFilterIsAHardConstraint()
    {
        var titles = Library.Append(Title("show", ["Comedy"], 30, kind: EntertainmentKind.Series)).ToList();
        var context = Context(15) with { Kind = EntertainmentKind.Series };
        Assert.Equal(["show"], Ids(MyraRecommender.Recommend(titles, new EntertainmentPersonalData(), context, 20)));
    }

    [Fact]
    public void SeedIsDeterministicAndChangesTheOrderOfTies()
    {
        var titles = Enumerable.Range(0, 40).Select(i => Title($"t{i}", ["Comedy"], 100)).ToList();
        var personal = new EntertainmentPersonalData();
        var first = MyraRecommender.Recommend(titles, personal, Context(19, seed: 42));
        var second = MyraRecommender.Recommend(titles, personal, Context(19, seed: 42));
        Assert.Equal(Ids(first), Ids(second));
        Assert.Equal(first.Select(r => r.Score), second.Select(r => r.Score));
        Assert.NotEqual(Ids(first), Ids(MyraRecommender.Recommend(titles, personal, Context(19, seed: 43))));
    }

    [Fact]
    public void ScoreTiesBreakByTitleId()
    {
        var titles = new[] { Title("b", ["Comedy"], 100), Title("a", ["Comedy"], 100) };
        var results = MyraRecommender.Recommend(titles, new EntertainmentPersonalData(), Context(19));
        Assert.Equal(["a", "b"], Ids(results));
    }

    [Fact]
    public void LikedGenresBoostAndResumeIsExplained()
    {
        var titles = new List<EntertainmentTitle>
        {
            Title("liked", ["Western"], 100), Title("same-genre", ["Western"], 100), Title("other", ["Musical"], 100),
        };
        var plain = MyraRecommender.Recommend(titles, new EntertainmentPersonalData(), Context(19));
        var boosted = MyraRecommender.Recommend(titles, new EntertainmentPersonalData(), Context(19) with { Liked = new HashSet<string> { "liked" } });
        Assert.True(boosted.Single(r => r.Id == "same-genre").Score > plain.Single(r => r.Id == "same-genre").Score);
        Assert.Equal(plain.Single(r => r.Id == "other").Score, boosted.Single(r => r.Id == "other").Score);

        var resumed = WithPlayback(Title("resumed", ["Drama"], 100), 600, 6000, At(18));
        var result = MyraRecommender.Recommend([resumed], new EntertainmentPersonalData(), Context(19)).Single();
        Assert.Equal("Continue where you left off", result.Reasons[0]);
    }

    [Fact]
    public void RecentlyPlayedFinishedTitlesAreRankedLower()
    {
        var finished = WithPlayback(Title("finished", ["Comedy"], 100), 6000, 6000, At(18) - TimeSpan.FromDays(1));
        var fresh = Title("fresh", ["Comedy"], 100);
        var results = MyraRecommender.Recommend([finished, fresh], new EntertainmentPersonalData(), Context(19));
        Assert.Equal(2, results.Count);
        Assert.True(results.Single(r => r.Id == "fresh").Score > results.Single(r => r.Id == "finished").Score);
    }

    [Fact]
    public void ReasonsAreShortAndGrounded()
    {
        var results = MyraRecommender.Recommend(Library, new EntertainmentPersonalData(), Context(19, MyraMood.Cosy), 20);
        var paddington = results.Single(r => r.Id == "paddington");
        Assert.Contains("Fits cosy", paddington.Reasons);
        Assert.Contains("1h 35m · fits your time", paddington.Reasons);
        Assert.True(paddington.Reasons.Count <= 3);
        Assert.All(results, r => Assert.NotEmpty(r.Reasons));
        var bare = MyraRecommender.Recommend([Title("plain", rating: 5)], new EntertainmentPersonalData(), Context(9)).Single();
        Assert.Equal(["Unwatched in your library"], bare.Reasons);
    }

    [Fact]
    public void HeadlineNamesTheDayPartAndBudget()
    {
        var headline = MyraRecommender.Headline(Context(19));
        Assert.EndsWith(" evening · about 2h 40m free", headline);
        Assert.EndsWith(" morning", MyraRecommender.Headline(Context(9)));
        Assert.Equal("45m", MyraRecommender.Duration(45));
        Assert.Equal("2h 5m", MyraRecommender.Duration(125));
    }

    [Fact]
    public void AllEightMoodsAreDefinedWithTitles()
    {
        Assert.Equal(
            ["Cosy", "Thrilling", "Funny", "Mind-bending", "Feel-good", "Something short", "Background", "Learn something"],
            MyraMoods.All.Select(m => m.Title()));
        Assert.Equal(["mindBending", "feelGood"], new[] { MyraMood.MindBending, MyraMood.FeelGood }.Select(m => m.RawValue()));
        foreach (var mood in MyraMoods.All.Where(m => m != MyraMood.Short))
            Assert.NotEmpty(mood.PreferredGenres());
    }

    [Fact]
    public void EveryMoodRanksEligibleTitlesWithinTheFilteredList()
    {
        var titles = Library.Where(t => t.Id != "oppenheimer").ToList();
        foreach (var mood in MyraMoods.All)
        {
            var ids = Ids(MyraRecommender.Recommend(titles, new EntertainmentPersonalData(), Context(15, mood), 20));
            Assert.All(ids, id => Assert.Contains(id, titles.Select(t => t.Id)));
        }
    }

    [Fact]
    public void LargeLibraryStaysWithinRuntimeBudget()
    {
        string[][] genres = [["Comedy"], ["Drama"], ["Horror"]];
        var titles = Enumerable.Range(0, 20_000).Select(i => Title($"t{i}", genres[i % 3], 80 + i % 90)).ToList();
        var watch = Stopwatch.StartNew();
        var results = MyraRecommender.Recommend(titles, new EntertainmentPersonalData(), Context(19, MyraMood.Funny));
        Assert.Equal(8, results.Count);
        Assert.True(watch.Elapsed < TimeSpan.FromSeconds(2), $"took {watch.Elapsed}");
    }

    [Fact]
    public void LargeLibraryWithManyLikesStaysWithinRuntimeBudget()
    {
        string[][] genres = [["Comedy"], ["Drama"], ["Horror"]];
        var titles = Enumerable.Range(0, 20_000).Select(i => Title($"t{i}", genres[i % 3], 80 + i % 90)).ToList();
        var context = Context(19, MyraMood.Funny) with { Liked = titles.Take(2000).Select(t => t.Id).ToHashSet() };
        var watch = Stopwatch.StartNew();
        var results = MyraRecommender.Recommend(titles, new EntertainmentPersonalData { Watched = titles.Skip(2000).Take(2000).Select(t => t.Id).ToHashSet() }, context);
        Assert.Equal(8, results.Count);
        Assert.True(watch.Elapsed < TimeSpan.FromSeconds(2), $"took {watch.Elapsed}");
    }

    // ---------- Tonight session ----------

    private static TonightSession Session(int hour, ulong seed = 7) =>
        new(new TestClock(At(hour)), TimeZoneInfo.Utc, _ => seed);

    [Fact]
    public void TonightSessionPicksAnotherAndExplainsWhy()
    {
        var session = Session(19);
        Assert.Null(session.Pick);
        Assert.Empty(session.Why);
        session.Refresh(Library, new EntertainmentPersonalData());
        var ranked = Ids(session.Recommendations);
        Assert.Equal(ranked[0], session.Pick!.Id);
        Assert.NotEmpty(session.Why);
        Assert.True(session.CanShowAnother);
        Assert.Equal(ranked[1], session.Another()!.Id);
        Assert.Equal(ranked[1], session.Pick!.Id);
        for (var i = 2; i < ranked.Count; i++) session.Another();
        Assert.Equal(ranked[0], session.Another()!.Id);
        Assert.Contains("evening", session.Headline);
        Assert.Empty(session.MoodShelf);
        Assert.Null(session.MoodShelfName);
    }

    [Fact]
    public void TonightSessionSingleSuggestionHasNoAnother()
    {
        var session = Session(19);
        session.Refresh([Title("only", ["Comedy"], 90)], new EntertainmentPersonalData());
        Assert.False(session.CanShowAnother);
        Assert.Equal("only", session.Another()!.Id);
        session.Refresh([], new EntertainmentPersonalData());
        Assert.Null(session.Pick);
        Assert.Null(session.Another());
    }

    [Fact]
    public void TonightMoodShelfExcludesThePickAndRespectsFilters()
    {
        var session = Session(19);
        var filtered = Library.Where(t => t.Metadata!.Language == "en").ToList();
        session.Refresh(filtered, new EntertainmentPersonalData(), MyraMood.Cosy);
        Assert.Equal("Cosy picks", session.MoodShelfName);
        var shelf = Ids(session.MoodShelf);
        Assert.DoesNotContain(session.Pick!.Id, shelf);
        Assert.DoesNotContain("amelie", shelf);
        Assert.DoesNotContain("amelie", Ids(session.Recommendations));
        session.Another();
        Assert.Contains(Ids(session.Recommendations)[0], Ids(session.MoodShelf));
        Assert.Equal(session.Recommendations.Count - 1, session.MoodShelf.Count);
    }

    [Fact]
    public void TonightHonoursFeedbackAndInjectedClockAndSeed()
    {
        var titles = Enumerable.Range(0, 30).Select(i => Title($"t{i}", ["Comedy"], 100)).ToList();
        var feedback = new MyraRecommendationFeedback();
        feedback.Apply(MyraReaction.Dislike, "t1", At(10));
        feedback.Apply(MyraReaction.NotTonight, "t2", At(10));
        feedback.Apply(MyraReaction.NotTonight, "t3", At(0));
        var personal = new EntertainmentPersonalData { RecommendationFeedback = feedback };

        // 19:00 is 9 h after t2 and 19 h after t3: t3's dismissal has expired and t2's is active.
        var evening = Session(19, seed: 5);
        evening.Refresh(titles, personal);
        Assert.DoesNotContain("t1", Ids(evening.Recommendations));
        Assert.DoesNotContain("t2", Ids(evening.Recommendations));
        var again = Session(19, seed: 5);
        again.Refresh(titles, personal);
        Assert.Equal(Ids(evening.Recommendations), Ids(again.Recommendations));

        var pair = new List<EntertainmentTitle> { Title("t4", ["Comedy"], 100), Title("t5", ["Comedy"], 100) };
        var dismissed = new EntertainmentPersonalData { RecommendationFeedback = new MyraRecommendationFeedback { Dismissed = { ["t4"] = At(19) } } };
        var clock = new TestClock(At(19));
        var moving = new TonightSession(clock, TimeZoneInfo.Utc, _ => 5);
        moving.Refresh(pair, dismissed);
        Assert.Equal(["t5"], Ids(moving.Recommendations));
        clock.Advance(TimeSpan.FromHours(19));
        moving.Refresh(pair, dismissed);
        Assert.Equal(["t4", "t5"], Ids(moving.Recommendations).Order());
        Assert.Contains("evening", evening.Headline);
    }

    [Fact]
    public void DefaultSeedRotatesDaily()
    {
        Assert.Equal(TonightSession.DaySeed(At(9)), TonightSession.DaySeed(At(20)));
        Assert.NotEqual(TonightSession.DaySeed(At(9)), TonightSession.DaySeed(At(9, 22)));
    }

    // ---------- Feedback ----------

    [Fact]
    public void DismissalsExpireAfterEighteenHours()
    {
        var now = At(21);
        var feedback = new MyraRecommendationFeedback
        {
            Dismissed = { ["recent"] = now - TimeSpan.FromHours(1), ["edge"] = now - TimeSpan.FromHours(18), ["old"] = now - TimeSpan.FromHours(30) },
        };
        Assert.Equal(["recent"], feedback.ActiveDismissals(now));
        Assert.Equal(TimeSpan.FromHours(18), MyraRecommendationFeedback.DismissalLifetime);
    }

    [Fact]
    public void ReactionsToggleAndLikeDislikeAreExclusive()
    {
        var feedback = new MyraRecommendationFeedback();
        feedback.Apply(MyraReaction.Like, "a", At(20));
        feedback.Apply(MyraReaction.Dislike, "a", At(20));
        Assert.Empty(feedback.Liked);
        Assert.Equal(["a"], feedback.Disliked);
        feedback.Apply(MyraReaction.Dislike, "a", At(20));
        Assert.Empty(feedback.Disliked);
        feedback.Apply(MyraReaction.Like, "b", At(20));
        feedback.Apply(MyraReaction.Like, "b", At(20));
        Assert.Empty(feedback.Liked);
    }

    [Fact]
    public void ReactionsPersistToPersonalDataFile()
    {
        using var fixture = new StoreFixture();
        Assert.True(fixture.Store.React(MyraReaction.Like, "a"));
        fixture.Store.React(MyraReaction.Dislike, "a");
        fixture.Store.React(MyraReaction.Like, "b");
        fixture.Store.React(MyraReaction.NotTonight, "c", At(21));

        var saved = JsonSerializer.Deserialize<EntertainmentPersonalData>(File.ReadAllText(fixture.PersonalPath), SwiftJson.Options)!.RecommendationFeedback!;
        Assert.Equal(["b"], saved.Liked);
        Assert.Equal(["a"], saved.Disliked);
        Assert.Equal(At(21), saved.Dismissed["c"]);

        var reopened = new EntertainmentStore(() => fixture.Index, fixture.PersonalPath, new InMemorySecretStore(), automaticEnrichment: false);
        Assert.Equal(["b"], reopened.Personal.RecommendationFeedback!.Liked);
        Assert.Equal(At(21), reopened.Personal.RecommendationFeedback.Dismissed["c"]);
    }

    [Fact]
    public void NotTonightPrunesExpiredDismissals()
    {
        using var fixture = new StoreFixture();
        fixture.Store.React(MyraReaction.NotTonight, "old", At(0, 19));
        fixture.Store.React(MyraReaction.NotTonight, "new", At(21));
        Assert.Equal(["new"], fixture.Store.Personal.RecommendationFeedback!.Dismissed.Keys);
    }

    [Fact]
    public void FeedbackUsesTheMacOsJsonShape()
    {
        using var fixture = new StoreFixture();
        fixture.Store.React(MyraReaction.Like, "movie|a|2020");
        fixture.Store.React(MyraReaction.NotTonight, "movie|c|2020", new DateTimeOffset(2001, 1, 1, 0, 1, 40, TimeSpan.Zero));
        var root = JsonNode.Parse(File.ReadAllText(fixture.PersonalPath))!.AsObject();
        var feedback = root["recommendationFeedback"]!.AsObject();
        Assert.Equal(["movie|a|2020"], feedback["liked"]!.AsArray().Select(n => n!.GetValue<string>()));
        Assert.Empty(feedback["disliked"]!.AsArray());
        Assert.Equal(100.0, feedback["dismissed"]!["movie|c|2020"]!.GetValue<double>());
        Assert.False(root.ContainsKey("homeCategories"));
    }

    [Fact]
    public void MacOsFeedbackJsonLoads()
    {
        var json = """
            {"schemaVersion":1,"watchlist":[],"watched":[],"collections":[],"followed":[],"knownEpisodeIDs":[],
             "matchCorrections":{},"preferences":{"notifications":false},"history":{},
             "recommendationFeedback":{"liked":["x"],"disliked":["y"],"dismissed":{"z":812345678.5}},
             "homeCategories":{"version":1,"order":["anime"],"hidden":["tv-series"],"pinned":[]}}
            """;
        using var fixture = new StoreFixture();
        File.WriteAllText(fixture.PersonalPath, json);
        var store = new EntertainmentStore(() => fixture.Index, fixture.PersonalPath, new InMemorySecretStore(), automaticEnrichment: false);
        Assert.True(store.CanWrite);
        Assert.Equal(["x"], store.Personal.RecommendationFeedback!.Liked);
        Assert.Equal(SwiftJson.FromReferenceSeconds(812345678.5), store.Personal.RecommendationFeedback.Dismissed["z"]);
        Assert.Equal(["anime"], store.Personal.HomeCategories!.Order);
    }

    [Fact]
    public void ProfilesWithoutFeedbackStillLoadAndAreNotRewrittenWithFeedback()
    {
        var legacy = JsonSerializer.Serialize(new EntertainmentPersonalData { Watched = ["w"] }, SwiftJson.Options);
        Assert.DoesNotContain("recommendationFeedback", legacy);
        Assert.DoesNotContain("homeCategories", legacy);
        using var fixture = new StoreFixture();
        File.WriteAllText(fixture.PersonalPath, legacy);
        var store = new EntertainmentStore(() => fixture.Index, fixture.PersonalPath, new InMemorySecretStore(), automaticEnrichment: false);
        Assert.True(store.CanWrite);
        Assert.Null(store.ErrorMessage);
        Assert.Null(store.Personal.RecommendationFeedback);
        Assert.Null(store.Personal.HomeCategories);
        Assert.Equal(["w"], store.Personal.Watched);
        Assert.Equal(legacy, File.ReadAllText(fixture.PersonalPath));
        store.ToggleWatchlist("later");
        Assert.DoesNotContain("recommendationFeedback", File.ReadAllText(fixture.PersonalPath));
    }

    [Fact]
    public void ExportIncludesFeedbackAndMergeCombinesIt()
    {
        using var source = new StoreFixture();
        source.Store.React(MyraReaction.Like, "b");
        source.Store.React(MyraReaction.Like, "d");
        source.Store.React(MyraReaction.Dislike, "a");
        source.Store.React(MyraReaction.Dislike, "e");
        source.Store.React(MyraReaction.NotTonight, "c", At(22));
        var exported = source.Store.ExportArchive([], null, null);
        var archive = EntertainmentStore.PreviewImport(exported);
        Assert.Equal(["b", "d"], archive.Personal.RecommendationFeedback!.Liked.Order());
        Assert.Equal(At(22), archive.Personal.RecommendationFeedback.Dismissed["c"]);
        Assert.Equal(5, new PersonalImportPreview(archive).Feedback);

        using var target = new StoreFixture();
        target.Store.React(MyraReaction.Like, "a");
        target.Store.React(MyraReaction.Dislike, "b");
        target.Store.React(MyraReaction.NotTonight, "c", At(20));
        target.Store.ApplyArchive(archive, replace: false);
        var merged = target.Store.Personal.RecommendationFeedback!;
        // Current likes and dislikes are never flipped by an import; new ones are added.
        Assert.Equal(["a", "d"], merged.Liked.Order());
        Assert.Equal(["b", "e"], merged.Disliked.Order());
        Assert.Empty(merged.Liked.Intersect(merged.Disliked));
        Assert.Equal(At(22), merged.Dismissed["c"]);

        var reloaded = new EntertainmentStore(() => target.Index, target.PersonalPath, new InMemorySecretStore(), automaticEnrichment: false);
        Assert.Equal(["a", "d"], reloaded.Personal.RecommendationFeedback!.Liked.Order());

        using var replacement = new StoreFixture();
        replacement.Store.React(MyraReaction.Like, "z");
        replacement.Store.ApplyArchive(archive, replace: true);
        Assert.Equal(["b", "d"], replacement.Store.Personal.RecommendationFeedback!.Liked.Order());
    }

    [Fact]
    public void MergeKeepsTheLaterDismissalAndAddsFeedbackToAProfileWithNone()
    {
        var incoming = new EntertainmentPersonalData { RecommendationFeedback = new MyraRecommendationFeedback { Liked = ["a"], Dismissed = { ["c"] = At(10) } } };
        var merged = EntertainmentStore.Merge(new EntertainmentPersonalData(), incoming);
        Assert.Equal(["a"], merged.RecommendationFeedback!.Liked);
        Assert.NotSame(incoming.RecommendationFeedback, merged.RecommendationFeedback);

        var current = new EntertainmentPersonalData { RecommendationFeedback = new MyraRecommendationFeedback { Dismissed = { ["c"] = At(20) } } };
        Assert.Equal(At(20), EntertainmentStore.Merge(current, incoming).RecommendationFeedback!.Dismissed["c"]);
        Assert.Null(EntertainmentStore.Merge(new EntertainmentPersonalData(), new EntertainmentPersonalData()).RecommendationFeedback);
    }

    [Fact]
    public void ExportStripsCredentialsFromFeedbackReferences()
    {
        using var fixture = new StoreFixture();
        fixture.Store.React(MyraReaction.Like, "file|https://user:secret@media.example/a.mkv?token=1");
        var archive = EntertainmentStore.PreviewImport(fixture.Store.ExportArchive([], null, null));
        Assert.Equal(["file|https://media.example/a.mkv"], archive.Personal.RecommendationFeedback!.Liked);
    }

    [Fact]
    public void ImportRejectsFeedbackWithNullEntries()
    {
        var json = """
            {"schemaVersion":1,"personal":{"schemaVersion":1,"recommendationFeedback":{"liked":[null],"disliked":[],"dismissed":{}}},"sources":[]}
            """;
        Assert.Throws<InvalidImportException>(() => EntertainmentStore.PreviewImport(System.Text.Encoding.UTF8.GetBytes(json)));
    }
}
