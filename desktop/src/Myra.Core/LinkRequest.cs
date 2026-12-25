using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using Myra.Core.Torrents;

namespace Myra.Core;

public enum LinkKind
{
    /// Nothing to open: only bring Myra to the front.
    Activate,
    /// A video file or an http(s) address.
    Play,
    /// A magnet link or a local .torrent file.
    Torrent,
    /// myra://play?id=…; the target is the title token.
    Title,
    Ignored,
}

/// What a launch argument asks Myra to do. Every argument is untrusted: it can only open or play something.
public sealed record LinkRequest(LinkKind Kind, string Target = "")
{
    public const int MaximumLength = 32 * 1024;

    /// The only accepted myra link (macOS WidgetTitleLink): no user, port, path, fragment or extra parameter.
    private static readonly Regex TitleLink = new(@"\A(?i:myra://play)\?id=([0-9a-f]{64})\z", RegexOptions.CultureInvariant);

    public static LinkRequest Parse(string? argument)
    {
        var value = argument?.Trim().Trim('"') ?? "";
        // Options such as "-psn_…" are not links.
        if (value.Length == 0 || value.StartsWith('-')) return new(LinkKind.Activate);
        if (value.Length > MaximumLength || value.Any(char.IsControl)) return new(LinkKind.Ignored);
        if (value.StartsWith("myra:", StringComparison.OrdinalIgnoreCase))
            return TitleLink.Match(value) is { Success: true } match ? new(LinkKind.Title, match.Groups[1].Value) : new(LinkKind.Ignored);
        var torrent = TorrentLinkRouter.Route(value);
        if (torrent.Kind != TorrentLinkKind.Ignored) return new(LinkKind.Torrent, value);
        if (Path.IsPathFullyQualified(value)) return new(LinkKind.Play, value);
        if (!Uri.TryCreate(value, UriKind.Absolute, out var url)) return new(LinkKind.Ignored);
        if (url.IsFile) return new(LinkKind.Play, url.LocalPath);
        return url.Scheme is "http" or "https" ? new(LinkKind.Play, value) : new(LinkKind.Ignored);
    }

    /// A relative file name only means something in the sender's folder, so it becomes a full path there.
    public static string Absolute(string? argument)
    {
        var value = argument?.Trim().Trim('"') ?? "";
        try
        {
            return value.Length > 0 && !value.StartsWith('-') && !value.Contains("://", StringComparison.Ordinal) && File.Exists(value)
                ? Path.GetFullPath(value)
                : value;
        }
        catch (Exception error) when (error is ArgumentException or IOException or NotSupportedException)
        {
            return value;
        }
    }

    public static string TitleToken(string titleId) => Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(titleId)));
}
