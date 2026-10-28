using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Reactive;
using Myra.App.ViewModels;

namespace Myra.App.Pages;

/// Sources page: hosts the existing source browser and inspector. The Sources worker redesigns it.
public partial class SourcesPage : UserControl
{
    public SourcesPage()
    {
        InitializeComponent();
        EntryList.DoubleTapped += OnEntryDoubleTapped;
        // The inspector is 460 px wide, capped by the library width; it overlays the browser.
        LibraryArea.GetObservable(BoundsProperty).Subscribe(new AnonymousObserver<Rect>(bounds =>
            InspectorPanel.Width = Math.Max(0, Math.Min(460, bounds.Width))));
    }

    private MainViewModel? ViewModel => DataContext as MainViewModel;

    private void OnEntryDoubleTapped(object? sender, TappedEventArgs e)
    {
        if (EntryList.SelectedItem is EntryViewModel item) ViewModel?.OpenEntryCommand.Execute(item);
    }
}
