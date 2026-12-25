using System.ComponentModel;
using Avalonia.Controls;
using Avalonia.Controls.Templates;
using Myra.App.Services;
using Myra.App.ViewModels;

namespace Myra.App.Chrome;

/// The sidebar: brand, grouped selectable navigation, and the indexing footer.
/// One ListBox per group keeps the group titles out of the selection highlight; a selection in any list
/// selects the row in <see cref="MainViewModel.SelectedNav"/> and clears the other lists.
public partial class ShellSidebar : UserControl
{
    private readonly List<ListBox> _lists = [];
    private MainViewModel? _viewModel;
    private bool _syncing;

    public ShellSidebar()
    {
        InitializeComponent();
        ShowBrandLogo();
        MyraAppearance.Changed += ShowBrandLogo;
        DetachedFromVisualTree += (_, _) => MyraAppearance.Changed -= ShowBrandLogo;
        AttachedToVisualTree += (_, _) =>
        {
            MyraAppearance.Changed -= ShowBrandLogo;
            MyraAppearance.Changed += ShowBrandLogo;
            ShowBrandLogo();
        };
    }

    // The logo shows the chosen Myra icon and follows later changes (Settings, theme).

    private void ShowBrandLogo()
    {
        if (MyraAppearance.CurrentName.Length > 0 && MyraAppearance.Image(MyraAppearance.CurrentName) is { } image)
            BrandLogo.Source = image;
    }

    protected override void OnDataContextChanged(EventArgs e)
    {
        base.OnDataContextChanged(e);
        if (_viewModel is not null) _viewModel.PropertyChanged -= OnViewModelChanged;
        _viewModel = DataContext as MainViewModel;
        if (_viewModel is null) return;
        _viewModel.PropertyChanged += OnViewModelChanged;
        BuildGroups(_viewModel);
    }

    private void BuildGroups(MainViewModel viewModel)
    {
        NavGroups.Children.Clear();
        _lists.Clear();
        var template = (IDataTemplate)Resources["NavRow"]!;
        foreach (var group in viewModel.NavItems.GroupBy(n => n.Group))
        {
            NavGroups.Children.Add(new TextBlock { Text = group.Key, Classes = { "navGroup" } });
            var list = new ListBox { Classes = { "sidebar" }, ItemsSource = group.ToList(), ItemTemplate = template };
            list.SelectionChanged += OnListSelectionChanged;
            // Clicking the selected row again leaves a title page over it.
            list.Tapped += (_, e) =>
            {
                if ((e.Source as Avalonia.StyledElement)?.DataContext is ShellNavItem { Section: { } section }) _viewModel?.GoToSection(section);
            };
            _lists.Add(list);
            NavGroups.Children.Add(list);
        }
        SyncSelection();
    }

    private void OnListSelectionChanged(object? sender, SelectionChangedEventArgs e)
    {
        if (_syncing || _viewModel is null || sender is not ListBox { SelectedItem: ShellNavItem item }) return;
        _viewModel.SelectedNav = item;
    }

    private void OnViewModelChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(MainViewModel.SelectedNav)) SyncSelection();
    }

    private void SyncSelection()
    {
        _syncing = true;
        try
        {
            var selected = _viewModel?.SelectedNav;
            foreach (var list in _lists)
                list.SelectedItem = selected is not null && list.Items.Contains(selected) ? selected : null;
        }
        finally
        {
            _syncing = false;
        }
    }
}
