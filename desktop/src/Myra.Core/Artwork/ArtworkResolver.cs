namespace Myra.Core;

/// Where a remote or local artwork candidate came from.
public enum ArtworkOrigin
{
    Source,
    TmdbPoster,
    TmdbBackdrop,
    OmdbPoster,
}

/// One step in the poster fallback chain. Origin and Url are null for the last step, the generated title card.
public sealed record ArtworkCandidate(ArtworkOrigin? Origin, Uri? Url)
{
    /// The generated card for a title with no usable artwork. Always the last candidate.
    public static ArtworkCandidate TitleCard { get; } = new(null, null);

    public bool IsTitleCard => Url is null;

    public static ArtworkCandidate Image(ArtworkOrigin origin, Uri url) => new(origin, url);
}

/// Hosts that artwork may be fetched from. Image URLs only; no user data is ever placed in them.
public static class ArtworkHostPolicy
{
    public const string TmdbImageHost = "image.tmdb.org";
    /// Host that OMDb returns poster links on.
    public const string OmdbPosterHost = "m.media-amazon.com";

    public static bool Allows(Uri url, ArtworkOrigin origin) => origin switch
    {
        ArtworkOrigin.Source => url.IsFile || IsHttps(url, null),
        ArtworkOrigin.TmdbPoster or ArtworkOrigin.TmdbBackdrop => IsHttps(url, TmdbImageHost),
        _ => IsHttps(url, OmdbPosterHost),
    };

    /// Remote hosts the disk cache and loader may contact.
    public static bool AllowsRemote(Uri url) => IsHttps(url, TmdbImageHost) || IsHttps(url, OmdbPosterHost);

    private static bool IsHttps(Uri url, string? host) =>
        url.IsAbsoluteUri && url.Scheme.Equals("https", StringComparison.OrdinalIgnoreCase)
        && (host is null || url.Host.Equals(host, StringComparison.OrdinalIgnoreCase));
}

/// Orders the artwork a title can show. It only arranges known URLs and never touches the network.
public static class ArtworkResolver
{
    /// The fallback chain: source artwork, TMDB poster, TMDB backdrop, OMDb poster, then the title card.
    /// Missing or disallowed URLs are skipped and duplicates are removed.
    public static List<ArtworkCandidate> Candidates(EntertainmentTitle title, MovieMetadata? movie = null)
    {
        var ordered = new List<ArtworkCandidate>();
        var seen = new HashSet<Uri>();
        void Append(ArtworkOrigin origin, Uri? url)
        {
            if (url is null || !ArtworkHostPolicy.Allows(url, origin) || !seen.Add(url)) return;
            ordered.Add(ArtworkCandidate.Image(origin, url));
        }
        Append(ArtworkOrigin.Source, title.Versions.Select(v => v.Media.ArtworkUrl).FirstOrDefault(url => url is not null));
        Append(ArtworkOrigin.TmdbPoster, title.Metadata?.PosterUrl);
        Append(ArtworkOrigin.TmdbBackdrop, title.Metadata?.BackdropUrl);
        var omdbPoster = MovieMetadata.Available(movie?.Poster);
        Append(ArtworkOrigin.OmdbPoster, omdbPoster is not null && Uri.TryCreate(omdbPoster, UriKind.Absolute, out var parsed) ? parsed : null);
        ordered.Add(ArtworkCandidate.TitleCard);
        return ordered;
    }

    /// The wide Tonight banner: TMDB backdrop first, then the poster, then the title card.
    public static List<ArtworkCandidate> BackdropCandidates(EntertainmentTitle title)
    {
        var candidates = new List<ArtworkCandidate>();
        if (title.Metadata?.BackdropUrl is { } backdrop) candidates.Add(ArtworkCandidate.Image(ArtworkOrigin.TmdbBackdrop, backdrop));
        if (title.PosterUrl is { } poster) candidates.Add(ArtworkCandidate.Image(ArtworkOrigin.TmdbPoster, poster));
        if (candidates.Count == 0) candidates.Add(ArtworkCandidate.TitleCard);
        return candidates;
    }

    /// Poster cards and Up Next stills: the poster, else the title card.
    public static List<ArtworkCandidate> PosterCandidates(EntertainmentTitle title) =>
        title.PosterUrl is { } poster
            ? [ArtworkCandidate.Image(ArtworkOrigin.TmdbPoster, poster)]
            : [ArtworkCandidate.TitleCard];
}
