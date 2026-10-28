using System.Net;
using MonoTorrent;
using MonoTorrent.Client;

namespace Myra.Core.Torrents;

public sealed record TorrentEngineOptions
{
    /// Isolated tests: no DHT, peer exchange, local peer discovery, port mapping or listening socket.
    /// Only the loopback peers below (and loopback trackers) are contacted.
    public bool LoopbackOnly { get; init; }

    /// Peers added to every started transfer. Loopback addresses only.
    public IReadOnlyList<IPEndPoint> LoopbackPeers { get; init; } = [];

    /// Transfers that may run at once (macOS: three).
    public int MaximumActiveTransfers { get; init; } = 3;
}

/// Status of one running transfer, for the selected file when there is one.
internal sealed record TorrentSessionStatus(
    long Downloaded,
    long Total,
    long DownloadSpeed,
    long UploadSpeed,
    int Peers,
    bool Paused,
    bool SelectedComplete,
    double BufferedSeconds,
    double StreamPercent,
    bool Failed);

/// The MonoTorrent client engine. Created only after consent, when the user adds, resumes or plays a
/// link; never on launch. UPnP/NAT-PMP port mapping and local peer discovery stay off, as on macOS.
internal sealed class TorrentEngine : IAsyncDisposable
{
    private readonly ClientEngine _engine;

    public TorrentEngine(string directory, TorrentEngineOptions options)
    {
        if (options.LoopbackPeers.Any(p => !IPAddress.IsLoopback(p.Address)))
            throw new ArgumentException("Test peers must use a loopback address.", nameof(options));
        Options = options;
        TorrentPaths.CreatePrivateDirectory(directory);
        var settings = new EngineSettingsBuilder
        {
            AllowPortForwarding = false,
            AllowLocalPeerDiscovery = false,
            AutoSaveLoadDhtCache = !options.LoopbackOnly,
            // Resume data lives in the torrent database; magnet metadata is saved by Myra after validation.
            AutoSaveLoadFastResume = false,
            AutoSaveLoadMagnetLinkMetadata = false,
            CacheDirectory = directory,
            DhtEndPoint = options.LoopbackOnly ? null : new IPEndPoint(IPAddress.Any, 0),
            // IPv4 only, like the macOS engine (0.0.0.0, random port). Tests do not listen at all.
            ListenEndPoints = options.LoopbackOnly ? [] : new() { ["ipv4"] = new IPEndPoint(IPAddress.Any, 0) },
            MaximumConnections = 80,
            UsePartialFiles = false,
        }.ToSettings();
        _engine = new ClientEngine(settings);
    }

    public TorrentEngineOptions Options { get; }

    /// Downloads only the metadata of a magnet. MonoTorrent writes no payload in this mode, so file names
    /// can be validated before any file is created.
    public async Task<byte[]> DownloadMetadataAsync(string magnet, CancellationToken cancellationToken)
    {
        if (!MagnetLink.TryParse(magnet, out var link)) throw new TorrentException(TorrentErrorKind.InvalidIdentity);
        if (Options.LoopbackOnly && (link.AnnounceUrls.Any(u => !IsLoopbackUrl(u)) || link.Webseeds.Count > 0))
            throw TorrentException.Database("Isolated mode accepts loopback trackers only.");
        var data = await _engine.DownloadMetadataAsync(link, cancellationToken).ConfigureAwait(false);
        cancellationToken.ThrowIfCancellationRequested();
        return data.ToArray();
    }

    /// Adds a checked torrent stopped, with every file set to Do Not Download, and loads resume data.
    public async Task<TorrentSession> OpenAsync(TorrentMetadata metadata, string folder, byte[]? resume, TorrentPreferences preferences)
    {
        var torrent = metadata.Torrent;
        if (Options.LoopbackOnly && (torrent.AnnounceUrls.SelectMany(t => t).Any(u => !IsLoopbackUrl(u)) || torrent.HttpSeeds.Count > 0))
            throw TorrentException.Database("Isolated mode accepts loopback trackers only.");
        var settings = new TorrentSettingsBuilder
        {
            AllowDht = !Options.LoopbackOnly,
            AllowPeerExchange = !Options.LoopbackOnly,
            CreateContainingDirectory = true,
            MaximumUploadRate = preferences.UploadLimitKB * 1024,
        }.ToSettings();
        var manager = await _engine.AddStreamingAsync(torrent, folder, settings).ConfigureAwait(false);
        try
        {
            // MonoTorrent chose the paths; they must be exactly the checked paths below the cache folder.
            var multiFile = torrent.Files.Count > 1;
            for (var i = 0; i < manager.Files.Count; i++)
            {
                var expected = TorrentPaths.Resolve(folder, TorrentMetadata.RelativePath(metadata.Name, torrent.Files[i].Path, multiFile));
                if (!string.Equals(Path.GetFullPath(manager.Files[i].FullPath), expected, StringComparison.Ordinal))
                    throw new TorrentException(TorrentErrorKind.UnsafePath);
                await manager.SetFilePriorityAsync(manager.Files[i], Priority.DoNotDownload).ConfigureAwait(false);
            }
            if (resume is not null) await LoadResumeAsync(manager, resume).ConfigureAwait(false);
            return new TorrentSession(this, manager, metadata);
        }
        catch
        {
            await _engine.RemoveAsync(manager, RemoveMode.KeepAllData).ConfigureAwait(false);
            throw;
        }
    }

    internal Task RemoveAsync(TorrentManager manager) => _engine.RemoveAsync(manager, RemoveMode.KeepAllData);

    /// Resume data is used only when it matches the torrent and the files it marks as present exist;
    /// otherwise MonoTorrent hash-checks the cache on start.
    private static async Task LoadResumeAsync(TorrentManager manager, byte[] resume)
    {
        try
        {
            using var stream = new MemoryStream(resume, writable: false);
            if (!FastResume.TryLoad(stream, out var fastResume) || fastResume.InfoHashes != manager.InfoHashes
                || fastResume.Bitfield.Length != manager.Bitfield.Length)
                return;
            foreach (var file in manager.Files)
            {
                var marked = fastResume.Bitfield.FirstTrue(file.StartPieceIndex, file.EndPieceIndex) >= 0;
                if (marked && file.Length > 0 && (!File.Exists(file.FullPath) || TorrentPaths.IsLink(file.FullPath))) return;
            }
            await manager.LoadFastResumeAsync(fastResume).ConfigureAwait(false);
        }
        catch (Exception error) when (error is not OutOfMemoryException)
        {
            // A damaged record costs a hash check, never a wrong bitfield.
        }
    }

    private static bool IsLoopbackUrl(string url) =>
        Uri.TryCreate(url, UriKind.Absolute, out var uri) && (uri.IsLoopback || uri.Host == "127.0.0.1");

    public async ValueTask DisposeAsync()
    {
        try
        {
            await _engine.StopAllAsync(TimeSpan.FromSeconds(3)).ConfigureAwait(false);
        }
        catch (Exception)
        {
        }
        _engine.Dispose();
    }
}

/// One running transfer: the MonoTorrent manager, the verified reader and the loopback stream server.
internal sealed class TorrentSession : IAsyncDisposable
{
    // Read-ahead policy (macOS): about 60 seconds at an assumed 10 Mbit/s, at least 8 MB.
    internal const long AssumedBitrateBytesPerSecond = 1_250_000;
    internal const long ReadAheadBytes = 60 * AssumedBitrateBytesPerSecond > 8 * 1024 * 1024 ? 60 * AssumedBitrateBytesPerSecond : 8 * 1024 * 1024;

    private readonly TorrentEngine _engine;
    private readonly Lock _cursorLock = new();
    private Stream? _cursor;
    private int _cursorIndex = -1;
    private int _disposed;

    public TorrentSession(TorrentEngine engine, TorrentManager manager, TorrentMetadata metadata)
    {
        _engine = engine;
        Manager = manager;
        Metadata = metadata;
        Reader = new VerifiedPieceReader(manager);
        var files = metadata.Files.Select(f =>
        {
            var info = manager.Files[f.Index];
            return new StreamFile(f.Index, info.OffsetInTorrent, info.Length, TorrentStreamTypes.ContentType(f.Path),
                "." + TorrentStreamTypes.Extension(f.Path));
        });
        Server = new LoopbackStreamServer(Reader, Reader.PieceLength, files);
        Server.PlayheadMoved += MoveCursor;
    }

    public TorrentManager Manager { get; }
    public TorrentMetadata Metadata { get; }
    public VerifiedPieceReader Reader { get; }
    public LoopbackStreamServer Server { get; }
    public int SelectedIndex { get; private set; } = -1;

    public async Task StartAsync()
    {
        if (Manager.State is TorrentState.Stopped or TorrentState.Error) await Manager.StartAsync().ConfigureAwait(false);
        else if (Manager.State is TorrentState.Paused or TorrentState.HashingPaused) await Manager.StartAsync().ConfigureAwait(false);
        foreach (var peer in _engine.Options.LoopbackPeers)
            await Manager.AddPeerAsync(new PeerInfo(new Uri($"ipv4://{peer.Address}:{peer.Port}"))).ConfigureAwait(false);
    }

    public Task PauseAsync() => Manager.State is TorrentState.Downloading or TorrentState.Seeding or TorrentState.Hashing
        ? Manager.PauseAsync()
        : Task.CompletedTask;

    /// Only the selected file is wanted. Returns the loopback URL of the file.
    public async Task<Uri> SelectAsync(int index)
    {
        if (!Metadata.Files.Any(f => f.Index == index)) throw new TorrentException(TorrentErrorKind.UnsafePath);
        for (var i = 0; i < Manager.Files.Count; i++)
            await Manager.SetFilePriorityAsync(Manager.Files[i], i == index ? Priority.Normal : Priority.DoNotDownload).ConfigureAwait(false);
        SelectedIndex = index;
        await StartAsync().ConfigureAwait(false);
        await OpenCursorAsync(index).ConfigureAwait(false);
        return Server.Select(index);
    }

    /// The stream becomes unreachable. The download continues (Download intent or seeding).
    public void Deselect() => Server.Deselect();

    public Task ApplyPreferencesAsync(TorrentPreferences preferences) =>
        Manager.UpdateSettingsAsync(new TorrentSettingsBuilder(Manager.Settings) { MaximumUploadRate = preferences.UploadLimitKB * 1024 }.ToSettings());

    public async Task<byte[]?> SaveResumeAsync()
    {
        try
        {
            return Manager.HashChecked ? (await Manager.SaveFastResumeAsync().ConfigureAwait(false)).Encode() : null;
        }
        catch (Exception error) when (error is InvalidOperationException or MonoTorrent.TorrentException)
        {
            return null;
        }
    }

    public TorrentSessionStatus Status()
    {
        long done = 0, total = 0;
        double buffered = 0;
        var complete = false;
        if (SelectedIndex >= 0 && Manager.Torrent is { } torrent)
        {
            var file = Manager.Files[SelectedIndex];
            total = file.Length;
            done = VerifiedBytes(file.OffsetInTorrent, file.Length, torrent.PieceLength, file.StartPieceIndex, file.EndPieceIndex);
            complete = done >= total;
            if (Server.SelectedIndex == SelectedIndex)
            {
                var playhead = Math.Clamp(Server.Playhead.Offset, 0, Math.Max(0, file.Length - 1));
                buffered = BufferedAhead(file.OffsetInTorrent, file.Length, playhead, torrent.PieceLength) / (double)AssumedBitrateBytesPerSecond;
            }
        }
        var state = Manager.State;
        return new TorrentSessionStatus(done, total, Manager.Monitor.DownloadRate, Manager.Monitor.UploadRate, Manager.OpenConnections,
            state is TorrentState.Paused or TorrentState.Stopped or TorrentState.HashingPaused, complete, buffered,
            total > 0 ? 100.0 * done / total : 0, state == TorrentState.Error);
    }

    private long VerifiedBytes(long offset, long length, int pieceLength, int first, int last)
    {
        long done = 0;
        for (var piece = first; piece <= last; piece++)
        {
            if (!Manager.Bitfield[piece]) continue;
            var start = Math.Max(offset, (long)piece * pieceLength);
            var end = Math.Min(offset + length, (long)(piece + 1) * pieceLength);
            if (end > start) done += end - start;
        }
        return done;
    }

    /// Contiguous verified bytes from the playhead, bounded by the read-ahead window.
    private long BufferedAhead(long offset, long length, long playhead, int pieceLength)
    {
        var end = offset + length;
        var start = offset + playhead;
        var position = start;
        var maximum = ReadAheadBytes / pieceLength + 2;
        for (long piece = start / pieceLength, checkedPieces = 0; position < end && checkedPieces < maximum; piece++, checkedPieces++)
        {
            if (piece >= Manager.Bitfield.Length || !Manager.Bitfield[(int)piece]) break;
            position = Math.Min(end, (piece + 1) * pieceLength);
        }
        return position - start;
    }

    /// MonoTorrent's streaming picker downloads near its stream position first. The stream is used only
    /// as that cursor; its Read (which can return unverified bytes after a stop) is never called.
    private async Task OpenCursorAsync(int index)
    {
        Stream? previous;
        lock (_cursorLock)
        {
            if (_cursorIndex == index && _cursor is not null) return;
            previous = _cursor;
            _cursor = null;
            _cursorIndex = -1;
        }
        previous?.Dispose();
        if (Manager.StreamProvider is not { } provider) return;
        try
        {
            var cursor = await provider.CreateStreamAsync(Manager.Files[index], prebuffer: false).ConfigureAwait(false);
            lock (_cursorLock)
            {
                _cursor = cursor;
                _cursorIndex = index;
            }
        }
        catch (InvalidOperationException)
        {
            // Not started yet or stopping: the picker keeps its default order.
        }
    }

    private void MoveCursor(int index, long offset)
    {
        lock (_cursorLock)
        {
            if (_cursorIndex != index || _cursor is null) return;
            try
            {
                _cursor.Seek(offset, SeekOrigin.Begin);
            }
            catch (ObjectDisposedException)
            {
            }
        }
    }

    /// Stops networking for this transfer and returns the final resume data.
    public async Task<byte[]?> StopAsync()
    {
        Server.Deselect();
        lock (_cursorLock)
        {
            _cursor?.Dispose();
            _cursor = null;
            _cursorIndex = -1;
        }
        try
        {
            if (Manager.State is not (TorrentState.Stopped or TorrentState.Stopping))
                await Manager.StopAsync(TimeSpan.FromSeconds(3)).WaitAsync(TimeSpan.FromSeconds(10)).ConfigureAwait(false);
        }
        catch (Exception)
        {
        }
        return await SaveResumeAsync().ConfigureAwait(false);
    }

    public async ValueTask DisposeAsync()
    {
        if (Interlocked.Exchange(ref _disposed, 1) != 0) return;
        Server.PlayheadMoved -= MoveCursor;
        Server.Dispose();
        Reader.Dispose();
        try
        {
            await _engine.RemoveAsync(Manager).ConfigureAwait(false);
        }
        catch (Exception)
        {
        }
    }
}
