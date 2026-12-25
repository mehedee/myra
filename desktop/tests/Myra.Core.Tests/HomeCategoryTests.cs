using System.Diagnostics;
using System.Text.Json;
using System.Text.Json.Nodes;
using static Myra.Core.Tests.RecommenderFixtures;

namespace Myra.Core.Tests;

/// Automatic Home shelves (ported from HomeCategoryClassifierTests, HomeCategoryBuilderTests and
/// HomeCategoryPreferencesTests).
public class HomeCategoryTests
{
    /// Builds an indexed title. folder is the path under the library root, file the file name.
    private static EntertainmentTitle Make(
        string name, EntertainmentKind kind = EntertainmentKind.Movie, string? folder = null, string? file = null,
        EntertainmentMetadata? metadata = null, string categoryName = "Library")
    {
        var title = Title(name, kind: kind, folder: folder, file: file ?? $"{name}.mkv", categoryName: categoryName, withMetadata: false);
        return title with { Id = $"{(kind == EntertainmentKind.Movie ? "movie" : "series")}|{name}", Year = null, Metadata = metadata };
    }

    private static MovieMetadata Omdb(string? language = null, string? country = null, string? genre = null, string? poster = null) =>
        JsonSerializer.Deserialize<MovieMetadata>(new JsonObject
        {
            ["Response"] = "True", ["Language"] = language, ["Country"] = country, ["Genre"] = genre, ["Poster"] = poster,
        }.ToJsonString())!;

    // ---------- Source order ----------

    [Fact]
    public void TmdbLanguageBeatsFolderName()
    {
        var result = HomeCategoryClassifier.Classify(Make("Film", folder: "Hindi", metadata: Metadata("Film", "en")));
        Assert.Equal(HomeCategoryKind.EnglishMovies, result.Primary);
        Assert.Equal(HomeCategorySource.Tmdb, result.PrimarySource);
    }

    [Fact]
    public void FolderBeatsFileNameTag()
    {
        var result = HomeCategoryClassifier.Classify(Make("Dangal", folder: "Bollywood", file: "Dangal.Korean.2016.mkv"));
        Assert.Equal(HomeCategoryKind.HindiMovies, result.Primary);
        Assert.Equal(HomeCategorySource.Folder, result.PrimarySource);
    }

    [Fact]
    public void FolderNameClassifiesWhenNoMetadata()
    {
        var result = HomeCategoryClassifier.Classify(Make("Dangal", folder: "Bollywood"));
        Assert.Equal(HomeCategoryKind.HindiMovies, result.Primary);
        Assert.Equal(HomeCategorySource.Folder, result.PrimarySource);
    }

    [Fact]
    public void FileNameTagIsLastResort()
    {
        var result = HomeCategoryClassifier.Classify(Make("Movie", file: "Movie.Hindi.2010.1080p.mkv"));
        Assert.Equal(HomeCategoryKind.HindiMovies, result.Primary);
        Assert.Equal(HomeCategorySource.FileName, result.PrimarySource);
    }

    [Fact]
    public void OmdbLanguageUsedWhenTmdbMissing()
    {
        var result = HomeCategoryClassifier.Classify(Make("Dangal"), Omdb(language: "Hindi, English", country: "India"));
        Assert.Equal(HomeCategoryKind.HindiMovies, result.Primary);
        Assert.Equal(HomeCategorySource.Omdb, result.PrimarySource);
    }

    [Fact]
    public void TmdbLanguageBeatsOmdbLanguage()
    {
        var result = HomeCategoryClassifier.Classify(Make("Film", metadata: Metadata("Film", "hi")), Omdb(language: "English"));
        Assert.Equal(HomeCategoryKind.HindiMovies, result.Primary);
        Assert.Equal(HomeCategorySource.Tmdb, result.PrimarySource);
    }

    [Fact]
    public void FolderIsNotConsultedWhenMetadataHasLanguage()
    {
        // A Hindi folder with a Japanese live-action movie: TMDB says it is not Hindi.
        var title = Make("Film", folder: "Hindi", metadata: Metadata("Film", "ja", ["Drama"]));
        Assert.Equal(HomeCategoryKind.OtherLanguages, HomeCategoryClassifier.Classify(title).Primary);
    }

    // ---------- Anime ----------

    [Fact]
    public void JapaneseAnimationFromTmdbIsAnime()
    {
        var result = HomeCategoryClassifier.Classify(Make("Show", EntertainmentKind.Series, metadata: Metadata("Show", "ja", ["Animation", "Drama"])));
        Assert.Equal(HomeCategoryKind.Anime, result.Primary);
        Assert.Equal(HomeCategorySource.Tmdb, result.PrimarySource);
    }

    [Fact]
    public void JapaneseLiveActionSeriesIsNotAnime() =>
        Assert.Equal(HomeCategoryKind.TvSeries,
            HomeCategoryClassifier.Classify(Make("Show", EntertainmentKind.Series, metadata: Metadata("Show", "ja", ["Drama"]))).Primary);

    [Fact]
    public void AnimeFolderIsAnimeWhateverTheMetadataSays()
    {
        var result = HomeCategoryClassifier.Classify(Make("Show", EntertainmentKind.Series, folder: "Anime", metadata: Metadata("Show", "en")));
        Assert.Equal(HomeCategoryKind.Anime, result.Primary);
        Assert.Equal(HomeCategorySource.Folder, result.PrimarySource);
    }

    [Fact]
    public void OmdbJapaneseAnimationIsAnime()
    {
        var result = HomeCategoryClassifier.Classify(Make("Film"), Omdb("Japanese", "Japan", "Animation, Fantasy"));
        Assert.Equal(HomeCategoryKind.Anime, result.Primary);
        Assert.Equal(HomeCategorySource.Omdb, result.PrimarySource);
    }

    [Fact]
    public void AnimationFromOtherCountryIsNotAnime() =>
        Assert.Equal(HomeCategoryKind.EnglishMovies,
            HomeCategoryClassifier.Classify(Make("Film"), Omdb("English", "United States", "Animation")).Primary);

    [Fact]
    public void AnimeFileNameTagIsUsedWhenNothingElseIsKnown()
    {
        var result = HomeCategoryClassifier.Classify(Make("Show", EntertainmentKind.Series, file: "Show.Anime.S01E01.mkv"));
        Assert.Equal(HomeCategoryKind.Anime, result.Primary);
        Assert.Equal(HomeCategorySource.FileName, result.PrimarySource);
    }

    // ---------- Other language and type shelves ----------

    [Fact]
    public void KoreanSeriesFromTmdb() =>
        Assert.Equal(HomeCategoryKind.KoreanSeries,
            HomeCategoryClassifier.Classify(Make("Drama", EntertainmentKind.Series, metadata: Metadata("Drama", "ko", ["Drama"]))).Primary);

    [Fact]
    public void KoreanFilmIsListedUnderOtherLanguages() =>
        Assert.Equal(HomeCategoryKind.OtherLanguages, HomeCategoryClassifier.Classify(Make("Film", metadata: Metadata("Film", "ko", ["Drama"]))).Primary);

    [Fact]
    public void KDramaFolderMakesKoreanSeries() =>
        Assert.Equal(HomeCategoryKind.KoreanSeries, HomeCategoryClassifier.Classify(Make("Show", EntertainmentKind.Series, folder: "K-Drama")).Primary);

    [Fact]
    public void KDramaFileTagMakesKoreanSeries() =>
        Assert.Equal(HomeCategoryKind.KoreanSeries,
            HomeCategoryClassifier.Classify(Make("Show", EntertainmentKind.Series, file: "Show.K.Drama.S01E01.mkv")).Primary);

    [Fact]
    public void SeriesWithoutLanguageIsTvSeries()
    {
        var result = HomeCategoryClassifier.Classify(Make("Show", EntertainmentKind.Series));
        Assert.Equal(HomeCategoryKind.TvSeries, result.Primary);
        Assert.Equal(HomeCategorySource.Type, result.PrimarySource);
    }

    [Fact]
    public void TvShowsFolderMakesTvSeries() =>
        Assert.Equal(HomeCategoryKind.TvSeries, HomeCategoryClassifier.Classify(Make("Show", EntertainmentKind.Series, folder: "TV Shows")).Primary);

    [Fact]
    public void MovieWithNoEvidenceHasNoPrimaryShelf()
    {
        var result = HomeCategoryClassifier.Classify(Make("Mystery"));
        Assert.Null(result.Primary);
        Assert.Null(result.PrimarySource);
    }

    [Fact]
    public void PrimaryShelvesAreExclusiveButGenreShelvesOverlap()
    {
        var result = HomeCategoryClassifier.Classify(Make("Film", metadata: Metadata("Film", "hi", ["Documentary", "Family"])));
        Assert.Equal(HomeCategoryKind.HindiMovies, result.Primary);
        Assert.Equal(new HashSet<HomeCategoryKind> { HomeCategoryKind.Documentaries, HomeCategoryKind.KidsAndFamily }, result.GenreShelves);
    }

    // ---------- Genre shelves ----------

    [Fact]
    public void TmdbGenreIsFinalForDocumentaries() =>
        // A drama in a Documentaries folder stays out of Documentaries: TMDB beats the folder.
        Assert.DoesNotContain(HomeCategoryKind.Documentaries,
            HomeCategoryClassifier.Classify(Make("Film", folder: "Documentaries", metadata: Metadata("Film", "en", ["Drama"]))).GenreShelves);

    [Fact]
    public void DocumentaryFolderWhenNoGenreIsKnown() =>
        Assert.Contains(HomeCategoryKind.Documentaries, HomeCategoryClassifier.Classify(Make("Film", folder: "Documentaries")).GenreShelves);

    [Fact]
    public void KidsGenreFromTmdb() =>
        Assert.Contains(HomeCategoryKind.KidsAndFamily,
            HomeCategoryClassifier.Classify(Make("Film", metadata: Metadata("Film", "en", ["Family", "Comedy"]))).GenreShelves);

    [Fact]
    public void FamilyGuyFolderIsNotKidsAndFamily() =>
        // Folder tags match whole components, so a title name that contains "Family" does not count.
        Assert.DoesNotContain(HomeCategoryKind.KidsAndFamily,
            HomeCategoryClassifier.Classify(Make("Family Guy", EntertainmentKind.Series, folder: "Family Guy (1999)")).GenreShelves);

    [Fact]
    public void CategoryNameContributesFolderTags() =>
        Assert.Equal(HomeCategoryKind.Anime, HomeCategoryClassifier.Classify(Make("Show", EntertainmentKind.Series, categoryName: "Anime")).Primary);

    // ---------- Builder ----------

    [Fact]
    public void ShelfAppearsOnlyAtThreshold()
    {
        Assert.Equal(8, HomeCategoryRules.MinimumTitleCount);
        Assert.Empty(HomeCategoryBuilder.Categories(Enumerable.Range(0, 7).Select(i => Make($"Film {i}", folder: "Hindi")).ToList()));
        var categories = HomeCategoryBuilder.Categories(Enumerable.Range(0, 8).Select(i => Make($"Film {i}", folder: "Hindi")).ToList());
        Assert.Equal([HomeCategoryKind.HindiMovies], categories.Select(c => c.Kind));
        Assert.Equal(8, categories[0].Count);
    }

    [Fact]
    public void ThresholdAppliesPerShelf()
    {
        var hindi = Enumerable.Range(0, 8).Select(i => Make($"Hindi {i}", folder: "Hindi"));
        var english = Enumerable.Range(0, 3).Select(i => Make($"English {i}", metadata: Metadata($"English {i}", "en")));
        Assert.Equal([HomeCategoryKind.HindiMovies], HomeCategoryBuilder.Categories(hindi.Concat(english).ToList()).Select(c => c.Kind));
    }

    [Fact]
    public void CategoryIdsAreStableAndDocumented()
    {
        Assert.Equal(
            ["english-movies", "hindi-movies", "anime", "other-languages", "tv-series", "korean-series", "documentaries", "kids-and-family"],
            HomeCategoryKinds.All.Select(k => k.Id()));
        Assert.Equal(8, HomeCategoryKinds.All.Select(k => k.DisplayName()).Count());
        Assert.All(HomeCategoryKinds.All, k => Assert.NotEmpty(k.Rule()));
        Assert.Equal(["English Movies", "Hindi Movies", "Anime", "Other Languages", "TV Series", "Korean Series", "Documentaries", "Kids and Family"],
            HomeCategoryKinds.All.Select(k => k.DisplayName()));
        Assert.Equal(6, HomeCategoryKinds.All.Count(k => k.IsPrimaryShelf()));
    }

    [Fact]
    public void BuildIsDeterministicAcrossInputOrder()
    {
        var titles = Enumerable.Range(0, 40).Select(i => Make($"Film {i % 5}", folder: "Hindi", metadata: Metadata("Film", "hi", rating: i % 3))).ToList();
        var forward = HomeCategoryBuilder.Categories(titles);
        var reversed = HomeCategoryBuilder.Categories(titles.AsEnumerable().Reverse().ToList());
        Assert.Equal(forward, reversed);
    }

    [Fact]
    public void TitlesSortByRatingThenNameThenId()
    {
        var titles = new List<EntertainmentTitle>
        {
            Make("Beta", folder: "Hindi", metadata: Metadata("Beta", "hi", rating: 6)),
            Make("alpha", folder: "Hindi", metadata: Metadata("alpha", "hi", rating: 6)),
            Make("Gamma", folder: "Hindi", metadata: Metadata("Gamma", "hi", rating: 9)),
            Make("Delta", folder: "Hindi"), Make("Echo", folder: "Hindi"), Make("Foxtrot", folder: "Hindi"),
            Make("Golf", folder: "Hindi"), Make("Hotel", folder: "Hindi"),
        };
        Assert.Equal(
            ["movie|Gamma", "movie|alpha", "movie|Beta", "movie|Delta", "movie|Echo", "movie|Foxtrot", "movie|Golf", "movie|Hotel"],
            HomeCategoryBuilder.Categories(titles)[0].TitleIds);
    }

    [Fact]
    public void ArrangedAppliesPreferences()
    {
        var titles = Enumerable.Range(0, 8).Select(i => Make($"Film {i}", folder: "Hindi"))
            .Concat(Enumerable.Range(0, 8).Select(i => Make($"Show {i}", EntertainmentKind.Series, folder: "Anime"))).ToList();
        var preferences = new HomeCategoryPreferences();
        preferences.SetHidden(HomeCategoryKind.HindiMovies.Id(), true);
        preferences.SetPinned(HomeCategoryKind.Anime.Id(), true);
        var arranged = HomeCategoryBuilder.Arranged(titles, preferences);
        Assert.Equal(["anime", "hindi-movies"], arranged.Select(a => a.Id));
        Assert.Equal([true, false], arranged.Select(a => a.IsPinned));
        Assert.Equal([false, true], arranged.Select(a => a.IsHidden));
    }

    [Fact]
    public void HomeShelvesDropHiddenAndResolveTitlesFromTheFilteredList()
    {
        var titles = Enumerable.Range(0, 8).Select(i => Make($"Film {i}", folder: "Hindi")).ToList();
        var shelves = HomeShelfBuilder.Shelves(titles, new HomeCategoryPreferences());
        Assert.Equal("Hindi Movies", shelves.Single().Name);
        Assert.Equal("Automatic shelf • 8 titles", shelves.Single().Subtitle);
        Assert.Equal(8, shelves.Single().Titles.Count);
        var hidden = new HomeCategoryPreferences();
        hidden.SetHidden("hindi-movies", true);
        Assert.Empty(HomeShelfBuilder.Shelves(titles, hidden));
        var pinned = new HomeCategoryPreferences();
        pinned.SetPinned("hindi-movies", true);
        Assert.Equal("Pinned • automatic shelf", HomeShelfBuilder.Shelves(titles, pinned).Single().Subtitle);
    }

    [Fact]
    public void ProjectionBuildsShelvesFromFilteredTitlesOnly()
    {
        var titles = Enumerable.Range(0, 10).Select(i => Make($"Film {i}", folder: "Hindi", metadata: Metadata($"Film {i}", "hi", rating: i))).ToList();
        var personal = new EntertainmentPersonalData();
        var all = HomeProjection.Prepare(titles, personal, new HomeCatalogueFilter());
        Assert.Equal(10, all.AutomaticShelves.Single().Titles.Count);
        var filtered = HomeProjection.Prepare(titles, personal, new HomeCatalogueFilter(MinimumRating: 5));
        Assert.Empty(filtered.AutomaticShelves);
        personal.Watched.UnionWith(titles.Take(2).Select(t => t.Id));
        Assert.Equal(8, HomeProjection.Prepare(titles, personal, new HomeCatalogueFilter(HideWatched: true)).AutomaticShelves.Single().Titles.Count);
        personal.HomeCategories = new HomeCategoryPreferences { Hidden = ["hindi-movies"] };
        Assert.Empty(HomeProjection.Prepare(titles, personal, new HomeCatalogueFilter()).AutomaticShelves);
    }

    [Fact]
    public void LargeLibraryClassifiesWithinBudget()
    {
        string[] folders = ["Hindi", "Anime", "K-Drama", "Documentaries", "Kids", "Movies", "TV Shows"];
        var titles = Enumerable.Range(0, 100_000).Select(index => Make(
            $"Title {index}", index % 3 == 0 ? EntertainmentKind.Series : EntertainmentKind.Movie, folders[index % folders.Length],
            $"Title.{index}.S01E01.mkv",
            index % 2 == 0 ? Metadata($"T{index}", index % 4 == 0 ? "en" : "hi", index % 5 == 0 ? ["Documentary"] : ["Drama"], index % 10) : null)).ToList();
        var watch = Stopwatch.StartNew();
        var categories = HomeCategoryBuilder.Categories(titles);
        Assert.NotEmpty(categories);
        Assert.True(watch.Elapsed < TimeSpan.FromSeconds(4), $"took {watch.Elapsed}");
    }

    // ---------- Preferences ----------

    private static HomeCategory Category(HomeCategoryKind kind, int count = 8) =>
        new(kind, Enumerable.Range(0, count).Select(i => $"{kind.Id()}-{i}").ToList());

    [Fact]
    public void PreferencesRoundTripPreservesChoices()
    {
        var preferences = new HomeCategoryPreferences();
        preferences.SetHidden("anime", true);
        preferences.SetPinned("korean-series", true);
        preferences.SetOrder(["tv-series", "anime"]);
        var decoded = JsonSerializer.Deserialize<HomeCategoryPreferences>(JsonSerializer.Serialize(preferences, SwiftJson.Options), SwiftJson.Options)!;
        Assert.Equal(preferences, decoded);
        Assert.Equal(HomeCategoryPreferences.CurrentVersion, decoded.Version);
    }

    [Fact]
    public void EmptyObjectDecodesWithDefaults()
    {
        var decoded = JsonSerializer.Deserialize<HomeCategoryPreferences>("{}", SwiftJson.Options)!;
        Assert.Equal(new HomeCategoryPreferences(), decoded);
        Assert.Equal(1, decoded.Version);
    }

    [Fact]
    public void PartialObjectKeepsPresentFieldsAndDefaultsTheRest()
    {
        var decoded = JsonSerializer.Deserialize<HomeCategoryPreferences>("""{"version":1,"hidden":["anime"]}""", SwiftJson.Options)!;
        Assert.Equal(["anime"], decoded.Hidden);
        Assert.Empty(decoded.Order);
        Assert.Empty(decoded.Pinned);
    }

    [Fact]
    public void CorruptFieldFallsBackToDefaultWithoutThrowing()
    {
        var decoded = JsonSerializer.Deserialize<HomeCategoryPreferences>("""{"version":"x","order":42,"pinned":["anime"]}""", SwiftJson.Options)!;
        Assert.Equal(HomeCategoryPreferences.CurrentVersion, decoded.Version);
        Assert.Empty(decoded.Order);
        Assert.Equal(["anime"], decoded.Pinned);
    }

    [Fact]
    public void PersonalDataWithoutHomeCategoriesStillDecodes()
    {
        var personal = new EntertainmentPersonalData { HomeCategories = new HomeCategoryPreferences { Pinned = ["anime"] } };
        var encoded = JsonSerializer.Serialize(personal, SwiftJson.Options);
        var root = JsonNode.Parse(encoded)!.AsObject();
        Assert.NotNull(root["homeCategories"]);
        root.Remove("homeCategories");
        Assert.Null(JsonSerializer.Deserialize<EntertainmentPersonalData>(root.ToJsonString(), SwiftJson.Options)!.HomeCategories);
        Assert.Equal(["anime"], JsonSerializer.Deserialize<EntertainmentPersonalData>(encoded, SwiftJson.Options)!.HomeCategories!.Pinned);
    }

    [Fact]
    public void ArrangePutsPinnedFirstThenOrderThenDefault()
    {
        var preferences = new HomeCategoryPreferences();
        preferences.SetOrder(["tv-series", "anime"]);
        preferences.SetPinned("hindi-movies", true);
        var categories = new[] { HomeCategoryKind.EnglishMovies, HomeCategoryKind.HindiMovies, HomeCategoryKind.Anime, HomeCategoryKind.TvSeries }
            .Select(k => Category(k)).ToList();
        Assert.Equal(["hindi-movies", "tv-series", "anime", "english-movies"], preferences.Arrange(categories).Select(a => a.Id));
    }

    [Fact]
    public void ArrangeKeepsHiddenCategoriesForRestoring()
    {
        var categories = new[] { Category(HomeCategoryKind.EnglishMovies), Category(HomeCategoryKind.Anime) };
        var preferences = new HomeCategoryPreferences();
        preferences.SetHidden("anime", true);
        Assert.Equal([false, true], preferences.Arrange(categories).Select(a => a.IsHidden));
        preferences.SetHidden("anime", false);
        Assert.Equal([false, false], preferences.Arrange(categories).Select(a => a.IsHidden));
    }

    [Fact]
    public void ArrangeIgnoresUnknownIdsInOrder()
    {
        var preferences = new HomeCategoryPreferences();
        preferences.SetOrder(["gone", "anime", "anime"]);
        Assert.Equal(["gone", "anime"], preferences.Order);
        Assert.Equal(["anime", "english-movies"],
            preferences.Arrange([Category(HomeCategoryKind.EnglishMovies), Category(HomeCategoryKind.Anime)]).Select(a => a.Id));
    }

    [Fact]
    public void MoveReordersWithinCurrentArrangement()
    {
        var preferences = new HomeCategoryPreferences();
        preferences.Move("anime", 0, ["english-movies", "hindi-movies", "anime"]);
        Assert.Equal(["anime", "english-movies", "hindi-movies"], preferences.Order);
        preferences.Move("english-movies", 99, preferences.Order);
        Assert.Equal(["anime", "hindi-movies", "english-movies"], preferences.Order);
    }

    // ---------- Store ----------

    [Fact]
    public void StoreBuildsShelvesOnReloadAndPersistsCustomisation()
    {
        using var fixture = new StoreFixture();
        var versions = Enumerable.Range(0, 8).Select(i => EntertainmentTests.Version($"Film.{i}.2020.mkv", "Hindi", sourceName: "Library"))
            .Concat(Enumerable.Range(0, 8).Select(i => EntertainmentTests.Version($"Show{i}.S01E01.mkv", "Anime", sourceName: "Library"))).ToList();
        fixture.SetCatalogue(EntertainmentGrouping.Group(versions));
        Assert.Equal(["hindi-movies", "anime"], fixture.Store.HomeShelves.Select(c => c.Id));
        Assert.Null(fixture.Store.Personal.HomeCategories);
        Assert.Equal(["hindi-movies", "anime"], fixture.Store.ArrangedHomeCategories().Select(c => c.Id));

        Assert.True(fixture.Store.SetHomeCategoryPinned("anime", true));
        Assert.True(fixture.Store.SetHomeCategoryHidden("hindi-movies", true));
        var arranged = fixture.Store.ArrangedHomeCategories();
        Assert.Equal(["anime", "hindi-movies"], arranged.Select(c => c.Id));
        Assert.Equal([false, true], arranged.Select(c => c.IsHidden));
        Assert.True(fixture.Store.MoveHomeCategory("hindi-movies", 0));
        Assert.Equal(["anime", "hindi-movies"], fixture.Store.ArrangedHomeCategories().Select(c => c.Id));
        fixture.Store.SetHomeCategoryPinned("anime", false);
        Assert.Equal(["hindi-movies", "anime"], fixture.Store.ArrangedHomeCategories().Select(c => c.Id));

        var reopened = new EntertainmentStore(() => fixture.Index, fixture.PersonalPath, new InMemorySecretStore(), automaticEnrichment: false);
        Assert.Equal(["hindi-movies"], reopened.Personal.HomeCategories!.Hidden);

        Assert.True(fixture.Store.ResetHomeCategories());
        Assert.Equal(new HomeCategoryPreferences(), fixture.Store.Personal.HomeCategories);
        Assert.Equal(["hindi-movies", "anime"], fixture.Store.ArrangedHomeCategories().Select(c => c.Id));
    }
}
