using System.ComponentModel;
using Myra.Core.Updates;

namespace Myra.App.Updates;

/// What the Updates group shows, read from the updater (macOS Sparkle group: Check Now, automatic checks, last check).
/// Windows live checks are off until a signed feed and key are configured; the text says so and never claims that Myra
/// is current when it did not look.
public sealed class UpdatesSettingsModel(WindowsUpdateService service, string currentVersion)
{
    public const string DisabledReason = "Update checks are turned off in this build: no signed update feed is configured.";

    public WindowsUpdateService Service { get; } = service;
    public string CurrentVersion { get; } = currentVersion;

    public UpdateState State => Service.State;
    public bool ChecksEnabled => Service.ChecksEnabled;
    public bool AutomaticChecks => Service.Preferences.AutomaticChecks;
    private bool Busy => State is UpdateState.Checking or UpdateState.Downloading or UpdateState.Installing;

    /// Check Now works when a feed is configured and nothing else is running.
    public bool CanCheck => ChecksEnabled && State is UpdateState.Idle or UpdateState.Error or UpdateState.Available;
    public bool CanDownload => State == UpdateState.Available && Service.Release is not null;
    public bool CanInstall => State == UpdateState.Ready;

    /// The tooltip of a disabled Check Now.
    public string? CheckReason => !ChecksEnabled ? DisabledReason : Busy ? "Myra is already working on an update." : State == UpdateState.Ready ? "The update is ready to install." : null;

    /// The version of the release that was found, or null.
    public string? Version => Service.Release?.Version;

    public string? ReleaseNotesUrl => Uri.TryCreate(Service.ReleaseNotesUrl, UriKind.Absolute, out var url) && url.Scheme == Uri.UriSchemeHttps ? url.AbsoluteUri : null;

    /// The state as a short label: Idle, Checking, Available, Downloading, Ready, Installing or Error.
    /// "Checks off" stands for Idle while no feed is configured, so the pill never suggests that Myra looked.
    public string StateName => !ChecksEnabled && State == UpdateState.Idle ? "Checks off" : State.ToString();

    public string LastChecked => Service.Preferences.LastCheckUtc is { } at ? at.ToLocalTime().ToString("d MMM yyyy, HH:mm") : "Never";

    /// Downloaded bytes. The updater does not infer a percentage from an unsigned length.
    public string ProgressText => Service.Progress > 0 ? Myra.App.ViewModels.Format.Bytes((long)Service.Progress) + " downloaded" : "Starting download…";

    public string Status => State switch
    {
        UpdateState.Checking => "Checking for updates…",
        UpdateState.Available => $"Version {Service.Release?.Version} is available.",
        UpdateState.Downloading => ProgressText,
        UpdateState.Ready => $"Version {Service.Release?.Version} is downloaded and verified. Install it when you are ready.",
        UpdateState.Installing => "Installing the update. Myra closes and opens again.",
        UpdateState.Error => Service.Error ?? "The update failed.",
        _ => !ChecksEnabled ? "Live update checks are off in this build. No update feed is configured, so Myra cannot look for new versions."
            : Service.Preferences.LastCheckUtc is null ? "Myra has not checked for updates yet." : "Myra is up to date.",
    };

    public bool IsWarning => State == UpdateState.Error || !ChecksEnabled && State == UpdateState.Idle;

    public event Action? Changed;

    private PropertyChangedEventHandler? _handler;

    /// Forwards the updater's changes (raised on any thread) to <paramref name="onUi"/>.
    public void Watch(Action<Action> onUi)
    {
        Unwatch();
        _handler = (_, _) => onUi(() => Changed?.Invoke());
        Service.PropertyChanged += _handler;
    }

    public void Unwatch()
    {
        if (_handler is null) return;
        Service.PropertyChanged -= _handler;
        _handler = null;
    }
}
