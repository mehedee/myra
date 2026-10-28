using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Layout;

namespace Myra.App.Controls;

/// The inline two-or-more-way control (macOS SegmentedControl). The selected segment is accent tinted.
public sealed class SegmentedControl<T> : Border where T : notnull
{
    private readonly Dictionary<T, RadioButton> _segments = [];
    private T _selection;
    private readonly Action<T> _changed;

    protected override Type StyleKeyOverride => typeof(Border);

    public SegmentedControl(IEnumerable<(T Value, string Title)> options, T selection, Action<T> changed)
    {
        Classes.Add("group");
        _selection = selection;
        _changed = changed;
        var group = "Segments" + Guid.NewGuid().ToString("N");
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 2, Margin = new Thickness(2) };
        foreach (var (value, title) in options)
        {
            var segment = new RadioButton { Classes = { "settingsTab" }, GroupName = group, Content = new TextBlock { Text = title, FontSize = 12 }, Padding = new Thickness(12, 4), MinWidth = 0 };
            Avalonia.Automation.AutomationProperties.SetName(segment, title);
            segment.IsCheckedChanged += (_, _) =>
            {
                if (segment.IsChecked != true || EqualityComparer<T>.Default.Equals(_selection, value)) return;
                _selection = value;
                _changed(value);
            };
            _segments[value] = segment;
            row.Children.Add(segment);
        }
        Child = row;
        Selection = selection;
    }

    public T Selection
    {
        get => _selection;
        set
        {
            _selection = value;
            if (_segments.TryGetValue(value, out var segment)) segment.IsChecked = true;
        }
    }
}
