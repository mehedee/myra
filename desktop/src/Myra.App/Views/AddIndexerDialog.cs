using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Myra.Core;
using Myra.Core.Torrents;

namespace Myra.App.Views;

/// Add Search Indexer (macOS AddIndexerSheet). Test connection and Add Indexer are the only actions; only Test
/// contacts the indexer. The key goes to the secret store and is never shown again.
public sealed class AddIndexerDialog : AppDialog
{
    public const string JackettUrl = "http://localhost:9117/api/v2.0/indexers/all/results/torznab/";
    public const string ProwlarrUrl = "http://localhost:9696/1/api";

    private readonly TorrentDiscovery _discovery;
    private readonly CancellationTokenSource _closed = new();
    private readonly TextBox _name = new() { Watermark = "My indexer", Name = "TorznabName" };
    private readonly TextBox _url = new() { Watermark = JackettUrl, Name = "TorznabEndpoint" };
    private readonly TextBox _key = new() { Watermark = "Stored in the protected credential store", PasswordChar = '•', Name = "TorznabKey" };
    private readonly TextBlock _message = new() { TextWrapping = TextWrapping.Wrap, FontSize = 12, Name = "TorznabError" };
    private readonly Button _test = Action("Test connection");
    private readonly Button _add = Action("Add Indexer", accent: true, isDefault: true);

    public AddIndexerDialog(TorrentDiscovery discovery) : base("Add Search Indexer", 480)
    {
        _discovery = discovery;
        _test.Name = "TestIndexer";
        _add.Name = "AddIndexer";
        _test.Click += async (_, _) => await TestAsync();
        _add.Click += (_, _) => Add();
        var cancel = Action("Cancel", isCancel: true);
        cancel.Click += (_, _) => Close();
        Closed += (_, _) => _closed.Cancel();

        var presets = new StackPanel
        {
            Orientation = Orientation.Horizontal, Spacing = 8,
            Children = { Preset("Use local Jackett", "Jackett", JackettUrl), Preset("Use local Prowlarr", "Prowlarr", ProwlarrUrl) },
        };
        Content = new StackPanel
        {
            Margin = new Thickness(22), Spacing = 10,
            Children =
            {
                Title2("Add Search Indexer"),
                Muted("Any Torznab-compatible indexer, including your own Jackett or Prowlarr.", 13),
                presets,
                Field("Name", _name),
                Field("Torznab URL", _url),
                Field("API key", _key),
                _message,
                ButtonRow(cancel, _test, _add),
            },
        };
        Say("Myra tests the connection by asking the indexer for its capabilities when you press Test. Nothing else is sent.", null);
    }

    private Button Preset(string title, string name, string url)
    {
        var button = Action(title);
        button.Click += (_, _) =>
        {
            _name.Text = name;
            _url.Text = url;
            Say("Enter the API key from your indexer.", null);
        };
        return button;
    }

    private static Control Field(string title, TextBox box)
    {
        Avalonia.Automation.AutomationProperties.SetName(box, title);
        return new StackPanel { Spacing = 4, Children = { new TextBlock { Text = title }, box } };
    }

    private void Say(string text, string? brush)
    {
        _message.Text = text;
        _message.Foreground = brush is not null && this.TryFindResource(brush, ActualThemeVariant, out var found) && found is IBrush value ? value : null;
        _message.Classes.Set("muted", brush is null);
        if (brush is null) _message.ClearValue(TextBlock.ForegroundProperty);
    }

    private async Task TestAsync()
    {
        try
        {
            TorznabSource.ValidatedEndpoint(_url.Text ?? "");
        }
        catch (TorrentException)
        {
            Say("Use an HTTPS address, or http://localhost for your own Jackett or Prowlarr. Enter the API key in its own field, not in the address.", "MyraErrBrush");
            return;
        }
        var key = (_key.Text ?? "").Trim();
        if (key.Length == 0)
        {
            Say("Enter the API key from your indexer.", "MyraErrBrush");
            return;
        }
        _test.IsEnabled = _add.IsEnabled = false;
        Say("Testing…", null);
        try
        {
            var outcome = await _discovery.Search.Engine.TestAsync(_url.Text!, key, _closed.Token);
            var capabilities = outcome.Capabilities.Count == 0 ? "" : " · capabilities: " + string.Join(", ", outcome.Capabilities);
            Say($"Connected · responded in {outcome.Milliseconds} ms{capabilities}", "MyraOkBrush");
        }
        catch (TorrentSearchFailure failure)
        {
            Say(failure.Message, "MyraErrBrush");
        }
        catch (OperationCanceledException) when (_closed.IsCancellationRequested)
        {
        }
        finally
        {
            _test.IsEnabled = _add.IsEnabled = true;
        }
    }

    private void Add()
    {
        if (_discovery.Problem(_name.Text ?? "", _url.Text ?? "") is { } problem)
        {
            Say(problem, "MyraErrBrush");
            return;
        }
        try
        {
            _discovery.AddSource(_name.Text ?? "", _url.Text ?? "", _key.Text ?? "");
        }
        catch (Exception error) when (error is TorrentException or SecretStoreException or IOException or UnauthorizedAccessException)
        {
            Say("Could not save the indexer or its API key. Try again.", "MyraErrBrush");
            return;
        }
        _key.Text = "";
        Close();
    }
}
