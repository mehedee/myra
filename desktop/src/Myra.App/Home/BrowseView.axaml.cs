using Avalonia.Automation;
using Avalonia.Controls;
using Avalonia.Input;
using Myra.App.ViewModels;

namespace Myra.App.HomeUi;

public partial class BrowseView : UserControl
{
    private BrowseViewModel? _browse;
    /// Unhooks the check boxes from options that Back and Forward keep alive.
    private readonly List<Action> _release = [];

    public BrowseView()
    {
        InitializeComponent();
        DataContextChanged += (_, _) => Attach(DataContext as BrowseViewModel);
        KeyDown += (_, e) =>
        {
            if (e.Key != Key.Escape) return;
            Close();
            e.Handled = true;
        };
        BackButton.Click += (_, _) => Close();
    }

    private void Close()
    {
        if (this.Parent is Control { DataContext: HomeViewModel home }) home.Browse = null;
    }

    /// One drop-down of check boxes per multi-select filter.
    private void Attach(BrowseViewModel? browse)
    {
        if (_browse is not null) _browse.FacetsChanged -= OnFacetsChanged;
        _browse = browse;
        foreach (var release in _release) release();
        _release.Clear();
        FacetButtons.Children.Clear();
        if (browse is null) return;
        browse.FacetsChanged += OnFacetsChanged;
        foreach (var facet in browse.Facets)
        {
            var list = new StackPanel();
            foreach (var option in facet.Options)
            {
                var box = new CheckBox { Content = option.Label, IsChecked = option.IsChecked, MinHeight = 0 };
                box.IsCheckedChanged += (_, _) => option.IsChecked = box.IsChecked == true;
                System.ComponentModel.PropertyChangedEventHandler follow = (_, _) => box.IsChecked = option.IsChecked;
                option.PropertyChanged += follow;
                _release.Add(() => option.PropertyChanged -= follow);
                list.Children.Add(box);
            }
            var button = new Button
            {
                Content = facet.Label,
                Tag = facet,
                IsEnabled = facet.Options.Count > 0,
                Flyout = new Flyout { Content = new ScrollViewer { MaxHeight = 320, MinWidth = 160, Content = list } },
            };
            AutomationProperties.SetName(button, facet.Name + " filter");
            FacetButtons.Children.Add(button);
        }
    }

    private void OnFacetsChanged(object? sender, EventArgs e)
    {
        foreach (var button in FacetButtons.Children.OfType<Button>())
            if (button.Tag is Facet facet) button.Content = facet.Label;
    }
}
