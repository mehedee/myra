using Avalonia;
using Avalonia.Media;

namespace Myra.App.Pages;

/// Stable gradient tiles for streaming and download stills, the colours of the macOS preview's sample rows.
public static class LibraryPalette
{
    private static readonly (uint From, uint To)[] Gradients =
    [
        (0x4B6CB7, 0x182848),
        (0xF7971E, 0xA8325E),
        (0x11998E, 0x38EF7D),
        (0x8E2DE2, 0x4A00E0),
    ];

    /// The same key always gets the same colours, across launches.
    public static IBrush Gradient(string key)
    {
        var sum = key.Aggregate(0, (total, c) => unchecked(total + c));
        var (from, to) = Gradients[Math.Abs(sum) % Gradients.Length];
        return new LinearGradientBrush
        {
            StartPoint = new RelativePoint(0, 0, RelativeUnit.Relative),
            EndPoint = new RelativePoint(1, 1, RelativeUnit.Relative),
            GradientStops =
            [
                new GradientStop(Color.FromUInt32(0xFF000000 | from), 0),
                new GradientStop(Color.FromUInt32(0xFF000000 | to), 1),
            ],
        };
    }
}
