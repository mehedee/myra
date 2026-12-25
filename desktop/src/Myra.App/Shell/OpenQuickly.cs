using Avalonia;
using Avalonia.Automation;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Threading;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.Chrome;

/// One result of Open Quickly.
public sealed record QuickItem(string Group, string Name, string Detail, Action Run);

/// Open Quickly (Ctrl+K): one field over titles, categories, pages and actions. Up, Down, Enter and Escape
/// work it without a pointer.
public sealed class OpenQuickly : Border
{
    private const int TitleLimit = 8;

    private readonly TextBox _query = new() { Watermark = "Find a title, category, page or action", Name = "QuickQuery" };
    private readonly ListBox _results = new() { MaxHeight = 380, Name = "QuickResults", Background = Brushes.Transparent };
    private readonly TextBlock _empty = new() { Classes = { "muted" }, Margin = new Thickness(8), TextWrapping = TextWrapping.Wrap, IsVisible = false };
    private readonly Button _ask = new() { Name = "AskMyraAbout", HorizontalAlignment = HorizontalAlignment.Stretch, Classes = { "toolbar" }, IsVisible = false };
    private MainViewModel? _main;
    private CancellationTokenSource? _search;
    private IReadOnlyList<QuickItem> _fixed = [];
    private Task<IReadOnlyList<HomeCategory>>? _categories;
    private IInputElement? _returnFocus;

    public OpenQuickly()
    {
        IsVisible = false;
        Background = new SolidColorBrush(Color.FromArgb(0x66, 0, 0, 0));
        AutomationProperties.SetName(_query, "Open Quickly");
        AutomationProperties.SetName(_results, "Results");
        _results.ItemTemplate = new Avalonia.Controls.Templates.FuncDataTemplate<QuickItem>((item, _) => Row(item), supportsRecycling: false);
        var card = new Border
        {
            Width = 560, MaxHeight = 520, VerticalAlignment = VerticalAlignment.Top, Margin = new Thickness(20, 70, 20, 20),
            CornerRadius = new CornerRadius(12), Padding = new Thickness(12), BorderThickness = new Thickness(1),
            BoxShadow = BoxShadows.Parse("0 8 30 0 #59000000"),
            [!BackgroundProperty] = new Avalonia.Markup.Xaml.MarkupExtensions.DynamicResourceExtension("MyraContentBrush"),
            [!BorderBrushProperty] = new Avalonia.Markup.Xaml.MarkupExtensions.DynamicResourceExtension("MyraLineBrush"),
            Child = new StackPanel { Spacing = 8, Children = { _query, _results, _empty, _ask } },
            Name = "QuickCard",
        };
        Child = card;
        _query.TextChanged += (_, _) => Search();
        _ask.Click += (_, _) => AskMyra();
        _results.Tapped += (_, _) => Activate();
        AddHandler(KeyDownEvent, OnKey, RoutingStrategies.Tunnel);
        // A click outside the card closes it.
        PointerPressed += (_, e) =>
        {
            if (ReferenceEquals(e.Source, this)) Close();
        };
    }

    public IReadOnlyList<QuickItem> Items => _results.ItemsSource as IReadOnlyList<QuickItem> ?? [];
    public QuickItem? SelectedItem => _results.SelectedItem as QuickItem;
    /// The search in progress (for checks).
    public Task Searching { get; private set; } = Task.CompletedTask;

    public void Open(MainViewModel main)
    {
        if (IsVisible) return;
        _main = main;
        _returnFocus = TopLevel.GetTopLevel(this)?.FocusManager?.GetFocusedElement();
        _fixed = FixedItems(main);
        var library = main.Entertainment.Catalogue;
        _categories = Task.Run<IReadOnlyList<HomeCategory>>(() => HomeCategoryBuilder.Categories(library));
        IsVisible = true;
        _query.Text = "";
        Search();
        _query.Focus();
    }

    public void Close(bool restoreFocus = true)
    {
        if (!IsVisible) return;
        IsVisible = false;
        _search?.Cancel();
        _search = null;
        if (restoreFocus) _returnFocus?.Focus();
        _returnFocus = null;
    }

    private static IReadOnlyList<QuickItem> FixedItems(MainViewModel main)
    {
        var items = new List<QuickItem>();
        foreach (var row in main.NavItems)
            items.Add(new("Pages", row.Label, "Page", row.Section is { } section
                ? () => main.GoToSection(section) : () => main.Post(MyraCommand.ShowSettings)));
        items.Add(new("Pages", "Watchlist & Collections", "Page", () => main.GoToSection(ShellSection.Personal)));
        void Action(string name, MyraCommand command)
        {
            if (main.Availability(command).IsEnabled) items.Add(new("Actions", name, "Action", () => main.Post(command)));
        }
        // Picking works from any page: it goes to Home first.
        if (main.Home.CanPick)
            items.Add(new("Actions", "Pick for Me", "Action", () =>
            {
                main.GoToSection(ShellSection.Home);
                main.Post(MyraCommand.PickSomething);
            }));
        Action("Refresh Library", MyraCommand.RefreshLibrary);
        Action("Pause All Downloads", MyraCommand.PauseAllDownloads);
        Action("Resume All Downloads", MyraCommand.ResumeAllDownloads);
        return items;
    }

    private void Search()
    {
        if (!IsVisible || _main is not { } main) return;
        _search?.Cancel();
        var cancellation = _search = new CancellationTokenSource();
        var query = (_query.Text ?? "").Trim();
        // Pages and actions answer at once; titles and categories follow.
        Show(query, [], [], settled: query.Length == 0);
        Searching = query.Length == 0 ? Task.CompletedTask : SearchAsync(main, query, cancellation.Token);
    }

    private async Task SearchAsync(MainViewModel main, string query, CancellationToken token)
    {
        try
        {
            await Task.Delay(70, token);
            var library = main.Entertainment.Catalogue;
            var titles = await Task.Run(() => TitleSearch.Find(query, library, TitleLimit, token), token);
            var categories = await _categories!;
            if (token.IsCancellationRequested) return;
            Show(query, titles, categories.Where(c => c.DisplayName.Contains(query, StringComparison.CurrentCultureIgnoreCase)).ToList(), settled: true);
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested)
        {
        }
        catch (Exception error)
        {
            _empty.Text = "Myra could not search: " + error.Message;
            _empty.IsVisible = true;
        }
    }

    private void Show(string query, IReadOnlyList<EntertainmentTitle> titles, IReadOnlyList<HomeCategory> categories, bool settled)
    {
        var main = _main!;
        var items = new List<QuickItem>();
        items.AddRange(titles.Select(t => new QuickItem("Titles", t.DisplayName,
            string.Join(" · ", new[] { t.Year, t.Kind == EntertainmentKind.Series ? "Series" : "Movie" }.Where(p => !string.IsNullOrEmpty(p))),
            () => _ = main.ShowDetailsAsync(t))));
        items.AddRange(categories.Select(c => new QuickItem("Categories", c.DisplayName, $"{c.Count:N0} titles",
            () => main.ShowSeeAll("category:" + c.Id, c.DisplayName, c.TitleIds))));
        items.AddRange(_fixed.Where(i => query.Length == 0 || i.Name.Contains(query, StringComparison.CurrentCultureIgnoreCase)));
        _results.ItemsSource = items;
        _results.SelectedIndex = items.Count > 0 ? 0 : -1;
        _results.IsVisible = items.Count > 0;
        _empty.IsVisible = settled && items.Count == 0;
        _empty.Text = $"Nothing in Myra matches “{query}”.";
        _ask.IsVisible = query.Length > 0;
        _ask.Content = new StackPanel
        {
            Orientation = Orientation.Horizontal, Spacing = 8,
            Children = { new TextBlock { Text = $"Ask Myra about “{query}”" }, new TextBlock { Text = "Opens unsent", Classes = { "caption" }, VerticalAlignment = VerticalAlignment.Center } },
        };
        AutomationProperties.SetName(_ask, $"Ask Myra about {query}");
    }

    private Control Row(QuickItem? item)
    {
        var grid = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto"), ColumnSpacing = 12 };
        if (item is null) return grid;
        grid.Children.Add(new TextBlock { Text = item.Name, TextTrimming = TextTrimming.CharacterEllipsis });
        var detail = new TextBlock { Text = item.Detail, Classes = { "caption" }, VerticalAlignment = VerticalAlignment.Center };
        Grid.SetColumn(detail, 1);
        grid.Children.Add(detail);
        // The group name heads its first row.
        var items = Items;
        var index = items.ToList().IndexOf(item);
        if (index > 0 && items[index - 1].Group == item.Group) return grid;
        return new StackPanel
        {
            Spacing = 4,
            Children = { new TextBlock { Text = item.Group, Classes = { "caption" }, FontWeight = FontWeight.SemiBold }, grid },
        };
    }

    private void OnKey(object? sender, KeyEventArgs e)
    {
        switch (e.Key)
        {
            case Key.Escape:
                Close();
                break;
            case Key.K when e.KeyModifiers == KeyModifiers.Control:
                Close();
                break;
            case Key.Down or Key.Up when _results.ItemCount > 0:
                _results.SelectedIndex = Math.Clamp(_results.SelectedIndex + (e.Key == Key.Down ? 1 : -1), 0, _results.ItemCount - 1);
                _results.ScrollIntoView(_results.SelectedIndex);
                break;
            // Return opens the selected result. The Ask Myra button only answers when it has focus.
            case Key.Enter when !_ask.IsFocused:
                Activate();
                break;
            default:
                return;
        }
        e.Handled = true;
    }

    private void Activate()
    {
        if (SelectedItem is not { } item) return;
        Close(restoreFocus: false);
        item.Run();
    }

    private void AskMyra()
    {
        var query = (_query.Text ?? "").Trim();
        if (_main is not { } main || query.Length == 0) return;
        Close(restoreFocus: false);
        _ = main.OpenAiAsync(AiFeature.Assistant, prompt: query);
    }
}
