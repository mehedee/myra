using System.IO.Compression;
using System.Security.Cryptography;
using System.Text.Json;
using Myra.Core.Updates;

namespace Myra.Core.Tests;

public sealed class WindowsUpdaterTests : IDisposable
{
    private readonly string _root = Path.Combine(Path.GetTempPath(), "Myra-update-test-" + Guid.NewGuid().ToString("N"));
    private readonly ECDsa _key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
    private string Feed => Path.Combine(_root, "feed.json");
    private string Archive => Path.Combine(_root, "release-5.0.0.zip");
    private string Settings => Path.Combine(_root, "preferences.json");
    public WindowsUpdaterTests()
    {
        Directory.CreateDirectory(_root);
        using (var zip = ZipFile.Open(Archive, ZipArchiveMode.Create))
        using (var writer = new StreamWriter(zip.CreateEntry("Myra-win-x64/Myra.exe").Open())) writer.Write("new");
        WriteManifest();
    }

    private UpdateManifest WriteManifest(string version = "5.0.0", string architecture = "x64", string windows = "10.0")
    {
        var manifest = new UpdateManifest(version, windows, architecture, new Uri(Archive).AbsoluteUri,
            Convert.ToHexString(SHA256.HashData(File.ReadAllBytes(Archive))), "https://example.invalid/notes/5.0.0");
        manifest = manifest with { Signature = Convert.ToBase64String(_key.SignData(manifest.SignedBytes(), HashAlgorithmName.SHA256)) };
        File.WriteAllText(Feed, JsonSerializer.Serialize(manifest));
        return manifest;
    }

    private WindowsUpdateService Service(Uri? feed = null) => new(feed ?? new Uri(Feed), _key.ExportSubjectPublicKeyInfoPem(),
        Settings, Path.Combine(_root, "staging"), new Version(4, 0, 0), new Version(10, 0, 19045), "x64", TimeSpan.FromSeconds(2));

    [Fact]
    public async Task ManualCheckAndVerifiedDownload()
    {
        using var service = Service();
        var states = new List<UpdateState>();
        service.PropertyChanged += (_, _) => states.Add(service.State);
        await service.CheckNowAsync();
        Assert.Equal(UpdateState.Available, service.State);
        Assert.EndsWith("/5.0.0", service.ReleaseNotesUrl);
        await service.DownloadAsync();
        Assert.Equal(UpdateState.Ready, service.State);
        Assert.Equal("new", File.ReadAllText(Path.Combine(service.ReadyDirectory!, "Myra-win-x64", "Myra.exe")));
        Assert.Contains(UpdateState.Checking, states);
        Assert.Contains(UpdateState.Downloading, states);
        Assert.True(service.Progress > 0);
    }

    [Fact]
    public async Task DailyCheckRespectsSavedOptOutAndLastCheck()
    {
        using (var service = Service())
        {
            service.SetAutomaticChecks(false);
            await service.CheckDailyAsync(DateTimeOffset.UtcNow);
            Assert.Null(service.Preferences.LastCheckUtc);
            // Manual checks still work when automatic checks are off.
            await service.CheckNowAsync();
            Assert.Equal(UpdateState.Available, service.State);
        }
        using var restored = Service();
        Assert.False(restored.Preferences.AutomaticChecks);
        Assert.NotNull(restored.Preferences.LastCheckUtc);
        restored.SetAutomaticChecks(true);
        await restored.CheckDailyAsync(DateTimeOffset.UtcNow);
        Assert.Equal(UpdateState.Idle, restored.State);
        await restored.CheckDailyAsync(DateTimeOffset.UtcNow.AddDays(2));
        Assert.Equal(UpdateState.Available, restored.State);
    }

    [Fact]
    public async Task DefaultFeedIsDisabled()
    {
        using var service = new WindowsUpdateService(settingsPath: Settings, stagingRoot: _root);
        Assert.False(service.ChecksEnabled);
        await service.CheckNowAsync();
        await service.CheckDailyAsync(DateTimeOffset.UtcNow);
        Assert.Null(service.Preferences.LastCheckUtc);
        Assert.Equal(UpdateState.Idle, service.State);
        Assert.Null(WindowsUpdateBuild.FeedUri);
    }

    [Theory]
    [InlineData("3.0.0")]
    [InlineData("4.0.0")]
    public async Task NoDowngradeOrEqualVersion(string version)
    {
        WriteManifest(version);
        using var service = Service();
        await service.CheckNowAsync();
        Assert.Equal(UpdateState.Idle, service.State);
        Assert.Null(service.Release);
    }

    [Theory]
    [InlineData("arm64", "10.0")]
    [InlineData("x64", "11.0")]
    public async Task RejectsIncompatibleRelease(string architecture, string windows)
    {
        WriteManifest(architecture: architecture, windows: windows);
        using var service = Service();
        await service.CheckNowAsync();
        Assert.Equal(UpdateState.Error, service.State);
    }

    [Fact]
    public async Task RejectsTamperedFeed()
    {
        File.WriteAllText(Feed, File.ReadAllText(Feed).Replace("5.0.0", "6.0.0"));
        using var service = Service();
        await service.CheckNowAsync();
        Assert.Equal(UpdateState.Error, service.State);
        Assert.Null(service.Release);
    }

    [Fact]
    public async Task RejectsWrongSigningKey()
    {
        using var other = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var manifest = JsonSerializer.Deserialize<UpdateManifest>(File.ReadAllText(Feed))!;
        Assert.Throws<CryptographicException>(() => manifest.Verify(other.ExportSubjectPublicKeyInfoPem()));
        await Task.CompletedTask;
    }

    [Fact]
    public async Task RejectsTamperedArchiveAndCleansStaging()
    {
        using var service = Service();
        await service.CheckNowAsync();
        File.AppendAllText(Archive, "tampered");
        await service.DownloadAsync();
        Assert.Equal(UpdateState.Error, service.State);
        Assert.Null(service.ReadyDirectory);
        Assert.Empty(Directory.GetDirectories(Path.Combine(_root, "staging")));
    }

    [Theory]
    [InlineData("../escape")]
    [InlineData("/absolute")]
    [InlineData("C:/drive")]
    [InlineData("file:stream")]
    [InlineData("dir/../../escape")]
    [InlineData("dir\\..\\escape")]
    [InlineData("CON.txt")]
    [InlineData("dir/LPT1")]
    [InlineData("dir/trailing.")]
    [InlineData("dir/trailing ")]
    [InlineData("dir//empty")]
    public void RejectsUnsafeZipPaths(string name)
    {
        File.Delete(Archive);
        using (var zip = ZipFile.Open(Archive, ZipArchiveMode.Create)) zip.CreateEntry(name);
        var target = Path.Combine(_root, "extraction");
        Assert.Throws<InvalidDataException>(() => SafeUpdateArchive.Extract(Archive, target));
        Assert.False(Directory.Exists(target));
    }

    [Fact]
    public void RejectsSymlinkAndCaseCollision()
    {
        File.Delete(Archive);
        using (var zip = ZipFile.Open(Archive, ZipArchiveMode.Create))
            zip.CreateEntry("link").ExternalAttributes = 0xA1FF << 16;
        Assert.Throws<InvalidDataException>(() => SafeUpdateArchive.Extract(Archive, Path.Combine(_root, "extract")));
        File.Delete(Archive);
        using (var zip = ZipFile.Open(Archive, ZipArchiveMode.Create)) { zip.CreateEntry("file"); zip.CreateEntry("FILE"); }
        Assert.Throws<InvalidDataException>(() => SafeUpdateArchive.Extract(Archive, Path.Combine(_root, "extract")));
    }

    [Fact]
    public async Task OfflineHostShowsError()
    {
        using var service = Service(new Uri("http://127.0.0.1:1/feed.json"));
        await service.CheckNowAsync();
        Assert.Equal(UpdateState.Error, service.State);
        Assert.NotNull(service.Error);
        Assert.NotNull(service.Preferences.LastCheckUtc);
    }

    [Fact]
    public async Task CancelledDownloadDoesNotInstall()
    {
        using var listener = new System.Net.HttpListener();
        // Bind a free loopback port. The fixture never uses an external host.
        var socket = new System.Net.Sockets.TcpListener(System.Net.IPAddress.Loopback, 0);
        socket.Start();
        var port = ((System.Net.IPEndPoint)socket.LocalEndpoint).Port;
        socket.Stop();
        listener.Prefixes.Add($"http://127.0.0.1:{port}/");
        listener.Start();
        var manifest = WriteManifest() with { ArchiveUrl = $"http://127.0.0.1:{port}/release-5.0.0.zip", Signature = "" };
        manifest = manifest with { Signature = Convert.ToBase64String(_key.SignData(manifest.SignedBytes(), HashAlgorithmName.SHA256)) };
        File.WriteAllText(Feed, JsonSerializer.Serialize(manifest));
        using var service = Service();
        await service.CheckNowAsync();
        using var cancellation = new CancellationTokenSource();
        var download = service.DownloadAsync(cancellation.Token);
        var request = await listener.GetContextAsync().WaitAsync(TimeSpan.FromSeconds(10));
        request.Response.SendChunked = true;
        await request.Response.OutputStream.WriteAsync(new byte[100]);
        await request.Response.OutputStream.FlushAsync();
        cancellation.Cancel();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => download);
        request.Response.Close();
        Assert.Equal(UpdateState.Available, service.State);
        Assert.Null(service.ReadyDirectory);
        Assert.Empty(Directory.GetDirectories(Path.Combine(_root, "staging")));
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task InstallerSwapsOrRollsBack(bool fail)
    {
        var install = Path.Combine(_root, "installed");
        var source = Path.Combine(_root, "source");
        Directory.CreateDirectory(install);
        Directory.CreateDirectory(source);
        File.WriteAllText(Path.Combine(install, "Myra.exe"), "old");
        File.WriteAllText(Path.Combine(install, "old-only"), "retain");
        File.WriteAllText(Path.Combine(source, "Myra.exe"), "new");
        var personal = Path.Combine(_root, "personal.json");
        File.WriteAllText(personal, "untouched");
        Task Launch(string exe)
        {
            Assert.Equal("new", File.ReadAllText(exe));
            if (fail) throw new IOException("Simulated relaunch failure");
            return Task.CompletedTask;
        }
        if (fail) await Assert.ThrowsAsync<IOException>(() => UpdateInstaller.SwapAsync(source, install, Launch));
        else await UpdateInstaller.SwapAsync(source, install, Launch);
        Assert.Equal(fail ? "old" : "new", File.ReadAllText(Path.Combine(install, "Myra.exe")));
        Assert.Equal("untouched", File.ReadAllText(personal));
        if (!fail) Assert.Equal("old", File.ReadAllText(Path.Combine(install + ".previous", "Myra.exe")));
    }

    [Fact]
    public async Task InterruptedSwapRestoresPreviousBeforeRetry()
    {
        var install = Path.Combine(_root, "installed");
        Directory.CreateDirectory(install + ".previous");
        File.WriteAllText(Path.Combine(install + ".previous", "Myra.exe"), "old");
        File.WriteAllText(install + ".update-pending", "pending");
        var source = Path.Combine(_root, "source");
        Directory.CreateDirectory(source);
        File.WriteAllText(Path.Combine(source, "Myra.exe"), "new");
        await UpdateInstaller.SwapAsync(source, install, _ => Task.CompletedTask);
        Assert.Equal("old", File.ReadAllText(Path.Combine(install + ".previous", "Myra.exe")));
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task HelperRechecksStagedSignatureAndHash(bool tamperManifest)
    {
        using var service = Service();
        await service.CheckNowAsync();
        await service.DownloadAsync();
        var work = Path.GetDirectoryName(service.ReadyDirectory!)!;
        if (tamperManifest)
        {
            var path = Path.Combine(work, "manifest.json");
            File.WriteAllText(path, File.ReadAllText(path).Replace("5.0.0", "6.0.0"));
        }
        else File.AppendAllText(Path.Combine(work, "update.zip"), "tamper");
        var install = Path.Combine(_root, "installed");
        Directory.CreateDirectory(install);
        File.WriteAllText(Path.Combine(install, "Myra.exe"), "old");
        await Assert.ThrowsAsync<CryptographicException>(() => UpdateInstaller.InstallAsync(work, install, 0, _key.ExportSubjectPublicKeyInfoPem()));
        Assert.Equal("old", File.ReadAllText(Path.Combine(install, "Myra.exe")));
        Assert.False(Directory.Exists(install + ".previous"));
    }

    [Fact]
    public async Task CancelledSwapLeavesActiveInstallation()
    {
        var source = Path.Combine(_root, "source");
        var install = Path.Combine(_root, "installed");
        Directory.CreateDirectory(source);
        Directory.CreateDirectory(install);
        File.WriteAllText(Path.Combine(source, "Myra.exe"), "new");
        File.WriteAllText(Path.Combine(install, "Myra.exe"), "old");
        using var cancellation = new CancellationTokenSource();
        cancellation.Cancel();
        await Assert.ThrowsAsync<IOException>(() => UpdateInstaller.SwapAsync(source, install, _ => Task.CompletedTask, cancellation.Token));
        Assert.Equal("old", File.ReadAllText(Path.Combine(install, "Myra.exe")));
        Assert.False(Directory.Exists(install + ".previous"));
    }

    [Fact]
    public async Task InstallerRejectsCustomDownloadFolderInsideInstallation()
    {
        var source = Path.Combine(_root, "source");
        var install = Path.Combine(_root, "installed");
        Directory.CreateDirectory(source);
        Directory.CreateDirectory(install);
        File.WriteAllText(Path.Combine(source, "Myra.exe"), "new");
        File.WriteAllText(Path.Combine(install, "Myra.exe"), "old");
        await Assert.ThrowsAsync<IOException>(() => UpdateInstaller.SwapAsync(source, install, _ => Task.CompletedTask,
            downloadPaths: [Path.Combine(install, "personal-downloads")]));
        Assert.Equal("old", File.ReadAllText(Path.Combine(install, "Myra.exe")));
    }

    public void Dispose() { _key.Dispose(); Directory.Delete(_root, true); }
}
