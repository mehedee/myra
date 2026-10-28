namespace Myra.Core;

public enum ArtworkLoadError
{
    DisallowedUrl,
    BadResponse,
    NotImage,
    TooLarge,
}

public sealed class ArtworkLoadException(ArtworkLoadError error) : Exception("Artwork could not be loaded: " + error)
{
    public ArtworkLoadError Error { get; } = error;
}

/// The artwork bytes for the first candidate that loads, and which candidate that was.
public sealed record LoadedArtwork(ArtworkCandidate Candidate, byte[] Data);

/// Loads artwork bytes for the UI. Local files are read directly. Remote images are fetched only from
/// allowed hosts (ArtworkHostPolicy), over HTTPS, without cookies or credentials, and cached on disk.
/// Redirects to other hosts are refused. Decoding the bytes is the UI's job.
public sealed class ArtworkLoader
{
    /// Largest image accepted from the network.
    public const int MaxImageBytes = 8 * 1024 * 1024;

    private readonly ArtworkDiskCache _cache;
    private readonly HttpClient _client;

    public ArtworkLoader(ArtworkDiskCache cache, HttpClient? client = null)
    {
        _cache = cache;
        _client = client ?? SafeHttp.CreateClient(TimeSpan.FromSeconds(15));
    }

    private static readonly Lazy<ArtworkLoader> SharedLoader = new(() => new ArtworkLoader(ArtworkDiskCache.CreateDefault()));

    /// The application-wide loader, with the cache in the default folder.
    public static ArtworkLoader Shared => SharedLoader.Value;

    public async Task<byte[]> DataAsync(Uri url, CancellationToken cancellationToken = default)
    {
        if (url.IsFile) return await File.ReadAllBytesAsync(url.LocalPath, cancellationToken).ConfigureAwait(false);
        if (!ArtworkHostPolicy.AllowsRemote(url)) throw new ArtworkLoadException(ArtworkLoadError.DisallowedUrl);
        if (_cache.Get(url) is { } cached) return cached;

        var (response, _) = await SafeHttp.SendAsync(_client, url, hop =>
        {
            var request = new HttpRequestMessage(HttpMethod.Get, hop);
            request.Headers.Accept.ParseAdd("image/*");
            return request;
        }, ArtworkHostPolicy.AllowsRemote, cancellationToken).ConfigureAwait(false);
        using (response)
        {
            if (response.StatusCode != System.Net.HttpStatusCode.OK) throw new ArtworkLoadException(ArtworkLoadError.BadResponse);
            if (response.Content.Headers.ContentType?.MediaType?.StartsWith("image/", StringComparison.OrdinalIgnoreCase) != true)
                throw new ArtworkLoadException(ArtworkLoadError.NotImage);
            var data = await SafeHttp.ReadBoundedAsync(response, MaxImageBytes, () => new ArtworkLoadException(ArtworkLoadError.TooLarge), cancellationToken)
                .ConfigureAwait(false);
            try
            {
                _cache.Store(url, data);
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException)
            {
                // The cache is an optimisation: a full or read-only disk must not hide the image.
            }
            return data;
        }
    }

    /// Tries the candidates in order and returns the first whose bytes load and pass accepts (for example
    /// "the UI can decode it"). Returns null when only the title card is left or nothing loads.
    public async Task<LoadedArtwork?> FirstAvailableAsync(
        IEnumerable<ArtworkCandidate> candidates, Func<byte[], bool>? accepts = null, CancellationToken cancellationToken = default)
    {
        foreach (var candidate in candidates)
        {
            if (candidate.Url is not { } url) return null;
            cancellationToken.ThrowIfCancellationRequested();
            try
            {
                var data = await DataAsync(url, cancellationToken).ConfigureAwait(false);
                if (accepts?.Invoke(data) ?? true) return new LoadedArtwork(candidate, data);
            }
            catch (Exception error) when (error is ArtworkLoadException or HttpRequestException or IOException or UnauthorizedAccessException)
            {
            }
            catch (TaskCanceledException) when (!cancellationToken.IsCancellationRequested)
            {
                // A request timeout moves on to the next candidate.
            }
        }
        return null;
    }
}
