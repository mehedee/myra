using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;

namespace Myra.App.Controls;

/// A trailing action of a <see cref="RowCardItem"/>: a 28 px icon button, or a bordered text button.
public sealed record RowCardAction(string Title, string? Icon, Action Invoke, bool IsTextButton = false);

/// One row of a <see cref="RowCard"/>: a 44 px thumbnail tile, a name, a meta line with tags, status and
/// details, an optional progress bar, and trailing actions (macOS RowCardItem).
public sealed record RowCardItem(
    string Id,
    string Title,
    string ThumbnailIcon = "IconMovie",
    IReadOnlyList<string>? Tags = null,
    IReadOnlyList<string>? Meta = null,
    StatusPill? Status = null,
    double? Progress = null,
    IReadOnlyList<RowCardAction>? Actions = null);

/// A panel of rows separated by 1 px lines (macOS RowCard). Downloads and Transfers use it.
public sealed class RowCard : Border
{
    protected override Type StyleKeyOverride => typeof(Border);

    public RowCard(IEnumerable<RowCardItem> rows, bool showsThumbnails = true)
    {
        Classes.Add("panel");
        var stack = new StackPanel();
        var first = true;
        foreach (var row in rows)
        {
            if (!first) stack.Children.Add(new Border { Classes = { "line" } });
            first = false;
            stack.Children.Add(BuildRow(row, showsThumbnails));
        }
        Child = stack;
    }

    private static Control BuildRow(RowCardItem row, bool showsThumbnail)
    {
        var grid = new Grid { ColumnDefinitions = new ColumnDefinitions("Auto,*,Auto"), ColumnSpacing = 14, Margin = new Thickness(14, 12) };
        if (showsThumbnail)
        {
            var tile = new Border { Width = 44, Height = 44, CornerRadius = new CornerRadius(9), Child = ShellIcon.Create(row.ThumbnailIcon, 18) };
            tile.Bind(Border.BackgroundProperty, tile.GetResourceObservable("MyraFill2Brush"));
            grid.Children.Add(tile);
        }
        var body = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Spacing = 4 };
        body.Children.Add(new TextBlock { Text = row.Title, FontWeight = FontWeight.SemiBold, TextTrimming = TextTrimming.CharacterEllipsis });
        var meta = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10 };
        foreach (var tag in row.Tags ?? [])
            meta.Children.Add(new Border
            {
                Classes = { "tag" },
                Padding = new Thickness(6, 1),
                CornerRadius = new CornerRadius(4),
                Child = new TextBlock { Text = tag.ToUpperInvariant(), FontSize = 10, FontWeight = FontWeight.Bold, Classes = { "rowDetail" } },
            });
        if (row.Status is not null) meta.Children.Add(row.Status);
        foreach (var part in row.Meta ?? []) meta.Children.Add(new TextBlock { Text = part, Classes = { "rowDetail" }, FontSize = 12 });
        body.Children.Add(meta);
        if (row.Progress is { } fraction)
            body.Children.Add(new ProgressBar { Classes = { "slim" }, Minimum = 0, Maximum = 1, Value = Math.Clamp(fraction, 0, 1), ShowProgressText = false });
        Grid.SetColumn(body, 1);
        grid.Children.Add(body);
        var actions = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4, VerticalAlignment = VerticalAlignment.Center };
        foreach (var action in row.Actions ?? [])
        {
            var button = new Button();
            if (action.IsTextButton) button.Content = action.Title;
            else
            {
                button.Classes.Add("iconbtn");
                button.Content = ShellIcon.Create(action.Icon ?? "IconMore");
            }
            Avalonia.Automation.AutomationProperties.SetName(button, action.Title);
            ToolTip.SetTip(button, action.Title);
            button.Click += (_, _) => action.Invoke();
            actions.Children.Add(button);
        }
        Grid.SetColumn(actions, 2);
        grid.Children.Add(actions);
        return grid;
    }
}
