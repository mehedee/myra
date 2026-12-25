using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Myra.App.Controls;
using Myra.App.Services;
using Myra.App.Views;
using Myra.Core.Torrents;

namespace Myra.App.Torrents;

/// The Torrents tab (macOS TorrentSettingsSection): Privacy, Streaming and Search indexers, built from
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

        // ---------- Search indexers ----------
        root.Children.Add(Indexers(service));
        return root;
    }

    /// Every indexer with its switch, the health from the last search, Remove for the user's own, and Add.
    private static SettingsGroup Indexers(TorrentService service)
    {
        // The group is built once. Its rows live in one list, which is rebuilt when the indexers change.
        var group = new SettingsGroup("Search indexers", TorrentSettingsModel.SourcesNote);
        var list = new StackPanel { Name = "TorznabSources" };
        var error = SettingsInlineMessage.Create("", warning: true);
        error.Name = "IndexerError";
        error.IsVisible = false;
        var discovery = service.Discovery;

        void Attempt(Action change, string failed)
        {
            try
            {
                change();
                error.IsVisible = false;
            }
            catch (Exception failure) when (failure is TorrentException or Myra.Core.SecretStoreException or IOException or UnauthorizedAccessException)
            {
                error.Text = failed + " " + failure.Message;
                error.IsVisible = true;
            }
        }

        void Rebuild()
        {
            list.Children.Clear();
            var statuses = discovery.Search.Statuses;
            foreach (var indexer in discovery.Indexers)
            {
                var controls = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10 };
                if (statuses.FirstOrDefault(s => s.IndexerId == indexer.Id) is { Searching: false } status)
                    controls.Children.Add(new StatusPill(status.Failure is null ? "Reachable" : "Offline", status.Failure is null ? StatusPillStyle.Ok : StatusPillStyle.Err)
                    { VerticalAlignment = VerticalAlignment.Center });
                if (!indexer.IsBuiltIn)
                {
                    var remove = new Button { Content = "Remove…", Name = "RemoveIndexer" };
                    remove.Click += async (_, _) =>
                    {
                        if (TopLevel.GetTopLevel(remove) is not Window owner) return;
                        var ask = new ConfirmDialog($"Remove this indexer? \"{indexer.Name}\" and its API key are removed.");
                        if (!await ask.ShowDialog<bool>(owner)) return;
                        Attempt(() => discovery.RemoveSource(indexer.Id), "Could not remove the indexer or its API key.");
                        Rebuild();
                    };
                    controls.Children.Add(remove);
                }
                var toggle = new ToggleSwitch { IsChecked = indexer.Enabled, OnContent = null, OffContent = null, MinWidth = 0 };
                Avalonia.Automation.AutomationProperties.SetName(toggle, indexer.Name);
                toggle.IsCheckedChanged += (_, _) =>
                {
                    Attempt(() => discovery.SetEnabled(indexer.Id, toggle.IsChecked == true), "Could not save the choice.");
                    Rebuild();
                };
                controls.Children.Add(toggle);
                if (list.Children.Count > 0) list.Children.Add(new Border { Classes = { "line" } });
                list.Children.Add(new SettingsRow(indexer.Name, indexer.IsBuiltIn ? "Built in · " + indexer.Note : indexer.Note, controls));
            }
        }

        var add = new Button { Content = "Add…", Name = "AddTorznab", IsEnabled = service.Ready };
        add.Click += async (_, _) =>
        {
            if (TopLevel.GetTopLevel(add) is not Window owner) return;
            await new AddIndexerDialog(discovery).ShowDialog(owner);
            Rebuild();
        };
        group.Add(list);
        group.Add(new SettingsRow("Add indexer", "Any Torznab-compatible URL. The API key is kept in the protected credential store.", add));
        group.Add(error);
        Rebuild();
        return group;
    }
}
