using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Threading;
using Myra.App.Controls;
using Myra.App.Services;
using Myra.Core;

namespace Myra.App.Views;

// Discovery: TMDB (Home Discovery), OMDb (media information) and Myra AI.
public partial class SettingsWindow
{
    private void BuildDiscovery()
    {
        var page = Page(SettingsTab.Discovery);
        if (_services is null)
        {
            page.Children.Add(new SettingsGroup("Home Discovery").Add(SettingsInlineMessage.Create("Discovery settings need the app services.")));
            return;
        }
        var services = _services;
        var secrets = services.Secrets;

        // Home Discovery (TMDB)
        var discovery = new SettingsGroup("Home Discovery",
            "Use the API Read Access Token, rather than the API key. Only title information and provider IDs are sent; source video URLs are excluded.");
        var token = Secret("TMDB API Read Access Token");
        var tokenStatus = InlineStatus();
        var updateStatus = InlineStatus();
        var update = new Button { Content = "Update Metadata" };
        string HasToken()
        {
            try
            {
                return secrets.Read(SecretNames.TmdbReadToken).Length > 0 ? "A token is saved." : "No token saved.";
            }
            catch (SecretStoreException ex)
            {
                return ex.Message;
            }
        }
        var tokenRow = new SettingsRow("TMDB API Read Access Token", "Saved in the secure store when you choose Save Settings", token);
        discovery.Add(tokenRow);
        AppDialog.Show(tokenStatus, HasToken());
        discovery.Add(tokenStatus);
        var remove = new Button { Content = "Remove Token", Name = "RemoveTmdbToken" };
        remove.Click += (_, _) =>
        {
            try
            {
                secrets.Save(SecretNames.TmdbReadToken, "");
                token.Text = "";
                tokenDirty = false;
                AppDialog.Show(tokenStatus, "Token removed.");
            }
            catch (SecretStoreException ex)
            {
                AppDialog.Show(tokenStatus, ex.Message);
            }
        };
        discovery.Add(new SettingsRow("Saved token", null, remove));
        discovery.Add(new SettingsRow("Get a TMDB token", null, LinkRow("themoviedb.org/settings/api", "https://www.themoviedb.org/settings/api")));
        discovery.Add(new SettingsRow("Metadata", "Fetches at most 50 titles per run", update));
        discovery.Add(updateStatus);
        OnText(token, text => tokenDirty = text.Trim().Length > 0);
        _pendingSaves.Add(() =>
        {
            if (!tokenDirty) return null;
            try
            {
                var value = (token.Text ?? "").Trim();
                secrets.Save(SecretNames.TmdbReadToken, value);
                AppDialog.Show(tokenStatus, value.Length == 0 ? "Token removed." : "Token saved in the secure store.");
                token.Text = "";
                tokenDirty = false;
                if (value.Length > 0) _ = RunEnrichmentAsync(services, update, updateStatus);
                return null;
            }
            catch (SecretStoreException ex)
            {
                AppDialog.Show(tokenStatus, ex.Message);
                return ex.Message;
            }
        });
        update.Click += async (_, _) => await RunEnrichmentAsync(services, update, updateStatus);
        update.IsEnabled = !services.Entertainment.IsEnriching;
        page.Children.Add(discovery);

        // Media Information (OMDb)
        var media = new SettingsGroup("Media Information (OMDb)",
            "Only movie title/year or IMDb ID is sent to OMDb. Your media URL is never sent. Personal, noncommercial use.");
        var omdb = Secret("OMDb API Key (optional)");
        var omdbStatus = InlineStatus();
        var omdbDirty = false;
        try
        {
            omdb.Text = secrets.Read(SecretNames.OmdbApiKey);
        }
        catch (SecretStoreException ex)
        {
            AppDialog.Show(omdbStatus, ex.Message);
        }
        omdbDirty = false;
        OnText(omdb, _ => omdbDirty = true);
        _pendingSaves.Add(() =>
        {
            if (!omdbDirty) return null;
            try
            {
                var key = (omdb.Text ?? "").Trim();
                secrets.Save(SecretNames.OmdbApiKey, key);
                omdbDirty = false;
                AppDialog.Show(omdbStatus, key.Length == 0 ? "API key removed." : "API key saved in the secure store.");
                return null;
            }
            catch (SecretStoreException ex)
            {
                AppDialog.Show(omdbStatus, ex.Message);
                return ex.Message;
            }
        });
        media.Add(new SettingsRow("OMDb API key", "Optional, used by the inspector", omdb));
        media.Add(new SettingsRow("Get an OMDb key", null, LinkRow("omdbapi.com/apikey.aspx", "https://www.omdbapi.com/apikey.aspx")));
        media.Add(omdbStatus);
        page.Children.Add(media);

        // Myra AI: the control comes from SettingsHooks.CreateAiSettings.
        var ai = new SettingsGroup("Myra AI");
        Control? aiControl = null;
        try
        {
            aiControl = SettingsHooks.CreateAiSettings?.Invoke(services);
        }
        catch (Exception ex) when (ex is InvalidOperationException or ArgumentException)
        {
            aiControl = AppDialog.Muted("AI settings could not be shown: " + ex.Message);
        }
        var aiHost = aiControl ?? AppDialog.Muted("AI settings are not available in this build.");
        aiHost.Margin = new Thickness(12, 10);
        ai.Add(aiHost);
        page.Children.Add(ai);

        // Core events can fire on worker threads.
        void OnChanged(object? s, EventArgs e) => Dispatcher.UIThread.Post(() => ShowEnrichment(services, update, updateStatus));
        services.Entertainment.Changed += OnChanged;
        Closed += (_, _) => services.Entertainment.Changed -= OnChanged;
    }

    private bool tokenDirty;

    private static void ShowEnrichment(AppServices services, Button update, TextBlock status)
    {
        var store = services.Entertainment;
        update.IsEnabled = !store.IsEnriching;
        if (store.IsEnriching) AppDialog.Show(status, "Updating metadata…");
        else if (store.ErrorMessage is { Length: > 0 } error) AppDialog.Show(status, error);
    }

    private static async Task RunEnrichmentAsync(AppServices services, Button update, TextBlock status)
    {
        var store = services.Entertainment;
        if (store.IsEnriching) return;
        update.IsEnabled = false;
        AppDialog.Show(status, "Updating metadata…");
        try
        {
            await store.EnrichAsync();
            AppDialog.Show(status, store.ErrorMessage is { Length: > 0 } error ? error : "Metadata is up to date for this batch (at most 50 titles per run).");
        }
        finally
        {
            update.IsEnabled = !store.IsEnriching;
        }
    }
}
