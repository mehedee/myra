using Avalonia.Controls;
using Myra.App.ViewModels;

namespace Myra.App.Pages;

/// Shows the title page over the current page, which stays alive underneath with its scroll position and filters.
public sealed class TitlePageHost : Border
{
    private MainViewModel? _main;

    public TitlePageView? View => Child as TitlePageView;

    public TitlePageHost() => this[!BackgroundProperty] = new Avalonia.Markup.Xaml.MarkupExtensions.DynamicResourceExtension("MyraWindowBrush");

    protected override void OnDataContextChanged(EventArgs e)
    {
        base.OnDataContextChanged(e);
        if (_main is not null || DataContext is not MainViewModel main) return;
        _main = main;
        main.PropertyChanged += (_, args) =>
        {
            if (args.PropertyName == nameof(MainViewModel.TitlePage)) Show();
        };
        Show();
    }

    private void Show()
    {
        var model = _main?.TitlePage;
        IsVisible = model is not null;
        Child = model is null ? null : new TitlePageView(model);
        if (model is not null)
            Avalonia.Threading.Dispatcher.UIThread.Post(() => View?.MainButton.Focus(Avalonia.Input.NavigationMethod.Tab), Avalonia.Threading.DispatcherPriority.Loaded);
    }
}
