using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Templates;
using Avalonia.Layout;
using Avalonia.Media;
using Myra.App.Chrome;
using Myra.App.Controls;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.Pages;

/// Library > Needs Attention: titles that need a decision. The list is virtualized, because a large library
/// can put thousands of titles here.
public sealed class AttentionPage : LibraryPage
{
    private readonly ContentControl _tabs = new();
    private readonly TextBlock _count = Text("", 12, style: "muted");
    private readonly Panel _empty = new();
    private readonly ListBox _list = new() { Background = Brushes.Transparent };
    private AttentionKind _kind = AttentionKind.Unmatched;
    private List<AttentionItem> _items = [];
    private Dictionary<AttentionKind, int> _counts = [];
    private string _shownKey = "";
    private string _tabsKey = "";
    private bool _working;

    public IReadOnlyList<AttentionItem> Items => _items;
    /// The virtualized list (for checks).
    public ListBox List => _list;
    public AttentionKind Kind => _kind;

    public void ShowKind(AttentionKind kind)
    {
        _kind = kind;
        Draw();
    }

    protected override bool IsShown(MainViewModel main) => main.IsAttention;

    protected override void Attach()
    {
        _list.ItemTemplate = new FuncDataTemplate<AttentionItem>((item, _) => item is null ? new Panel() : Row(item), supportsRecycling: false);
        var header = new Grid { ColumnDefinitions = new ColumnDefinitions("Auto,*"), ColumnSpacing = 12, Margin = new Thickness(26, 10, 26, 10) };
        header.Children.Add(_tabs);
        _count.HorizontalAlignment = HorizontalAlignment.Right;
        _count.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(_count, 1);
        header.Children.Add(_count);
        var footer = Text("Accepting a match saves a correction for that title. Original files are never renamed or moved.", 11, style: "muted");
        footer.Margin = new Thickness(26, 8, 26, 14);
        var grid = new Grid { RowDefinitions = new RowDefinitions("Auto,*,Auto") };
        grid.Children.Add(header);
        _list.Margin = new Thickness(20, 0);
        Grid.SetRow(_list, 1);
        grid.Children.Add(_list);
        Grid.SetRow(_empty, 1);
        grid.Children.Add(_empty);
        Grid.SetRow(footer, 2);
        grid.Children.Add(footer);
        Content = grid;
    }

    protected override void OnMainPropertyChanged(string name)
    {
        if (name == nameof(MainViewModel.AttentionQuery)) Draw();
    }

    protected override void OnCommand(MyraCommand command)
    {
        if (command == MyraCommand.AcceptConfidentMatches) _ = AcceptConfidentAsync();
    }

    protected override async Task RefreshAsync()
    {
        var catalogue = Main.Entertainment.Catalogue;
        var corrections = Main.Entertainment.Personal.MatchCorrections;
        var items = await Task.Run(() => AttentionAnalysis.Items(catalogue, corrections));
        _items = items;
        _counts = items.GroupBy(i => i.Kind).ToDictionary(g => g.Key, g => g.Count());
        Main.ConfidentMatchCount = items.Count(i => i.IsConfident);
        Draw();
    }

    private void Draw()
    {
        var query = Main.AttentionQuery.Trim();
        var shown = _items.Where(i => i.Kind == _kind && (query.Length == 0
            || i.DisplayName.Contains(query, StringComparison.CurrentCultureIgnoreCase)
            || i.FileNames.Any(f => f.Contains(query, StringComparison.CurrentCultureIgnoreCase)))).ToList();

        var tabsKey = string.Join(',', Enum.GetValues<AttentionKind>().Select(k => _counts.GetValueOrDefault(k)));
        if (tabsKey != _tabsKey)
        {
            _tabsKey = tabsKey;
            _tabs.Content = new SegmentedControl<AttentionKind>(
                Enum.GetValues<AttentionKind>().Select(k => (k, $"{AttentionAnalysis.KindTitle(k)} {_counts.GetValueOrDefault(k):N0}")),
                _kind, ShowKind);
        }
        // The tab control follows a kind chosen from code.
        if (_tabs.Content is SegmentedControl<AttentionKind> control) control.Selection = _kind;
        _count.Text = $"{_items.Count:N0} {(_items.Count == 1 ? "item" : "items")} across all tabs";

        // A rebuilt list scrolls to the top, so keep it while nothing a row shows has changed.
        var key = $"{_kind}|{query}|" + string.Join('\n', shown.Select(i => $"{i.TitleId}\t{i.DisplayName}\t{i.Note}\t{i.FileNames.Count}"));
        if (key != _shownKey)
        {
            _shownKey = key;
            _list.ItemsSource = shown;
        }
        _list.IsVisible = shown.Count > 0;
        _empty.Children.Clear();
        if (shown.Count == 0)
            _empty.Children.Add(_items.Count == 0
                ? Empty("IconCheckCircle", "All clear", "Nothing to fix in your library.")
                : Empty("IconCheckCircle", "Nothing to fix in this tab.", query.Length > 0 ? "No item matches the search." : "Other tabs may have items."));
    }

    private Control Row(AttentionItem item)
    {
        var grid = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto"), ColumnSpacing = 14, Margin = new Thickness(0, 6) };
        var body = new StackPanel { Spacing = 3, VerticalAlignment = VerticalAlignment.Center };
        var name = Text(item.DisplayName, weight: FontWeight.SemiBold);
        name.MaxLines = 1;
        name.TextTrimming = TextTrimming.CharacterEllipsis;
        body.Children.Add(name);
        // A series can hold hundreds of files; a row names the first ones.
        var files = Text(string.Join(" · ", item.FileNames.Take(6)), 12, style: "muted");
        files.MaxLines = 2;
        files.TextTrimming = TextTrimming.CharacterEllipsis;
        body.Children.Add(files);
        var facts = string.Join(", ", item.SourceNames);
        if (item.Guess is { } guess)
            facts += $" · Best guess: {guess.Title}{(guess.Year is null ? "" : $" ({guess.Year})")} · {guess.Confidence}% sure";
        body.Children.Add(Text(facts, 12, style: "muted"));
        body.Children.Add(Text(item.Note, 12));
        grid.Children.Add(body);

        var actions = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6, VerticalAlignment = VerticalAlignment.Center };
        switch (item.Kind)
        {
            case AttentionKind.Unmatched:
            case AttentionKind.WrongMatch:
                if (item.Guess?.Year is not null)
                    actions.Children.Add(Button("Accept", () => _ = AcceptAsync(item), accent: true, name: "Accept " + item.DisplayName));
                actions.Children.Add(Button("Choose…", () => _ = ChooseAsync(item), name: "Choose a match for " + item.DisplayName));
                break;
            case AttentionKind.MissingPoster:
                actions.Children.Add(Button("Fetch Poster", () => _ = FetchPosterAsync(item), name: "Fetch poster for " + item.DisplayName));
                break;
            default:
                var keep = new Button { Content = "Keep Best…" };
                Avalonia.Automation.AutomationProperties.SetName(keep, "Keep best for " + item.DisplayName);
                keep.Click += (_, _) => ShowQualities(keep, item);
                actions.Children.Add(keep);
                break;
        }
        Grid.SetColumn(actions, 1);
        grid.Children.Add(actions);
        return grid;
    }

    private EntertainmentTitle? Title(string id) => Main.Entertainment.Catalogue.FirstOrDefault(t => t.Id == id);

    public async Task AcceptAsync(AttentionItem item)
    {
        if (item.Guess is not { } guess || _working) return;
        if (await AcceptAllAsync([(item.TitleId, guess)]) == 1) Main.ShowToast($"Accepted {item.DisplayName}.");
    }

    public async Task AcceptConfidentAsync()
    {
        if (_working) return;
        var matches = AttentionAnalysis.ConfidentItems(_items).Select(i => (i.TitleId, i.Guess!)).ToList();
        if (matches.Count == 0)
        {
            Main.ShowToast("No confident matches to accept.");
            return;
        }
        var accepted = await AcceptAllAsync(matches);
        if (accepted < 0) return;
        Main.ShowToast(accepted == matches.Count
            ? $"Accepted {accepted:N0} confident {(accepted == 1 ? "match" : "matches")}."
            : $"Accepted {accepted:N0} of {matches.Count:N0} confident matches. The rest were not saved: the library keeps at most 100,000 file corrections.");
    }

    /// Returns how many titles were saved, or -1 when the profile could not be written.
    private async Task<int> AcceptAllAsync(IReadOnlyList<(string, AttentionGuess)> matches)
    {
        _working = true;
        try
        {
            var store = Main.Entertainment;
            store.ClearError();
            var accepted = await store.AcceptMatchesAsync(matches);
            if (store.ErrorMessage is { } error)
            {
                Main.ErrorMessage = error;
                return accepted > 0 ? accepted : -1;
            }
            return accepted;
        }
        finally
        {
            _working = false;
            Request();
        }
    }

    private async Task ChooseAsync(AttentionItem item)
    {
        if (Title(item.TitleId) is not { } title || TopLevel.GetTopLevel(this) is not Window owner) return;
        await Main.Dialogs.ShowCorrectMatchAsync(owner, title);
    }

    private async Task FetchPosterAsync(AttentionItem item)
    {
        var store = Main.Entertainment;
        if (store.IsEnriching)
        {
            Main.ShowToast("Myra is already looking up details. Try again in a moment.");
            return;
        }
        store.ClearError();
        Main.ShowToast("Looking up details…");
        await store.EnrichTitleAsync(item.TitleId);
        if (store.ErrorMessage is { } error) Main.ErrorMessage = error;
        else if (Title(item.TitleId) is { PosterUrl: null }) Main.ShowToast($"TMDB has no poster for {item.DisplayName}.");
    }

    private void ShowQualities(Button anchor, AttentionItem item)
    {
        if (Title(item.TitleId) is not { } title) return;
        var qualities = BestVersionPicker.Ranked(title.Versions).Select(v => BestVersionPicker.Height(v)).Where(h => h > 0).Distinct()
            .Select(h => h + "p").ToList();
        var menu = new MenuFlyout();
        foreach (var quality in qualities)
        {
            var entry = new MenuItem { Header = "Always use " + quality };
            entry.Click += (_, _) => SetQuality(title, quality);
            menu.Items.Add(entry);
        }
        if (qualities.Count == 0)
            menu.Items.Add(new MenuItem { Header = "No quality in the file names. Choose a file when you play.", IsEnabled = false });
        menu.ShowAt(anchor);
    }

    private void SetQuality(EntertainmentTitle title, string quality)
    {
        if (Main.Entertainment.SetTitleQuality(title.Id, quality)) Main.ShowToast($"{title.DisplayName} now plays {quality}.");
        else Main.ErrorMessage = Main.Entertainment.ErrorMessage;
    }
}
