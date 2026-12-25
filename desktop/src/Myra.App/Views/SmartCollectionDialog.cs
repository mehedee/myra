using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Threading;
using Myra.Core;

namespace Myra.App.Views;

/// New or Edit smart collection. Closes with true when the collection was saved.
public sealed class SmartCollectionDialog : AppDialog
{
    private sealed record Choice(string Value, string Label)
    {
        public override string ToString() => Label;
    }

    private sealed class RuleRow
    {
        public required ComboBox Field { get; init; }
        public required ComboBox Op { get; init; }
        public required ComboBox Value { get; init; }
        public required Button Remove { get; init; }
        public required Control View { get; init; }
    }

    private readonly EntertainmentStore _store;
    private readonly SmartCollection? _editing;
    private readonly List<string> _languages;
    private readonly List<string> _genres;
    private readonly List<RuleRow> _rows = [];
    private readonly TextBox _name = new() { Watermark = "Collection name" };
    private readonly StackPanel _rules = new() { Spacing = 8 };
    private readonly CheckBox _pinned = new() { Content = "Show on Home" };
    private readonly TextBlock _count = Muted("Counting…");
    private readonly TextBlock _error = Message();
    private readonly Button _add = Action("Add a rule");
    private readonly Button _save = Action("Save Collection", accent: true, isDefault: true);
    private int _counting;

    public SmartCollectionDialog(EntertainmentStore store, SmartCollection? editing)
        : base(editing is null ? "New smart collection" : "Edit smart collection", 640)
    {
        _store = store;
        _editing = editing;
        var metadata = store.Catalogue.Select(t => t.Metadata).Where(m => m is not null).ToList();
        _languages = metadata.Select(m => m!.Language).Where(l => l.Length > 0).Distinct(StringComparer.OrdinalIgnoreCase)
            .Order(StringComparer.OrdinalIgnoreCase).ToList();
        _genres = metadata.SelectMany(m => m!.Genres).Distinct(StringComparer.OrdinalIgnoreCase).Order(StringComparer.OrdinalIgnoreCase).ToList();

        _name.Text = editing?.Name ?? "My collection";
        _pinned.IsChecked = editing?.PinnedToHome ?? false;
        foreach (var rule in editing?.Rules ?? [new SmartRule(SmartField.Quality, "2160p")]) AddRow(rule);
        _add.Click += (_, _) => AddRow(new SmartRule(SmartField.Watched, "no"));
        var cancel = Action("Cancel", isCancel: true);
        cancel.Click += (_, _) => Close(false);
        _save.Click += (_, _) => Save();
        _name.TextChanged += (_, _) => Update();

        var panel = new StackPanel { Margin = new Thickness(24), Spacing = 10 };
        panel.Children.Add(Title2(Title!));
        panel.Children.Add(Muted("Updates itself whenever the library changes."));
        panel.Children.Add(_name);
        panel.Children.Add(Heading("Include titles where…"));
        panel.Children.Add(new ScrollViewer { MaxHeight = 300, Content = _rules });
        _add.HorizontalAlignment = HorizontalAlignment.Left;
        panel.Children.Add(_add);
        panel.Children.Add(_pinned);
        panel.Children.Add(_count);
        panel.Children.Add(_error);
        panel.Children.Add(ButtonRow(cancel, _save));
        Content = panel;
        Update();
    }

    private static string Label(SmartField field, string value) => field switch
    {
        SmartField.Kind => value == "series" ? "Series" : "Movie",
        SmartField.Watched => value == "yes" ? "Yes" : "No",
        SmartField.Runtime => value + " min",
        SmartField.Rating => value + "+",
        SmartField.Added => $"Last {value} days",
        _ => value,
    };

    private void AddRow(SmartRule rule)
    {
        if (_rows.Count >= SmartCollectionRules.MaximumRules) return;
        var field = new ComboBox { Width = 140 };
        var op = new ComboBox { Width = 230 };
        var value = new ComboBox { HorizontalAlignment = HorizontalAlignment.Stretch };
        var remove = Action("Remove");
        var grid = new Grid { ColumnDefinitions = new ColumnDefinitions("Auto,Auto,*,Auto"), ColumnSpacing = 8 };
        foreach (var (control, column) in new Control[] { field, op, value, remove }.Select((c, i) => (c, i)))
        {
            Grid.SetColumn(control, column);
            grid.Children.Add(control);
        }
        Avalonia.Automation.AutomationProperties.SetName(field, "Rule field");
        Avalonia.Automation.AutomationProperties.SetName(op, "Rule test");
        Avalonia.Automation.AutomationProperties.SetName(value, "Rule value");
        var row = new RuleRow { Field = field, Op = op, Value = value, Remove = remove, View = grid };
        var fields = Enum.GetValues<SmartField>().Select(f => new Choice(SmartRule.Raw(f), SmartRule.FieldTitle(f))).ToList();
        // A rule from a newer edition has a field this one does not know. It is shown and kept until changed.
        if (rule.ParsedField is null) fields.Add(new Choice(rule.Field, rule.Field));
        field.ItemsSource = fields;
        field.SelectedItem = fields.First(c => c.Value == rule.Field);
        Fill(row, rule);
        field.SelectionChanged += (_, _) =>
        {
            if (field.SelectedItem is not Choice chosen) return;
            var next = new SmartRule { Field = chosen.Value };
            Fill(row, next.ParsedField is { } known ? new SmartRule(known, "") : next);
            Update();
        };
        op.SelectionChanged += (_, _) => Update();
        value.SelectionChanged += (_, _) => Update();
        remove.Click += (_, _) =>
        {
            _rows.Remove(row);
            _rules.Children.Remove(row.View);
            Update();
        };
        _rows.Add(row);
        _rules.Children.Add(grid);
        Update();
    }

    /// The operators and values the row's field offers, with the rule's own selected.
    private void Fill(RuleRow row, SmartRule rule)
    {
        var field = rule.ParsedField;
        var ops = field is { } known
            ? SmartRule.Operators(known).Select(o => new Choice(SmartRule.Raw(o), SmartRule.OperatorTitle(o))).ToList()
            : [new Choice(rule.Op, rule.Op)];
        row.Op.ItemsSource = ops;
        row.Op.SelectedItem = ops.FirstOrDefault(c => c.Value == rule.Op) ?? ops.FirstOrDefault();
        IReadOnlyList<string> values = field switch
        {
            SmartField.Language => _languages,
            SmartField.Genre => _genres,
            { } other => SmartRule.FixedValues(other),
            null => [],
        };
        var choices = values.Select(v => new Choice(v, field is { } f ? Label(f, v) : v)).ToList();
        // A saved value the library no longer offers stays selectable.
        var current = choices.FirstOrDefault(c => string.Equals(c.Value, rule.Value, StringComparison.OrdinalIgnoreCase));
        if (current is null && rule.Value.Length > 0)
            choices.Add(current = new Choice(rule.Value, field is { } g ? Label(g, rule.Value) : rule.Value));
        row.Value.ItemsSource = choices;
        row.Value.SelectedItem = current;
    }

    private SmartCollection Draft() => new()
    {
        Id = _editing?.Id ?? _draftId,
        Name = (_name.Text ?? "").Trim(),
        PinnedToHome = _pinned.IsChecked == true,
        OtherData = _editing?.OtherData,
        Rules = _rows.Select(r => new SmartRule
        {
            Field = (r.Field.SelectedItem as Choice)?.Value ?? "",
            Op = (r.Op.SelectedItem as Choice)?.Value ?? "",
            Value = (r.Value.SelectedItem as Choice)?.Value ?? "",
        }).ToList(),
    };

    private readonly Guid _draftId = Guid.NewGuid();

    private void Update()
    {
        _add.IsEnabled = _rows.Count < SmartCollectionRules.MaximumRules;
        foreach (var row in _rows) row.Remove.IsEnabled = _rows.Count > 1;
        var draft = Draft();
        var valid = SmartCollectionRules.IsValid(draft);
        _save.IsEnabled = valid;
        Show(_error, valid ? null : "Give the collection a name and a complete rule for each row.");
        _ = CountAsync(draft);
    }

    /// Counts off the UI thread; only the latest draft reports.
    private async Task CountAsync(SmartCollection draft)
    {
        var run = ++_counting;
        if (draft.Rules.Count == 0 || !draft.Rules.All(r => r.IsValid))
        {
            _count.Text = "Complete every row to see the count.";
            return;
        }
        _count.Text = "Counting…";
        var catalogue = _store.Catalogue;
        var watched = _store.Personal.Watched;
        var count = await Task.Run(() => SmartCollectionRules.Titles(draft.Rules, catalogue, watched, DateTimeOffset.Now).Count);
        if (run == _counting) Dispatcher.UIThread.Post(() => _count.Text = $"{count:N0} {(count == 1 ? "title matches" : "titles match")} now");
    }

    private void Save()
    {
        _store.ClearError();
        if (_store.SaveSmartCollection(Draft())) Close(true);
        else Show(_error, _store.ErrorMessage ?? "The collection was not saved. Myra keeps at most 200 collections.");
    }
}
