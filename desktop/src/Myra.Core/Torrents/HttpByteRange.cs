using System.Globalization;

namespace Myra.Core.Torrents;

/// One inclusive byte range of a stream. Partial is false when no Range header was sent (200 response).
public readonly record struct HttpByteRange(long Begin, long End, bool Partial)
{
    public long Length => End - Begin + 1;

    /// Single bounded ("bytes=a-b"), open-ended ("bytes=a-") and suffix ("bytes=-n") ranges are accepted.
    /// Malformed, overflowing, multi-range and unsatisfiable requests return null; the server answers 416.
    public static HttpByteRange? Parse(string? header, long size)
    {
        if (size <= 0) return null;
        if (header is null) return new HttpByteRange(0, size - 1, false);
        var value = header.Trim(' ', '\t');
        if (!value.StartsWith("bytes=", StringComparison.Ordinal) || value.Contains(',')) return null;
        value = value[6..];
        var dash = value.IndexOf('-');
        if (dash < 0 || value.IndexOf('-', dash + 1) >= 0) return null;
        if (dash == 0)
        {
            if (Number(value[1..]) is not { } count || count <= 0) return null;
            return new HttpByteRange(Math.Max(0, size - count), size - 1, true);
        }
        if (Number(value[..dash]) is not { } begin) return null;
        long end;
        if (dash + 1 == value.Length) end = size - 1;
        else if (Number(value[(dash + 1)..]) is { } last) end = Math.Min(size - 1, last);
        else return null;
        if (begin >= size || end < begin) return null;
        return new HttpByteRange(begin, end, true);
    }

    /// Digits only (no sign or spaces). Values above long.MaxValue are malformed.
    private static long? Number(string raw) =>
        raw.Length is > 0 and <= 19 && raw.All(char.IsAsciiDigit) && long.TryParse(raw, NumberStyles.None, CultureInfo.InvariantCulture, out var value)
            ? value
            : null;
}
