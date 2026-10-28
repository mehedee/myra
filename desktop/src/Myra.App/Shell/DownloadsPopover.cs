using System.ComponentModel;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Shapes;
using Avalonia.Layout;
using Avalonia.Media;
using Myra.App.Controls;
using Myra.App.ViewModels;

namespace Myra.App.Chrome;

/// The 340 px "Downloads" popover (macOS DownloadsPopover): a summary, one row per running download and a button to
/// the Downloaded page. It is built from a <see cref="DownloadOverview"/> only, so it can be shown anywhere.
public sealed class DownloadsPopoverView : Border
{
    protected override Type StyleKeyOverride => typeof(Border);

    public DownloadsPopoverView(DownloadOverview overview, Action showAll)
    {
        Width = 340;
        Padding = new Thickness(12);
        Name = "DownloadsPopover";
        var stack = new StackPanel { Spacing = 8 };
        var header = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto") };
        header.Children.Add(new TextBlock { Text = "Downloads", FontWeight = FontWeight.Bold, FontSize = 13 });
        var summary = new TextBlock { Text = overview.Summary, Name = "DownloadsSummary", Classes = { "caption" }, VerticalAlignment = VerticalAlignment.Center };
        Grid.SetColumn(summary, 1);
        header.Children.Add(summary);
        stack.Children.Add(header);
        if (overview.HasDownloads)
            stack.Children.Add(new RowCard(overview.Rows.Select(row => new RowCardItem(row.Id, row.Title, Tags: [row.Tag], Meta: row.Details, Progress: row.Fraction)), showsThumbnails: false));
        else
            stack.Children.Add(new TextBlock { Text = "Nothing is downloading.", Classes = { "caption" } });
        var all = new Button { Content = "Show All Downloads", Name = "ShowAllDownloads", HorizontalAlignment = HorizontalAlignment.Right, Margin = new Thickness(0, 2, 0, 0) };
        all.Click += (_, _) => showAll();
        stack.Children.Add(all);
        Child = stack;
    }
}

/// The toolbar button with a progress ring. It shows only while a download runs and opens <see cref="DownloadsPopoverView"/>.
public sealed class DownloadsRingButton : UserControl
{
    private readonly Button _button = new() { Classes = { "toolbar" }, Name = "DownloadsButton", Width = 38, Height = 38, Padding = new Thickness(0) };
    private readonly Ellipse _track = new() { Width = 24, Height = 24, StrokeThickness = 2.5 };
    private readonly Arc _ring = new() { Width = 24, Height = 24, StrokeThickness = 2.5, StartAngle = -90, SweepAngle = 0, StrokeLineCap = PenLineCap.Round };
    private readonly Flyout _flyout = new() { Placement = PlacementMode.BottomEdgeAlignedRight };
    private MainViewModel? _main;

    public DownloadsRingButton()
    {
        var icon = ShellIcon.Create("IconDownload", 11);
        var ring = new Grid { Width = 26, Height = 26, Children = { _track, _ring, icon } };
        icon.HorizontalAlignment = HorizontalAlignment.Center;
        icon.VerticalAlignment = VerticalAlignment.Center;
        _track.Bind(Shape.StrokeProperty, _track.GetResourceObservable("MyraFill2Brush"));
        _ring.Bind(Shape.StrokeProperty, _ring.GetResourceObservable("MyraAccentBrush"));
        _button.Content = ring;
        _button.Flyout = _flyout;
        Avalonia.Automation.AutomationProperties.SetName(_button, "Downloads in progress");
        ToolTip.SetTip(_button, "Downloads in progress");
        _flyout.Opening += (_, _) => RefreshPopover();
        Content = _button;
        IsVisible = false;
    }

    /// The flyout content, for checks and screenshots.
    public Control? PopoverContent => _flyout.Content as Control;

    public void ShowPopover() => _flyout.ShowAt(_button);
    public void HidePopover() => _flyout.Hide();

    protected override void OnDataContextChanged(EventArgs e)
    {
        base.OnDataContextChanged(e);
        if (_main is not null) _main.PropertyChanged -= OnMainChanged;
        _main = DataContext as MainViewModel;
        if (_main is null) return;
        _main.PropertyChanged += OnMainChanged;
        Refresh();
    }

    private void OnMainChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(MainViewModel.DownloadOverview)) Refresh();
    }

    private void Refresh()
    {
        if (_main is null) return;
        var overview = _main.DownloadOverview;
        IsVisible = overview.HasDownloads;
        _ring.SweepAngle = Math.Clamp(overview.Fraction, 0, 0.9999) * 360;
        _ring.IsVisible = overview.Fraction > 0;
        Avalonia.Automation.AutomationProperties.SetHelpText(_button, overview.Summary);
        if (_flyout.IsOpen) RefreshPopover();
    }

    private void RefreshPopover()
    {
        if (_main is not { } main) return;
        _flyout.Content = new DownloadsPopoverView(main.DownloadOverview, () =>
        {
            _flyout.Hide();
            main.Section = ShellSection.Downloads;
        });
    }
}
