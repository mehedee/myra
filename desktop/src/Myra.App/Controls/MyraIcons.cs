using Avalonia;
using Avalonia.Controls;
using Avalonia.Media;

namespace Myra.App.Controls;

/// Icon helpers over the StreamGeometry resources in App.axaml (the Windows stand-in for SF Symbols).
public static class ShellIcon
{
    /// The geometry for a resource key such as "IconHome", or null when the key is unknown.
    public static Geometry? Geometry(string? key) =>
        key is not null && Application.Current?.TryGetResource(key, null, out var value) == true ? value as Geometry : null;

    public static PathIcon Create(string key, double size = 14) =>
        new() { Data = Geometry(key), Width = size, Height = size };
}
