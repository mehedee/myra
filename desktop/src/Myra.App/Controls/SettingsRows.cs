using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;

namespace Myra.App.Controls;

/// A section title with an optional note, drawn as a grouped rounded panel (macOS SettingsGroup).
/// Rows are separated by 1 px lines. The note appears under the panel.
public sealed class SettingsGroup : StackPanel
{
    private readonly StackPanel _rows = new();
    private readonly List<Control> _items = [];

    public SettingsGroup(string title, string? note = null, params Control[] rows)
    {
        Spacing = 6;
        Margin = new Thickness(0, 0, 0, 18);
        Title = title;
        Children.Add(new TextBlock { Text = title, Classes = { "groupTitle" } });
        Children.Add(new Border { Classes = { "group" }, Child = _rows });
        if (!string.IsNullOrEmpty(note)) Children.Add(new TextBlock { Text = note, Classes = { "groupNote" } });
        foreach (var row in rows) Add(row);
    }

    public string Title { get; }

    /// The rows in the panel, in order.
    public IReadOnlyList<Control> Rows => _items;

    public SettingsGroup Add(Control row)
    {
        if (_rows.Children.Count > 0) _rows.Children.Add(new Border { Classes = { "line" } });
        _rows.Children.Add(row);
        _items.Add(row);
        return this;
    }
}

/// One row: a label with an optional secondary line on the left and a control on the right (macOS SettingsRow).
public class SettingsRow : Grid
{
    private readonly TextBlock _detail = new() { Classes = { "rowDetail" } };

    public SettingsRow(string title, string? detail = null, Control? control = null)
    {
        ColumnDefinitions = new ColumnDefinitions("*,Auto");
        ColumnSpacing = 16;
        Margin = new Thickness(12, 9);
        Title = title;
        var text = new StackPanel { Spacing = 2, VerticalAlignment = VerticalAlignment.Center };
        text.Children.Add(new TextBlock { Text = title, Classes = { "rowTitle" } });
        text.Children.Add(_detail);
        Children.Add(text);
        Detail = detail;
        if (control is not null) Control = control;
    }

    public string Title { get; }

    public string? Detail
    {
        get => _detail.IsVisible ? _detail.Text : null;
        set
        {
            _detail.Text = value;
            _detail.IsVisible = !string.IsNullOrEmpty(value);
        }
    }

    public Control? Control
    {
        get => field;
        set
        {
            if (field is not null) Children.Remove(field);
            field = value;
            if (value is null) return;
            value.VerticalAlignment = VerticalAlignment.Center;
            SetColumn(value, 1);
            Children.Add(value);
        }
    }
}

/// A row whose control is a standard switch (macOS SettingsToggleRow).
public sealed class SettingsToggleRow : SettingsRow
{
    public ToggleSwitch Switch { get; }

    public SettingsToggleRow(string title, bool isOn, Action<bool> changed, string? detail = null) : base(title, detail)
    {
        Switch = new ToggleSwitch { IsChecked = isOn, OnContent = null, OffContent = null, MinWidth = 0 };
        Avalonia.Automation.AutomationProperties.SetName(Switch, title);
        Switch.IsCheckedChanged += (_, _) => changed(Switch.IsChecked == true);
        Control = Switch;
    }
}

/// One choice in a <see cref="SettingsSelect{T}"/>.
public sealed record SettingsOption<T>(T Value, string Title)
{
    public override string ToString() => Title;
}

/// The select pill: the current value in a standard picker (macOS SettingsSelect).
/// A stored value outside the presets stays listed, so opening a select never changes a setting.
public static class SettingsSelect
{
    public static ComboBox Create<T>(string title, IReadOnlyList<SettingsOption<T>> options, T current, Action<T> changed)
        where T : notnull
    {
        var list = options.ToList();
        if (!list.Any(o => EqualityComparer<T>.Default.Equals(o.Value, current))) list.Add(new SettingsOption<T>(current, current.ToString() ?? ""));
        var box = new ComboBox { Classes = { "select" }, ItemsSource = list };
        box.SelectedItem = list.First(o => EqualityComparer<T>.Default.Equals(o.Value, current));
        Avalonia.Automation.AutomationProperties.SetName(box, title);
        box.SelectionChanged += (_, _) =>
        {
            if (box.SelectedItem is SettingsOption<T> option) changed(option.Value);
        };
        return box;
    }

    public static IReadOnlyList<SettingsOption<int>> Numbers(IEnumerable<int> presets) =>
        presets.Select(n => new SettingsOption<int>(n, n.ToString())).ToList();
}

/// A validation or status line shown under the rows of a group (macOS SettingsInlineMessage).
public static class SettingsInlineMessage
{
    public static TextBlock Create(string text, bool warning = false)
    {
        var block = new TextBlock { Text = text, Classes = { "rowDetail" }, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(12, 9), TextTrimming = TextTrimming.None };
        if (warning) block.Bind(TextBlock.ForegroundProperty, block.GetResourceObservable("MyraWarnBrush"));
        return block;
    }
}
