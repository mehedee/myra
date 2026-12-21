using System.Text.RegularExpressions;

namespace Myra.Core;

public sealed record MetadataKeyword(int Id, string Name);

public sealed record MetadataPerson(int Id, string Name);

public sealed record MetadataCastMember(int Id, string Name, string? Character = null);

/// Trailer launch contract: the key is re-validated before every use.
public static partial class TrailerLink
{
    [GeneratedRegex(@"^[A-Za-z0-9_-]{6,20}\z")]
    private static partial Regex KeyPattern();

    public static bool IsValidKey(string? key) => key is not null && KeyPattern().IsMatch(key);

    /// The YouTube web address, or null when the key is absent or not safe.
    public static string? WebUrl(string? key) => IsValidKey(key) ? "https://www.youtube.com/watch?v=" + key : null;
}
