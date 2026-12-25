using CommunityToolkit.Mvvm.ComponentModel;

namespace Myra.Core.Torrents;

/// Saved torrent preferences (torrent database, like macOS). Seeding is off by default.
public sealed record TorrentPreferences
{
    public int CacheLimitGB { get; init; } = 10;
    public bool SeedAfterCompletion { get; init; }
    /// KB/s; 0 is unlimited.
    public int UploadLimitKB { get; init; }

    public long CacheLimitBytes => CacheLimitGB * 1024L * 1024 * 1024;

    public TorrentPreferences Validated() =>
        CacheLimitGB is >= 1 and <= 10240 && UploadLimitKB is >= 0 and <= 1_000_000
            ? this
            : throw new TorrentException(TorrentErrorKind.InvalidSettings);
}

/// Bindable state for Settings > Torrents: privacy consent, cache limit, seeding and upload limit, and
/// Torznab sources. Load copies values from the service; Apply validates and saves them.
public sealed partial class TorrentSettingsModel : ObservableObject
{
    /// Choices offered by the macOS cache limit picker.
    public static IReadOnlyList<int> CacheLimitChoices { get; } = [5, 10, 20, 50, 100, 200, 500];

    /// Choices offered by the macOS upload limit picker (0 = Unlimited).
    public static IReadOnlyList<int> UploadLimitChoices { get; } = [0, 128, 256, 512, 1024, 4096];

    public const string StreamingNote =
        "The cache is separate from your library and HTTP downloads. Active and kept files are protected. BitTorrent may upload verified pieces while downloading even when seeding is off.";

    public const string SourcesNote = "Nothing is sent until you press Search. API keys stay in Myra's protected credential store. Myra bundles no third-party sites: add your own Torznab endpoint.";

    [ObservableProperty] private bool _consentGranted;
    [ObservableProperty] private string _consentDetail = "Not agreed yet. You are asked once, when you add a link.";
    [ObservableProperty] private int _cacheLimitGB = 10;
    [ObservableProperty] private bool _seedAfterCompletion;
    [ObservableProperty] private int _uploadLimitKB;
    [ObservableProperty] private IReadOnlyList<TorznabSource> _sources = [];
    [ObservableProperty] private string? _error;

    public void Load(TorrentService service)
    {
        var preferences = service.Preferences;
        CacheLimitGB = preferences.CacheLimitGB;
        SeedAfterCompletion = preferences.SeedAfterCompletion;
        UploadLimitKB = preferences.UploadLimitKB;
        ConsentGranted = service.ConsentGrantedAt is not null;
        ConsentDetail = service.ConsentGrantedAt is { } date
            ? $"Agreed {date:d MMM yyyy}. Peers connect only after you add a link."
            : "Not agreed yet. You are asked once, when you add a link.";
        Sources = service.Discovery.Sources;
        Error = null;
    }

    public TorrentPreferences ToPreferences() => new()
    {
        CacheLimitGB = CacheLimitGB,
        SeedAfterCompletion = SeedAfterCompletion,
        UploadLimitKB = UploadLimitKB,
    };

    /// Saves the preferences. A failure (for example a limit below the bytes in use) is kept in Error.
    public async Task<bool> ApplyAsync(TorrentService service)
    {
        try
        {
            await service.SavePreferencesAsync(ToPreferences().Validated());
            Error = null;
            return true;
        }
        catch (TorrentException error)
        {
            Error = error.Message;
            return false;
        }
    }
}
