namespace Myra.Core;

public enum MyraIconFamily { Aperture, Spotlight, RibbonM }
public enum MyraIconVariant { Automatic, Default, Dark, Clear, Tinted }

/// Names the 4.0 icon renditions. Retired and damaged family values migrate to Aperture.
public static class MyraIcons
{
    public const string DefaultFamily = "Aperture";
    public const string DefaultVariant = "Automatic";

    public static MyraIconFamily ParseFamily(string? value)
    {
        if (value is not null && (value.Equals("ribbon-m", StringComparison.OrdinalIgnoreCase)
            || value.Equals("Ribbon M", StringComparison.OrdinalIgnoreCase))) return MyraIconFamily.RibbonM;
        return Enum.TryParse<MyraIconFamily>(value, ignoreCase: true, out var family) && Enum.IsDefined(family)
            ? family : MyraIconFamily.Aperture;
    }

    public static MyraIconVariant ParseVariant(string? value)
    {
        if (string.Equals(value, "glass", StringComparison.OrdinalIgnoreCase)) return MyraIconVariant.Clear;
        if (string.Equals(value, "light", StringComparison.OrdinalIgnoreCase)) return MyraIconVariant.Default;
        return Enum.TryParse<MyraIconVariant>(value, ignoreCase: true, out var variant) && Enum.IsDefined(variant)
            ? variant : MyraIconVariant.Automatic;
    }

    public static string Title(MyraIconFamily family) => family == MyraIconFamily.RibbonM ? "Ribbon M" : family.ToString();

    /// Automatic chooses Default in Light theme and Dark in Dark theme.
    public static string AssetName(MyraIconFamily family, MyraIconVariant variant, bool systemIsDark)
    {
        var resolved = variant == MyraIconVariant.Automatic ? (systemIsDark ? MyraIconVariant.Dark : MyraIconVariant.Default) : variant;
        var stem = family == MyraIconFamily.RibbonM ? "ribbon-m" : family.ToString().ToLowerInvariant();
        return $"{stem}-{resolved.ToString().ToLowerInvariant()}";
    }
}
