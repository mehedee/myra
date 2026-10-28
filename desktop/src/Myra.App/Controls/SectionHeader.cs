using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;

namespace Myra.App.Controls;

/// A section title with an optional count and an optional trailing accent action such as "See All"
/// (macOS SectionHeader).
public sealed class SectionHeader : Grid
{
    public SectionHeader(string title, int? count = null, string? actionTitle = null, Action? action = null)
    {
        ColumnDefinitions = new ColumnDefinitions("Auto,Auto,*,Auto");
        ColumnSpacing = 8;
        Margin = new Avalonia.Thickness(0, 26, 0, 4);
        Children.Add(new TextBlock { Text = title, Classes = { "sectionTitle" }, VerticalAlignment = VerticalAlignment.Center });
        if (count is { } n)
        {
            var text = new TextBlock { Text = n.ToString("N0"), VerticalAlignment = VerticalAlignment.Center };
            text.Bind(TextBlock.ForegroundProperty, text.GetResourceObservable("MyraText3Brush"));
            SetColumn(text, 1);
            Children.Add(text);
        }
        if (actionTitle is not null && action is not null)
        {
            var button = new Button { Content = actionTitle, Classes = { "link" }, VerticalAlignment = VerticalAlignment.Center };
            button.Click += (_, _) => action();
            SetColumn(button, 3);
            Children.Add(button);
        }
    }
}
