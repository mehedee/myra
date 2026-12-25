using System.Text.Json;

namespace Myra.Core;

public sealed partial class EntertainmentStore
{
    /// Finds one title's trailer when the user asks for it (macOS findTrailer). A stored link needs no request,
    /// a matched title one small request, an unmatched title a lookup first. The answer is stored with the
    /// title's metadata. Watch history is not read or written. Returns null when TMDB lists no trailer.
    public async Task<string?> FindTrailerAsync(string titleId, CancellationToken cancellationToken = default)
    {
        var title = Catalogue.FirstOrDefault(t => t.Id == titleId);
        if (title is null) return null;
        if (title.Metadata?.TrailerUrl is { } stored) return stored;
        return await Task.Run(async () =>
        {
            var token = _secrets.Read(SecretNames.TmdbReadToken).Trim();
            if (token.Length == 0) throw new DiscoveryException(DiscoveryErrorKind.MissingToken);
            var index = _index();
            var correction = EntertainmentCatalogue.CorrectionFor(title, Personal);
            EntertainmentMetadata metadata;
            if (title.Metadata is { ProviderId: > 0 } known)
            {
                var key = await _discovery.TrailerKeyAsync(known.ProviderId, title.Kind, token, cancellationToken).ConfigureAwait(false);
                if (key is null) return null;
                metadata = known with { TrailerKey = key };
                var json = JsonSerializer.Serialize(metadata, SwiftJson.Options);
                index.SaveMetadata(title.MetadataCacheKey(correction?.ProviderId), json);
                index.SaveMetadata($"tmdb-base|{title.Id}|{correction?.ProviderId ?? 0}", json);
            }
            else
            {
                metadata = EntertainmentCatalogue.WithOmdbRatings(index, title,
                    await _discovery.LookupAsync(title, correction, token, index, cancellationToken).ConfigureAwait(false));
            }
            lock (_lock) _catalogue = _catalogue.Select(t => t.Id == titleId ? t with { Metadata = metadata } : t).ToList();
            RaiseChanged();
            return metadata.TrailerUrl;
        }, cancellationToken).ConfigureAwait(false);
    }
}
