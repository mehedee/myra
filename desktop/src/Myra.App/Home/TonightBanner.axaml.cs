using Avalonia;
using Avalonia.Controls;
using Avalonia.Interactivity;
using Avalonia.Layout;
using Avalonia.Media;

namespace Myra.App.HomeUi;

public partial class TonightBanner : UserControl
{
    public TonightBanner()
    {
        InitializeComponent();
    }

    private TonightViewModel? Tonight => DataContext as TonightViewModel;

    /// The Why? popover while it was last opened (for checks).
    public Flyout? WhyFlyout { get; private set; }

    /// The "Why?" popover (macOS TonightWhyView): the reasons, or the fallback sentence, and the footnote.
    public Flyout CreateWhyFlyout()
    {
        var tonight = Tonight!;
        var panel = new StackPanel { Spacing = 8, Width = 300 };
        panel.Children.Add(new TextBlock { Text = tonight.WhyHeading, FontSize = 15, FontWeight = FontWeight.SemiBold, TextWrapping = TextWrapping.Wrap, Name = "WhyHeading" });
        foreach (var reason in tonight.Reasons)
        {
            var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
            var check = (Avalonia.Application.Current?.TryGetResource("IconCheck", null, out var geometry) == true ? geometry : null) as Geometry;
            row.Children.Add(new PathIcon { Data = check, Width = 12, Height = 12, VerticalAlignment = VerticalAlignment.Top, Margin = new Thickness(0, 3, 0, 0) });
            row.Children.Add(new TextBlock { Text = reason, TextWrapping = TextWrapping.Wrap, MaxWidth = 270, Classes = { "whyReason" } });
            panel.Children.Add(row);
        }
        var footnote = new TextBlock { Text = tonight.WhyFootnote, FontSize = 11.5, Opacity = 0.7, TextWrapping = TextWrapping.Wrap, Name = "WhyFootnote" };
        panel.Children.Add(footnote);
        return new Flyout { Content = panel, Placement = PlacementMode.TopEdgeAlignedLeft };
    }

    private void OnWhyClick(object? sender, RoutedEventArgs e)
    {
        if (sender is not Control anchor || Tonight is null) return;
        WhyFlyout = CreateWhyFlyout();
        WhyFlyout.ShowAt(anchor);
    }

    private void OnMoreClick(object? sender, RoutedEventArgs e)
    {
        if (sender is Control anchor && Tonight is { } tonight) HomeMenus.Show(anchor, HomeMenus.BannerItems(tonight.Home));
    }

    private void OnContextRequested(object? sender, ContextRequestedEventArgs e)
    {
        if (sender is not Control control || Tonight is not { } tonight) return;
        HomeMenus.Show(control, HomeMenus.BannerItems(tonight.Home), atPointer: e.TryGetPosition(control, out _));
        e.Handled = true;
    }
}
