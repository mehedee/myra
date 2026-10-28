using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Controls.Shapes;

namespace Myra.App.Controls;

public enum StatusPillStyle
{
    Neutral,
    Ok,
    Warn,
    Err,
    Live,
}

/// A small capsule with a dot and a semibold label (macOS StatusPill). Colours come from Components.axaml.
public sealed class StatusPill : Border
{
    protected override Type StyleKeyOverride => typeof(Border);

    private readonly TextBlock _label = new();

    public StatusPill(string text = "", StatusPillStyle style = StatusPillStyle.Neutral)
    {
        Classes.Add("statuspill");
        HorizontalAlignment = HorizontalAlignment.Left;
        var content = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 5 };
        content.Children.Add(new Ellipse { Width = 6, Height = 6, VerticalAlignment = VerticalAlignment.Center });
        content.Children.Add(_label);
        Child = content;
        Text = text;
        Variant = style;
    }

    public string Text
    {
        get => _label.Text ?? "";
        set => _label.Text = value;
    }

    public StatusPillStyle Variant
    {
        get => field;
        set
        {
            field = value;
            foreach (var name in new[] { "ok", "warn", "err", "live" }) Classes.Set(name, false);
            if (value != StatusPillStyle.Neutral) Classes.Set(value.ToString().ToLowerInvariant(), true);
        }
    }
}
