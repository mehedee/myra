using System.Globalization;
using System.Text;

namespace Myra.Core;

/// A generated poster for a title that has no artwork: a diagonal gradient behind the title text.
/// StartColor is the top-left colour and EndColor the bottom-right, as "#RRGGBB". The same title always
/// gets the same colours.
public sealed record TitleCardStyle(string Title, double Hue, string StartColor, string EndColor);

public static class TitleCardPalette
{
    /// FNV-1a over the trimmed, lower-cased title (UTF-8). A per-process hash is not used, so colours are stable.
    public static ulong Hash(string title)
    {
        var normalized = title.Trim().ToLowerInvariant();
        var value = 0xcbf29ce484222325UL;
        foreach (var byte_ in Encoding.UTF8.GetBytes(normalized))
        {
            value ^= byte_;
            value = unchecked(value * 0x00000100000001b3UL);
        }
        return value;
    }

    /// Hue in 0..&lt;1, derived from the title.
    public static double Hue(string title) => (double)(Hash(title) % 3600) / 3600;

    public static TitleCardStyle Style(string title)
    {
        var hue = Hue(title);
        return new TitleCardStyle(title, hue, Hex(hue, 0.55, 0.42), Hex((hue + 0.08) % 1, 0.7, 0.22));
    }

    internal static string Hex(double hue, double saturation, double brightness)
    {
        double Channel(double offset)
        {
            var k = (offset + hue * 6) % 6;
            return brightness * (1 - saturation * Math.Max(0, Math.Min(Math.Min(k, 4 - k), 1)));
        }
        string Byte(double value) => ((int)Math.Round(value * 255)).ToString("X2", CultureInfo.InvariantCulture);
        return "#" + Byte(Channel(5)) + Byte(Channel(3)) + Byte(Channel(1));
    }
}
