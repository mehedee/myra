using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Controls.Shapes;
using Avalonia.Input;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Threading;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.HomeUi;

/// Draws the Tonight line: blocks as wide as their minutes, the "Finish by" handle and a list view.
/// Everything works with the keyboard: blocks are buttons with a menu, and the handle takes Left and Right
/// (a quarter hour), Home, End and Delete (any time).
public sealed class TonightLineView : UserControl
{
    private const double BlockHeight = 96, Gap = 3;

    private readonly StackPanel _root = new() { Spacing = 10 };
    private readonly TextBlock _headline = new() { Name = "TonightHeadline", FontSize = 20, FontWeight = FontWeight.SemiBold, VerticalAlignment = VerticalAlignment.Center };
    private readonly Button _pick = Chip("TonightPickButton", "Pick for Me");
    private readonly Button _shuffle = Chip("TonightShuffleButton", "Shuffle");
    private readonly Button _list = Chip("TonightListButton", "List");
    private readonly Button _more = new() { Name = "TonightMoreButton", Classes = { "hchip" } };
    private readonly ContentControl _body = new();
    private readonly Canvas _canvas = new() { Name = "TonightCanvas", Height = BlockHeight + 40 };
    private readonly Button _handle = new() { Name = "FinishHandle", Classes = { "hchip" }, Cursor = new Cursor(StandardCursorType.SizeWestEast) };
    private readonly DispatcherTimer _timer = new() { Interval = TimeSpan.FromSeconds(30) };
    private TonightLineViewModel? _line;
    private bool _dragging;

    /// A title on the line or in the list. It stays on the page while only the clock moves, so its picture is
    /// loaded once and it keeps the focus.
    private sealed class BlockView(TonightBlock block, string key)
    {
        public TonightBlock Block { get; set; } = block;
        public string Key { get; } = key;
        public double Width { get; init; }
        public Button? Button { get; set; }
        public TextBlock? Start { get; set; }
        public TextBlock? Timing { get; set; }
    }

    private readonly List<BlockView> _blocks = [], _rows = [];
    private readonly Rectangle _free = new() { Height = BlockHeight, RadiusX = 8, RadiusY = 8, Name = "FreeTime" };
    private StackPanel? _listPanel;
    private Control? _emptyPanel;
    private string _listKey = "", _emptyKey = "";
    private ComboBox? _finishPicker;
    private List<DateTimeOffset> _pickerTimes = [];

    private static string KeyOf(TonightBlock block) =>
        $"{block.Id}|{block.Minutes}|{block.Start}|{block.IsResume}|{block.Title.DisplayName}|"
        + string.Join(' ', ArtworkResolver.BackdropCandidates(block.Title).Select(c => c.Url));

    public TonightLineView()
    {
        _more.Content = new PathIcon { Data = Icon("IconMore"), Width = 13, Height = 13 };
        Avalonia.Automation.AutomationProperties.SetName(_more, "Tonight options");
        var buttons = new WrapPanel { ItemSpacing = 6, LineSpacing = 6, HorizontalAlignment = HorizontalAlignment.Right };
        buttons.Children.AddRange([_pick, _shuffle, _list, _more]);
        var header = new DockPanel();
        DockPanel.SetDock(_headline, Dock.Left);
        header.Children.Add(_headline);
        header.Children.Add(buttons);
        _root.Children.Add(header);
        _root.Children.Add(_body);
        Content = _root;

        _pick.Click += (_, _) => _line?.Home.PickSomethingCommand.Execute(null);
        _shuffle.Click += (_, _) => _line?.Shuffle();
        _list.Click += (_, _) => _line?.ToggleList();
        _more.Click += (_, _) => ShowMenu(_more, MoreItems());
        _canvas.SizeChanged += (_, _) => Draw();
        _handle.KeyDown += OnHandleKey;
        _handle.ContextRequested += (_, e) =>
        {
            ShowMenu(_handle, FinishItems());
            e.Handled = true;
        };
        _handle.AddHandler(PointerPressedEvent, (_, e) =>
        {
            if (!e.GetCurrentPoint(_handle).Properties.IsLeftButtonPressed) return;
            _dragging = true;
            _handle.Focus();
            e.Pointer.Capture(_handle);
        }, handledEventsToo: true);
        _handle.AddHandler(PointerMovedEvent, (_, e) =>
        {
            if (_dragging && _line is { } line && _canvas.Bounds.Width > 0)
                line.SetFinishBy(TonightPlanner.Snap(line.Now(), e.GetPosition(_canvas).X / Scale));
        }, handledEventsToo: true);
        _handle.AddHandler(PointerReleasedEvent, (_, e) =>
        {
            _dragging = false;
            e.Pointer.Capture(null);
        }, handledEventsToo: true);
        _timer.Tick += (_, _) =>
        {
            _line?.Tick();
            _line?.Home.Tonight.RefreshClock();
        };
        DataContextChanged += (_, _) => Attach(DataContext as TonightLineViewModel);
    }

    private double Scale => _canvas.Bounds.Width / TonightPlanner.LineMinutes;

    private void Attach(TonightLineViewModel? line)
    {
        if (_line is not null) _line.Changed -= Draw;
        _line = line;
        if (line is null) return;
        line.Changed += Draw;
        Draw();
    }

    protected override void OnAttachedToVisualTree(VisualTreeAttachmentEventArgs e)
    {
        base.OnAttachedToVisualTree(e);
        _timer.Start();
        _line?.Tick();
    }

    protected override void OnDetachedFromVisualTree(VisualTreeAttachmentEventArgs e)
    {
        base.OnDetachedFromVisualTree(e);
        _timer.Stop();
    }

    /// Redraws from the plan. The focused block or handle keeps the focus.
    private void Draw()
    {
        if (_line is not { } line) return;
        var focused = TopLevel.GetTopLevel(this)?.FocusManager?.GetFocusedElement() as Control;
        var focusTag = focused is Button { Tag: string tag } && _body.Content is Control body && Inside(focused, body) ? tag : null;
        var hadHandle = ReferenceEquals(focused, _handle);
        _headline.Text = line.Headline;
        _list.Content = line.IsList ? "Line" : "List";
        if (line.IsEmpty)
        {
            var key = string.Join('|', line.EmptyTitle, line.EmptyDetail, line.FinishBy, line.Mood, line.OffersMetadata, line.Home.IsEnriching);
            if (_emptyPanel is null || key != _emptyKey) _emptyPanel = EmptyState(line);
            _emptyKey = key;
            if (!ReferenceEquals(_body.Content, _emptyPanel)) _body.Content = _emptyPanel;
            return;
        }
        if (line.IsList) DrawList(line);
        else
        {
            if (!ReferenceEquals(_body.Content, _canvas)) _body.Content = _canvas;
            DrawCanvas(line);
        }
        if (hadHandle && !line.IsList) _handle.Focus(NavigationMethod.Tab);
        else if (focusTag is not null)
            Dispatcher.UIThread.Post(() => (_body.Content as Panel)?.Children.OfType<Button>().FirstOrDefault(b => focusTag.Equals(b.Tag))?.Focus(NavigationMethod.Tab));
    }

    private static bool Inside(Control control, Control parent)
    {
        for (var current = control as StyledElement; current is not null; current = current.Parent)
            if (ReferenceEquals(current, parent)) return true;
        return false;
    }

    private void DrawCanvas(TonightLineViewModel line)
    {
        var width = _canvas.Bounds.Width;
        if (width <= 0) return;
        var plan = line.Plan;
        var scale = Scale;
        // Blocks that did not change stay where they are, in order: the free time first, then the blocks.
        var views = plan.Blocks.Select(block =>
        {
            var blockWidth = Math.Max(8, block.Minutes * scale - Gap);
            var key = KeyOf(block);
            return _blocks.FirstOrDefault(v => v.Key == key && Math.Abs(v.Width - blockWidth) < 0.01) is { } kept
                ? (View: kept, Block: block) : (View: Block(block, key, blockWidth), Block: block);
        }).ToList();
        var stay = views.Select(v => (Control)v.View.Button!).Append(_free).Append(_handle).ToHashSet();
        for (var i = _canvas.Children.Count - 1; i >= 0; i--)
            if (!stay.Contains(_canvas.Children[i])) _canvas.Children.RemoveAt(i);
        _free.Width = width;
        _free.Fill ??= Hatch();
        if (!_canvas.Children.Contains(_free)) _canvas.Children.Insert(0, _free);
        for (var i = 0; i < views.Count; i++)
        {
            var (view, block) = views[i];
            view.Block = block;
            Label(view, plan);
            Canvas.SetLeft(view.Button!, block.Start * scale);
            if (!_canvas.Children.Contains(view.Button!)) _canvas.Children.Insert(i + 1, view.Button!);
        }
        _blocks.Clear();
        _blocks.AddRange(views.Select(v => v.View));
        if (!_canvas.Children.Contains(_handle)) _canvas.Children.Add(_handle);
        AddTick("Now", 0, width);
        for (var tick = TonightPlanner.HalfHour(plan.Now); (tick - plan.Now).TotalMinutes <= TonightPlanner.LineMinutes; tick = tick.AddMinutes(30))
        {
            var x = (tick - plan.Now).TotalMinutes * scale;
            // Labels that would run into "Now" or past the end are left out.
            if (x > 44 && x < width - 34) AddTick(TonightLineViewModel.Clock(tick), x, width);
        }
        var limit = plan.Limit * scale;
        var marker = new Rectangle { Width = 2, Height = BlockHeight + 6, Fill = Brush("MyraAccentBrush"), IsVisible = plan.HasLimit };
        Canvas.SetLeft(marker, Math.Min(width - 2, limit));
        _canvas.Children.Add(marker);
        _handle.Content = line.FinishBy is { } finish ? $"Finish by {TonightLineViewModel.Clock(finish)}" : "Finish any time";
        Avalonia.Automation.AutomationProperties.SetName(_handle, (string)_handle.Content);
        ToolTip.SetTip(_handle, "Drag, or press Left and Right, to set when you want to finish");
        _handle.Measure(Size.Infinity);
        Canvas.SetLeft(_handle, Math.Clamp(limit - _handle.DesiredSize.Width / 2, 0, Math.Max(0, width - _handle.DesiredSize.Width)));
        Canvas.SetTop(_handle, BlockHeight + 16);
    }

    private void AddTick(string text, double x, double width)
    {
        var label = new TextBlock { Text = text, FontSize = 10.5, Foreground = Brush("MyraText3Brush"), Classes = { "tick" } };
        Canvas.SetLeft(label, Math.Min(x, width - 30));
        Canvas.SetTop(label, BlockHeight + 2);
        _canvas.Children.Add(label);
    }

    private BlockView Block(TonightBlock block, string key, double width)
    {
        var view = new BlockView(block, key) { Width = width };
        var title = block.Title;
        var picture = new ArtworkView { Title = title.DisplayName, DecodeWidth = 360, ShowLabel = false, Candidates = ArtworkResolver.BackdropCandidates(title) };
        var panel = new Panel();
        panel.Children.Add(picture);
        var duration = MyraRecommender.Duration(block.Minutes) + (block.IsResume && width > 60 ? " left" : "");
        if (width >= 70)
        {
            var labels = new StackPanel { Margin = new Thickness(8, 4), Spacing = 1 };
            labels.Children.Add(White(title.DisplayName, 12.5, FontWeight.SemiBold));
            var timing = White(duration, 11, FontWeight.Normal);
            if (width >= 170) view.Timing = timing;
            labels.Children.Add(timing);
            panel.Children.Add(new Border { Background = new SolidColorBrush(Color.FromArgb(176, 0, 0, 0)), VerticalAlignment = VerticalAlignment.Bottom, Child = labels });
        }
        else if (width >= 34)
            panel.Children.Add(new Border
            {
                Background = new SolidColorBrush(Color.FromArgb(176, 0, 0, 0)), VerticalAlignment = VerticalAlignment.Bottom,
                Child = White(duration, 10, FontWeight.Normal),
            });
        var button = new Button
        {
            Classes = { "tile", "tonightBlock" }, Width = width, Height = BlockHeight, Tag = title.Id, ClipToBounds = true,
            Content = new Border { CornerRadius = new CornerRadius(8), ClipToBounds = true, Child = panel },
            Opacity = width < 34 ? 0.35 : 1,
        };
        view.Button = button;
        button.Click += (_, _) => _ = _line!.Home.PlayTitleAsync(view.Block.Title);
        button.ContextRequested += (_, e) =>
        {
            ShowMenu(button, BlockItems(view.Block));
            e.Handled = true;
        };
        return view;
    }

    /// The parts of a block that follow the clock.
    private static void Label(BlockView view, TonightPlan plan)
    {
        var block = view.Block;
        var ends = TonightLineViewModel.Clock(plan.At(block.End));
        var left = block.IsResume ? " left" : "";
        if (view.Timing is not null) view.Timing.Text = $"{MyraRecommender.Duration(block.Minutes)}{left} · ends {ends}";
        var label = $"{block.Title.DisplayName}, {MyraRecommender.Duration(block.Minutes)}{left}, ends {ends}";
        Avalonia.Automation.AutomationProperties.SetName(view.Button!, label);
        ToolTip.SetTip(view.Button!, label + "\n" + string.Join("\n", block.Reasons));
    }

    private static TextBlock White(string text, double size, FontWeight weight) => new()
    {
        Text = text, FontSize = size, FontWeight = weight, Foreground = Brushes.White, TextTrimming = TextTrimming.CharacterEllipsis,
    };

    /// The menu of a block: Play or Resume, Details, Trailer, Not Tonight and why it is here.
    public IReadOnlyList<Control> BlockItems(TonightBlock block)
    {
        var home = _line!.Home;
        var title = block.Title;
        var items = new List<Control>
        {
            Item(block.IsResume ? "Resume" : "Play", () => _ = home.PlayTitleAsync(title)),
            Item("Details", () => _ = home.ShowDetailsAsync(title)),
        };
        if (title.Metadata?.TrailerUrl is not null) items.Add(Item("Trailer", () => home.OpenTrailer(title)));
        items.Add(Item("Not Tonight", () => home.NotTonight(title.Id)));
        if (block.Reasons.Count > 0) items.Add(new Separator());
        items.AddRange(block.Reasons.Select(reason => new MenuItem { Header = reason, IsEnabled = false }));
        return items;
    }

    /// The finish times, then "Finish Any Time".
    public IReadOnlyList<Control> FinishItems() =>
    [
        .. TonightPlanner.FinishTimes(_line!.Now()).Select(t => Item($"Finish by {TonightLineViewModel.Clock(t)}", () => _line.SetFinishBy(t))),
        new Separator(),
        Item("Finish Any Time", () => _line.SetFinishBy(null)),
    ];

    public IReadOnlyList<Control> MoreItems()
    {
        var line = _line!;
        var home = line.Home;
        var items = new List<Control>();
        if (line.FinishBy is not null) items.Add(Item("Clear Finish Time", () => line.SetFinishBy(null)));
        items.Add(Item("Bring Back “Not Tonight” Titles", home.BringBackNotTonight));
        if (line.Plan.UnknownRuntime > 0)
            items.Add(new MenuItem { Header = $"{line.Plan.UnknownRuntime:N0} titles left out: running time unknown", IsEnabled = false });
        items.Add(new Separator());
        items.Add(Item("Customise Home…", () => home.CustomiseCommand.Execute(null)));
        items.Add(Item("Hide This Line", () => home.SetSectionHidden(HomeSection.Tonight.Id, true)));
        return items;
    }

    private static MenuItem Item(string header, Action action)
    {
        var item = new MenuItem { Header = header };
        item.Click += (_, _) => action();
        return item;
    }

    private static void ShowMenu(Control anchor, IEnumerable<Control> items) => HomeMenus.Show(anchor, items);

    private void OnHandleKey(object? sender, KeyEventArgs e)
    {
        if (_line is not { } line) return;
        var times = TonightPlanner.FinishTimes(line.Now());
        switch (e.Key)
        {
            case Key.Left or Key.Down: line.Nudge(-1); break;
            case Key.Right or Key.Up: line.Nudge(1); break;
            case Key.Home: line.SetFinishBy(times[0]); break;
            case Key.End or Key.Delete or Key.Back: line.SetFinishBy(null); break;
            default: return;
        }
        e.Handled = true;
    }

    private void DrawList(TonightLineViewModel line)
    {
        var plan = line.Plan;
        var key = string.Join('\n', plan.Blocks.Select(KeyOf));
        if (_listPanel is null || key != _listKey)
        {
            _listKey = key;
            _rows.Clear();
            _finishPicker = null;
            _listPanel = new StackPanel { Spacing = 6, Name = "TonightList" };
            foreach (var block in plan.Blocks) _listPanel.Children.Add(ListRow(block));
        }
        for (var i = 0; i < _rows.Count; i++)
        {
            var (row, block) = (_rows[i], plan.Blocks[i]);
            row.Block = block;
            row.Start!.Text = TonightLineViewModel.Clock(plan.At(block.Start));
            row.Timing!.Text = $"{MyraRecommender.Duration(block.Minutes)}{(block.IsResume ? " left" : "")} · ends {TonightLineViewModel.Clock(plan.At(block.End))}";
        }
        DrawPicker(line, _listPanel);
        if (!ReferenceEquals(_body.Content, _listPanel)) _body.Content = _listPanel;
    }

    /// The Finish by choices move on every quarter hour. An open drop-down is left alone.
    private void DrawPicker(TonightLineViewModel line, StackPanel panel)
    {
        if (_finishPicker?.IsDropDownOpen == true) return;
        var times = TonightPlanner.FinishTimes(line.Now()).ToList();
        if (line.FinishBy is { } chosen && !times.Contains(chosen)) times.Insert(0, chosen);
        var selected = line.FinishBy is { } finish ? times.IndexOf(finish) + 1 : 0;
        if (_finishPicker is not null && times.SequenceEqual(_pickerTimes) && _finishPicker.SelectedIndex == selected) return;
        _pickerTimes = times;
        var hadFocus = _finishPicker?.IsKeyboardFocusWithin == true;
        var choices = new ComboBox
        {
            Name = "FinishByPicker", MinWidth = 120, ItemsSource = times.Select(TonightLineViewModel.Clock).Prepend("Any time").ToList(), SelectedIndex = selected,
        };
        Avalonia.Automation.AutomationProperties.SetName(choices, "Finish by");
        choices.SelectionChanged += (_, _) =>
        {
            var index = choices.SelectedIndex;
            if (index >= 0) line.SetFinishBy(index == 0 ? null : times[index - 1]);
        };
        var picker = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        picker.Children.Add(new TextBlock { Text = "Finish by", VerticalAlignment = VerticalAlignment.Center });
        picker.Children.Add(choices);
        if (_finishPicker is not null) panel.Children.RemoveAt(0);
        panel.Children.Insert(0, picker);
        _finishPicker = choices;
        if (hadFocus) Dispatcher.UIThread.Post(() => choices.Focus(NavigationMethod.Tab));
    }

    private Grid ListRow(TonightBlock block)
    {
        var title = block.Title;
        var view = new BlockView(block, "")
        {
            Start = new TextBlock { VerticalAlignment = VerticalAlignment.Center, Width = 44 },
            Timing = new TextBlock { VerticalAlignment = VerticalAlignment.Center, Foreground = Brush("MyraText2Brush") },
        };
        _rows.Add(view);
        var row = new Grid { ColumnDefinitions = new ColumnDefinitions("Auto,Auto,*,Auto,Auto"), ColumnSpacing = 10, Classes = { "tonightRow" } };
        var still = new ArtworkView { Title = title.DisplayName, Width = 80, Height = 45, ShowLabel = false, DecodeWidth = 160, Candidates = ArtworkResolver.BackdropCandidates(title) };
        var name = new Button { Classes = { "link" }, Content = new TextBlock { Text = title.DisplayName, TextTrimming = TextTrimming.CharacterEllipsis }, VerticalAlignment = VerticalAlignment.Center };
        name.Click += (_, _) => _ = _line!.Home.ShowDetailsAsync(view.Block.Title);
        var play = new Button { Classes = { "hchip" }, Content = block.IsResume ? "Resume" : "Play", VerticalAlignment = VerticalAlignment.Center };
        Avalonia.Automation.AutomationProperties.SetName(play, $"{play.Content} {title.DisplayName}");
        play.Click += (_, _) => _ = _line!.Home.PlayTitleAsync(view.Block.Title);
        Control[] cells = [view.Start, still, name, view.Timing, play];
        for (var i = 0; i < cells.Length; i++)
        {
            Grid.SetColumn(cells[i], i);
            row.Children.Add(cells[i]);
        }
        row.ContextRequested += (_, e) =>
        {
            ShowMenu(row, BlockItems(view.Block));
            e.Handled = true;
        };
        return row;
    }

    private Control EmptyState(TonightLineViewModel line)
    {
        var panel = new StackPanel { Spacing = 6, Name = "TonightEmpty", Margin = new Thickness(0, 8) };
        panel.Children.Add(new TextBlock { Name = "TonightEmptyTitle", Text = line.EmptyTitle, FontWeight = FontWeight.SemiBold, TextWrapping = TextWrapping.Wrap });
        panel.Children.Add(new TextBlock { Name = "TonightEmptyDetail", Text = line.EmptyDetail, Foreground = Brush("MyraText2Brush"), TextWrapping = TextWrapping.Wrap });
        var buttons = new WrapPanel { ItemSpacing = 6, LineSpacing = 6 };
        if (line.FinishBy is not null)
        {
            var extend = Chip("ExtendButton", "Extend by 30 Min");
            extend.Click += (_, _) => line.Extend();
            var clear = Chip("ClearFinishButton", "Clear Finish Time");
            clear.Click += (_, _) => line.SetFinishBy(null);
            buttons.Children.AddRange([extend, clear]);
        }
        else if (line.Mood is { } mood)
        {
            var any = Chip("AnyMoodButton", "Any Mood");
            any.Click += (_, _) => line.Home.ToggleMood(mood);
            buttons.Children.Add(any);
        }
        if (line.OffersMetadata)
        {
            // A network request: only ever on this click.
            var update = Chip("TonightMetadataButton", line.Home.IsEnriching ? "Updating Metadata…" : "Update Metadata");
            update.IsEnabled = !line.Home.IsEnriching;
            update.Click += (_, _) =>
            {
                update.IsEnabled = false;
                update.Content = "Updating Metadata…";
                line.Home.UpdateMetadataCommand.Execute(null);
            };
            buttons.Children.Add(update);
        }
        panel.Children.Add(buttons);
        return panel;
    }

    private static Button Chip(string name, string text) => new() { Name = name, Content = text, Classes = { "hchip" } };

    private IBrush Brush(string key) =>
        this.TryFindResource(key, ActualThemeVariant, out var value) && value is IBrush brush ? brush : Brushes.Gray;

    private static Geometry? Icon(string key) =>
        Application.Current?.TryGetResource(key, null, out var value) == true ? value as Geometry : null;

    /// Diagonal lines for the time that is still free.
    private IBrush Hatch() => new LinearGradientBrush
    {
        StartPoint = new RelativePoint(0, 0, RelativeUnit.Absolute),
        EndPoint = new RelativePoint(7, 7, RelativeUnit.Absolute),
        SpreadMethod = GradientSpreadMethod.Repeat,
        GradientStops =
        [
            new GradientStop(Color.FromArgb(46, 128, 128, 128), 0), new GradientStop(Color.FromArgb(46, 128, 128, 128), 0.25),
            new GradientStop(Color.FromArgb(14, 128, 128, 128), 0.25), new GradientStop(Color.FromArgb(14, 128, 128, 128), 1),
        ],
    };
}
