using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Myra.Core;

namespace Myra.App.HomeUi;

/// The generated poster for a title with no artwork (macOS TitleCardView): a diagonal gradient from
/// TitleCardPalette with the title in white. The same title always gets the same colours.
public sealed class TitleCardView : Border
{
    protected override Type StyleKeyOverride => typeof(Border);

    public static readonly StyledProperty<string> TitleProperty = AvaloniaProperty.Register<TitleCardView, string>(nameof(Title), "");

    public static readonly StyledProperty<double> LabelSizeProperty = AvaloniaProperty.Register<TitleCardView, double>(nameof(LabelSize), 14);

    public static readonly StyledProperty<bool> ShowLabelProperty = AvaloniaProperty.Register<TitleCardView, bool>(nameof(ShowLabel), true);

    private readonly TextBlock _label = new()
    {
        Foreground = Brushes.White,
        FontWeight = FontWeight.SemiBold,
        TextAlignment = TextAlignment.Center,
        TextWrapping = TextWrapping.Wrap,
        TextTrimming = TextTrimming.CharacterEllipsis,
        MaxLines = 4,
        HorizontalAlignment = HorizontalAlignment.Center,
        VerticalAlignment = VerticalAlignment.Center,
        Margin = new Thickness(12),
    };

    public TitleCardView()
    {
        Child = _label;
        Update();
    }

    public string Title
    {
        get => GetValue(TitleProperty);
        set => SetValue(TitleProperty, value);
    }

    /// Font size of the title text; the banner and the Up Next stills use their own.
    public double LabelSize
    {
        get => GetValue(LabelSizeProperty);
        set => SetValue(LabelSizeProperty, value);
    }

    /// False hides the title text (the blurred Tonight backdrop shows the gradient only).
    public bool ShowLabel
    {
        get => GetValue(ShowLabelProperty);
        set => SetValue(ShowLabelProperty, value);
    }

    /// The generated colours for a title ("#RRGGBB" pair), for checks.
    public (string Start, string End) Colors => (_start, _end);

    private string _start = "", _end = "";

    protected override void OnPropertyChanged(AvaloniaPropertyChangedEventArgs change)
    {
        base.OnPropertyChanged(change);
        if (change.Property == TitleProperty || change.Property == LabelSizeProperty || change.Property == ShowLabelProperty) Update();
    }

    private void Update()
    {
        var style = TitleCardPalette.Style(Title);
        _start = style.StartColor;
        _end = style.EndColor;
        Background = new LinearGradientBrush
        {
            StartPoint = new RelativePoint(0, 0, RelativeUnit.Relative),
            EndPoint = new RelativePoint(1, 1, RelativeUnit.Relative),
            GradientStops = [new GradientStop(Color.Parse(style.StartColor), 0), new GradientStop(Color.Parse(style.EndColor), 1)],
        };
        _label.Text = Title;
        _label.FontSize = LabelSize;
        _label.IsVisible = ShowLabel;
        Avalonia.Automation.AutomationProperties.SetName(this, Title);
    }
}
