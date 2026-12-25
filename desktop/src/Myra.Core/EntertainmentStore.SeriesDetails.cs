using System.Text.Json;

namespace Myra.Core;

public sealed partial class EntertainmentStore
{
    private readonly HashSet<string> _seriesDetailsTried = [];

    /// Fetches season lengths and episode names once for a series matched by an older version, when its page
    /// opens (macOS refreshSeriesDetailsIfNeeded). Only with automatic TMDB matching and a token. A failure
    /// keeps the old details and is not retried until Myra restarts.
    public async Task RefreshSeriesDetailsIfNeededAsync(string titleId, CancellationToken cancellationToken = default)
    {
        if (!_automaticEnrichment) return;
        var title = Catalogue.FirstOrDefault(t => t.Id == titleId);
        if (title is not { Kind: EntertainmentKind.Series, Metadata: { ProviderId: > 0, SeasonCounts: null } }) return;
        lock (_lock)
            if (!_seriesDetailsTried.Add(titleId)) return;
        EntertainmentMetadata? updated;
        try
        {
            updated = await Task.Run(async () =>
            {
                var token = _secrets.Read(SecretNames.TmdbReadToken).Trim();
                if (token.Length == 0) return null;
                var index = _index();
                var correction = EntertainmentCatalogue.CorrectionFor(title, Personal);
                var metadata = EntertainmentCatalogue.WithOmdbRatings(index, title,
                    await _discovery.LookupAsync(title, correction, token, index, cancellationToken, refresh: true).ConfigureAwait(false));
                cancellationToken.ThrowIfCancellationRequested();
                index.SaveMetadata($"tmdb-base|{title.Id}|{correction?.ProviderId ?? 0}", JsonSerializer.Serialize(metadata, SwiftJson.Options));
                return metadata;
            }, cancellationToken).ConfigureAwait(false);
            cancellationToken.ThrowIfCancellationRequested();
        }
        catch (Exception) when (cancellationToken.IsCancellationRequested)
        {
            // Closing the page is not a failure: the next visit asks again.
            lock (_lock) _seriesDetailsTried.Remove(titleId);
            throw new OperationCanceledException(cancellationToken);
        }
        if (updated is null) return;
        lock (_lock) _catalogue = _catalogue.Select(t => t.Id == titleId ? t with { Metadata = updated } : t).ToList();
        RaiseChanged();
    }
}
