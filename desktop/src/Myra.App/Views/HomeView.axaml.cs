using Avalonia;
using Avalonia.Controls;
using Myra.App.ViewModels;

namespace Myra.App.Views;

public partial class HomeView : UserControl
{
    /// The view's own search, actions and filter row. The shell toolbar replaces it on Home, so the page hides it.
    public static readonly StyledProperty<bool> ShowHeaderProperty = AvaloniaProperty.Register<HomeView, bool>(nameof(ShowHeader), true);

    public bool ShowHeader
    {
        get => GetValue(ShowHeaderProperty);
        set => SetValue(ShowHeaderProperty, value);
    }

    public HomeView()
    {
        InitializeComponent();
        this.GetObservable(ShowHeaderProperty).Subscribe(new Avalonia.Reactive.AnonymousObserver<bool>(show => HeaderPanel.IsVisible = show));
        TmdbLink.Click += (_, _) => ShellLinks.Open("https://www.themoviedb.org");
        // Narrow windows show the Home actions as icons only (macOS ViewThatFits).
        this.GetObservable(BoundsProperty).Subscribe(new Avalonia.Reactive.AnonymousObserver<Rect>(bounds =>
        {
            var labels = bounds.Width >= 900;
            PickLabel.IsVisible = labels;
            AiLabel.IsVisible = labels;
            MetadataLabel.IsVisible = labels;
            PersonalLabel.IsVisible = labels;
        }));
    }
}
