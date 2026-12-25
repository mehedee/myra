using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Shapes;
using Avalonia.Layout;
using Avalonia.Media;
using Myra.App.Controls;
using Myra.App.ViewModels;

namespace Myra.App.Pages;

/// One source in the Sources grid (macOS SourceCard): name, host, status pill, the three statistics, and a context
/// menu with Edit and Delete. The selected source is outlined in the accent colour.
public sealed class SourceCard : Button
{
    public SourceCard(SourceSummary summary, bool isSelected, double indexingFraction, string sinceScan, Action open, Action edit, Action delete)
    {
        Summary = summary;
        Name = "SourceCard";
        Width = 276;
        Padding = new Thickness(0);
        Background = Brushes.Transparent;
        BorderThickness = new Thickness(0);
        HorizontalContentAlignment = HorizontalAlignment.Stretch;
        VerticalContentAlignment = VerticalAlignment.Stretch;
        Avalonia.Automation.AutomationProperties.SetName(this, $"{summary.Name}, {summary.Host}, {StatusText(summary.Status)}, {summary.TitleCount} titles");
        ToolTip.SetTip(this, "Browse " + summary.Name);
        Click += (_, _) => open();
        var menu = new ContextMenu();
        var editItem = new MenuItem { Header = "Edit Source…" };
        editItem.Click += (_, _) => edit();
        var deleteItem = new MenuItem { Header = "Delete Source…" };
        deleteItem.Click += (_, _) => delete();
        menu.Items.Add(editItem);
        menu.Items.Add(deleteItem);
        ContextMenu = menu;

        var icon = ShellIcon.Create(summary.Host == "This PC" ? "IconFolder" : "IconServer", 18);
        icon.Bind(Avalonia.Controls.Primitives.TemplatedControl.ForegroundProperty, icon.GetResourceObservable("MyraAccentBrush"));
        var tile = new Border { Width = 36, Height = 36, CornerRadius = new CornerRadius(9), Child = icon };
        tile.Bind(Border.BackgroundProperty, tile.GetResourceObservable("MyraAccentSoftBrush"));
        var names = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Children =
        {
            new TextBlock { Text = summary.Name, FontWeight = FontWeight.Bold, FontSize = 13, TextTrimming = TextTrimming.CharacterEllipsis },
            new TextBlock { Text = summary.Host, FontSize = 12, Classes = { "muted" }, TextTrimming = TextTrimming.CharacterEllipsis },
        } };
        var pill = summary.Status switch
        {
            SourceStatus.Indexed => new StatusPill("Indexed", StatusPillStyle.Ok),
            SourceStatus.Indexing => new StatusPill($"Scanning {(int)Math.Round(Math.Clamp(indexingFraction, 0, 1) * 100)}%", StatusPillStyle.Live),
            SourceStatus.Unavailable => new StatusPill("Unreachable", StatusPillStyle.Warn),
            _ => new StatusPill("Not indexed"),
        };
        pill.VerticalAlignment = VerticalAlignment.Top;
        var header = new Grid { ColumnDefinitions = new ColumnDefinitions("Auto,*,Auto"), ColumnSpacing = 10 };
        header.Children.Add(tile);
        Grid.SetColumn(names, 1);
        header.Children.Add(names);
        Grid.SetColumn(pill, 2);
        header.Children.Add(pill);

        Control Stat(string value, string label) => new StackPanel
        {
            Children =
            {
                new TextBlock { Text = value, FontWeight = FontWeight.Bold, FontSize = 15 },
                new TextBlock { Text = label, FontSize = 12, Classes = { "muted" } },
            },
        };
        var stats = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 16 };
        stats.Children.Add(Stat(summary.TitleCount.ToString("N0"), "titles"));
        stats.Children.Add(Stat(Format.Bytes(summary.MediaBytes), "media"));
        stats.Children.Add(summary.Status == SourceStatus.Indexing ? Stat("now", "scanning") : Stat(sinceScan, "since scan"));

        var body = new StackPanel { Spacing = 10 };
        body.Children.Add(header);
        if (summary.Status == SourceStatus.Indexing)
            body.Children.Add(new ProgressBar { Classes = { "slim" }, Minimum = 0, Maximum = 1, Value = Math.Clamp(indexingFraction, 0, 1), ShowProgressText = false });
        body.Children.Add(stats);
        var (line, warning) = summary.HealthLine(DateTimeOffset.Now);
        if (line.Length > 0)
        {
            var text = new TextBlock
            {
                Name = "SourceHealth", Text = line, FontSize = 11, Classes = { "muted" }, TextWrapping = TextWrapping.Wrap,
                MaxLines = 2, TextTrimming = TextTrimming.CharacterEllipsis,
            };
            if (warning) text.Bind(TextBlock.ForegroundProperty, text.GetResourceObservable("MyraWarnBrush"));
            body.Children.Add(text);
            var record = summary.Health!.Health;
            ToolTip.SetTip(this, warning
                ? $"{line}\nLast success: {SourceSummaries.Since(record.LastSuccess, DateTimeOffset.Now)}"
                : "Browse " + summary.Name);
        }

        var card = new Border { Classes = { "panel", "sourcecard" }, Padding = new Thickness(16), MinHeight = 150, Child = body };
        card.Classes.Set("selected", isSelected);
        Content = card;
    }

    public SourceSummary Summary { get; }

    public static string StatusText(SourceStatus status) => status switch
    {
        SourceStatus.Indexed => "Indexed",
        SourceStatus.Indexing => "Scanning",
        SourceStatus.Unavailable => "Unreachable",
        _ => "Not indexed",
    };
}

/// The dashed "Add Source" card at the end of the grid.
public sealed class AddSourceCard : Button
{
    public AddSourceCard(Action add)
    {
        Name = "AddSourceCard";
        Width = 276;
        Height = 150;
        Padding = new Thickness(0);
        Background = Brushes.Transparent;
        BorderThickness = new Thickness(0);
        HorizontalContentAlignment = HorizontalAlignment.Stretch;
        VerticalContentAlignment = VerticalAlignment.Stretch;
        Avalonia.Automation.AutomationProperties.SetName(this, "Add Source");
        ToolTip.SetTip(this, "Add a folder or network share as a source");
        Click += (_, _) => add();
        var outline = new Rectangle { RadiusX = 12, RadiusY = 12, StrokeThickness = 1, StrokeDashArray = [5, 4] };
        outline.Bind(Shape.StrokeProperty, outline.GetResourceObservable("MyraLineStrongBrush"));
        var label = new StackPanel { VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Center, Spacing = 8, Opacity = 0.7,
            Children = { ShellIcon.Create("IconPlus", 20), new TextBlock { Text = "Add Source", FontSize = 13, HorizontalAlignment = HorizontalAlignment.Center } } };
        Content = new Panel { Children = { outline, label } };
    }
}
