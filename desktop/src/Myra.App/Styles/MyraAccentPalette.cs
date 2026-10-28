using Avalonia;
using Avalonia.Media;
using Avalonia.Styling;
using Avalonia.Themes.Fluent;

namespace Myra.App.Styles;

/// Accent colour choices in macOS order (DesignSystem/AccentPalette.swift). The name is stored in
/// AppSettings.AccentColor. Multicolor is Myra's indigo; the others follow the macOS system accents.
public enum MyraAccent
{
    Multicolor,
    Blue,
    Purple,
    Pink,
    Red,
    Orange,
    Yellow,
    Green,
    Graphite,
}

public static class MyraAccentPalette
{
    public static MyraAccent Default => MyraAccent.Multicolor;

    /// Unknown or empty stored values fall back to the default.
    public static MyraAccent Parse(string? stored) =>
        Enum.TryParse<MyraAccent>(stored, ignoreCase: true, out var accent) && Enum.IsDefined(accent) ? accent : Default;

    public static string Title(MyraAccent accent) => accent.ToString();

    /// Light and dark RGB values in 0xRRGGBB form.
    public static (uint Light, uint Dark) Hex(MyraAccent accent) => accent switch
    {
        MyraAccent.Multicolor => (0x5B4BDB, 0x8B7CFF),
        MyraAccent.Blue => (0x007AFF, 0x0A84FF),
        MyraAccent.Purple => (0xAF52DE, 0xBF5AF2),
        MyraAccent.Pink => (0xFF2D55, 0xFF375F),
        MyraAccent.Red => (0xFF3B30, 0xFF453A),
        MyraAccent.Orange => (0xFF9500, 0xFF9F0A),
        MyraAccent.Yellow => (0xFFCC00, 0xFFD60A),
        MyraAccent.Green => (0x34C759, 0x32D74B),
        _ => (0x8E8E93, 0x98989D),
    };

    public static Color Color(MyraAccent accent, bool dark)
    {
        var (light, darkValue) = Hex(accent);
        var value = dark ? darkValue : light;
        return Avalonia.Media.Color.FromRgb((byte)(value >> 16), (byte)(value >> 8), (byte)value);
    }

    /// Colour for the swatch of the current theme variant.
    public static Color Swatch(MyraAccent accent) => Color(accent, Application.Current?.ActualThemeVariant == ThemeVariant.Dark);

    /// Sets the accent of the Fluent theme for Light and Dark. Controls that use SystemAccentColor follow at once.
    public static void Apply(MyraAccent accent)
    {
        if (Application.Current is not { } application) return;
        var fluent = application.Styles.OfType<FluentTheme>().FirstOrDefault();
        if (fluent is null) return;
        foreach (var (variant, dark) in new[] { (ThemeVariant.Light, false), (ThemeVariant.Dark, true) })
        {
            if (fluent.Palettes.TryGetValue(variant, out var palette)) palette.Accent = Color(accent, dark);
        }
    }

    public static void Apply(string? stored) => Apply(Parse(stored));
}
