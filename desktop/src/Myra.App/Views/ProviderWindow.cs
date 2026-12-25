using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Layout;
using Avalonia.Media;
using Myra.App.Controls;
using Myra.Core;

namespace Myra.App.Views;

/// Settings → Library → Add a Provider (macOS ProviderPicker): an address, the folders it links to,
/// a review with exclusions, then every chosen folder is verified and saved together.
public sealed class ProviderWindow : AppDialog
{
    private enum Step { Address, Pick, Review }

    private sealed record Row(DirectoryEntry Entry, int Depth);

    private readonly Action<ProviderSelection, bool> _add;
    private readonly ProviderDiscovery _service;
    private readonly TextBlock _title = Title2("Add a Provider");
    private readonly TextBlock _subtitle = new() { Classes = { "muted" }, TextTrimming = TextTrimming.CharacterEllipsis };
    private readonly TextBox _address = new() { Name = "ProviderAddress", Watermark = "https://media.example.org/", Classes = { "search" } };
    private readonly Border _body = new();
    private readonly TextBlock _problem = new() { Name = "ProviderProblem", TextWrapping = TextWrapping.Wrap, IsVisible = false, MaxLines = 4 };
    private readonly ProgressBar _spinner = new() { IsIndeterminate = true, Width = 80, Classes = { "slim" }, IsVisible = false };
    private readonly TextBlock _status = new() { Classes = { "muted" }, TextTrimming = TextTrimming.CharacterEllipsis, VerticalAlignment = VerticalAlignment.Center };
    private readonly TextBlock _count = new() { Name = "ProviderCount", Classes = { "muted" }, VerticalAlignment = VerticalAlignment.Center };
    private readonly Button _cancel = new() { Name = "ProviderCancel", Content = "Cancel", IsCancel = true };
    private readonly Button _back = new() { Name = "ProviderBack", Content = "Back" };
    private readonly Button _next = new() { Name = "ProviderNext", Classes = { "accent" }, IsDefault = true };

    private readonly TextBox _query = new() { Name = "ProviderSearch", Watermark = "Search loaded folders or servers", Classes = { "search" } };
    private readonly StackPanel _rows = new();
    private readonly ScrollViewer _scroll;
    private readonly Button _selectAll = new() { Name = "ProviderSelectAll", Content = "Select all here" };
    private readonly Button _clearAll = new() { Name = "ProviderClearAll", Content = "Clear all" };
    private readonly CheckBox _indexNow = new() { Name = "ProviderIndexNow", Content = "Start indexing after saving", IsChecked = true };

    private readonly Dictionary<Uri, List<DirectoryEntry>> _children = [];
    private readonly HashSet<Uri> _expanded = [];
    private readonly HashSet<string> _openServers = new(StringComparer.OrdinalIgnoreCase);
    private List<DirectoryEntry> _advertised = [];
    private ProviderSelection _selection = new();
    private CancellationTokenSource? _cancellation;
    private Step _step = Step.Address;
    private Uri? _base;
    private bool _other;

    public ProviderWindow(Action<ProviderSelection, bool> add, ProviderDiscovery? service = null)
        : base("Add a Provider", 680, 600, resizable: true)
    {
        _add = add;
        _service = service ?? new ProviderDiscovery();
        MinWidth = 560;
        MinHeight = 440;
        _scroll = new ScrollViewer { Content = _rows, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled };
        _problem.Bind(TextBlock.ForegroundProperty, _problem.GetResourceObservable("MyraWarnBrush"));
        Avalonia.Automation.AutomationProperties.SetName(_address, "Base URL");

        _address.TextChanged += (_, _) => UpdateButtons();
        _query.TextChanged += (_, _) => RebuildRows();
        _selectAll.Click += (_, _) =>
        {
            foreach (var server in Servers()) SetServer(server, true);
            RebuildRows();
        };
        _clearAll.Click += (_, _) =>
        {
            _selection = new ProviderSelection();
            RebuildRows();
        };
        _cancel.Click += (_, _) => Close();
        _back.Click += (_, _) =>
        {
            Show(_problem, null);
            Go(_step == Step.Review ? Step.Pick : Step.Address);
        };
        _next.Click += (_, _) =>
        {
            if (_step == Step.Review) Job = SaveAsync();
            else if (_step == Step.Address) Job = DiscoverAsync();
            else
            {
                Show(_problem, null);
                Go(Step.Review);
            }
        };
        Closed += (_, _) => _cancellation?.Cancel();

        var header = new StackPanel { Spacing = 3, Children = { _title, _subtitle } };
        var footer = new Grid { ColumnDefinitions = new ColumnDefinitions("Auto,Auto,Auto,*,Auto,Auto"), ColumnSpacing = 10 };
        Control[] parts = [_cancel, _back, _spinner, _status, _count, _next];
        for (var i = 0; i < parts.Length; i++)
        {
            Grid.SetColumn(parts[i], i);
            footer.Children.Add(parts[i]);
        }
        var root = new DockPanel { Margin = new Thickness(20) };
        DockPanel.SetDock(header, Dock.Top);
        DockPanel.SetDock(footer, Dock.Bottom);
        DockPanel.SetDock(_problem, Dock.Bottom);
        _problem.Margin = new Thickness(0, 0, 0, 10);
        _body.Margin = new Thickness(0, 14);
        root.Children.Add(header);
        root.Children.Add(footer);
        root.Children.Add(_problem);
        root.Children.Add(_body);
        Content = root;
        Go(Step.Address);
    }

    /// The running discovery, folder load or save. Checks await it.
    public Task Job { get; private set; } = Task.CompletedTask;

    private bool Busy => _cancellation is not null;

    private void Go(Step step)
    {
        _step = step;
        _title.Text = step switch { Step.Address => "Add a Provider", Step.Pick => "Choose directories", _ => "Review provider" };
        _subtitle.Text = _base?.AbsoluteUri is { } address && step != Step.Address
            ? address
            : "Connect an Apache or h5ai directory, or a page linking to directories.";
        _next.Content = step switch { Step.Address => "Discover", Step.Pick => "Review selection", _ => "Verify and save" };
        _back.IsVisible = step != Step.Address;
        _body.Child = step switch { Step.Address => AddressPage(), Step.Pick => PickPage(), _ => ReviewPage() };
        UpdateButtons();
        if (step == Step.Address) Avalonia.Threading.Dispatcher.UIThread.Post(() => _address.Focus());
    }

    private void UpdateButtons()
    {
        _back.IsEnabled = !Busy;
        _body.IsEnabled = !Busy;
        _spinner.IsVisible = Busy;
        _status.IsVisible = Busy;
        _count.IsVisible = !Busy && _step != Step.Address;
        var roots = _selection.Roots;
        var servers = roots.Select(u => u.Origin()).Distinct(StringComparer.OrdinalIgnoreCase).Count();
        _count.Text = $"{roots.Count} {(roots.Count == 1 ? "directory" : "directories")} · {servers} {(servers == 1 ? "server" : "servers")}";
        _next.IsEnabled = !Busy && (_step == Step.Address ? !string.IsNullOrWhiteSpace(_address.Text) : roots.Count > 0);
    }

    // ---------- Pages ----------

    private Control AddressPage() => new StackPanel
    {
        Spacing = 10,
        Children =
        {
            Detach(_address),
            Muted("Discovery reads this page. Other servers are contacted only when you open a folder or verify your choices."),
        },
    };

    private Control PickPage()
    {
        var here = _advertised.Count(e => SameServer(e.Url.Origin(), _base!.Origin()));
        var others = _advertised.Select(e => e.Url.Origin()).Distinct(StringComparer.OrdinalIgnoreCase)
            .Count(o => !SameServer(o, _base!.Origin()));
        var location = new SegmentedControl<bool>([(false, $"This server · {here}"), (true, $"Other servers · {others}")], _other, value =>
        {
            _other = value;
            _query.Text = "";
            RebuildRows();
        }) { HorizontalAlignment = HorizontalAlignment.Left };
        var tools = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto,Auto"), ColumnSpacing = 8 };
        Control[] parts = [Detach(_query), Detach(_selectAll), Detach(_clearAll)];
        for (var i = 0; i < parts.Length; i++)
        {
            Grid.SetColumn(parts[i], i);
            tools.Children.Add(parts[i]);
        }
        var top = new StackPanel
        {
            Spacing = 8,
            Margin = new Thickness(0, 0, 0, 8),
            Children = { location, tools, Muted("Select a server for all listed folders. Expand a folder to load its subdirectories.") },
        };
        var page = new DockPanel();
        DockPanel.SetDock(top, Dock.Top);
        page.Children.Add(top);
        page.Children.Add(new Border { Classes = { "group" }, Child = Detach(_scroll) });
        RebuildRows();
        return page;
    }

    private Control ReviewPage()
    {
        var list = new StackPanel { Spacing = 6, Margin = new Thickness(12) };
        var roots = _selection.Roots;
        foreach (var server in roots.Select(u => u.Origin()).Distinct(StringComparer.OrdinalIgnoreCase).Order(StringComparer.OrdinalIgnoreCase))
        {
            list.Children.Add(Heading(server));
            foreach (var url in roots.Where(u => SameServer(u.Origin(), server)))
            {
                list.Children.Add(new SelectableTextBlock { Text = PathText(url), TextWrapping = TextWrapping.Wrap });
                foreach (var skip in _selection.Excluded(url))
                    list.Children.Add(new SelectableTextBlock
                    {
                        Text = "Exclude " + PathText(skip),
                        Classes = { "muted" },
                        Margin = new Thickness(24, 0, 0, 0),
                        TextWrapping = TextWrapping.Wrap,
                    });
            }
        }
        var intro = Muted("Each directory becomes a source. Myra checks every selection before saving.");
        intro.Margin = new Thickness(0, 0, 0, 8);
        var page = new DockPanel();
        DockPanel.SetDock(intro, Dock.Top);
        var toggle = Detach(_indexNow);
        DockPanel.SetDock(toggle, Dock.Bottom);
        page.Children.Add(intro);
        page.Children.Add(toggle);
        page.Children.Add(new Border { Classes = { "group" }, Child = new ScrollViewer { Content = list, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled } });
        return page;
    }

    /// Controls that keep their state are moved between rebuilt pages.
    private static T Detach<T>(T control) where T : Control
    {
        switch (control.Parent)
        {
            case Panel panel: panel.Children.Remove(control); break;
            case Decorator decorator: decorator.Child = null; break;
        }
        return control;
    }

    // ---------- Folder list ----------

    private static bool SameServer(string left, string right) => string.Equals(left, right, StringComparison.OrdinalIgnoreCase);

    private static string PathText(Uri url) => Uri.UnescapeDataString(url.AbsolutePath);

    private List<string> Servers() => _advertised.Select(e => e.Url.Origin()).Distinct(StringComparer.OrdinalIgnoreCase)
        .Where(o => !SameServer(o, _base!.Origin()) == _other)
        .Order(NaturalStringComparer.Instance).ToList();

    private List<DirectoryEntry> LinksOf(string server) => _advertised.Where(e => SameServer(e.Url.Origin(), server)).ToList();

    private void SetServer(string server, bool selected)
    {
        foreach (var link in LinksOf(server)) _selection.Set(link.Url, selected);
    }

    private List<Row> Visible(IEnumerable<DirectoryEntry> links, string server, string query)
    {
        var result = new List<Row>();
        var seen = new HashSet<Uri>();
        void Append(DirectoryEntry item, int depth)
        {
            if (!seen.Add(item.Url)) return;
            if (query.Length == 0 || server.Contains(query, StringComparison.CurrentCultureIgnoreCase)
                || item.Name.Contains(query, StringComparison.CurrentCultureIgnoreCase)
                || PathText(item.Url).Contains(query, StringComparison.CurrentCultureIgnoreCase))
                result.Add(new Row(item, depth));
            if ((_expanded.Contains(item.Url) || query.Length > 0) && _children.TryGetValue(item.Url, out var children))
                foreach (var child in children) Append(child, depth + 1);
        }
        foreach (var link in links) Append(link, 0);
        return result;
    }

    private void RebuildRows()
    {
        if (_step != Step.Pick) return;
        var focused = (FocusManager?.GetFocusedElement() as Control)?.Tag as string;
        var offset = _scroll.Offset;
        var query = (_query.Text ?? "").Trim();
        var servers = Servers();
        _rows.Children.Clear();
        if (servers.Count == 0) _rows.Children.Add(new TextBlock { Text = "No links on this tab.", Margin = new Thickness(12) });
        foreach (var server in servers)
        {
            var links = LinksOf(server);
            var rows = Visible(links, server, query);
            if (query.Length > 0 && rows.Count == 0) continue;
            _rows.Children.Add(ServerHeader(server, links, query.Length == 0));
            if (query.Length > 0 || _openServers.Contains(server))
                foreach (var row in rows) _rows.Children.Add(FolderRow(row.Entry, row.Depth));
        }
        _selectAll.IsEnabled = query.Length == 0 && servers.Count > 0;
        _scroll.Offset = offset;
        UpdateButtons();
        if (focused is not null && _rows.Children.OfType<Grid>().SelectMany(g => g.Children).FirstOrDefault(c => c.Tag as string == focused) is { } again)
            Avalonia.Threading.Dispatcher.UIThread.Post(() => again.Focus());
    }

    private Button Chevron(bool open, string name, string tag, Action toggle)
    {
        var button = new Button
        {
            Content = new TextBlock { Text = open ? "▾" : "▸", FontSize = 14 },
            Background = Brushes.Transparent,
            Padding = new Thickness(4, 2),
            MinWidth = 24,
            Tag = tag,
        };
        Avalonia.Automation.AutomationProperties.SetName(button, name);
        button.Click += (_, _) => toggle();
        return button;
    }

    private static CheckBox Check(string name, string tag, bool selected, bool mixed, Action<bool> set)
    {
        var box = new CheckBox { IsChecked = mixed ? null : selected, MinWidth = 0, Tag = tag, VerticalAlignment = VerticalAlignment.Center };
        Avalonia.Automation.AutomationProperties.SetName(box, name);
        // The model decides the next state; the list is rebuilt from it.
        box.Click += (_, _) => set(mixed || !selected);
        return box;
    }

    private static Grid Line(params Control[] parts)
    {
        var line = new Grid { ColumnDefinitions = new ColumnDefinitions("Auto,Auto,*,Auto"), ColumnSpacing = 8 };
        for (var i = 0; i < parts.Length; i++)
        {
            Grid.SetColumn(parts[i], i);
            line.Children.Add(parts[i]);
        }
        return line;
    }

    private Control ServerHeader(string server, List<DirectoryEntry> links, bool canToggle)
    {
        var count = links.Count(l => _selection.Includes(l.Url) && !_selection.Partial(l.Url));
        var full = count == links.Count;
        var mixed = !full && links.Any(l => _selection.Includes(l.Url) || _selection.Partial(l.Url));
        var chevron = Chevron(_openServers.Contains(server), "Toggle " + server, "toggle:" + server, () =>
        {
            if (!_openServers.Add(server)) _openServers.Remove(server);
            RebuildRows();
        });
        chevron.IsEnabled = canToggle;
        var check = Check(server, "check:" + server, full, mixed, selected =>
        {
            SetServer(server, selected);
            RebuildRows();
        });
        var line = Line(chevron, check,
            new TextBlock { Text = server, FontWeight = FontWeight.SemiBold, VerticalAlignment = VerticalAlignment.Center, TextTrimming = TextTrimming.CharacterEllipsis },
            new TextBlock
            {
                Text = mixed ? $"Partial · {links.Count} links" : $"{count} / {links.Count} selected",
                Classes = { "muted" },
                VerticalAlignment = VerticalAlignment.Center,
            });
        line.Margin = new Thickness(10, 8);
        return line;
    }

    private Control FolderRow(DirectoryEntry entry, int depth)
    {
        var url = entry.Url;
        var open = _expanded.Contains(url);
        var mixed = _selection.Partial(url);
        var selected = _selection.Includes(url);
        var chevron = Chevron(open, "Browse " + entry.Name, "browse:" + url.AbsoluteUri, () => Job = ExpandAsync(url));
        chevron.IsEnabled = !(_children.TryGetValue(url, out var known) && known.Count == 0);
        var check = Check(entry.Name, "folder:" + url.AbsoluteUri, selected, mixed, value =>
        {
            _selection.Set(url, value);
            RebuildRows();
        });
        var text = new StackPanel
        {
            VerticalAlignment = VerticalAlignment.Center,
            Children =
            {
                new TextBlock { Text = entry.Name, TextTrimming = TextTrimming.CharacterEllipsis },
                new TextBlock { Text = PathText(url), Classes = { "caption" }, TextTrimming = TextTrimming.CharacterEllipsis },
            },
        };
        ToolTip.SetTip(text, url.AbsoluteUri);
        var line = Line(chevron, check, text, new TextBlock
        {
            Text = known is null ? "" : $"{known.Count} folders",
            Classes = { "caption" },
            VerticalAlignment = VerticalAlignment.Center,
        });
        line.Margin = new Thickness(28 + Math.Min(depth, 6) * 18, 5, 12, 5);
        return line;
    }

    // ---------- Work ----------

    private async Task RunAsync(string message, Func<CancellationToken, Task> action)
    {
        if (Busy) return;
        var cancellation = _cancellation = new CancellationTokenSource();
        _status.Text = message;
        Show(_problem, null);
        UpdateButtons();
        try
        {
            await action(cancellation.Token);
        }
        catch (Exception error)
        {
            // Closing the window cancels; anything else is shown with what was being done.
            if (!cancellation.IsCancellationRequested)
                Show(_problem, $"{_status.Text} — {(error is OperationCanceledException ? "The server did not respond in time." : error.Message)}");
        }
        finally
        {
            _cancellation = null;
            cancellation.Dispose();
            UpdateButtons();
        }
    }

    private Task DiscoverAsync() => RunAsync("Discovering directories", async token =>
    {
        var url = ProviderDiscovery.Address(_address.Text ?? "");
        _advertised = await _service.LoadAsync(url, portal: true, token);
        _base = url;
        var origin = url.Origin();
        _other = !_advertised.Any(e => SameServer(e.Url.Origin(), origin));
        _openServers.Clear();
        _openServers.Add(origin);
        if (_advertised.Select(e => e.Url.Origin()).Where(o => !SameServer(o, origin)).Order(StringComparer.Ordinal).FirstOrDefault() is { } first)
            _openServers.Add(first);
        _children.Clear();
        _expanded.Clear();
        _query.Text = "";
        _selection = new ProviderSelection();
        Go(Step.Pick);
    });

    private Task ExpandAsync(Uri url)
    {
        if (Busy) return Task.CompletedTask;
        if (_expanded.Remove(url) || (_children.ContainsKey(url) && _expanded.Add(url)))
        {
            RebuildRows();
            return Task.CompletedTask;
        }
        return RunAsync("Loading " + url.AbsoluteUri, async token =>
        {
            _children[url] = await _service.LoadAsync(url, cancellationToken: token);
            _expanded.Add(url);
            RebuildRows();
        });
    }

    private Task SaveAsync() => RunAsync("Checking sources", async token =>
    {
        var roots = _selection.Roots;
        for (var i = 0; i < roots.Count; i++)
        {
            _status.Text = $"Checking {i + 1} of {roots.Count} · {roots[i].AbsoluteUri}";
            await _service.LoadAsync(roots[i], cancellationToken: token);
        }
        token.ThrowIfCancellationRequested();
        _status.Text = "Saving sources";
        _add(_selection, _indexNow.IsChecked == true);
        Close();
    });
}
