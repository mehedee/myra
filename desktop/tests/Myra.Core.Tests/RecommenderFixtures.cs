namespace Myra.Core.Tests;

/// Title builders shared by the recommender, category and artwork tests.
internal static class RecommenderFixtures
{
    private static readonly Uri Root = new("https://media.example/Fixture/");

    public static EntertainmentTitle Title(
        string id, string[]? genres = null, int? runtime = null, double rating = 7, string language = "en",
        EntertainmentKind kind = EntertainmentKind.Movie, string overview = "", string? folder = null,
        string? file = null, bool withMetadata = true, string categoryName = "Fixture", Uri? posterUrl = null, Uri? backdropUrl = null)
    {
        var fileName = file ?? $"{id}.mkv";
        var relative = folder is null ? fileName : $"{folder}/{fileName}";
        var media = new GlobalSearchResult(
            Guid.Empty, categoryName, Root, new DirectoryEntry(fileName, new Uri(Root, relative.Replace(" ", "%20")), EntryKind.File), relative, null);
        return new EntertainmentTitle(id, id, "2020", kind, [new EntertainmentVersion(media, DateTimeOffset.MinValue)])
        {
            Metadata = withMetadata
                ? new EntertainmentMetadata
                {
                    ProviderId = 1, Title = id, Overview = overview, Rating = rating, VoteCount = 100, Genres = genres ?? [],
                    Language = language, RuntimeMinutes = runtime, PosterUrl = posterUrl, BackdropUrl = backdropUrl,
                }
                : null,
        };
    }

    public static EntertainmentMetadata Metadata(string name, string language, string[]? genres = null, double rating = 7) => new()
    {
        ProviderId = 1, Title = name, Rating = rating, VoteCount = 10, Genres = genres ?? [], Language = language,
    };

    public static EntertainmentTitle WithPlayback(EntertainmentTitle title, double seconds, double duration, DateTimeOffset played) => title with
    {
        Versions = title.Versions.Select(v => v with { ProgressSeconds = seconds, Duration = duration, LastPlayed = played }).ToList(),
    };
}

/// A clock the test moves explicitly.
internal sealed class TestClock(DateTimeOffset start) : TimeProvider
{
    private DateTimeOffset _now = start;

    public override DateTimeOffset GetUtcNow() => _now;

    public void Advance(TimeSpan span) => _now += span;
}
