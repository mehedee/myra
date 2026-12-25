using System.Text.Json.Serialization;

namespace Myra.Core;

public sealed partial class DiscoveryService
{
    private sealed class TrailerReply
    {
        [JsonPropertyName("results")] public List<VideoReply?>? Results { get; set; }
    }

    /// The trailer of a title that is already matched: one small request. Returns the video key, or null.
    public async Task<string?> TrailerKeyAsync(int providerId, EntertainmentKind kind, string token, CancellationToken cancellationToken = default)
    {
        if (string.IsNullOrWhiteSpace(token)) throw new DiscoveryException(DiscoveryErrorKind.MissingToken);
        var category = kind == EntertainmentKind.Movie ? "movie" : "tv";
        var reply = await RequestAsync<TrailerReply>($"{category}/{providerId}/videos", [], token.Trim(), cancellationToken).ConfigureAwait(false);
        return TrailerCandidate.BestKey(Present(reply.Results).Select(v => new TrailerCandidate(v.Key, v.Site, v.Type, v.Official)));
    }
}
