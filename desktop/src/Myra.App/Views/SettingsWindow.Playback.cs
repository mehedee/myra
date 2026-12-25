using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Myra.App.Controls;
using Myra.Core;

namespace Myra.App.Views;

// Playback: player preferences, the external VLC path, and free-first subtitles with the optional OpenSubtitles account.
public partial class SettingsWindow
{
    private static readonly (string Code, string Label)[] PreferredLanguages =
        [("en", "English"), ("bn", "Bengali"), ("hi", "Hindi"), ("", "All languages")];

    private static readonly (string Code, string Label)[] FallbackLanguages =
        [("", "No automatic fallback"), ("en", "English"), ("bn", "Bengali"), ("hi", "Hindi")];

    private void BuildPlayback()
    {
        var page = Page(SettingsTab.Playback);
        var settings = _settings;
        var player = _player;

        // Player: saved with the player's own preferences file.
        var playerGroup = new SettingsGroup("Player", "Applies to future playback. Track choices you make in the player stay for that video.");
        playerGroup.Add(new SettingsToggleRow("Autoplay next episode", player.Autoplay, on => player.Autoplay = on));
        playerGroup.Add(new SettingsToggleRow("Skip intros and credits", player.AutomaticSkipping, on => player.AutomaticSkipping = on,
            "Uses the markers you set in the player"));
        playerGroup.Add(new SettingsRow("Default speed", null, SettingsSelect.Create("Default speed",
            new[] { 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f }.Select(v => new SettingsOption<float>(v, v.ToString("0.##") + "×")).ToList(), player.Speed, value => player.Speed = value)));
        var audio = PlayerLanguagePreference.Choices;
        playerGroup.Add(new SettingsRow("Audio language", null, SettingsSelect.Create("Audio language",
            audio.Select(c => new SettingsOption<string>(c.Code, c.Label)).ToList(), player.AudioLanguage, value => player.AudioLanguage = value)));
        (string Code, string Label)[] subtitles = [.. PlayerLanguagePreference.Choices, ("off", "Off")];
        playerGroup.Add(new SettingsRow("Subtitle language", null, SettingsSelect.Create("Subtitle language",
            subtitles.Select(c => new SettingsOption<string>(c.Code, c.Label)).ToList(), player.SubtitleLanguage, value => player.SubtitleLanguage = value)));
        page.Children.Add(playerGroup);
        if (_services is { } services) page.Children.Add(VersionsGroup(services.Entertainment));

        // External player
        var external = new SettingsGroup("External player", "Used by Open in VLC. Leave empty to find VLC automatically.");
        var vlcChooser = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        var vlcBox = new TextBox { Text = settings.VlcPathOverride, Watermark = "Found automatically", Width = 240, Classes = { "search" } };
        OnText(vlcBox, text => settings.VlcPathOverride = text);
        var browseVlc = new Button { Content = "Browse…", Name = "BrowseVlc" };
        browseVlc.Click += async (_, _) =>
        {
            if (await PickExecutable("vlc") is { } path) vlcBox.Text = path;
        };
        vlcChooser.Children.Add(vlcBox);
        vlcChooser.Children.Add(browseVlc);
        external.Add(new SettingsRow(OperatingSystem.IsWindows() ? "vlc.exe path" : "vlc path", "Optional", vlcChooser));
        page.Children.Add(external);

        // Subtitles
        var subtitleGroup = new SettingsGroup("Free-First Subtitles",
            "Embedded tracks, nearby files, cached downloads and manual import work without an account. No automatic subtitle downloads.");
        subtitleGroup.Add(new SettingsRow("Preferred language", "First choice for online search", SettingsSelect.Create("Preferred language",
            PreferredLanguages.Select(l => new SettingsOption<string>(l.Code, l.Label)).ToList(), settings.SubtitlePreferredLanguage, value => settings.SubtitlePreferredLanguage = value)));
        subtitleGroup.Add(new SettingsRow("Fallback language", "Retried when the first choice finds nothing", SettingsSelect.Create("Fallback language",
            FallbackLanguages.Select(l => new SettingsOption<string>(l.Code, l.Label)).ToList(), settings.SubtitleFallbackLanguage, value => settings.SubtitleFallbackLanguage = value)));
        page.Children.Add(subtitleGroup);
        if (_services is not null) BuildSubtitleAccount(page);
    }

    private void BuildSubtitleAccount(StackPanel page)
    {
        var services = _services!;
        var secrets = services.Secrets;
        var group = new SettingsGroup("OpenSubtitles account (optional)",
            "A consumer API key is required for online search; your provider account decides the actual allowance. Separate from OMDb. No paid subscription is required by Myra.");
        var apiKey = Secret("API Key");
        var user = new TextBox { Watermark = "Username (optional)", Width = 240, Classes = { "search" } };
        var password = Secret("Password (optional)");
        var status = InlineStatus();
        try
        {
            var saved = secrets.ReadSubtitleCredentials();
            apiKey.Text = saved.ApiKey;
            user.Text = saved.Username;
            password.Text = saved.Password;
        }
        catch (SecretStoreException ex)
        {
            AppDialog.Show(status, ex.Message);
        }
        var dirty = false;
        SubtitleCredentials Current() => new((apiKey.Text ?? "").Trim(), (user.Text ?? "").Trim(), password.Text ?? "");
        var signIn = new Button { Content = "Save & Sign In" };
        var progress = new ProgressBar { IsIndeterminate = true, Width = 60, IsVisible = false };
        void UpdateSignIn() => signIn.IsEnabled = Current() is { ApiKey.Length: > 0, Username.Length: > 0, Password.Length: > 0 };
        void Edited()
        {
            dirty = true;
            UpdateSignIn();
        }
        dirty = false;
        UpdateSignIn();
        OnText(apiKey, _ => Edited());
        OnText(user, _ => Edited());
        OnText(password, _ => Edited());

        _pendingSaves.Add(() =>
        {
            if (!dirty) return null;
            try
            {
                secrets.SaveSubtitleCredentials(Current());
                services.Subtitles.ResetSession();
                dirty = false;
                AppDialog.Show(status, "Subtitle credentials saved in the secure store.");
                return null;
            }
            catch (SecretStoreException ex)
            {
                AppDialog.Show(status, ex.Message);
                return ex.Message;
            }
        });
        signIn.Click += async (_, _) =>
        {
            var submitted = Current();
            signIn.IsEnabled = false;
            progress.IsVisible = true;
            AppDialog.Show(status, null);
            try
            {
                secrets.SaveSubtitleCredentials(submitted);
                dirty = false;
                services.Subtitles.ResetSession();
                var allowance = await services.Subtitles.SignInAsync(submitted);
                AppDialog.Show(status, allowance is { } n ? $"Signed in. Provider account allowance: {n} downloads." : "Signed in.");
            }
            catch (Exception ex) when (ex is SubtitleException or SecretStoreException)
            {
                AppDialog.Show(status, ex.Message);
            }
            finally
            {
                progress.IsVisible = false;
                UpdateSignIn();
            }
        };
        group.Add(new SettingsRow("API key", "OpenSubtitles consumer key", apiKey));
        group.Add(new SettingsRow("Username", null, user));
        group.Add(new SettingsRow("Password", null, password));
        group.Add(new SettingsRow("Sign in", "Checks the account now", new StackPanel
        {
            Orientation = Orientation.Horizontal,
            Spacing = 8,
            Children = { progress, signIn },
        }));
        group.Add(new SettingsRow("Get an API key", null, LinkRow("opensubtitles.com", "https://www.opensubtitles.com/en/consumers")));
        group.Add(status);
        page.Children.Add(group);
    }
}
