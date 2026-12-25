using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Myra.App.Services;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;

namespace Myra.App.Safety;

/// First-run setup for a new profile: add a source folder, optionally save the TMDB token, then a
/// setup check. It can be skipped or closed at any step.
public sealed class FirstRunSetupWindow : Window
{
    public enum Step
    {
        Welcome,
        Source,
        Metadata,
        Check,
    }

    private readonly MainViewModel _vm;
    private readonly ContentControl _content = new();
    private readonly StackPanel _dots = new() { Orientation = Orientation.Horizontal, Spacing = 6 };
    private readonly Button _back = new() { Name = "SetupBack" };
    private readonly Button _skip = new() { Name = "SetupSkip", Content = "Skip for now" };
    private readonly Button _next = new() { Name = "SetupNext", Classes = { "accent" }, IsDefault = true };
    private Category? _added;
    private string? _sourceMessage;
    private bool _adding;
    private bool _tokenSaved;

    /// Asks for the source. The default is the Add Source dialog; checks replace it.
    public Func<Task<SourceInput?>> PickSource { get; set; }

    public Step CurrentStep { get; private set; }
    public IReadOnlyList<SetupResult> Results { get; private set; } = [];

    public FirstRunSetupWindow(MainViewModel vm)
    {
        _vm = vm;
        PickSource = () => new SourceDialog(null).ShowDialog<SourceInput?>(this);
        Title = "Welcome to Myra";
        Width = 560;
        Height = 460;
        CanResize = false;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;

        _back.Content = "Back";
        _back.Click += (_, _) => Show(CurrentStep - 1);
        _skip.Click += (_, _) => Close();
        _skip.IsCancel = true;
        _next.Click += (_, _) =>
        {
            if (CurrentStep == Step.Check) Close();
            else Show(CurrentStep + 1);
        };

        var footer = new DockPanel { LastChildFill = false };
        var left = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, Children = { _back, _skip } };
        DockPanel.SetDock(left, Dock.Left);
        DockPanel.SetDock(_next, Dock.Right);
        footer.Children.Add(left);
        footer.Children.Add(_next);

        var page = new DockPanel { Margin = new Thickness(26) };
        DockPanel.SetDock(_dots, Dock.Top);
        DockPanel.SetDock(footer, Dock.Bottom);
        page.Children.Add(_dots);
        page.Children.Add(footer);
        page.Children.Add(new ScrollViewer { Content = _content, Margin = new Thickness(0, 16) });
        Content = page;
        Show(Step.Welcome);
        // Shown once: saving the settings file makes this an existing profile.
        Closed += (_, _) => SaveStore();
    }

    private void SaveStore()
    {
        try
        {
            _vm.Store.Save();
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            _vm.ErrorMessage = error.Message;
        }
    }

    public void Show(Step step)
    {
        CurrentStep = step;
        _dots.Children.Clear();
        foreach (var item in Enum.GetValues<Step>())
            _dots.Children.Add(new TextBlock { Text = item == step ? "●" : "○", FontSize = 10 });
        _back.IsVisible = step != Step.Welcome;
        _skip.IsVisible = step != Step.Check;
        _next.Content = step == Step.Check ? "Open Myra" : "Continue";
        _next.IsEnabled = step != Step.Source || _added is not null;
        _content.Content = step switch
        {
            Step.Welcome => Welcome(),
            Step.Source => Source(),
            Step.Metadata => Metadata(),
            _ => Check(),
        };
    }

    private static StackPanel Stack(params Control[] children)
    {
        var stack = new StackPanel { Spacing = 12 };
        stack.Children.AddRange(children);
        return stack;
    }

    private static TextBlock Heading(string text, double size = 20) => new() { Text = text, FontSize = size, FontWeight = FontWeight.Bold };

    private static TextBlock Body(string text) => new() { Text = text, TextWrapping = TextWrapping.Wrap };

    private static TextBlock Detail(string text) =>
        new() { Text = text, Classes = { "rowDetail" }, TextWrapping = TextWrapping.Wrap, TextTrimming = TextTrimming.None };

    private static StackPanel Line(string title, string detail) => new()
    {
        Spacing = 2,
        Children = { new TextBlock { Text = title, FontWeight = FontWeight.SemiBold }, Detail(detail) },
    };

    private static StackPanel Welcome() => Stack(
        Heading("Welcome to Myra", 24),
        Body("Your personal library, player and downloader. Three quick steps and you are watching."),
        Line("1 · Choose a source folder", "A web address that lists your videos"),
        Line("2 · Connect metadata", "Posters and details from TMDB, optional"),
        Line("3 · Check your setup", "Sources, download folder and metadata"));

    private StackPanel Source()
    {
        var add = new Button { Name = "SetupAddSource", Content = _added is null ? "Add Source…" : "Added", IsEnabled = _added is null && !_adding };
        add.Click += async (_, _) => await AddSourceAsync();
        var stack = Stack(
            Heading("Choose a source folder"),
            Body("Add the address of a folder listing, such as an Apache, nginx or h5ai index. Indexing starts in the background."),
            add);
        if (_adding) stack.Children.Add(new ProgressBar { IsIndeterminate = true });
        if (_sourceMessage is not null) stack.Children.Add(Detail(_sourceMessage));
        return stack;
    }

    /// Adds the source through the normal Add Source command, with this window as the dialog's owner.
    public async Task AddSourceAsync()
    {
        if (_adding || _added is not null) return;
        var previous = _vm.ShowSourceDialog;
        SourceInput? input = null;
        var count = _vm.Categories.Count;
        _adding = true;
        _sourceMessage = null;
        _vm.ShowSourceDialog = async _ => input = await PickSource();
        try
        {
            Show(Step.Source);
            await _vm.AddSourceCommand.ExecuteAsync(null);
        }
        finally
        {
            _vm.ShowSourceDialog = previous;
            _adding = false;
        }
        if (_vm.Categories.Count > count)
        {
            _added = _vm.Categories[^1];
            _sourceMessage = $"{_added.Name} is reachable. Indexing starts in the background, and you can keep using Myra.";
        }
        else if (input is not null)
        {
            _sourceMessage = "The folder could not be read. Check the address and that it lists videos. " + _vm.ErrorMessage;
        }
        if (CurrentStep == Step.Source) Show(Step.Source);
    }

    private StackPanel Metadata()
    {
        var token = new TextBox { Name = "SetupToken", PasswordChar = '•', Watermark = "TMDB API Read Access Token", Classes = { "search" }, Width = 360 };
        var save = new Button { Name = "SetupSaveToken", Content = _tokenSaved ? "Saved" : "Save", IsEnabled = !_tokenSaved };
        var status = Detail(_tokenSaved ? "Token saved in the secure store." : "");
        save.Click += (_, _) =>
        {
            var value = (token.Text ?? "").Trim();
            if (value.Length == 0 || value.Any(char.IsWhiteSpace))
            {
                status.Text = "Paste the read access token without spaces or line breaks.";
                return;
            }
            try
            {
                _vm.Services.Secrets.Save(SecretNames.TmdbReadToken, value);
                _tokenSaved = true;
                Show(Step.Metadata);
            }
            catch (Exception error) when (error is SecretStoreException or IOException or UnauthorizedAccessException)
            {
                status.Text = error.Message;
            }
        };
        return Stack(
            Heading("Posters and details"),
            Body("Myra can fetch posters, ratings, genres and cast from TMDB. Only title names and years are sent. It is optional: filters and shelves also work from folder names."),
            new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, Children = { token, save } },
            status,
            Detail("You can add or remove the token later in Settings → Discovery."));
    }

    private StackPanel Check()
    {
        var results = new List<SetupResult>();
        if (_added is { } source)
        {
            results.Add(SetupCheck.SourceAddress(source.RootUrlString));
            results.Add(SetupCheck.Readability(source.Name, true, null));
        }
        else
        {
            results.Add(new SetupResult("source-address", "Source folder", SetupStatus.Warning, "None added yet. Add one later from Sources."));
        }
        results.Add(SetupCheck.DownloadFolder(_vm.Store.Settings.DownloadDirectory));
        results.Add(new SetupResult("metadata", "TMDB metadata", _tokenSaved ? SetupStatus.Ok : SetupStatus.Warning,
            _tokenSaved ? "Token saved in the secure store." : "Not set. Filters and shelves still work from folder names."));
        Results = results;

        var rows = new StackPanel();
        foreach (var result in results)
        {
            var mark = result.Status switch { SetupStatus.Ok => "✓", SetupStatus.Warning => "!", _ => "✕" };
            var brush = result.Status switch { SetupStatus.Ok => "MyraOkBrush", SetupStatus.Warning => "MyraWarnBrush", _ => "MyraErrBrush" };
            var icon = new TextBlock { Text = mark, FontWeight = FontWeight.Bold, Width = 20, VerticalAlignment = VerticalAlignment.Center };
            icon.Bind(TextBlock.ForegroundProperty, icon.GetResourceObservable(brush));
            if (rows.Children.Count > 0) rows.Children.Add(new Border { Classes = { "line" } });
            rows.Children.Add(new StackPanel
            {
                Orientation = Orientation.Horizontal,
                Spacing = 10,
                Margin = new Thickness(12, 9),
                Children = { icon, new StackPanel { Spacing = 2, Width = 420, Children = { new TextBlock { Text = result.Title }, Detail(result.Detail) } } },
            });
        }
        return Stack(Heading("Setup check"), Body("Here is what Myra can read on this computer."), new Border { Classes = { "group" }, Child = rows });
    }
}
