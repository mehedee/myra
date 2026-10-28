using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Myra.App.Controls;
using Myra.App.Services;
using Myra.App.Views;
using Myra.Core.Torrents;

namespace Myra.App.Torrents;

/// The Torrents tab (macOS TorrentSettingsSection): Privacy, Streaming and Discovery Sources, built from
/// <see cref="TorrentSettingsModel"/>. Values apply as they change, like the other tabs, and nothing here contacts a
/// peer: opening the tab only reads the saved preferences.
public static class TorrentSettingsView
{
    public static Control Create(AppServices services) => Create(services.Torrents);

    public static SettingsRowList Create(TorrentService service)
    {
        if (!service.Ready)
        {
            try
            {
                Task.Run(service.LoadAsync).Wait(TimeSpan.FromSeconds(3));
            }
            catch (Exception)
            {
                // The model shows the defaults and the service reports the failure in LastError.
            }
        }
        var model = new TorrentSettingsModel();
        model.Load(service);
        var root = new SettingsRowList { Name = "TorrentSettings" };

        // ---------- Privacy ----------
        var privacy = new SettingsGroup("Privacy");
        var consent = new SettingsRow("Torrent networking", model.ConsentDetail);
        var review = new Button { Content = "Review…", Name = "ReviewConsent" };
        review.Click += async (_, _) =>
        {
            if (TopLevel.GetTopLevel(review) is not Window owner) return;
            await new TorrentConsentDialog(service).ShowDialog(owner);
            model.Load(service);
            consent.Detail = model.ConsentDetail;
        };
        consent.Control = review;
        privacy.Add(consent);
        root.Children.Add(privacy);

        // ---------- Streaming ----------
        var streaming = new SettingsGroup("Streaming", TorrentSettingsModel.StreamingNote);
        var status = SettingsInlineMessage.Create("", warning: true);
        status.Name = "TorrentSettingsError";
        status.IsVisible = false;

        async void Save()
        {
            if (!service.Ready) return;
            await model.ApplyAsync(service);
            status.Text = model.Error;
            status.IsVisible = !string.IsNullOrEmpty(model.Error);
        }

        streaming.Add(new SettingsRow("Stream cache limit", null, SettingsSelect.Create("Stream cache limit",
            TorrentSettingsModel.CacheLimitChoices.Select(n => new SettingsOption<int>(n, $"{n} GB")).ToList(), model.CacheLimitGB, value =>
            {
                model.CacheLimitGB = value;
                Save();
            })));
        streaming.Add(new SettingsToggleRow("Seed after download", model.SeedAfterCompletion, on =>
        {
            model.SeedAfterCompletion = on;
            Save();
        }, "Off by default"));
        streaming.Add(new SettingsRow("Upload limit", null, SettingsSelect.Create("Upload limit",
            TorrentSettingsModel.UploadLimitChoices.Select(n => new SettingsOption<int>(n, n == 0 ? "Unlimited" : $"{n} KB/s")).ToList(), model.UploadLimitKB, value =>
            {
                model.UploadLimitKB = value;
                Save();
            })));
        streaming.Add(status);
        root.Children.Add(streaming);

        // ---------- Discovery Sources ----------
        // The group is built once. Its source list is one row that holds a row per Torznab source, so the input boxes
        // below it never change parent.
        var sources = new SettingsGroup("Discovery Sources", TorrentSettingsModel.SourcesNote);
        var sourceList = new StackPanel { Name = "TorznabSources" };
        string? sourceError = null;
        var name = new TextBox { Watermark = "Name", Width = 220, Classes = { "search" }, Name = "TorznabName" };
        var endpoint = new TextBox { Watermark = "https://…", Width = 220, Classes = { "search" }, Name = "TorznabEndpoint" };
        var key = new TextBox { Watermark = "API key", Width = 220, PasswordChar = '•', Classes = { "search" }, Name = "TorznabKey" };
        var add = new Button { Content = "Add…", Name = "AddTorznab" };
        var error = SettingsInlineMessage.Create("", warning: true);
        error.Name = "TorznabError";
        error.IsVisible = false;

        void Rebuild()
        {
            sourceList.Children.Clear();
            foreach (var source in service.Discovery.Sources)
            {
                var remove = new Button { Content = "Remove…" };
                remove.Click += async (_, _) =>
                {
                    if (TopLevel.GetTopLevel(remove) is not Window owner) return;
                    if (!await new ConfirmDialog($"Remove \"{source.Name}\" and its API key?").ShowDialog<bool>(owner)) return;
                    try
                    {
                        service.Discovery.RemoveSource(source.Id);
                        sourceError = null;
                    }
                    catch (TorrentException failure)
                    {
                        sourceError = failure.Message;
                    }
                    Rebuild();
                };
                sourceList.Children.Add(new Border { Classes = { "line" } });
                sourceList.Children.Add(new SettingsRow(source.Name, source.Endpoint.AbsoluteUri, remove));
            }
            error.Text = sourceError;
            error.IsVisible = sourceError is not null;
            sourceList.IsVisible = sourceList.Children.Count > 0;
        }

        void UpdateAdd() => add.IsEnabled = service.Ready && !string.IsNullOrWhiteSpace(name.Text) && !string.IsNullOrWhiteSpace(endpoint.Text);
        name.TextChanged += (_, _) => UpdateAdd();
        endpoint.TextChanged += (_, _) => UpdateAdd();
        add.Click += (_, _) =>
        {
            try
            {
                service.Discovery.AddSource(name.Text ?? "", endpoint.Text ?? "", key.Text ?? "");
                name.Text = endpoint.Text = key.Text = "";
                sourceError = null;
            }
            catch (TorrentException)
            {
                sourceError = "Could not save source. Use HTTPS or local loopback HTTP, and enter the API key separately.";
            }
            catch (Exception failure) when (failure is Myra.Core.SecretStoreException or IOException)
            {
                sourceError = "Could not save source: " + failure.Message;
            }
            Rebuild();
            UpdateAdd();
        };
        sources.Add(new SettingsRow("Open Movies", "Built in", new StatusPill("On", StatusPillStyle.Ok)));
        sources.Add(new SettingsRow("Internet Archive", "Built in", new StatusPill("On", StatusPillStyle.Ok)));
        sources.Add(sourceList);
        sources.Add(new SettingsRow("Source name", null, name));
        sources.Add(new SettingsRow("Torznab endpoint", "HTTPS or localhost", endpoint));
        sources.Add(new SettingsRow("API key", "Optional", key));
        sources.Add(new SettingsRow("Add a Torznab source", null, add));
        sources.Add(error);
        root.Children.Add(sources);
        Rebuild();
        UpdateAdd();
        return root;
    }
}
