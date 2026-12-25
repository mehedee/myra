using System.Collections.Specialized;
using System.ComponentModel;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Data.Converters;
using Avalonia.Input;
using Avalonia.Reactive;
using Avalonia.Threading;
using Myra.App.Controls;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.Pages;

/// Sources page (macOS 4.0.0 LibraryView). The source grid, the Browse header and bar, and the empty states are driven
/// from here; the table, the thumbnail grid, Global results and the inspector overlay are bound in the XAML.
public partial class SourcesPage : UserControl
{
    public static readonly IValueConverter HeaderConverter = new FuncValueConverter<string?, string?>(
        text => text?.Replace("File / Folder Name", "Name").Replace("Date Modified", "Modified"));

    public static readonly IValueConverter QualityConverter = new FuncValueConverter<string?, string?>(
        name => SourceFileFormat.Resolution(name)?.ToUpperInvariant());

    public static readonly IValueConverter HasQualityConverter = new FuncValueConverter<string?, bool>(
        name => SourceFileFormat.Resolution(name) is not null);

    private static string LayoutFile => Path.Combine(AppPaths.DataDirectory, "SourceLayout.txt");

    private MainViewModel? _main;
    private SegmentedControl<bool>? _scope;
    private SegmentedControl<bool>? _layout;
    private bool _showOverview = true;
    private bool _gridLayout = ReadLayout();
    private string _cardsKey = "";
    private string _crumbsKey = "";

    public SourcesPage()
    {
        InitializeComponent();
        EntryList.DoubleTapped += OnEntryDoubleTapped;
        // The inspector is 460 px wide, capped by the library width; it overlays the browser.
        LibraryArea.GetObservable(BoundsProperty).Subscribe(new AnonymousObserver<Rect>(bounds =>
            InspectorPanel.Width = Math.Max(0, Math.Min(460, bounds.Width))));
        var failures = new Flyout { Placement = PlacementMode.BottomEdgeAlignedLeft };
        failures.Opening += (_, _) => failures.Content = FailureList();
        UnavailableButton.Flyout = failures;
    }

    private MainViewModel? ViewModel => DataContext as MainViewModel;

    /// The source on screen is the open one; false shows only the grid of sources (the "Sources" crumb).
    public bool ShowingBrowser => BrowserPanel.IsVisible;

    /// File layout: false is the table, true the thumbnail grid.
    public bool GridLayout => _gridLayout;

    public void ShowSources() => SetOverview(true);

    private void OnEntryDoubleTapped(object? sender, TappedEventArgs e)
    {
        if (EntryList.SelectedItem is EntryViewModel item) ViewModel?.OpenEntryCommand.Execute(item);
    }

    protected override void OnDataContextChanged(EventArgs e)
    {
        base.OnDataContextChanged(e);
        if (_main is not null)
        {
            _main.PropertyChanged -= OnMainChanged;
            _main.Categories.CollectionChanged -= OnCollectionChanged;
            _main.Breadcrumbs.CollectionChanged -= OnCollectionChanged;
            _main.Entries.CollectionChanged -= OnCollectionChanged;
        }
        _main = DataContext as MainViewModel;
        if (_main is null) return;
        _main.PropertyChanged += OnMainChanged;
        _main.Categories.CollectionChanged += OnCollectionChanged;
        _main.Breadcrumbs.CollectionChanged += OnCollectionChanged;
        _main.Entries.CollectionChanged += OnCollectionChanged;
        _main.Entertainment.Changed += (_, _) => Dispatcher.UIThread.Post(Sync);
        _scope = new SegmentedControl<bool>([(false, "This folder"), (true, "All sources")], _main.IsGlobalScope, global => _main.IsGlobalScope = global);
        ScopeHost.Content = _scope;
        _layout = new SegmentedControl<bool>([(false, "List"), (true, "Grid")], _gridLayout, grid =>
        {
            _gridLayout = grid;
            SaveLayout(grid);
            Sync();
        });
        LayoutHost.Content = _layout;
        Sync();
    }

    private void OnCollectionChanged(object? sender, NotifyCollectionChangedEventArgs e) => Sync();

    private void OnMainChanged(object? sender, PropertyChangedEventArgs e)
    {
        switch (e.PropertyName)
        {
            case nameof(MainViewModel.SelectedCategory):
                // Choosing a source, or adding one, opens it for browsing. The quiet selection at launch happens off this page.
                if (_main?.Section == ShellSection.Sources) _showOverview = false;
                Sync();
                break;
            case nameof(MainViewModel.Section) when _main?.Section == ShellSection.Sources && _main.SelectedCategory is null:
                _showOverview = true;
                Sync();
                break;
            case nameof(MainViewModel.ShowingBrowser) or nameof(MainViewModel.ShowingGlobalResults) or nameof(MainViewModel.IsLoading)
                or nameof(MainViewModel.HasSources) or nameof(MainViewModel.IsIndexing) or nameof(MainViewModel.IndexProgress)
                or nameof(MainViewModel.IndexRefreshState) or nameof(MainViewModel.IsGlobalScope) or nameof(MainViewModel.SearchText)
                or nameof(MainViewModel.HasIndexFailures):
                if (e.PropertyName == nameof(MainViewModel.IsGlobalScope) && _scope is not null && _main is not null) _scope.Selection = _main.IsGlobalScope;
                Sync();
                break;
        }
    }

    private void SetOverview(bool overview)
    {
        _showOverview = overview;
        Sync();
    }

    // ---------- Layout ----------

    private void Sync()
    {
        if (_main is not { } main) return;
        var global = main.ShowingGlobalResults;
        var browsing = global || (!_showOverview && main.SelectedCategory is not null && main.HasSources);
        SourceScroll.IsVisible = !global;
        BrowserPanel.IsVisible = browsing;
        // With a source open, the grid keeps one row of cards and scrolls; otherwise it has the whole page.
        SourceScroll.MaxHeight = browsing ? 268 : double.PositiveInfinity;
        Layout.RowDefinitions[0].Height = browsing ? GridLength.Auto : GridLength.Star;
        BrowseTitle.Text = global ? "Search Results" : "Browse";
        TablePanel.IsVisible = !_gridLayout;
        ThumbnailScroll.IsVisible = _gridLayout;
        if (_layout is not null) _layout.Selection = _gridLayout;
        SyncEmptyState(main);
        RebuildCards(main, browsing);
        RebuildCrumbs(main);
    }

    private void SyncEmptyState(MainViewModel main)
    {
        var empty = main.ShowingBrowser && !main.IsLoading && main.Entries.Count == 0 && main.SelectedCategory is not null;
        BrowserEmpty.IsVisible = empty;
        if (!empty) return;
        var filter = main.SearchText.Trim();
        var filtered = !main.IsGlobalScope && filter.Length > 0;
        BrowserEmptyTitle.Text = filtered ? "No Matches" : "Empty Directory";
        BrowserEmptyText.Text = filtered ? $"No file or folder contains “{filter}”." : "This folder has no files or folders.";
    }

    private void RebuildCards(MainViewModel main, bool browsing)
    {
        var failures = main.IndexFailures.Select(f => f.CategoryName).ToHashSet();
        var summaries = SourceSummaries.Make(main.Categories, main.Entertainment.Catalogue, failures, main.IsIndexing,
            main.Services.IndexRefresh.Sources);
        var progress = main.IndexProgress;
        var fraction = progress.SourcesTotal > 0 ? Math.Min(1, (double)progress.SourcesCompleted / progress.SourcesTotal) : 0;
        var since = SourceSummaries.ScanAge(main.Services.IndexRefresh.LastRefresh, DateTimeOffset.Now);
        var selected = browsing ? main.SelectedCategory?.Id : null;
        var key = string.Join('|', summaries.Select(s => $"{s.Id}:{s.Name}:{s.Host}:{s.Status}:{s.TitleCount}:{s.MediaBytes}:{s.HealthLine(DateTimeOffset.Now).Text}")) + $"|{selected}|{(int)(fraction * 100)}|{since}|{browsing}";
        if (key == _cardsKey) return;
        _cardsKey = key;
        var videos = summaries.Sum(s => s.MediaCount);
        SourcesCaption.Text = $"{summaries.Count} {(summaries.Count == 1 ? "source" : "sources")} • {videos:N0} {(videos == 1 ? "video" : "videos")} in the local index";
        SourcesHint.Text = browsing || summaries.Count == 0 ? "" : "Select a source to browse its folders.";
        SourcesHint.IsVisible = SourcesHint.Text.Length > 0;
        SourceCards.Children.Clear();
        foreach (var summary in summaries)
        {
            var category = main.Categories.First(c => c.Id == summary.Id);
            SourceCards.Children.Add(new SourceCard(summary, summary.Id == selected, fraction, since,
                open: () => Open(category),
                edit: () => main.EditSourceCommand.Execute(category),
                delete: () => main.DeleteSourceCommand.Execute(category)));
        }
        SourceCards.Children.Add(new AddSourceCard(() => main.AddSourceCommand.Execute(null)));
    }

    /// Browse a source: select it, or reload it when it is already the open one.
    private void Open(Category category)
    {
        if (_main is not { } main) return;
        _showOverview = false;
        if (main.SelectedCategory == category)
        {
            if (category.RootUrl is { } root) _ = main.NavigateAsync(root);
            Sync();
        }
        else main.SelectedCategory = category;
    }

    /// "Sources › Category › folder", with the current folder in bold.
    private void RebuildCrumbs(MainViewModel main)
    {
        var key = string.Join('›', main.Breadcrumbs.Select(b => b.Url.AbsoluteUri));
        if (key == _crumbsKey) return;
        _crumbsKey = key;
        Crumbs.Children.Clear();
        Control Chevron() => new TextBlock { Text = "›", Opacity = 0.5, VerticalAlignment = Avalonia.Layout.VerticalAlignment.Center };
        var back = new Button { Content = "Sources", Classes = { "plain" }, Padding = new Thickness(2), Name = "BackToSources" };
        back.Classes.Add("muted");
        ToolTip.SetTip(back, "Show all sources");
        back.Click += (_, _) => SetOverview(true);
        Crumbs.Children.Add(back);
        for (var i = 0; i < main.Breadcrumbs.Count; i++)
        {
            var crumb = main.Breadcrumbs[i];
            var last = i == main.Breadcrumbs.Count - 1;
            Crumbs.Children.Add(Chevron());
            var button = new Button
            {
                Content = crumb.Name, Classes = { "plain" }, Padding = new Thickness(2),
                FontWeight = last ? Avalonia.Media.FontWeight.SemiBold : Avalonia.Media.FontWeight.Normal,
            };
            button.Click += (_, _) => main.OpenBreadcrumbCommand.Execute(crumb);
            Crumbs.Children.Add(button);
        }
        // The open folder is the last crumb; keep it in view when the path is longer than the bar.
        Dispatcher.UIThread.Post(CrumbScroll.ScrollToEnd, DispatcherPriority.Background);
    }

    private Control FailureList()
    {
        var panel = new StackPanel { Spacing = 4, MaxWidth = 420 };
        panel.Children.Add(new TextBlock { Text = "Unavailable sources", FontWeight = Avalonia.Media.FontWeight.SemiBold });
        foreach (var line in _main?.IndexIssueLines ?? []) panel.Children.Add(new TextBlock { Text = line, FontSize = 12, TextWrapping = Avalonia.Media.TextWrapping.Wrap });
        return panel;
    }

    // ---------- Saved layout ----------

    private static bool ReadLayout()
    {
        try
        {
            return File.Exists(LayoutFile) && File.ReadAllText(LayoutFile).Trim() == "grid";
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            return false;
        }
    }

    private static void SaveLayout(bool grid)
    {
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(LayoutFile)!);
            File.WriteAllText(LayoutFile, grid ? "grid" : "list");
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            // The layout is a convenience; it just resets next time.
        }
    }
}
