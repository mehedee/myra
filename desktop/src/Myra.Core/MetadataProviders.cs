using System.Globalization;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Text.RegularExpressions;

namespace Myra.Core;

public enum DiscoveryErrorKind
{
    MissingToken,
    InvalidResponse,
    Ambiguous,
}

public sealed class DiscoveryException(DiscoveryErrorKind kind) : Exception(kind switch
{
    DiscoveryErrorKind.MissingToken => "Add a TMDB API Read Access Token in Settings to enrich Home.",
    DiscoveryErrorKind.InvalidResponse => "TMDB is unavailable or returned an invalid response. Try again later.",
    _ => "No confident metadata match. Use Correct Match to choose the title and year.",
})
{
    public DiscoveryErrorKind Kind { get; } = kind;
}

/// TMDB discovery. Requests send only title/year or a TMDB ID, over HTTPS to api.themoviedb.org,
/// at most one request per 0.3 s, with 3 MB response bodies. Results are cached in the index.
public sealed partial class DiscoveryService
{
    public const string Host = "api.themoviedb.org";
    public const int ResponseLimit = 3_000_000;
    public const string AttributionText = "This product uses the TMDB API but is not endorsed or certified by TMDB.";

    private readonly HttpClient _client;
    private readonly TimeSpan _interval;
    private readonly SemaphoreSlim _gate = new(1, 1);
    private DateTimeOffset _lastRequest = DateTimeOffset.MinValue;

    public DiscoveryService(HttpClient? client = null, TimeSpan? minimumInterval = null)
    {
        _client = client ?? SafeHttp.CreateClient(TimeSpan.FromSeconds(20));
        _interval = minimumInterval ?? TimeSpan.FromSeconds(0.3);
    }

    private sealed class SearchReply
    {
        [JsonPropertyName("results")] public List<Item> Results { get; set; } = [];
    }

    private sealed class SeasonReply
    {
        [JsonPropertyName("episodes")] public List<EpisodeReply> Episodes { get; set; } = [];
    }

    private sealed class EpisodeReply
    {
        [JsonPropertyName("episode_number")] public int EpisodeNumber { get; set; }
        [JsonPropertyName("season_number")] public int SeasonNumber { get; set; }
        [JsonPropertyName("air_date")] public string? AirDate { get; set; }
        [JsonPropertyName("name")] public string? Name { get; set; }
        [JsonPropertyName("runtime")] public int? Runtime { get; set; }
        [JsonPropertyName("still_path")] public string? StillPath { get; set; }
    }

    private sealed class SeasonSummary
    {
        [JsonPropertyName("season_number")] public int SeasonNumber { get; set; }
        [JsonPropertyName("episode_count")] public int? EpisodeCount { get; set; }
    }

    private sealed class GenreReply
    {
        [JsonPropertyName("name")] public string Name { get; set; } = "";
    }

    private sealed class Item
    {
        [JsonPropertyName("id")] public int Id { get; set; }
        [JsonPropertyName("title")] public string? Title { get; set; }
        [JsonPropertyName("name")] public string? Name { get; set; }
        [JsonPropertyName("overview")] public string? Overview { get; set; }
        [JsonPropertyName("poster_path")] public string? PosterPath { get; set; }
        [JsonPropertyName("backdrop_path")] public string? BackdropPath { get; set; }
        [JsonPropertyName("vote_average")] public double? VoteAverage { get; set; }
        [JsonPropertyName("vote_count")] public int? VoteCount { get; set; }
        [JsonPropertyName("release_date")] public string? ReleaseDate { get; set; }
        [JsonPropertyName("first_air_date")] public string? FirstAirDate { get; set; }
        [JsonPropertyName("original_language")] public string? OriginalLanguage { get; set; }
        [JsonPropertyName("genres")] public List<GenreReply>? Genres { get; set; }
        [JsonPropertyName("runtime")] public int? Runtime { get; set; }
        [JsonPropertyName("episode_run_time")] public List<int>? EpisodeRunTime { get; set; }
        // Appended to the details request (append_to_response).
        [JsonPropertyName("seasons")] public List<SeasonSummary?>? Seasons { get; set; }
        [JsonPropertyName("tagline")] public string? Tagline { get; set; }
        [JsonPropertyName("created_by")] public List<PersonReply?>? CreatedBy { get; set; }
        [JsonPropertyName("credits")] public CreditsReply? Credits { get; set; }
        [JsonPropertyName("keywords")] public KeywordsReply? Keywords { get; set; }
        [JsonPropertyName("videos")] public ListReply<VideoReply>? Videos { get; set; }
        [JsonPropertyName("release_dates")] public ListReply<ReleaseCountryReply>? ReleaseDates { get; set; }
        [JsonPropertyName("content_ratings")] public ListReply<ContentRatingReply>? ContentRatings { get; set; }
        [JsonPropertyName("recommendations")] public ListReply<IdReply>? Recommendations { get; set; }
        [JsonPropertyName("similar")] public ListReply<IdReply>? Similar { get; set; }
    }

    private sealed class ListReply<T>
    {
        [JsonPropertyName("results")] public List<T?>? Results { get; set; }
    }

    private sealed class IdReply
    {
        [JsonPropertyName("id")] public int Id { get; set; }
    }

    private sealed class PersonReply
    {
        [JsonPropertyName("id")] public int Id { get; set; }
        [JsonPropertyName("name")] public string? Name { get; set; }
        [JsonPropertyName("job")] public string? Job { get; set; }
        [JsonPropertyName("character")] public string? Character { get; set; }
        [JsonPropertyName("order")] public int? Order { get; set; }
    }

    private sealed class CreditsReply
    {
        [JsonPropertyName("cast")] public List<PersonReply?>? Cast { get; set; }
        [JsonPropertyName("crew")] public List<PersonReply?>? Crew { get; set; }
    }

    /// Movies list keywords under "keywords", series under "results".
    private sealed class KeywordsReply
    {
        [JsonPropertyName("keywords")] public List<PersonReply?>? Keywords { get; set; }
        [JsonPropertyName("results")] public List<PersonReply?>? Results { get; set; }
    }

    private sealed class VideoReply
    {
        [JsonPropertyName("site")] public string? Site { get; set; }
        [JsonPropertyName("key")] public string? Key { get; set; }
        [JsonPropertyName("type")] public string? Type { get; set; }
        [JsonPropertyName("official")] public bool? Official { get; set; }
    }

    private sealed class ReleaseCountryReply
    {
        [JsonPropertyName("iso_3166_1")] public string? Country { get; set; }
        [JsonPropertyName("release_dates")] public List<ReleaseDateReply?>? Dates { get; set; }
    }

    private sealed class ReleaseDateReply
    {
        [JsonPropertyName("certification")] public string? Certification { get; set; }
        [JsonPropertyName("type")] public int? Type { get; set; }
    }

    private sealed class ContentRatingReply
    {
        [JsonPropertyName("iso_3166_1")] public string? Country { get; set; }
        [JsonPropertyName("rating")] public string? Rating { get; set; }
    }

    internal const string MovieAppend = "videos,credits,keywords,release_dates,recommendations,similar";
    internal const string SeriesAppend = "videos,credits,keywords,content_ratings,recommendations,similar,external_ids";

    private static IEnumerable<T> Present<T>(IEnumerable<T?>? items) where T : class => items?.OfType<T>() ?? [];

    private static string? Certification(Item item, EntertainmentKind kind)
    {
        if (kind == EntertainmentKind.Series)
            return Present(item.ContentRatings?.Results).FirstOrDefault(r => r.Country == "US" && r.Rating is { Length: > 0 })?.Rating;
        // Theatrical (3), then digital (4), then the rest, each in TMDB order (OrderBy is stable).
        return Present(item.ReleaseDates?.Results).Where(r => r.Country == "US").SelectMany(r => Present(r.Dates))
            .OrderBy(d => d.Type == 3 ? 0 : d.Type == 4 ? 1 : 2)
            .FirstOrDefault(d => d.Certification is { Length: > 0 })?.Certification;
    }

    private static string? TrailerKey(Item item)
    {
        var videos = Present(item.Videos?.Results).Where(v => v.Site == "YouTube" && TrailerLink.IsValidKey(v.Key)).ToList();
        return (videos.FirstOrDefault(v => v.Type == "Trailer" && v.Official == true)
            ?? videos.FirstOrDefault(v => v.Type == "Trailer")
            ?? videos.FirstOrDefault(v => v.Type == "Teaser"))?.Key;
    }

    private async Task<T> RequestAsync<T>(string path, IEnumerable<(string Name, string Value)> query, string token, CancellationToken cancellationToken)
    {
        await _gate.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            var wait = _interval - (DateTimeOffset.UtcNow - _lastRequest);
            if (wait > TimeSpan.Zero) await Task.Delay(wait, cancellationToken).ConfigureAwait(false);
            var text = string.Join('&', query.Select(q => Uri.EscapeDataString(q.Name) + "=" + Uri.EscapeDataString(q.Value)));
            var url = new Uri($"https://{Host}/3/{path}" + (text.Length > 0 ? "?" + text : ""));
            _lastRequest = DateTimeOffset.UtcNow;
            HttpResponseMessage response;
            try
            {
                (response, _) = await SafeHttp.SendAsync(_client, url, target =>
                {
                    var request = new HttpRequestMessage(HttpMethod.Get, target);
                    request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", token);
                    request.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
                    return request;
                }, target => target.Scheme == Uri.UriSchemeHttps && target.Host == Host && target.IsDefaultPort, cancellationToken).ConfigureAwait(false);
            }
            catch (HttpRequestException)
            {
                throw new DiscoveryException(DiscoveryErrorKind.InvalidResponse);
            }
            catch (TaskCanceledException) when (!cancellationToken.IsCancellationRequested)
            {
                throw new DiscoveryException(DiscoveryErrorKind.InvalidResponse);
            }
            using (response)
            {
                if (!SafeHttp.IsSuccess(response.StatusCode)) throw new DiscoveryException(DiscoveryErrorKind.InvalidResponse);
                var data = await SafeHttp.ReadBoundedAsync(response, ResponseLimit, () => new DiscoveryException(DiscoveryErrorKind.InvalidResponse), cancellationToken).ConfigureAwait(false);
                try
                {
                    return JsonSerializer.Deserialize<T>(data) ?? throw new DiscoveryException(DiscoveryErrorKind.InvalidResponse);
                }
                catch (JsonException)
                {
                    throw new DiscoveryException(DiscoveryErrorKind.InvalidResponse);
                }
            }
        }
        finally
        {
            _gate.Release();
        }
    }

    /// Looks up a title. A correction's TMDB ID skips search. Without it, exactly one exact title
    /// (and year) match is required; otherwise DiscoveryErrorKind.Ambiguous asks for Correct Match.
    public async Task<EntertainmentMetadata> LookupAsync(
        EntertainmentTitle title, EntertainmentMatchCorrection? correction, string token, LibraryIndex index,
        CancellationToken cancellationToken = default, bool refresh = false)
    {
        var cacheKey = title.MetadataCacheKey(correction?.ProviderId);
        if (!refresh && index.CachedMetadata(cacheKey) is { } cached && EntertainmentMetadata.Decode(cached) is { } hit
            && hit.IsDiscoveryFresh(DateTimeOffset.UtcNow)) return hit;
        if (string.IsNullOrWhiteSpace(token)) throw new DiscoveryException(DiscoveryErrorKind.MissingToken);
        token = token.Trim();
        var category = title.Kind == EntertainmentKind.Movie ? "movie" : "tv";
        int id;
        if (correction?.ProviderId is { } corrected)
        {
            id = corrected;
        }
        else if (title.Metadata is { ProviderId: > 0 } known)
        {
            // A refresh keeps the existing match instead of searching by name again.
            id = known.ProviderId;
        }
        else
        {
            var query = new List<(string, string)> { ("query", title.Name), ("include_adult", "false") };
            if (title.Year is { } year) query.Add((title.Kind == EntertainmentKind.Movie ? "primary_release_year" : "first_air_date_year", year));
            var search = await RequestAsync<SearchReply>("search/" + category, query, token, cancellationToken).ConfigureAwait(false);
            var wanted = TextFolding.Fold(title.Name);
            var exact = search.Results.Where(r =>
                TextFolding.Fold(r.Title ?? r.Name ?? "") == wanted
                && (title.Year is null || (r.ReleaseDate ?? r.FirstAirDate ?? "").StartsWith(title.Year, StringComparison.Ordinal))).ToList();
            if (exact.Count != 1) throw new DiscoveryException(DiscoveryErrorKind.Ambiguous);
            id = exact[0].Id;
        }

        var append = title.Kind == EntertainmentKind.Movie ? MovieAppend : SeriesAppend;
        var item = await RequestAsync<Item>($"{category}/{id}", [("append_to_response", append)], token, cancellationToken).ConfigureAwait(false);
        Dictionary<string, string>? dates = null;
        Dictionary<string, int>? seasonCounts = null;
        Dictionary<string, EntertainmentEpisodeInfo>? episodeInfo = null;
        if (title.Kind == EntertainmentKind.Series)
        {
            dates = [];
            episodeInfo = [];
            seasonCounts = [];
            foreach (var summary in item.Seasons ?? [])
                if (summary is { SeasonNumber: > 0, EpisodeCount: > 0 })
                    seasonCounts[summary.SeasonNumber.ToString(System.Globalization.CultureInfo.InvariantCulture)] = summary.EpisodeCount.Value;
            var listed = item.Seasons?.Where(s => s is { EpisodeCount: > 0 }).Select(s => s!.SeasonNumber).ToHashSet();
            foreach (var season in title.Versions.Where(v => v.Season is not null).Select(v => v.Season!.Value).Distinct().Order().Take(50))
            {
                // TMDB answers 404 for a season it does not list, which would fail the whole lookup.
                if (listed is { Count: > 0 } && !listed.Contains(season)) continue;
                // "season2" records also keep episode names, lengths and stills.
                var seasonKey = $"tmdb-season2|{id}|{season}";
                SeasonReply? payload = null;
                if (index.CachedMetadata(seasonKey) is { } seasonCache)
                {
                    try
                    {
                        payload = JsonSerializer.Deserialize<SeasonReply>(seasonCache);
                    }
                    catch (JsonException)
                    {
                    }
                }
                if (payload is null)
                {
                    payload = await RequestAsync<SeasonReply>($"tv/{id}/season/{season}", [], token, cancellationToken).ConfigureAwait(false);
                    index.SaveMetadata(seasonKey, JsonSerializer.Serialize(payload));
                }
                var available = title.Versions.Where(v => v.Season == season && v.Episode is not null).Select(v => v.Episode!.Value).ToHashSet();
                foreach (var episode in payload.Episodes)
                    episodeInfo[$"{season}|{episode.EpisodeNumber}"] = new EntertainmentEpisodeInfo
                    {
                        Name = string.IsNullOrWhiteSpace(episode.Name) ? null : episode.Name,
                        Minutes = episode.Runtime is > 0 ? episode.Runtime : null,
                        Still = string.IsNullOrEmpty(episode.StillPath) ? null : episode.StillPath,
                        AirDate = string.IsNullOrEmpty(episode.AirDate) ? null : episode.AirDate,
                    };
                foreach (var episode in payload.Episodes)
                    if (available.Contains(episode.EpisodeNumber) && !string.IsNullOrEmpty(episode.AirDate))
                        dates[$"{season}|{episode.EpisodeNumber}"] = episode.AirDate;
            }
        }
        var result = new EntertainmentMetadata
        {
            ProviderId = item.Id,
            Title = item.Title ?? item.Name ?? title.Name,
            Overview = item.Overview ?? "",
            PosterUrl = item.PosterPath is { Length: > 0 } poster && Uri.TryCreate("https://image.tmdb.org/t/p/w500" + poster, UriKind.Absolute, out var p) ? p : null,
            BackdropUrl = item.BackdropPath is { Length: > 0 } backdrop && Uri.TryCreate("https://image.tmdb.org/t/p/w780" + backdrop, UriKind.Absolute, out var b) ? b : null,
            Rating = item.VoteAverage ?? 0,
            VoteCount = item.VoteCount ?? 0,
            ReleaseDate = item.ReleaseDate ?? item.FirstAirDate,
            Genres = item.Genres?.Select(g => g.Name).ToList() ?? [],
            Language = item.OriginalLanguage ?? "",
            RuntimeMinutes = RuntimeMinutes(item.Runtime, item.EpisodeRunTime),
            EpisodeReleaseDates = dates,
            SeasonCounts = seasonCounts,
            Episodes = episodeInfo,
            Tagline = string.IsNullOrWhiteSpace(item.Tagline) ? null : item.Tagline,
            Certification = Certification(item, title.Kind),
            Keywords = Present(item.Keywords?.Keywords ?? item.Keywords?.Results)
                .DistinctBy(k => k.Id).Take(20).Select(k => new MetadataKeyword(k.Id, k.Name ?? "")).ToList(),
            Directors = Present(title.Kind == EntertainmentKind.Movie ? item.Credits?.Crew?.Where(p => p?.Job == "Director") : item.CreatedBy)
                .DistinctBy(p => p.Id).Take(3).Select(p => new MetadataPerson(p.Id, p.Name ?? "")).ToList(),
            Cast = Present(item.Credits?.Cast).OrderBy(p => p.Order ?? int.MaxValue).Take(8)
                .Select(p => new MetadataCastMember(p.Id, p.Name ?? "", p.Character)).ToList(),
            TrailerKey = TrailerKey(item),
            TmdbRecommendationIds = Present(item.Recommendations?.Results).Select(r => r.Id).Take(20).ToList(),
            TmdbSimilarIds = Present(item.Similar?.Results).Select(r => r.Id).Take(20).ToList(),
            DiscoveryFetchedAt = DateTimeOffset.UtcNow,
        };
        var json = JsonSerializer.Serialize(result, SwiftJson.Options);
        index.SaveMetadata(cacheKey, json);
        index.SaveMetadata($"tmdb-base|{title.Id}|{correction?.ProviderId ?? 0}", json);
        return result;
    }

    /// The movie runtime, else the first positive episode runtime. Null when TMDb has no positive
    /// value (an empty episode_run_time list is common for series): unknown, never 0 minutes.
    internal static int? RuntimeMinutes(int? runtime, IReadOnlyList<int>? episodeRunTimes)
    {
        if (runtime is > 0) return runtime;
        foreach (var minutes in episodeRunTimes ?? [])
            if (minutes > 0) return minutes;
        return null;
    }
}

public enum MetadataErrorKind
{
    MissingKey,
    Network,
    BadResponse,
    NotFound,
}

public sealed class MetadataException(MetadataErrorKind kind, string? reason = null) : Exception(kind switch
{
    MetadataErrorKind.MissingKey => "Add an OMDb API key in Settings to load online information.",
    MetadataErrorKind.Network => "Online metadata is unavailable. Check your connection and try again.",
    MetadataErrorKind.BadResponse => "OMDb returned an invalid response.",
    _ => reason ?? "No matching movie or episode was found.",
})
{
    public MetadataErrorKind Kind { get; } = kind;
}

public sealed record OmdbRating(
    [property: JsonPropertyName("Source")] string? Source, [property: JsonPropertyName("Value")] string? Value);

/// OMDb reply. "N/A" values are hidden by Available().
public sealed record MovieMetadata
{
    [JsonPropertyName("Title")] public string? Title { get; init; }
    [JsonPropertyName("Year")] public string? Year { get; init; }
    [JsonPropertyName("imdbRating")] public string? ImdbRating { get; init; }
    [JsonPropertyName("imdbID")] public string? ImdbId { get; init; }
    [JsonPropertyName("Plot")] public string? Plot { get; init; }
    [JsonPropertyName("Genre")] public string? Genre { get; init; }
    [JsonPropertyName("Director")] public string? Director { get; init; }
    [JsonPropertyName("Actors")] public string? Actors { get; init; }
    [JsonPropertyName("Runtime")] public string? Runtime { get; init; }
    [JsonPropertyName("Rated")] public string? Rated { get; init; }
    [JsonPropertyName("Released")] public string? Released { get; init; }
    [JsonPropertyName("Language")] public string? Language { get; init; }
    [JsonPropertyName("Country")] public string? Country { get; init; }
    [JsonPropertyName("Awards")] public string? Awards { get; init; }
    [JsonPropertyName("Poster")] public string? Poster { get; init; }
    [JsonPropertyName("Response")] public string? Response { get; init; }
    [JsonPropertyName("Error")] public string? Error { get; init; }

    [JsonPropertyName("Ratings")] public List<OmdbRating?>? Ratings { get; init; }

    public static string? Available(string? value) => value is null or "" or "N/A" ? null : value;

    private string? RatingFrom(string source) => Available(Ratings?.FirstOrDefault(r => r?.Source == source)?.Value);

    /// IMDb score out of 10, from imdbRating or the Ratings entry ("8.8/10"). Null when absent.
    public double? ImdbScore() =>
        double.TryParse(Available(ImdbRating) ?? RatingFrom("Internet Movie Database")?.Split('/')[0],
            NumberStyles.AllowDecimalPoint, CultureInfo.InvariantCulture, out var score) && score is >= 0 and <= 10 ? score : null;

    /// The Rotten Tomatoes percentage ("87%"). Null when absent.
    public int? RottenTomatoesPercent() =>
        RatingFrom("Rotten Tomatoes") is { } value && value.EndsWith('%')
        && int.TryParse(value[..^1], NumberStyles.None, CultureInfo.InvariantCulture, out var percent) && percent <= 100
            ? percent : null;

    public const string License = "Online metadata is provided by OMDb under CC BY-NC 4.0 for personal noncommercial use.";
}

/// OMDb lookups for the inspector. Requests carry the API key and title/year/season/episode or an
/// IMDb ID only, over HTTPS to www.omdbapi.com. Successful replies are cached in the index for 7 days.
public sealed partial class MetadataService
{
    public const string Host = "www.omdbapi.com";
    public const int ResponseLimit = 3_000_000;
    private readonly HttpClient _client;

    public MetadataService(HttpClient? client = null) => _client = client ?? SafeHttp.CreateClient(TimeSpan.FromSeconds(15));

    [GeneratedRegex("^tt[0-9]{7,10}$")]
    private static partial Regex ImdbPattern();

    public async Task<MovieMetadata> LookupAsync(MediaIdentity identity, string key, LibraryIndex? index, CancellationToken cancellationToken = default)
    {
        if (index?.CachedMetadata(identity.CacheKey) is { } cached)
        {
            try
            {
                if (JsonSerializer.Deserialize<MovieMetadata>(cached) is { } hit) return hit;
            }
            catch (JsonException)
            {
            }
        }
        key = key.Trim();
        if (key.Length == 0) throw new MetadataException(MetadataErrorKind.MissingKey);
        var items = new List<(string, string)> { ("apikey", key), ("plot", "full") };
        if (identity.ImdbId is { } imdb && ImdbPattern().IsMatch(imdb)) items.Add(("i", imdb));
        else
        {
            items.Add(("t", identity.Title));
            if (identity.Year is { } year) items.Add(("y", year));
        }
        if (identity.Season is { } season) items.Add(("Season", season));
        if (identity.Episode is { } episode) items.Add(("Episode", episode));
        var url = new Uri($"https://{Host}/?" + string.Join('&', items.Select(i => i.Item1 + "=" + Uri.EscapeDataString(i.Item2))));

        byte[] data;
        try
        {
            var (response, _) = await SafeHttp.SendAsync(_client, url, target => new HttpRequestMessage(HttpMethod.Get, target),
                target => target.Scheme == Uri.UriSchemeHttps && target.Host == Host, cancellationToken).ConfigureAwait(false);
            using (response)
            {
                if (!SafeHttp.IsSuccess(response.StatusCode)) throw new MetadataException(MetadataErrorKind.BadResponse);
                data = await SafeHttp.ReadBoundedAsync(response, ResponseLimit, () => new MetadataException(MetadataErrorKind.BadResponse), cancellationToken).ConfigureAwait(false);
            }
        }
        catch (HttpRequestException)
        {
            throw new MetadataException(MetadataErrorKind.Network);
        }
        catch (TaskCanceledException) when (!cancellationToken.IsCancellationRequested)
        {
            throw new MetadataException(MetadataErrorKind.Network);
        }
        cancellationToken.ThrowIfCancellationRequested();
        MovieMetadata metadata;
        try
        {
            metadata = JsonSerializer.Deserialize<MovieMetadata>(data) ?? throw new MetadataException(MetadataErrorKind.BadResponse);
        }
        catch (JsonException)
        {
            throw new MetadataException(MetadataErrorKind.BadResponse);
        }
        if (metadata.Response != "True") throw new MetadataException(MetadataErrorKind.NotFound, metadata.Error);
        index?.SaveMetadata(identity.CacheKey, Encoding.UTF8.GetString(data));
        return metadata;
    }
}
