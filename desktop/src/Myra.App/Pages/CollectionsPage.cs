using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Myra.App.Chrome;
using Myra.App.Controls;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;

namespace Myra.App.Pages;

/// Watch Now > Collections: smart collections, which follow their rules, and the personal collections.
public sealed class CollectionsPage : LibraryPage
{
    private readonly StackPanel _overview = new() { Spacing = 14, Margin = new Thickness(26, 10, 26, 30) };
    private readonly ScrollViewer _overviewScroll = new() { HorizontalScrollBarVisibility = Avalonia.Controls.Primitives.ScrollBarVisibility.Disabled };
    private readonly Grid _detail = new() { RowDefinitions = new RowDefinitions("Auto,*"), IsVisible = false };
    private readonly StackPanel _detailHeader = new() { Spacing = 6, Margin = new Thickness(26, 10, 26, 12) };
    private readonly TitleGrid _grid = new() { Margin = new Thickness(26, 0, 10, 0) };
    private readonly Panel _detailEmpty = new();
    private string _overviewKey = "";
    private string _detailKey = "";

    /// The open smart or personal collection; null shows the list.
    public Guid? Opened { get; private set; }

    public TitleGrid Grid => _grid;

    public void Open(Guid? id)
    {
        Opened = id;
        _detailKey = "";
        Request();
    }

    protected override bool IsShown(MainViewModel main) => main.IsCollections;

    protected override void Attach()
    {
        _overviewScroll.Content = _overview;
        _detail.Children.Add(_detailHeader);
        Avalonia.Controls.Grid.SetRow(_grid, 1);
        _detail.Children.Add(_grid);
        Avalonia.Controls.Grid.SetRow(_detailEmpty, 1);
        _detail.Children.Add(_detailEmpty);
        var root = new Panel();
        root.Children.Add(_overviewScroll);
        root.Children.Add(_detail);
        Content = root;
    }

    protected override void OnMainPropertyChanged(string name)
    {
        if (name == nameof(MainViewModel.CollectionsQuery)) Request();
    }

    protected override void OnCommand(MyraCommand command)
    {
        if (command == MyraCommand.NewSmartCollection) _ = EditAsync(null);
    }

    protected override async Task RefreshAsync()
    {
        var store = Main.Entertainment;
        var catalogue = store.Catalogue;
        var personal = store.Personal;
        var smart = store.SmartCollections;
        var shelves = await Task.Run(() => SmartCollectionRules.Shelves(smart, catalogue, personal.Watched, DateTimeOffset.Now));
        var mine = personal.Collections;
        var openedSmart = shelves.FirstOrDefault(s => s.Collection.Id == Opened);
        var openedMine = openedSmart is null ? mine.FirstOrDefault(c => c.Id == Opened) : null;
        if (openedSmart is null && openedMine is null) Opened = null;
        _overviewScroll.IsVisible = Opened is null;
        _detail.IsVisible = Opened is not null;
        var query = Main.CollectionsQuery.Trim();
        if (openedSmart is not null)
            DrawDetail(openedSmart.Collection.Name, SmartCollectionRules.Summary(openedSmart.Collection.Rules), openedSmart.Titles, query,
                "Titles appear here when they match every rule.");
        else if (openedMine is not null)
            DrawDetail(openedMine.Name, "A personal collection. Add titles from their menu or details page.",
                catalogue.Where(t => openedMine.TitleIds.Contains(t.Id)).ToList(), query, "Add titles from their menu or details page.");
        else DrawOverview(shelves, mine, catalogue, query);
    }

    private void DrawOverview(
        IReadOnlyList<SmartShelf> shelves, IReadOnlyList<EntertainmentCollection> mine, IReadOnlyList<EntertainmentTitle> catalogue, string query)
    {
        bool Matches(string name) => query.Length == 0 || name.Contains(query, StringComparison.CurrentCultureIgnoreCase);
        var ids = catalogue.Select(t => t.Id).ToHashSet(StringComparer.Ordinal);
        var personalCards = mine.Where(c => Matches(c.Name)).Select(c => (Collection: c, Count: c.TitleIds.Count(ids.Contains))).ToList();
        var smartCards = shelves.Where(s => Matches(s.Collection.Name)).ToList();
        var key = string.Join('\n', smartCards.Select(s => $"{s.Collection.Id}\t{s.Collection.Name}\t{s.Titles.Count}\t{s.Collection.PinnedToHome}\t{SmartCollectionRules.Summary(s.Collection.Rules)}")
            .Concat(personalCards.Select(c => $"{c.Collection.Id}\t{c.Collection.Name}\t{c.Count}"))) + "\n" + query;
        if (key == _overviewKey) return;
        _overviewKey = key;
        _overview.Children.Clear();
        _overview.Children.Add(Text("Smart collections update themselves whenever the library changes. Pin the ones you like to Home.", style: "muted"));

        var cards = new WrapPanel { ItemSpacing = 12, LineSpacing = 12 };
        foreach (var shelf in smartCards) cards.Children.Add(SmartCard(shelf));
        if (smartCards.Count == 0)
            cards.Children.Add(Text(query.Length > 0 ? "No smart collection matches the search." : "No smart collections. Create one with New Collection.", style: "muted"));
        _overview.Children.Add(cards);

        var heading = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto"), Margin = new Thickness(0, 8, 0, 0) };
        heading.Children.Add(Text("Personal collections", 15, FontWeight.SemiBold));
        var manage = Button("Manage…", () => Main.Home.ManageCollectionsCommand.Execute(null), name: "Manage personal collections");
        Avalonia.Controls.Grid.SetColumn(manage, 1);
        heading.Children.Add(manage);
        _overview.Children.Add(heading);
        var personal = new WrapPanel { ItemSpacing = 12, LineSpacing = 12 };
        foreach (var (collection, count) in personalCards)
        {
            var stack = CardHeading(collection.Name, count, "Titles you chose", pinned: false);
            stack.Children.Add(Button("Open", () => Open(collection.Id), name: "Open " + collection.Name));
            personal.Children.Add(Card(stack));
        }
        if (personalCards.Count == 0)
            personal.Children.Add(Text(query.Length > 0 ? "No personal collection matches the search." : "No personal collections yet.", style: "muted"));
        _overview.Children.Add(personal);
    }

    private static Border Card(Control content) => new() { Classes = { "panel" }, Padding = new Thickness(16, 14), Width = 300, Child = content };

    private static StackPanel CardHeading(string name, int count, string summary, bool pinned)
    {
        var stack = new StackPanel { Spacing = 6 };
        var title = Text(name, 15, FontWeight.SemiBold);
        title.MaxLines = 1;
        title.TextTrimming = TextTrimming.CharacterEllipsis;
        stack.Children.Add(title);
        stack.Children.Add(Text($"{count:N0} {(count == 1 ? "title" : "titles")}" + (pinned ? " · Shown on Home" : ""), 12, style: "muted"));
        var rules = Text(summary, 12, style: "muted");
        rules.MaxLines = 2;
        rules.MinHeight = 34;
        rules.TextTrimming = TextTrimming.CharacterEllipsis;
        stack.Children.Add(rules);
        return stack;
    }

    private Border SmartCard(SmartShelf shelf)
    {
        var collection = shelf.Collection;
        var stack = CardHeading(collection.Name, shelf.Titles.Count, SmartCollectionRules.Summary(collection.Rules), collection.PinnedToHome);
        var actions = new WrapPanel { ItemSpacing = 6, LineSpacing = 6 };
        actions.Children.Add(Button("Open", () => Open(collection.Id), name: "Open " + collection.Name));
        actions.Children.Add(Button("Edit", () => _ = EditAsync(collection), name: "Edit " + collection.Name));
        actions.Children.Add(Button(collection.PinnedToHome ? "Unpin" : "Pin to Home",
            () => Saved(Main.Entertainment.SetSmartCollectionPinned(collection.Id, !collection.PinnedToHome)),
            name: (collection.PinnedToHome ? "Unpin " : "Pin to Home ") + collection.Name));
        var more = new Button { Classes = { "iconbtn" }, Content = ShellIcon.Create("IconMore") };
        Avalonia.Automation.AutomationProperties.SetName(more, "More actions for " + collection.Name);
        var delete = new MenuItem { Header = "Delete Collection" };
        delete.Click += (_, _) => _ = DeleteAsync(collection);
        more.Flyout = new MenuFlyout { Items = { delete } };
        actions.Children.Add(more);
        stack.Children.Add(actions);
        return Card(stack);
    }

    private void DrawDetail(string name, string summary, IReadOnlyList<EntertainmentTitle> titles, string query, string emptyMessage)
    {
        var shown = query.Length == 0 ? titles
            : titles.Where(t => t.DisplayName.Contains(query, StringComparison.CurrentCultureIgnoreCase)).ToList();
        // Watched and watchlist marks are part of the cards.
        var personal = Main.Entertainment.Personal;
        var key = $"{Opened}|{name}|{summary}|{query}\n" + string.Join('\n', shown.Select(t =>
            $"{t.Id}\t{t.DisplayName}\t{t.PosterUrl}\t{personal.Watched.Contains(t.Id)}\t{personal.Watchlist.Contains(t.Id)}"));
        if (key == _detailKey) return;
        _detailKey = key;
        _detailHeader.Children.Clear();
        var back = Button("‹ Collections", () => Open(null), name: "Back to Collections");
        _detailHeader.Children.Add(back);
        _detailHeader.Children.Add(Text(name, 22, FontWeight.SemiBold));
        _detailHeader.Children.Add(Text($"{titles.Count:N0} {(titles.Count == 1 ? "title" : "titles")} · {summary}", 12, style: "muted"));
        _grid.Show(Main.Home, shown);
        _grid.IsVisible = shown.Count > 0;
        _detailEmpty.Children.Clear();
        if (shown.Count == 0)
            _detailEmpty.Children.Add(Empty("IconStack", "No titles match yet", query.Length > 0 ? "No title matches the search." : emptyMessage));
    }

    private void Saved(bool saved)
    {
        if (!saved) Main.ErrorMessage = Main.Entertainment.ErrorMessage ?? "The collection was not saved.";
    }

    private async Task EditAsync(SmartCollection? collection)
    {
        if (TopLevel.GetTopLevel(this) is not Window owner) return;
        await new SmartCollectionDialog(Main.Entertainment, collection).ShowDialog<bool>(owner);
    }

    private async Task DeleteAsync(SmartCollection collection)
    {
        if (Main.Confirm is { } confirm && !await confirm($"Delete the collection “{collection.Name}”? Titles and files stay in your library.")) return;
        Saved(Main.Entertainment.DeleteSmartCollection(collection.Id));
    }
}
