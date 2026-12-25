using System.Collections.ObjectModel;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Myra.Core;

namespace Myra.App.HomeUi;

/// Customise Home (macOS CustomiseHomeSheet): show or hide, pin and reorder the automatic shelves. Each
/// choice is saved as it is made. Rows keep their instances while the store changes, so focus stays put.
public sealed partial class CustomiseHomeViewModel : ObservableObject, IDisposable
{
    private readonly EntertainmentStore _store;

    public CustomiseHomeViewModel(EntertainmentStore store)
    {
        _store = store;
        _store.Changed += OnChanged;
        Recommendations = ViewModels.HomeViewModel.DiscoveryGroups.Select(g => new DiscoveryGroupRow(this, g.Id, g.Name)).ToList();
        Load();
    }

    /// Show or hide the recommendation rows.
    public IReadOnlyList<DiscoveryGroupRow> Recommendations { get; }

    public ObservableCollection<CustomiseHomeRow> Rows { get; } = [];
    /// Tonight (show or hide only), then the sections that can move.
    public ObservableCollection<HomeSectionRow> Sections { get; } = [];
    public bool HasRows => Rows.Count > 0;
    public bool IsEmpty => Rows.Count == 0;
    public string Heading => "Customise Home";
    public string Subtitle => $"Choose the sections of Home and their order. Pinned categories come first; a category with fewer than {HomeCategoryRules.MinimumTitleCount} titles gets its own shelf only when pinned.";
    public string EmptyText => "A category appears once a title matches it.";

    private void OnChanged(object? sender, EventArgs e) => Avalonia.Threading.Dispatcher.UIThread.Post(Load);

    private void Load()
    {
        var arranged = _store.ArrangedHomeCategories();
        var existing = Rows.ToDictionary(r => r.Id);
        for (var i = 0; i < arranged.Count; i++)
        {
            var item = arranged[i];
            if (!existing.TryGetValue(item.Id, out var row)) row = new CustomiseHomeRow(this, item.Id);
            row.Update(item, i, arranged.Count);
            var at = Rows.IndexOf(row);
            if (at < 0) Rows.Insert(i, row);
            else if (at != i) Rows.Move(at, i);
        }
        while (Rows.Count > arranged.Count) Rows.RemoveAt(Rows.Count - 1);
        var hidden = _store.HomeCategoryPreferences.Hidden;
        foreach (var group in Recommendations) group.Update(!hidden.Contains(group.Id));
        LoadSections();
        OnPropertyChanged(nameof(HasRows));
        OnPropertyChanged(nameof(IsEmpty));
    }

    private void LoadSections()
    {
        var preferences = _store.HomeCategoryPreferences;
        var arranged = preferences.ArrangedSections().Prepend(HomeSection.Tonight).ToList();
        var existing = Sections.ToDictionary(r => r.Id);
        for (var i = 0; i < arranged.Count; i++)
        {
            var section = arranged[i];
            if (!existing.TryGetValue(section.Id, out var row)) row = new HomeSectionRow(this, section);
            row.Update(!preferences.HiddenSections.Contains(section.Id), i > 1, i > 0 && i < arranged.Count - 1);
            var at = Sections.IndexOf(row);
            if (at < 0) Sections.Insert(i, row);
            else if (at != i) Sections.Move(at, i);
        }
    }

    internal void SetSectionHidden(string id, bool hidden) => _store.SetHomeSectionHidden(id, hidden);
    internal void MoveSection(string id, int offset) => _store.MoveHomeSection(id, offset);

    internal void SetHidden(string id, bool hidden) => _store.SetHomeCategoryHidden(id, hidden);
    internal void SetPinned(string id, bool pinned) => _store.SetHomeCategoryPinned(id, pinned);
    internal void Move(string id, int destination) => _store.MoveHomeCategory(id, destination);

    [RelayCommand] private void RestoreDefaults() => _store.ResetHomeCategories();

    public void Dispose() => _store.Changed -= OnChanged;
}

public sealed partial class CustomiseHomeRow(CustomiseHomeViewModel owner, string id) : ObservableObject
{
    private bool _updating;
    private int _index;

    public string Id => id;
    [ObservableProperty] private string _name = "";
    [ObservableProperty] private string _detail = "";
    [ObservableProperty] private bool _isShown = true;
    [ObservableProperty] [NotifyPropertyChangedFor(nameof(PinTip), nameof(PinName))] private bool _isPinned;
    [ObservableProperty] private bool _canMoveUp;
    [ObservableProperty] private bool _canMoveDown;
    [ObservableProperty] private double _rowOpacity = 1;

    public string PinTip => IsPinned ? $"Unpin {Name}" : "Pin to the top of Home";
    public string PinName => IsPinned ? $"Unpin {Name}" : $"Pin {Name}";
    public string ShowTip => $"Show {Name} on Home";
    public string UpTip => $"Move {Name} up";
    public string DownTip => $"Move {Name} down";

    internal void Update(ArrangedHomeCategory item, int index, int count)
    {
        _updating = true;
        Name = item.Category.DisplayName;
        Detail = $"{item.Category.Count} titles • {item.Category.Rule}";
        IsShown = !item.IsHidden;
        IsPinned = item.IsPinned;
        RowOpacity = item.IsHidden ? 0.55 : 1;
        _index = index;
        CanMoveUp = index > 0;
        CanMoveDown = index < count - 1;
        _updating = false;
        OnPropertyChanged(nameof(ShowTip));
        OnPropertyChanged(nameof(UpTip));
        OnPropertyChanged(nameof(DownTip));
    }

    partial void OnIsShownChanged(bool value)
    {
        if (!_updating) owner.SetHidden(Id, !value);
    }

    [RelayCommand] private void TogglePin() => owner.SetPinned(Id, !IsPinned);
    [RelayCommand(CanExecute = nameof(CanMoveUp))] private void MoveUp() => owner.Move(Id, _index - 1);
    [RelayCommand(CanExecute = nameof(CanMoveDown))] private void MoveDown() => owner.Move(Id, _index + 1);

    partial void OnCanMoveUpChanged(bool value) => MoveUpCommand.NotifyCanExecuteChanged();
    partial void OnCanMoveDownChanged(bool value) => MoveDownCommand.NotifyCanExecuteChanged();
}

public sealed partial class DiscoveryGroupRow(CustomiseHomeViewModel owner, string id, string name) : ObservableObject
{
    private bool _updating;
    public string Id => id;
    public string Name => name;
    public string ShowTip => $"Show {name} on Home";
    [ObservableProperty] private bool _isShown = true;

    internal void Update(bool shown)
    {
        _updating = true;
        IsShown = shown;
        _updating = false;
    }

    partial void OnIsShownChanged(bool value)
    {
        if (!_updating) owner.SetHidden(id, !value);
    }
}

public sealed partial class HomeSectionRow(CustomiseHomeViewModel owner, HomeSection section) : ObservableObject
{
    private bool _updating;
    public string Id => section.Id;
    public string Name => section.Title;
    public string Detail => section.Detail;
    public bool CanMove => section.Id != HomeSection.Tonight.Id;
    public string ShowTip => $"Show {Name} on Home";
    public string UpTip => $"Move {Name} up";
    public string DownTip => $"Move {Name} down";
    [ObservableProperty] private bool _isShown = true;
    [ObservableProperty] private bool _canMoveUp;
    [ObservableProperty] private bool _canMoveDown;

    internal void Update(bool shown, bool up, bool down)
    {
        _updating = true;
        (IsShown, CanMoveUp, CanMoveDown) = (shown, up, down);
        _updating = false;
    }

    partial void OnIsShownChanged(bool value)
    {
        if (!_updating) owner.SetSectionHidden(Id, !value);
    }

    [RelayCommand(CanExecute = nameof(CanMoveUp))] private void MoveUp() => owner.MoveSection(Id, -1);
    [RelayCommand(CanExecute = nameof(CanMoveDown))] private void MoveDown() => owner.MoveSection(Id, 1);
    partial void OnCanMoveUpChanged(bool value) => MoveUpCommand.NotifyCanExecuteChanged();
    partial void OnCanMoveDownChanged(bool value) => MoveDownCommand.NotifyCanExecuteChanged();
}
