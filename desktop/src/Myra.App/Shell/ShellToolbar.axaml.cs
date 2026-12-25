using Avalonia.Controls;
using Avalonia.Input;
using Myra.App.ViewModels;
using Myra.Core;

namespace Myra.App.Chrome;

/// The unified toolbar. The More menu is rebuilt each time it opens, so every item shows the availability
/// the current page gives it (a disabled item shows its reason as a tooltip).
public partial class ShellToolbar : UserControl
{
    public ShellToolbar()
    {
        InitializeComponent();
        var more = new MenuFlyout { Placement = Avalonia.Controls.PlacementMode.BottomEdgeAlignedRight };
        more.Opening += (_, _) => Rebuild(more);
        MoreButton.Flyout = more;
    }

    private MainViewModel? ViewModel => DataContext as MainViewModel;

    public void FocusSearch()
    {
        SearchBox.Focus();
        SearchBox.SelectAll();
    }

    /// The items of the More menu for the current page, for checks.
    public IReadOnlyList<MenuItem> BuildMoreItems()
    {
        var more = (MenuFlyout)MoreButton.Flyout!;
        Rebuild(more);
        return more.Items.OfType<MenuItem>().ToList();
    }

    private void Rebuild(MenuFlyout menu)
    {
        menu.Items.Clear();
        if (ViewModel is not { } vm) return;

        MenuItem Command(MyraCommand command, string? title = null)
        {
            var availability = vm.Availability(command);
            var item = new MenuItem
            {
                Header = title ?? MyraCommands.Title(command),
                IsEnabled = availability.IsEnabled,
                InputGesture = Gesture(command),
            };
            if (availability.Reason is { } reason)
            {
                ToolTip.SetTip(item, reason);
                ToolTip.SetShowOnDisabled(item, true);
            }
            item.Click += (_, _) => vm.Post(command);
            return item;
        }
        MenuItem Action(string header, Action run, bool enabled = true)
        {
            var item = new MenuItem { Header = header, IsEnabled = enabled };
            item.Click += (_, _) => run();
            return item;
        }

        // Go to: Home, Sources, Downloaded, Transfers (Ctrl+1 to Ctrl+4).
        var goTo = new MenuItem { Header = "Go to" };
        foreach (var command in new[] { MyraCommand.ShowHome, MyraCommand.ShowMovies, MyraCommand.ShowSeries, MyraCommand.ShowSources, MyraCommand.ShowDownloads, MyraCommand.ShowTransfers })
            goTo.Items.Add(Command(command));
        goTo.Items.Add(new Separator());
        goTo.Items.Add(Action("Watchlist & Collections", () => vm.Section = ShellSection.Personal));
        goTo.Items.Add(new Separator());
        goTo.Items.Add(Command(MyraCommand.GoBack));
        goTo.Items.Add(Command(MyraCommand.GoForward));
        menu.Items.Add(goTo);
        menu.Items.Add(Command(MyraCommand.OpenQuickly));
        menu.Items.Add(new Separator());

        // Library
        menu.Items.Add(Command(MyraCommand.AddSource));
        menu.Items.Add(Command(MyraCommand.RefreshLibrary));
        menu.Items.Add(Action("Index Management…", () => vm.OpenIndexManagementCommand.Execute(null)));
        menu.Items.Add(Command(MyraCommand.Find));
        menu.Items.Add(new Separator());

        // Home
        menu.Items.Add(Action(vm.Home.UpdateMetadataLabel + (vm.Home.IsEnriching ? "" : "…"),
            () => vm.Home.UpdateMetadataCommand.Execute(null), vm.Home.UpdateMetadataCommand.CanExecute(null)));
        menu.Items.Add(Action("Manage Collections…", () => vm.ManageCollectionsCommand.Execute(null)));
        menu.Items.Add(Action("Personal Library: Export / Import…", () => vm.OpenPersonalLibraryCommand.Execute(null)));
        menu.Items.Add(new Separator());

        // Downloads and torrents
        menu.Items.Add(Command(MyraCommand.PauseAllDownloads));
        menu.Items.Add(Command(MyraCommand.ResumeAllDownloads));
        menu.Items.Add(Command(MyraCommand.ClearCompletedDownloads));
        menu.Items.Add(Action("Open Download Folder", () => vm.OpenDownloadFolderCommand.Execute(null)));
        menu.Items.Add(Command(MyraCommand.OpenTorrentLink));
        menu.Items.Add(Command(MyraCommand.ImportTorrentFile));
        menu.Items.Add(new Separator());

        // Appearance, settings, about
        var appearance = new MenuItem { Header = "Appearance" };
        foreach (var (mode, name, isOn) in new[]
        {
            (AppThemeMode.System, "System", vm.IsThemeSystem),
            (AppThemeMode.Light, "Light", vm.IsThemeLight),
            (AppThemeMode.Dark, "Dark", vm.IsThemeDark),
        })
        {
            var item = new MenuItem { Header = name, ToggleType = MenuItemToggleType.Radio, IsChecked = isOn, GroupName = "Appearance" };
            item.Click += (_, _) => vm.SetAppearanceCommand.Execute(mode);
            appearance.Items.Add(item);
        }
        menu.Items.Add(appearance);
        menu.Items.Add(Action("Myra AI Settings…", () => vm.OpenAiSettingsCommand.Execute(null)));
        menu.Items.Add(Command(MyraCommand.ShowSettings));
        menu.Items.Add(Action("About Myra", () => vm.OpenAboutCommand.Execute(null)));
    }

    private static KeyGesture? Gesture(MyraCommand command) => command switch
    {
        MyraCommand.ShowHome => new KeyGesture(Key.D1, KeyModifiers.Control),
        MyraCommand.ShowSources => new KeyGesture(Key.D2, KeyModifiers.Control),
        MyraCommand.ShowDownloads => new KeyGesture(Key.D3, KeyModifiers.Control),
        MyraCommand.ShowTransfers => new KeyGesture(Key.D4, KeyModifiers.Control),
        MyraCommand.AddSource => new KeyGesture(Key.N, KeyModifiers.Control),
        MyraCommand.OpenTorrentLink => new KeyGesture(Key.L, KeyModifiers.Control),
        MyraCommand.ImportTorrentFile => new KeyGesture(Key.O, KeyModifiers.Control),
        MyraCommand.RefreshLibrary => new KeyGesture(Key.R, KeyModifiers.Control),
        MyraCommand.Find => new KeyGesture(Key.F, KeyModifiers.Control),
        MyraCommand.ClearCompletedDownloads => new KeyGesture(Key.K, KeyModifiers.Control | KeyModifiers.Shift),
        MyraCommand.OpenQuickly => new KeyGesture(Key.K, KeyModifiers.Control),
        MyraCommand.GoBack => new KeyGesture(Key.Left, KeyModifiers.Alt),
        MyraCommand.GoForward => new KeyGesture(Key.Right, KeyModifiers.Alt),
        MyraCommand.ShowSettings => new KeyGesture(Key.OemComma, KeyModifiers.Control),
        _ => null,
    };
}
