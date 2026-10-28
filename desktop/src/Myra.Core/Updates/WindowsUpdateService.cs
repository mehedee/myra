using System.ComponentModel;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text.Json;

namespace Myra.Core.Updates;

public enum UpdateState { Idle, Checking, Available, Downloading, Ready, Installing, Error }

/// State events run on the calling/worker thread. UI callers must dispatch notifications.
public sealed class WindowsUpdateService : INotifyPropertyChanged, IDisposable
{
    private readonly HttpClient _http = new(new HttpClientHandler { AllowAutoRedirect = false }) { Timeout = TimeSpan.FromMinutes(15) };
    private readonly SemaphoreSlim _gate = new(1);
    private readonly Uri? _feed;
    private readonly string _key;
    private readonly string _settingsPath;
    private readonly string _stagingRoot;
    private readonly Version _current;
    private readonly Version _windows;
    private readonly string _architecture;
    private readonly TimeSpan _requestTimeout;
    private readonly CancellationTokenSource _shutdown = new();
    private Task? _schedule;
    private string? _work;

    public WindowsUpdateService(Uri? fixtureFeed = null, string? fixturePublicKey = null,
        string? settingsPath = null, string? stagingRoot = null, Version? currentVersion = null,
        Version? windowsVersion = null, string? architecture = null, TimeSpan? requestTimeout = null)
    {
        _feed = fixtureFeed ?? (OperatingSystem.IsWindows() && WindowsUpdateBuild.LiveChecksEnabled ? WindowsUpdateBuild.FeedUri : null);
        _key = fixturePublicKey ?? WindowsUpdateBuild.TrustedPublicKey;
        _settingsPath = settingsPath ?? Path.Combine(AppPaths.DataDirectory, "WindowsUpdates.json");
        _stagingRoot = stagingRoot ?? Path.Combine(AppPaths.CacheDirectory, "Updates");
        _current = currentVersion ?? typeof(WindowsUpdateService).Assembly.GetName().Version!;
        _windows = windowsVersion ?? Environment.OSVersion.Version;
        _architecture = architecture ?? RuntimeInformation.ProcessArchitecture.ToString().ToLowerInvariant();
        _requestTimeout = requestTimeout ?? TimeSpan.FromMinutes(15);
        _http.Timeout = _requestTimeout;
        Preferences = UpdatePreferences.Load(_settingsPath);
    }

    public event PropertyChangedEventHandler? PropertyChanged;
    public UpdatePreferences Preferences { get; }
    public bool ChecksEnabled => _feed is not null && !string.IsNullOrWhiteSpace(_key);
    public UpdateState State { get; private set; }
    public string? Error { get; private set; }
    public UpdateManifest? Release { get; private set; }
    public string? ReleaseNotesUrl => Release?.ReleaseNotesUrl;
    /// Downloaded bytes. No percentage is inferred from an unsigned content length.
    public double Progress { get; private set; }
    public string? ReadyDirectory { get; private set; }
    private void Notify() => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(null));
    private void SetState(UpdateState state, string? error = null) { State = state; Error = error; Notify(); }

    public void SetAutomaticChecks(bool enabled)
    {
        Preferences.AutomaticChecks = enabled;
        Preferences.Save(_settingsPath);
        Notify();
    }

    public async Task CheckNowAsync(CancellationToken cancellationToken = default)
    {
        await _gate.WaitAsync(cancellationToken).ConfigureAwait(false);
        var callerToken = cancellationToken;
        using var deadline = CancellationTokenSource.CreateLinkedTokenSource(callerToken);
        deadline.CancelAfter(_requestTimeout);
        cancellationToken = deadline.Token;
        try
        {
            if (!ChecksEnabled) { SetState(UpdateState.Idle, "Windows update checks are disabled until a signed feed is configured."); return; }
            if (State is UpdateState.Ready or UpdateState.Installing) return;
            SetState(UpdateState.Checking);
            Release = null;
            Preferences.LastCheckUtc = DateTimeOffset.UtcNow;
            Preferences.Save(_settingsPath);
            UpdateManifest.ValidateUrl(_feed!.AbsoluteUri);
            await using var stream = await OpenAsync(_feed, cancellationToken).ConfigureAwait(false);
            using var limited = new MemoryStream();
            var buffer = new byte[4096];
            int count;
            while ((count = await stream.ReadAsync(buffer, cancellationToken).ConfigureAwait(false)) > 0)
            {
                if (limited.Length + count > 65536) throw new InvalidDataException("Update manifest exceeds 64 KiB.");
                limited.Write(buffer, 0, count);
            }
            var manifest = JsonSerializer.Deserialize<UpdateManifest>(limited.ToArray()) ?? throw new InvalidDataException("Empty manifest.");
            manifest.Verify(_key);
            if (new Version(manifest.Version) <= _current) { SetState(UpdateState.Idle); return; }
            if (manifest.Architecture != _architecture) throw new InvalidDataException("The update has the wrong architecture.");
            if (new Version(manifest.MinimumWindowsVersion) > _windows) throw new InvalidDataException("This update requires a newer Windows version.");
            Release = manifest;
            SetState(UpdateState.Available);
        }
        catch (OperationCanceledException) when (callerToken.IsCancellationRequested) { SetState(UpdateState.Idle); throw; }
        catch (Exception error) { SetState(UpdateState.Error, error.Message); }
        finally { _gate.Release(); }
    }

    public Task CheckDailyAsync(DateTimeOffset now, CancellationToken cancellationToken = default) =>
        Preferences.AutomaticChecks && ChecksEnabled
        && (Preferences.LastCheckUtc is not { } last || now - last >= TimeSpan.FromDays(1))
        && State is UpdateState.Idle or UpdateState.Error
            ? CheckNowAsync(cancellationToken) : Task.CompletedTask;

    public void StartBackgroundChecks() => _schedule ??= ScheduleAsync(_shutdown.Token);
    private async Task ScheduleAsync(CancellationToken token)
    {
        try
        {
            using var timer = new PeriodicTimer(TimeSpan.FromMinutes(15));
            do { await CheckDailyAsync(DateTimeOffset.UtcNow, token).ConfigureAwait(false); }
            while (await timer.WaitForNextTickAsync(token).ConfigureAwait(false));
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested) { }
    }

    public async Task DownloadAsync(CancellationToken cancellationToken = default)
    {
        await _gate.WaitAsync(cancellationToken).ConfigureAwait(false);
        var callerToken = cancellationToken;
        using var deadline = CancellationTokenSource.CreateLinkedTokenSource(callerToken);
        deadline.CancelAfter(_requestTimeout);
        cancellationToken = deadline.Token;
        try
        {
            if (State != UpdateState.Available || Release is null) throw new InvalidOperationException("Check for an update first.");
            SetState(UpdateState.Downloading);
            Progress = 0;
            _work = Path.Combine(_stagingRoot, Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(_work);
            Release.Verify(_key);
            var archive = Path.Combine(_work, "update.zip");
            await using (var input = await OpenAsync(new Uri(Release.ArchiveUrl), cancellationToken).ConfigureAwait(false))
            await using (var output = File.Create(archive))
            {
                var buffer = new byte[81920];
                int count;
                while ((count = await input.ReadAsync(buffer, cancellationToken).ConfigureAwait(false)) > 0)
                {
                    if (output.Length + count > 4L * 1024 * 1024 * 1024) throw new InvalidDataException("Archive exceeds 4 GiB.");
                    await output.WriteAsync(buffer.AsMemory(0, count), cancellationToken).ConfigureAwait(false);
                    // Bytes are reported until verification completes; no untrusted size is needed.
                    Progress = output.Length;
                    Notify();
                }
            }
            await using (var file = File.OpenRead(archive))
                if (!Convert.ToHexString(await SHA256.HashDataAsync(file, cancellationToken).ConfigureAwait(false))
                    .Equals(Release.ArchiveSha256, StringComparison.OrdinalIgnoreCase))
                    throw new CryptographicException("Update archive checksum mismatch.");
            Release.Verify(_key);
            File.WriteAllText(Path.Combine(_work, "manifest.json"), JsonSerializer.Serialize(Release));
            ReadyDirectory = Path.Combine(_work, "extracted");
            SafeUpdateArchive.Extract(archive, ReadyDirectory, cancellationToken);
            if (!File.Exists(Path.Combine(ReadyDirectory, "Myra-win-x64", "Myra.exe")))
                throw new InvalidDataException("The archive must contain Myra-win-x64/Myra.exe.");
            SetState(UpdateState.Ready);
        }
        catch (OperationCanceledException) when (callerToken.IsCancellationRequested) { CleanWork(); SetState(UpdateState.Available); throw; }
        catch (Exception error) { CleanWork(); SetState(UpdateState.Error, error.Message); }
        finally { _gate.Release(); }
    }

    private async Task<Stream> OpenAsync(Uri uri, CancellationToken token)
    {
        UpdateManifest.ValidateUrl(uri.AbsoluteUri);
        if (uri.IsFile) return File.OpenRead(uri.LocalPath);
        return await _http.GetStreamAsync(uri, token).ConfigureAwait(false);
    }

    /// Call only after user confirmation. After this returns, close Myra normally.
    public ProcessStartInfo CreateInstallCommand(string installDirectory, int processId)
    {
        if (State != UpdateState.Ready || _work is null) throw new InvalidOperationException("Download a verified update first.");
        // Run a self-contained single-file helper outside the installation being renamed.
        var helper = Path.Combine(_work, "Myra.UpdateTool.exe");
        File.Copy(Path.Combine(AppContext.BaseDirectory, "tools", "Myra.UpdateTool.exe"), helper, true);
        var command = new ProcessStartInfo(helper) { UseShellExecute = false, WorkingDirectory = _work };
        foreach (var argument in new[] { "install", _work, Path.GetFullPath(installDirectory), processId.ToString() }) command.ArgumentList.Add(argument);
        return command;
    }

    public void InstallAndRelaunch(string installDirectory)
    {
        var command = CreateInstallCommand(installDirectory, Environment.ProcessId);
        try { using var process = Process.Start(command) ?? throw new IOException("Could not start the update helper."); SetState(UpdateState.Installing); }
        catch (Exception error) { SetState(UpdateState.Error, error.Message); throw; }
    }

    private void CleanWork()
    {
        ReadyDirectory = null;
        if (_work is not null && Directory.Exists(_work)) Directory.Delete(_work, true);
        _work = null;
    }

    public void Dispose() { _shutdown.Cancel(); _http.Dispose(); }
}
