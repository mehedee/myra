using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Layout;

namespace Myra.App.Controls;

/// One chip in a <see cref="ChipBar{T}"/>. <paramref name="ShowsCaret"/> adds the dropdown marker used by filter chips.
public sealed record ChipItem<T>(T Id, string Title, bool ShowsCaret = false);

/// A wrapping row of capsule chips. A selected chip is filled with the accent and shows white text (macOS ChipBar).
public sealed class ChipBar<T> : WrapPanel where T : notnull
{
    private readonly Dictionary<T, ToggleButton> _chips = [];
    private readonly Func<T, bool> _isOn;

    public ChipBar(IEnumerable<ChipItem<T>> items, Func<T, bool> isOn, Action<T> action)
    {
        _isOn = isOn;
        Orientation = Orientation.Horizontal;
        ItemSpacing = 6;
        LineSpacing = 6;
        foreach (var item in items)
        {
            var content = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 5 };
            content.Children.Add(new TextBlock { Text = item.Title });
            if (item.ShowsCaret) content.Children.Add(ShellIcon.Create("IconChevronDown", 9));
            var chip = new ToggleButton { Classes = { "chip" }, Content = content, Tag = item.Id };
            Avalonia.Automation.AutomationProperties.SetName(chip, item.Title);
            chip.Click += (_, _) =>
            {
                action(item.Id);
                Refresh();
            };
            _chips[item.Id] = chip;
            Children.Add(chip);
        }
        Refresh();
    }

    /// Re-reads which chips are on.
    public void Refresh()
    {
        foreach (var (id, chip) in _chips) chip.IsChecked = _isOn(id);
    }
}
