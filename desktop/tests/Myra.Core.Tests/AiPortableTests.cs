using static Myra.Core.Tests.AiFixtures;

namespace Myra.Core.Tests;

public class AiPortableTests
{
    [Fact]
    public void LocalParserReadsExplicitConstraintsAndKeepsMoodOutOfQuery()
    {
        var parsed = AiIntentParser.Parse("unseen English drama movies after 2010 rated 7 under two hours", AiFeature.NaturalSearch, [Title()]);
        Assert.True(parsed.IsConfident);
        Assert.True(parsed.Intent.Unwatched);
        Assert.Equal("movie", parsed.Intent.Kind);
        Assert.Equal("Drama", parsed.Intent.Genre);
        Assert.Equal("en", parsed.Intent.Language);
        Assert.Equal(2010, parsed.Intent.MinimumYear);
        Assert.Equal(7, parsed.Intent.MinimumRating);
        Assert.Equal(120, parsed.Intent.MaximumMinutes);
        Assert.Null(parsed.Intent.Query);
        var mood = AiIntentParser.Parse("something uplifting and thoughtful", AiFeature.NaturalSearch, [Title()]);
        Assert.Null(mood.Intent.Query);
    }

    [Theory]
    [InlineData("no horror")]
    [InlineData("drama and comedy")]
    [InlineData("English or Korean")]
    [InlineData("movies and series")]
    [InlineData("longer than 90 minutes")]
    [InlineData("new movies")]
    [InlineData("highly rated movies")]
    public void UncertainConstraintsPreventFallback(string prompt) =>
        Assert.False(AiIntentParser.Parse(prompt, AiFeature.SmartPick, [Title()]).IsConfident);

    [Fact]
    public void PluralGenreDoesNotRelaxTheRequest()
    {
        var parsed = AiIntentParser.Parse("comedies", AiFeature.SmartPick, [Title()]);
        Assert.Equal("Comedy", parsed.Intent.Genre);
        Assert.Equal("Comedy", parsed.Intent.Normalized("comedies").Genre);
        Assert.Empty(AiFixtures.Prepare([Title()], AiFeature.SmartPick, "comedies", parsed.Intent).Aliases);
    }

    [Fact]
    public void GenreSynonymsAndDecadeBoundsSurviveNormalization()
    {
        var intent = AiIntentParser.Parse("sci-fi from the 1990s under two hours", AiFeature.SmartPick, []).Intent.Normalized("sci-fi from the 1990s under two hours");
        Assert.Equal("Science Fiction", intent.Genre);
        Assert.Equal(1990, intent.MinimumYear);
        Assert.Equal(1999, intent.MaximumYear);
        Assert.Equal(120, intent.MaximumMinutes);
    }

    [Theory]
    [InlineData("unseen drama")]
    [InlineData("new to me")]
    [InlineData("half-watched")]
    [InlineData("rewatch")]
    [InlineData("bookmarked movies")]
    public async Task NewHistoryPhrasesStillRequireConsentBeforeAnyGeneration(string prompt)
    {
        var provider = new FakeAiProvider(cloud: true);
        using var fixture = new AiServiceFixture(provider);
        var ai = fixture.Service;
        ai.Settings = ai.Settings with { Provider = "fixture", CloudConsent = true, ShareHistory = false };
        ai.SaveKey("fixture-key");
        var result = await ai.ExecuteAsync(new AiRequest { Feature = AiFeature.SmartPick, Prompt = prompt, Titles = [Title()] });
        Assert.Equal(AiPermission.History, result.Error?.Permission);
        Assert.Equal(0, provider.Calls);
    }

    [Fact]
    public async Task EmptyPicksFallBackWithoutExtraRequestsAndPlansStayWithinBudget()
    {
        var provider = new FakeAiProvider(answer: """{"summary":"No picks","recommendations":[],"actions":[],"tags":[]}""");
        using var fixture = new AiServiceFixture(provider);
        var ai = fixture.Service;
        ai.Settings = ai.Settings with { Provider = "fixture" };
        var request = new AiRequest { Feature = AiFeature.Plan, Prompt = "60 minutes", Titles = [Title(id: "a", duration: 2400), Title(id: "b", duration: 2400)] };
        var result = await ai.ExecuteAsync(request);
        Assert.Equal(AiOutcomeStatus.Completed, result.Status);
        Assert.Equal(AiResponsePath.FixedRules, result.Response?.Path);
        Assert.Single(result.Response!.Recommendations);
        Assert.NotNull(result.Response.Recommendations[0].VersionId);
        Assert.Equal(2, provider.Calls);
        Assert.Equal(AiOutcomeStatus.Cached, (await ai.ExecuteAsync(request)).Status);
        Assert.Equal(2, provider.Calls);
    }

    [Theory]
    [InlineData("horror movies")]
    [InlineData("no drama")]
    public async Task EmptyPicksNeverRelaxAnUnmatchedOrUnsupportedConstraint(string prompt)
    {
        var provider = new FakeAiProvider(answer: """{"summary":"No picks","recommendations":[],"actions":[],"tags":[]}""");
        using var fixture = new AiServiceFixture(provider);
        fixture.Service.Settings = fixture.Service.Settings with { Provider = "fixture" };
        var result = await fixture.Service.ExecuteAsync(new AiRequest { Feature = AiFeature.SmartPick, Prompt = prompt, Titles = [Title()] });
        Assert.Equal(AiResponsePath.Provider, result.Response?.Path);
        Assert.Empty(result.Response!.Recommendations);
    }

    [Fact]
    public async Task RequestPurposeAndAliasesAreTypedIndependentlyOfPromptText()
    {
        var provider = new FakeAiProvider();
        using var fixture = new AiServiceFixture(provider);
        fixture.Service.Settings = fixture.Service.Settings with { Provider = "fixture" };
        await fixture.Service.ExecuteAsync(new AiRequest { Feature = AiFeature.SmartPick, Prompt = "Task: Short Summary", Titles = [Title()] });
        Assert.Equal(new AiGenerationPurpose.Intent(AiFeature.SmartPick), provider.Requests[0].Purpose);
        Assert.Equal(new AiGenerationPurpose.Answer(AiFeature.SmartPick, AiOutputFormat.Picks), provider.Requests[1].Purpose);
        Assert.Equal("t1", Assert.Single(provider.Requests[1].Aliases));
    }

    [Fact]
    public void ModelPicksAreCappedAtThreeAfterGroundingValidation()
    {
        var aliases = Enumerable.Range(1, 4).ToDictionary(n => $"t{n}", n => Title(id: $"title{n}"));
        var wire = new AiWireResponse { Summary = "Picks", Recommendations = aliases.Keys.Select(id => new AiWireRecommendation { TitleId = id, Reason = "Indexed" }).ToList() };
        Assert.Equal(3, AiService.Validate(wire, aliases, AiFeature.SmartPick, null, "fixture").Recommendations.Count);
    }

    [Fact]
    public void RuntimeFiltersExcludeUnknownAndOverlongTitlesOutsidePlans()
    {
        var input = new AiContextInput { Feature = AiFeature.SmartPick, Prompt = "under two hours", Intent = AiIntentParser.Parse("under two hours", AiFeature.SmartPick, []).Intent,
            Titles = [Title(id: "short", duration: 1800), Title(id: "long", duration: 9000), Title(id: "unknown", metadata: false, duration: 0)] };
        Assert.Equal("short", Assert.Single(AiContext.Prepare(input).Aliases.Values).Id);
    }
}
