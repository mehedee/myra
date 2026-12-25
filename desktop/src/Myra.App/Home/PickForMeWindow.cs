using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Layout;
using Avalonia.Media;
using Myra.Core;

namespace Myra.App.HomeUi;

/// The Pick for Me window. Ctrl+D suggests another title and Escape closes it. It returns the title to play.
public sealed class PickForMeWindow : Window
{
    private readonly PickForMeViewModel _pick;

    public PickForMeWindow(PickForMeViewModel pick)
    {
        _pick = pick;
        Title = "Pick for Me";
        Width = 720;
        Height = 440;
        MinWidth = 560;
        MinHeight = 400;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;
        if (Application.Current?.TryGetResource("IconMovie", null, out _) == true)
            Icon = new WindowIcon(Avalonia.Platform.AssetLoader.Open(new Uri("avares://Myra/Assets/Myra.ico")));
        pick.PlayRequested += title => Close(title);
        pick.CloseRequested += () => Close(null);
        pick.DetailsRequested += title =>
        {
            Details = title;
            Close(null);
        };
        pick.PropertyChanged += (_, _) => Build();
        KeyDown += OnKey;
        Build();
    }

    /// Set when the user chose Details: the caller opens them after this window has closed.
    public EntertainmentTitle? Details { get; private set; }
    public PickForMeViewModel Pick => _pick;

    private void OnKey(object? sender, KeyEventArgs e)
    {
        if (e.Key == Key.Escape) Close(null);
        else if (e.Key == Key.D && e.KeyModifiers == KeyModifiers.Control && _pick.CanSuggestAnother) _pick.SuggestAnotherCommand.Execute(null);
        else return;
        e.Handled = true;
    }

    private void Build()
    {
        var focused = (FocusManager?.GetFocusedElement() as Control)?.Name;
        Content = _pick.HasPick ? PickContent() : EmptyContent();
        NameScope.SetNameScope((Control)Content!, new NameScope());
        var buttons = ((Panel)Content!).Children.OfType<WrapPanel>().SelectMany(p => p.Children.OfType<Button>()).ToList();
        var next = buttons.FirstOrDefault(b => b.Name == focused) ?? buttons.FirstOrDefault(b => b.IsDefault);
        if (next is not null) Avalonia.Threading.Dispatcher.UIThread.Post(() => next.Focus(NavigationMethod.Tab));
    }

    private DockPanel PickContent()
    {
        var panel = new DockPanel { Margin = new Thickness(24) };
        var buttons = Buttons();
        var play = Action("PickPlayButton", _pick.PlayLabel, _pick.PlayCommand);
        play.IsDefault = true;
        play.Classes.Add("accent");
        var another = Action("SuggestAnotherButton", "Suggest Another", _pick.SuggestAnotherCommand);
        ToolTip.SetTip(another, _pick.AnotherTip);
        var notTonight = Action("PickNotTonightButton", "Not Tonight", _pick.NotTonightCommand);
        ToolTip.SetTip(notTonight, "Hide this title until tomorrow");
        buttons.Children.AddRange([play, another, Action("PickDetailsButton", "Details", _pick.DetailsCommand), notTonight,
            Action("PickCloseButton", "Close", _pick.CloseCommand)]);
        panel.Children.Add(buttons);

        var title = _pick.Title!;
        var poster = new ArtworkView
        {
            Name = "PickPoster", Title = title.DisplayName, Width = 190, Height = 285, DecodeWidth = 380,
            Candidates = ArtworkResolver.PosterCandidates(title), VerticalAlignment = VerticalAlignment.Top, Margin = new Thickness(0, 0, 20, 0),
        };
        DockPanel.SetDock(poster, Dock.Left);
        panel.Children.Add(poster);

        var text = new StackPanel { Spacing = 8 };
        text.Children.Add(Text("PickScope", _pick.From, 12, 0.7));
        var name = Text("PickTitle", _pick.Name, 24, 1);
        name.FontWeight = FontWeight.Bold;
        name.MaxLines = 2;
        text.Children.Add(name);
        text.Children.Add(Text("PickFacts", _pick.Facts, 12, 0.7));
        foreach (var reason in _pick.Reasons)
        {
            var row = new DockPanel();
            var check = new PathIcon
            {
                Data = Application.Current?.TryGetResource("IconCheck", null, out var geometry) == true ? geometry as Geometry : null,
                Width = 12, Height = 12, Margin = new Thickness(0, 3, 8, 0), VerticalAlignment = VerticalAlignment.Top,
            };
            DockPanel.SetDock(check, Dock.Left);
            row.Children.Add(check);
            row.Children.Add(new TextBlock { Text = reason, FontSize = 13, TextWrapping = TextWrapping.Wrap, Classes = { "pickReason" } });
            text.Children.Add(row);
        }
        if (_pick.Plot.Length > 0)
        {
            var plot = Text("PickPlot", _pick.Plot, 13, 0.85);
            plot.MaxLines = 3;
            text.Children.Add(plot);
        }
        if (_pick.HasWrapped) text.Children.Add(Text("PickWrapped", _pick.WrappedText, 12, 0.7));
        panel.Children.Add(new ScrollViewer { Content = text });
        return panel;
    }

    private DockPanel EmptyContent()
    {
        var panel = new DockPanel { Margin = new Thickness(24) };
        var buttons = Buttons();
        if (_pick.CanBringBack) buttons.Children.Add(Action("BringBackButton", "Bring Back “Not Tonight” Titles", _pick.BringBackCommand));
        if (_pick.CanResetFilters) buttons.Children.Add(Action("ResetFiltersButton", "Reset Home Filters", _pick.ResetFiltersCommand));
        var close = Action("PickCloseButton", "Close", _pick.CloseCommand);
        close.IsDefault = true;
        buttons.Children.Add(close);
        buttons.HorizontalAlignment = HorizontalAlignment.Center;
        panel.Children.Add(buttons);
        var text = new StackPanel { Spacing = 12, VerticalAlignment = VerticalAlignment.Center, MaxWidth = 460 };
        var heading = Text("PickEmptyTitle", "Nothing left to suggest", 20, 1);
        heading.FontWeight = FontWeight.SemiBold;
        heading.TextAlignment = TextAlignment.Center;
        var detail = Text("PickEmptyText", _pick.EmptyText, 13, 0.7);
        detail.TextAlignment = TextAlignment.Center;
        text.Children.AddRange([heading, detail]);
        panel.Children.Add(text);
        return panel;
    }

    private static WrapPanel Buttons()
    {
        var panel = new WrapPanel { ItemSpacing = 8, LineSpacing = 8, Margin = new Thickness(0, 16, 0, 0), HorizontalAlignment = HorizontalAlignment.Right };
        DockPanel.SetDock(panel, Dock.Bottom);
        return panel;
    }

    private static Button Action(string name, string text, System.Windows.Input.ICommand command) => new() { Name = name, Content = text, Command = command };

    private static TextBlock Text(string name, string text, double size, double opacity) =>
        new() { Name = name, Text = text, FontSize = size, Opacity = opacity, TextWrapping = TextWrapping.Wrap, TextTrimming = TextTrimming.CharacterEllipsis };

    /// The named control in the current content (for checks).
    public T? Find<T>(string name) where T : Control =>
        Avalonia.VisualTree.VisualExtensions.GetVisualDescendants(this).OfType<T>().FirstOrDefault(c => c.Name == name);
}
