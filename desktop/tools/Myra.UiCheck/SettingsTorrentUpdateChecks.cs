using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Interactivity;
using Avalonia.VisualTree;
using Myra.App.Controls;
using Myra.App.Services;
using Myra.App.Torrents;
using Myra.App.Updates;
using Myra.App.ViewModels;
using Myra.App.Views;
using Myra.Core;
using Myra.Core.Torrents;
using Myra.Core.Updates;
using static PageCheckSupport;

/// Settings > Torrents (Privacy, Streaming, Discovery Sources) and the General > Updates group.
internal static class SettingsTorrentUpdateChecks
{
    public static async Task RunAsync(AppServices services, string data, string output, Action<bool, string> check, Func<Func<bool>, int, Task> pump)
    {
        SettingsHooks.CreateTorrentSettings = TorrentSettingsView.Create;
        SettingsHooks.CreateUpdatesSettings = UpdatesSettingsView.Create;
        var service = services.Torrents;
        await service.LoadAsync();
        var window = new SettingsWindow(services.Store.Settings, services.PlayerState, services) { Width = 680, Height = 1000 };
        window.Show();
        await pump(() => false, 300);

        // ---------- Torrents tab ----------
        window.SelectTab(SettingsTab.Torrents);
        await pump(() => false, 150);
        check(window.GroupTitles(SettingsTab.Torrents).SequenceEqual(["Privacy", "Streaming", "Discovery Sources"]), "the Torrents tab has Privacy, Streaming and Discovery Sources: " + string.Join(", ", window.GroupTitles(SettingsTab.Torrents)));
        var texts = window.GetVisualDescendants().OfType<TextBlock>().Where(t => t.IsEffectivelyVisible).Select(t => t.Text ?? "").ToList();
        var expected = new[] { "Torrent networking", "Stream cache limit", "Seed after download", "Upload limit", "Open Movies", "Internet Archive", "Source name", "Torznab endpoint", "API key", "Add a Torznab source" };
        check(expected.All(e => texts.Any(t => t.Contains(e))), "the Torrents tab shows every setting of macOS: " + string.Join(", ", expected.Where(e => !texts.Any(t => t.Contains(e)))));
        check(texts.Any(t => t.StartsWith("Agreed")), "the Privacy row shows the consent date");
        ComboBox Select(string name) => window.GetVisualDescendants().OfType<ComboBox>().First(c => Avalonia.Automation.AutomationProperties.GetName(c) == name);
        void Choose<T>(string name, T value) where T : notnull =>
            Select(name).SelectedItem = ((IEnumerable<SettingsOption<T>>)Select(name).ItemsSource!).First(o => EqualityComparer<T>.Default.Equals(o.Value, value));
        check(service.Preferences is { CacheLimitGB: 10, SeedAfterCompletion: false, UploadLimitKB: 0 }, "the defaults are 10 GB, no seeding, unlimited upload");
        Choose("Stream cache limit", 20);
        Choose("Upload limit", 512);
        window.GetVisualDescendants().OfType<ToggleSwitch>().First(t => Avalonia.Automation.AutomationProperties.GetName(t) == "Seed after download").IsChecked = true;
        await pump(() => service.Preferences is { CacheLimitGB: 20, SeedAfterCompletion: true, UploadLimitKB: 512 }, 5000);
        check(service.Preferences is { CacheLimitGB: 20, SeedAfterCompletion: true, UploadLimitKB: 512 }, "changing the cache limit, seeding and upload limit saves them: " + service.Preferences);
        await using (var reopened = new TorrentService(new TorrentServiceOptions
        {
            DataDirectory = Path.Combine(data, "TorrentData"), CacheDirectory = Path.Combine(data, "TorrentCache2"), FreeSpace = _ => null, Engine = new TorrentEngineOptions { LoopbackOnly = true },
        }))
        {
            await reopened.LoadAsync();
            check(reopened.Preferences is { CacheLimitGB: 20, SeedAfterCompletion: true, UploadLimitKB: 512 }, "the saved preferences survive a reload: " + reopened.Preferences);
        }
        check(!service.NetworkingActive || service.Jobs.Count == 0, "saving settings starts no transfer");

        // Torznab sources: add, validate, remove.
        var name = Named<TextBox>(window, "TorznabName")!;
        var endpoint = Named<TextBox>(window, "TorznabEndpoint")!;
        var key = Named<TextBox>(window, "TorznabKey")!;
        var add = Named<Button>(window, "AddTorznab")!;
        check(!add.IsEnabled, "Add is disabled until a name and an endpoint are typed");
        name.Text = "Local Torznab";
        endpoint.Text = "http://example.com/api";
        key.Text = "secret-key";
        await pump(() => add.IsEnabled, 1000);
        add.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => false, 150);
        check(service.Discovery.Sources.Count == 0 && Named<TextBlock>(window, "TorznabError")?.Text?.StartsWith("Could not save source") == true, "a plain-HTTP remote endpoint is refused with an explanation");
        endpoint.Text = "http://127.0.0.1:9/api";
        add.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => false, 150);
        var source = service.Discovery.Sources.SingleOrDefault();
        check(source?.Name == "Local Torznab" && services.Secrets.Read(source.SecretName) == "secret-key" && Named<TextBox>(window, "TorznabName")!.Text == "",
            "a loopback endpoint is saved and its API key goes to the secret store");
        check(window.GetVisualDescendants().OfType<TextBlock>().Any(t => t.Text == "Local Torznab") && window.GetVisualDescendants().OfType<Button>().Any(b => b.Content as string == "Remove…"), "the new source is listed with Remove");
        await ShotsAsync(window, output, "settings-torrents", pump);
        service.Discovery.RemoveSource(source!.Id);
        check(service.Discovery.Sources.Count == 0 && services.Secrets.Read(source.SecretName) == "", "removing a source deletes its API key");
        // Put the preferences back for the checks that follow.
        Choose("Stream cache limit", 10);
        Choose("Upload limit", 0);
        window.GetVisualDescendants().OfType<ToggleSwitch>().First(t => Avalonia.Automation.AutomationProperties.GetName(t) == "Seed after download").IsChecked = false;
        await pump(() => service.Preferences is { CacheLimitGB: 10, SeedAfterCompletion: false, UploadLimitKB: 0 }, 5000);

        // Review the consent from Settings.
        var consentFile = Path.Combine(data, "TorrentData", "Consent.json");
        check(service.HasConsent && File.Exists(consentFile), "consent was given earlier");
        var review = new TorrentConsentDialog(service);
        review.Show();
        await pump(() => false, 200);
        check(Named<TextBlock>(review, "ConsentNotice")!.Text == TorrentConsent.Notice && Named<Button>(review, "WithdrawButton") is not null, "Review shows the notice and Withdraw Consent");
        Named<Button>(review, "WithdrawButton")!.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => !service.HasConsent, 5000);
        check(!service.HasConsent && !File.Exists(consentFile) && !service.NetworkingActive, "Withdraw Consent removes the consent and stops networking");
        review.Close();
        review = new TorrentConsentDialog(service);
        review.Show();
        await pump(() => false, 200);
        check(Named<Button>(review, "AllowButton") is not null && Named<Button>(review, "NotNowButton") is not null, "without consent, Review offers Not Now and Allow and Continue");
        review.Close();

        // ---------- Updates group ----------
        window.SelectTab(SettingsTab.General);
        await pump(() => false, 200);
        check(window.GroupTitles(SettingsTab.General).Contains("Updates"), "General keeps the Updates group");
        var checkNow = Named<Button>(window, "CheckNow")!;
        check(!checkNow.IsEnabled && ToolTip.GetTip(checkNow) as string == UpdatesSettingsModel.DisabledReason && checkNow.IsEffectivelyVisible, "Check Now is disabled and its tooltip gives the reason: " + ToolTip.GetTip(checkNow));
        var status = Named<TextBlock>(window, "UpdateStatus")!;
        check(status.Text!.StartsWith("Live update checks are off in this build") && !Named<Button>(window, "DownloadUpdate")!.IsVisible && !Named<Button>(window, "InstallUpdate")!.IsVisible && !Named<Button>(window, "ReleaseNotes")!.IsVisible,
            "the state says live checks are off and offers no download or install: " + status.Text);
        check(Named<StatusPill>(window, "UpdateState")!.Text == "Checks off", "the state pill reads Checks off while no feed is configured: " + Named<StatusPill>(window, "UpdateState")!.Text);
        var updateTexts = window.GetVisualDescendants().OfType<TextBlock>().Select(t => t.Text ?? "").ToList();
        check(updateTexts.Any(t => t.StartsWith("Myra ")) && updateTexts.Contains("Last checked") && updateTexts.Any(t => t == "Never") && updateTexts.Contains("Automatically check for updates"), "version, last check and automatic checks are listed");
        var automatic = window.GetVisualDescendants().OfType<ToggleSwitch>().First(t => Avalonia.Automation.AutomationProperties.GetName(t) == "Automatically check for updates");
        check(automatic.IsChecked == true && services.Updates.Preferences.AutomaticChecks, "automatic checks are on by default");
        automatic.IsChecked = false;
        check(!services.Updates.Preferences.AutomaticChecks && !UpdatePreferences.Load(Path.Combine(AppPaths.DataDirectory, "WindowsUpdates.json")).AutomaticChecks, "turning them off is saved");
        automatic.IsChecked = true;
        check(services.Updates.Preferences.AutomaticChecks && services.Updates.State == UpdateState.Idle && services.Updates.Preferences.LastCheckUtc is null, "turning them back on saves it; no check ran");
        await ShotsAsync(window, output, "settings-updates", pump);
        window.Close();

        // The enabled flow against a local signed feed.
        var (feed, publicKey) = UpdateFixture(Path.Combine(data, "update-fixture"), "5.0.0");
        using var updater = new WindowsUpdateService(new Uri(feed), publicKey, Path.Combine(data, "update-fixture", "prefs.json"), Path.Combine(data, "update-fixture", "staging"),
            new Version(4, 0, 0), new Version(10, 0, 19045), "x64", TimeSpan.FromSeconds(5));
        var rows = UpdatesSettingsView.Create(updater);
        var group = new SettingsGroup("Updates");
        foreach (var row in rows.TakeRows()) group.Add(row);
        var host = new Window { Width = 680, Height = 340, Content = new StackPanel { Margin = new Avalonia.Thickness(18), Children = { group } } };
        host.Show();
        await pump(() => false, 200);
        checkNow = Named<Button>(host, "CheckNow")!;
        check(checkNow.IsEnabled && ToolTip.GetTip(checkNow) is null && Named<TextBlock>(host, "UpdateStatus")!.Text == "Myra has not checked for updates yet." && Named<StatusPill>(host, "UpdateState")!.Text == "Idle",
            "with a feed, Check Now is enabled and the state is Idle");
        checkNow.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => updater.State == UpdateState.Available, 5000);
        await pump(() => false, 150);
        check(Named<TextBlock>(host, "UpdateStatus")!.Text == "Version 5.0.0 is available." && Named<Button>(host, "DownloadUpdate")!.IsVisible && Named<Button>(host, "ReleaseNotes")!.IsVisible && !Named<Button>(host, "InstallUpdate")!.IsVisible,
            "an available update shows its version, the release notes link and Download: " + Named<TextBlock>(host, "UpdateStatus")!.Text);
        check(Named<StatusPill>(host, "UpdateState")!.Text == "Available", "the state pill reads Available");
        check(updater.ReleaseNotesUrl == "https://example.invalid/notes/5.0.0" && updater.Preferences.LastCheckUtc is not null && Named<TextBlock>(host, "UpdateStatus") is not null, "the notes link comes from the signed manifest and the check time is saved");
        await ShotsAsync(host, output, "settings-updates-available", pump);
        Named<Button>(host, "DownloadUpdate")!.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => updater.State == UpdateState.Ready, 10000);
        await pump(() => false, 150);
        check(Named<Button>(host, "InstallUpdate")!.IsVisible && Named<TextBlock>(host, "UpdateStatus")!.Text!.Contains("downloaded and verified") && !Named<Button>(host, "DownloadUpdate")!.IsVisible,
            "a verified download offers Install and Relaunch: " + Named<TextBlock>(host, "UpdateStatus")!.Text);
        check(Named<StatusPill>(host, "UpdateState")!.Text == "Ready", "the state pill reads Ready");
        var shutdowns = 0;
        var asked = 0;
        var previousConfirm = UpdatesSettingsView.Confirm;
        var previousShutdown = UpdatesSettingsView.ShutdownApp;
        UpdatesSettingsView.ShutdownApp = () => shutdowns++;
        UpdatesSettingsView.Confirm = _ =>
        {
            asked++;
            return Task.FromResult(false);
        };
        Named<Button>(host, "InstallUpdate")!.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await pump(() => asked == 1, 3000);
        await pump(() => false, 200);
        check(asked == 1 && shutdowns == 0 && updater.State == UpdateState.Ready, "Install and Relaunch asks first; declining installs nothing and keeps Myra open");
        UpdatesSettingsView.Confirm = previousConfirm;
        UpdatesSettingsView.ShutdownApp = previousShutdown;
        await ShotsAsync(host, output, "settings-updates-ready", pump);
        host.Close();

        // Nothing above reached a swarm: the engine only ever ran in loopback mode, and consent is off again.
        check(!service.HasConsent, "the torrent checks end with consent withdrawn");
        await service.ShutdownAsync();
        check(!service.NetworkingActive, "the torrent engine is stopped");
        SettingsHooks.CreateTorrentSettings = null;
        SettingsHooks.CreateUpdatesSettings = null;
    }
}
