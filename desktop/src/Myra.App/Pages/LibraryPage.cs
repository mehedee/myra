using System.ComponentModel;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Threading;
using Myra.App.Chrome;
using Myra.App.Controls;
using Myra.App.ViewModels;

namespace Myra.App.Pages;

/// A page built from the whole library. It reads only while it is on screen, so a library change costs
/// nothing while another page shows, and several changes in a row are read once.
public abstract class LibraryPage : UserControl
{
    private MainViewModel? _main;
    private bool _pending;
    private bool _running;

    protected MainViewModel Main => _main!;

    /// True while a read or a redraw is queued or running (for checks).
    public bool IsBusy => _pending || _running;

    protected abstract bool IsShown(MainViewModel main);

    /// Builds the page once, when the view model arrives.
    protected abstract void Attach();

    /// Reads the library and redraws. Heavy work belongs on a worker thread.
    protected abstract Task RefreshAsync();

    protected virtual void OnMainPropertyChanged(string name) { }
    protected virtual void OnCommand(MyraCommand command) { }

    protected override void OnDataContextChanged(EventArgs e)
    {
        base.OnDataContextChanged(e);
        if (_main is not null || DataContext is not MainViewModel main) return;
        _main = main;
        main.PropertyChanged += OnMainChanged;
        main.CommandPosted += OnCommand;
        main.Entertainment.Changed += (_, _) => Dispatcher.UIThread.Post(Request);
        Attach();
        Request();
    }

    private void OnMainChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(MainViewModel.Section)) Request();
        else if (e.PropertyName is { } name && IsShown(Main)) OnMainPropertyChanged(name);
    }

    protected void Request()
    {
        if (_main is null || !IsShown(_main) || _pending) return;
        _pending = true;
        if (!_running) Dispatcher.UIThread.Post(Run, DispatcherPriority.Background);
    }

    private async void Run()
    {
        if (_running) return;
        _running = true;
        try
        {
            while (_pending)
            {
                _pending = false;
                await RefreshAsync();
            }
        }
        catch (Exception error)
        {
            // A page that cannot be read says so; it must not take the app down.
            Main.ErrorMessage = error.Message;
        }
        finally
        {
            _running = false;
        }
    }

    // ---------- Shared pieces ----------

    protected static TextBlock Text(string text, double size = 13, FontWeight weight = FontWeight.Normal, string? style = null)
    {
        var block = new TextBlock { Text = text, FontSize = size, FontWeight = weight, TextWrapping = TextWrapping.Wrap };
        if (style is not null) block.Classes.Add(style);
        return block;
    }

    protected static Button Button(string title, Action click, bool accent = false, string? name = null)
    {
        var button = new Button { Content = title };
        if (accent) button.Classes.Add("accent");
        Avalonia.Automation.AutomationProperties.SetName(button, name ?? title);
        button.Click += (_, _) => click();
        return button;
    }

    /// The centred message a page shows when it has nothing to list.
    protected static StackPanel Empty(string icon, string title, string message)
    {
        var panel = new StackPanel { HorizontalAlignment = HorizontalAlignment.Center, Spacing = 8, Margin = new Avalonia.Thickness(0, 60, 0, 0), MaxWidth = 460 };
        var glyph = ShellIcon.Create(icon, 36);
        glyph.Opacity = 0.5;
        panel.Children.Add(glyph);
        var heading = Text(title, 18, FontWeight.SemiBold);
        heading.HorizontalAlignment = HorizontalAlignment.Center;
        panel.Children.Add(heading);
        var body = Text(message, style: "muted");
        body.TextAlignment = TextAlignment.Center;
        panel.Children.Add(body);
        return panel;
    }
}
