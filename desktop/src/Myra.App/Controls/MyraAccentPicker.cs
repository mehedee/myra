using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Shapes;
using Avalonia.Layout;
using Avalonia.Media;
using Myra.App.Styles;

namespace Myra.App.Controls;

/// A row of circular accent swatches in macOS order (macOS MyraAccentPicker).
public sealed class MyraAccentPicker : StackPanel
{
    private readonly Dictionary<MyraAccent, (Button Button, Ellipse Fill, Ellipse Ring, PathIcon Check)> _swatches = [];
    private MyraAccent _selection;

    public MyraAccentPicker(MyraAccent selection, Action<MyraAccent> changed)
    {
        Orientation = Orientation.Horizontal;
        Spacing = 6;
        _selection = selection;
        foreach (var accent in Enum.GetValues<MyraAccent>())
        {
            var fill = new Ellipse { Width = 18, Height = 18 };
            var ring = new Ellipse { Width = 24, Height = 24, StrokeThickness = 2, Fill = Brushes.Transparent };
            var check = ShellIcon.Create("IconCheck", 11);
            check.Foreground = Brushes.White;
            var swatch = new Button
            {
                Name = "Accent" + accent,
                Classes = { "plain" },
                Padding = new Thickness(2),
                Cursor = new Avalonia.Input.Cursor(Avalonia.Input.StandardCursorType.Hand),
                Content = new Panel { Children = { ring, fill, check } },
                Tag = accent,
            };
            Avalonia.Automation.AutomationProperties.SetName(swatch, MyraAccentPalette.Title(accent) + " accent");
            ToolTip.SetTip(swatch, MyraAccentPalette.Title(accent));
            swatch.Click += (_, _) =>
            {
                Selection = accent;
                changed(accent);
            };
            _swatches[accent] = (swatch, fill, ring, check);
            Children.Add(swatch);
        }
        Refresh();
    }

    public MyraAccent Selection
    {
        get => _selection;
        set
        {
            _selection = value;
            Refresh();
        }
    }

    private void Refresh()
    {
        foreach (var (accent, parts) in _swatches)
        {
            var selected = accent == _selection;
            parts.Fill.Fill = new SolidColorBrush(MyraAccentPalette.Swatch(accent));
            parts.Check.IsVisible = selected;
            parts.Ring.Stroke = selected ? new SolidColorBrush(MyraAccentPalette.Swatch(accent)) { Opacity = 0.45 } : Brushes.Transparent;
        }
    }
}
