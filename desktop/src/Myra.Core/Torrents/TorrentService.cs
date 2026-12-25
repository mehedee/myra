namespace Myra.Core.Torrents;

public sealed record TorrentServiceOptions
{
    /// Database, imported .torrent copies, Torznab sources and consent.
    public string DataDirectory { get; init; } = TorrentPaths.DefaultDataDirectory;
    /// Downloaded pieces (one identity-named folder per torrent) and MonoTorrent's engine files.
    public string CacheDirectory { get; init; } = TorrentPaths.DefaultCacheDirectory;
    public TorrentConsent? Consent { get; init; }
    public ISecretStore? Secrets { get; init; }
    public HttpClient? DiscoveryClient { get; init; }
    public TorrentEngineOptions Engine { get; init; } = new();
    /// The shared download folder (Settings > Downloads). Completed downloads are copied below it.
    public Func<string?>? DownloadDirectory { get; init; }
    /// Free bytes on the cache volume; tests replace it.
    public Func<string, long?>? FreeSpace { get; init; }
    public TimeSpan StatusInterval { get; init; } = TimeSpan.FromSeconds(1);
}

/// Experimental torrents (macOS TorrentController): consent, link import, transfers, cache, playback
/// streams and completed downloads. Networking starts only after the one-time consent, when the user adds,
/// resumes, plays or downloads a link; saved transfers restart paused and nothing connects on launch.
///
/// Operations run one at a time and never throw: a failure is kept in LastError. Changed is raised on a
/// worker thread after every change and once a second while a transfer runs.
public sealed class TorrentService : IAsyncDisposable
{
    private const long MetadataReservation = 16L * 1024 * 1024;

    private readonly TorrentServiceOptions _options;
    private readonly SemaphoreSlim _gate = new(1, 1);
    private readonly Lock _state = new();
    private readonly TorrentConsent _consent;
    private readonly ISecretStore _secrets;
    private readonly List<TorrentJob> _jobs = [];
    private readonly Dictionary<string, TorrentTransfer> _transfers = [];
    private readonly Dictionary<string, TorrentSession> _sessions = [];
    private readonly Dictionary<string, CancellationTokenSource> _resolving = [];
    private readonly Dictionary<string, TorrentMetadata> _metadata = [];
    private readonly Dictionary<string, int> _downloadIntent = [];
    private readonly Dictionary<Uri, (TorrentIdentity Identity, int Index)> _streams = [];
    private readonly HashSet<string> _completion = [];
    private readonly HashSet<string> _completeNotified = [];
    private TorrentDatabase? _database;
    private TorrentCache? _cache;
    private TorrentEngine? _engine;
    private CancellationTokenSource? _status;
    private CancellationTokenSource? _import;
    private (TorrentIdentity Identity, int Index)? _activePlayback;
    /// Increases with every playback start. A close request applies only to the playback it was made for.
    private long _playbackGeneration;
    private DateTimeOffset _lastResumeSave = DateTimeOffset.MinValue;
    private int _shutdown;

    public TorrentService(TorrentServiceOptions? options = null)
    {
        _options = options ?? new TorrentServiceOptions();
        _consent = _options.Consent ?? new TorrentConsent(Path.Combine(_options.DataDirectory, "Consent.json"));
        _secrets = _options.Secrets ?? new InMemorySecretStore();
        Discovery = new TorrentDiscovery(new TorrentDiscoveryService(_options.DiscoveryClient), _secrets,
            Path.Combine(_options.DataDirectory, "Sources.json"));
        ConsentGrantedAt = _consent.GrantedAt;
    }

    public event EventHandler? Changed;

    public TorrentDiscovery Discovery { get; }
    public bool Ready { get; private set; }
    public TorrentPreferences Preferences { get; private set; } = new();
    public DateTimeOffset? ConsentGrantedAt { get; private set; }
    public bool HasConsent => ConsentGrantedAt is not null;
    /// Set when a link waits for the one-time networking consent (GrantConsentAsync continues it).
    public PendingTorrentLink? ConsentRequest { get; private set; }
    /// The torrent engine runs in this session (consent given and a link was used).
    public bool NetworkingActive => _engine is not null;
    /// Torrent engines created by this service. Checks use it to prove nothing networked before consent.
    internal int EngineStarts { get; private set; }
    public string? LastError { get; private set; }
    public string? Notice { get; private set; }
    /// The job whose file list should be shown for a Play/Download choice.
    public TorrentIdentity? SelectingJob { get; private set; }
    public bool Importing { get; private set; }

    public IReadOnlyList<TorrentJob> Jobs
    {
        get { lock (_state) return [.. _jobs]; }
    }

    public IReadOnlyDictionary<string, TorrentTransfer> Transfers
    {
        get { lock (_state) return new Dictionary<string, TorrentTransfer>(_transfers); }
    }

    /// Rows for the Transfers and Downloads screens.
    public IReadOnlyList<TorrentTransferRow> Rows
    {
        get
        {
            lock (_state)
                return _jobs.Select(job => new TorrentTransferRow(job, _transfers.GetValueOrDefault(job.Id) ?? new TorrentTransfer(),
                    _activePlayback?.Identity == job.Identity)).ToList();
        }
    }

    public TorrentTransferRow? StreamingRow => Rows.FirstOrDefault(r => r.IsStreaming);

    public void ClearError() => Set(() => LastError = null);
    public void ClearNotice() => Set(() => Notice = null);

    // ---------- Loading ----------

    /// Opens the database and cache, and lists saved transfers as paused. Contacts no peer or tracker.
    public Task LoadAsync() => Run(LoadCore);

    private void LoadCore()
    {
        if (Ready) return;
        TorrentPaths.CreatePrivateDirectory(_options.DataDirectory);
        TorrentPaths.CreatePrivateDirectory(ImportsDirectory);
        try
        {
            Discovery.Load();
        }
        catch (TorrentException error)
        {
            LastError = error.Message;
        }
        _database = new TorrentDatabase(Path.Combine(_options.DataDirectory, "Torrents.sqlite"));
        Preferences = _database.Preferences();
        var jobs = _database.Jobs();
        TorrentPaths.CreatePrivateDirectory(_options.CacheDirectory);
        _cache = new TorrentCache(Path.Combine(_options.CacheDirectory, "Cache"), Preferences.CacheLimitBytes, _options.FreeSpace);
        lock (_state)
        {
            _jobs.Clear();
            _jobs.AddRange(jobs);
            foreach (var job in jobs)
            {
                // Restart paused: recover Keep Download protections before allowing transfers or cleanup.
                _cache.Protect(job.Identity, active: false, retained: job.KeepDownload);
                if (job.PendingExportIndex is { } pending) _downloadIntent[job.Id] = pending;
                _transfers[job.Id] = job.Completed ? new TorrentTransfer { State = "Completed", Completed = true } : new TorrentTransfer();
            }
        }
        Ready = true;
    }

    private string ImportsDirectory => Path.Combine(_options.DataDirectory, "Imports");

    // ---------- Links ----------

    /// Magnet and .torrent links from paste, the file picker, drag and drop or the command line share
    /// this route. Other links change nothing.
    public async Task<TorrentLinkKind> OpenLinkAsync(string link)
    {
        var route = TorrentLinkRouter.Route(link);
        switch (route.Kind)
        {
            case TorrentLinkKind.Magnet:
                await LoadAsync().ConfigureAwait(false);
                await AddMagnetAsync(route.Value).ConfigureAwait(false);
                break;
            case TorrentLinkKind.TorrentFile:
                await LoadAsync().ConfigureAwait(false);
                await ImportTorrentFileAsync(route.Value).ConfigureAwait(false);
                break;
        }
        return route.Kind;
    }

    public Task AddMagnetAsync(string magnet) => Run(() => AddMagnetCoreAsync(magnet));

    private async Task AddMagnetCoreAsync(string value)
    {
        RequireReady();
        var text = value.Trim();
        var identity = TorrentIdentity.FromMagnet(text);
        if (!HasConsent)
        {
            ConsentRequest = new PendingTorrentLink(Magnet: text);
            return;
        }
        if (Find(identity) is { } existing)
        {
            SelectingJob = identity;
            if (existing.Files.Count == 0) await StartAsync(existing).ConfigureAwait(false);
            return;
        }
        var job = new TorrentJob(identity, TorrentLinkRouter.DisplayName(text) ?? "Magnet link", TorrentSource.FromMagnet(text), []);
        _database!.Save(job);
        lock (_state)
        {
            _jobs.Insert(0, job);
            _transfers[job.Id] = new TorrentTransfer();
        }
        SelectingJob = identity;
        await StartAsync(job).ConfigureAwait(false);
    }

    public Task ImportTorrentFileAsync(string path) => Run(async () =>
    {
        var data = await Task.Run(() => TorrentLinkRouter.ReadTorrentFile(path)).ConfigureAwait(false);
        ImportTorrentCore(data);
    });

    public Task ImportTorrentAsync(byte[] data) => Run(() => ImportTorrentCore(data));

    /// Checks the data without networking, copies it into app storage and lists its videos.
    private void ImportTorrentCore(byte[] data)
    {
        RequireReady();
        if (data.Length > TorrentLinkRouter.MaximumTorrentFileBytes) throw new TorrentException(TorrentErrorKind.UnsafePath);
        if (!HasConsent)
        {
            ConsentRequest = new PendingTorrentLink(TorrentData: data);
            return;
        }
        var metadata = TorrentMetadata.Parse(data);
        SaveImport(metadata);
        if (Find(metadata.Identity) is not null)
        {
            SelectingJob = metadata.Identity;
            return;
        }
        var job = new TorrentJob(metadata.Identity, metadata.Name, TorrentSource.FromImport(metadata.Identity.RawValue + ".torrent"), metadata.Files);
        _database!.Save(job);
        lock (_state)
        {
            _jobs.Insert(0, job);
            _transfers[job.Id] = new TorrentTransfer();
        }
        SelectingJob = metadata.Identity;
    }

    private void SaveImport(TorrentMetadata metadata)
    {
        var path = Path.Combine(ImportsDirectory, metadata.Identity.RawValue + ".torrent");
        if (TorrentPaths.IsLink(path)) throw new TorrentException(TorrentErrorKind.UnsafePath);
        AtomicFile.WriteAllBytes(path, metadata.Data);
        lock (_state) _metadata[metadata.Identity.RawValue] = metadata;
    }

    /// Parsed metadata for a job, from memory or from its saved .torrent copy. Null for an unresolved magnet.
    private TorrentMetadata? Metadata(TorrentJob job)
    {
        lock (_state)
        {
            if (_metadata.TryGetValue(job.Id, out var cached)) return cached;
        }
        var path = Path.Combine(ImportsDirectory, job.Id + ".torrent");
        if (!File.Exists(path)) return null;
        var metadata = TorrentMetadata.Parse(TorrentLinkRouter.ReadTorrentFile(path));
        if (metadata.Identity != job.Identity) throw new TorrentException(TorrentErrorKind.InvalidIdentity);
        lock (_state) _metadata[job.Id] = metadata;
        return metadata;
    }

    // ---------- Engine ----------

    private TorrentEngine Engine()
    {
        if (!HasConsent) throw new TorrentException(TorrentErrorKind.ConsentRequired);
        if (_engine is { } engine) return engine;
        engine = _engine = new TorrentEngine(Path.Combine(_options.CacheDirectory, "Engine"), _options.Engine);
        EngineStarts++;
        var status = _status = new CancellationTokenSource();
        _ = Task.Run(() => StatusLoopAsync(status.Token));
        return engine;
    }

    private int RunningCount
    {
        get { lock (_state) return _sessions.Count + _resolving.Count; }
    }

    /// Starts networking for a job: resolves magnet metadata, or opens the transfer stopped-then-started.
    private async Task<TorrentSession?> StartAsync(TorrentJob job)
    {
        if (!HasConsent) throw new TorrentException(TorrentErrorKind.ConsentRequired);
        lock (_state)
        {
            if (_sessions.TryGetValue(job.Id, out var running)) return running;
            if (_resolving.ContainsKey(job.Id)) return null;
        }
        if (RunningCount >= _options.Engine.MaximumActiveTransfers)
            throw TorrentException.Database("Pause or cancel another torrent before starting more than three transfers.");
        var metadata = Metadata(job);
        if (metadata is null)
        {
            ResolveMetadata(job);
            return null;
        }
        var folder = _cache!.Reserve(job.Identity, MetadataReservation);
        _cache.Protect(job.Identity, active: true, retained: job.KeepDownload);
        try
        {
            var session = await Engine().OpenAsync(metadata, folder, _database!.Resume(job.Identity), Preferences).ConfigureAwait(false);
            lock (_state)
            {
                _sessions[job.Id] = session;
                _transfers[job.Id] = Transfer(job.Id) with { State = "Starting…", Paused = false };
            }
            await session.StartAsync().ConfigureAwait(false);
            return session;
        }
        catch
        {
            lock (_state) _sessions.Remove(job.Id);
            _cache.Protect(job.Identity, active: false, retained: job.KeepDownload);
            throw;
        }
    }

    /// Downloads only the metadata of a magnet, then validates it like an imported file.
    private void ResolveMetadata(TorrentJob job)
    {
        var engine = Engine();
        var magnet = job.Source.Magnet ?? throw new TorrentException(TorrentErrorKind.InvalidIdentity);
        var cancellation = new CancellationTokenSource();
        lock (_state)
        {
            _resolving[job.Id] = cancellation;
            _transfers[job.Id] = Transfer(job.Id) with { State = "Resolving metadata…", Paused = false };
        }
        _ = Task.Run(async () =>
        {
            try
            {
                var data = await engine.DownloadMetadataAsync(magnet, cancellation.Token).ConfigureAwait(false);
                await Run(() =>
                {
                    lock (_state)
                    {
                        if (!_resolving.TryGetValue(job.Id, out var current) || current != cancellation) return;
                    }
                    var metadata = TorrentMetadata.Parse(data);
                    if (metadata.Identity != job.Identity) throw new TorrentException(TorrentErrorKind.InvalidIdentity);
                    if (Find(job.Identity) is not { } latest) return;
                    SaveImport(metadata);
                    var updated = latest with { Name = metadata.Name, Files = metadata.Files };
                    _database!.Save(updated);
                    Replace(updated);
                    lock (_state)
                    {
                        _resolving.Remove(job.Id);
                        _transfers[job.Id] = new TorrentTransfer { State = "Choose a video" };
                    }
                    SelectingJob = job.Identity;
                }).ConfigureAwait(false);
            }
            catch (Exception) when (cancellation.IsCancellationRequested)
            {
            }
            catch (Exception error)
            {
                Set(() => LastError = Message(error));
            }
            finally
            {
                var stale = false;
                lock (_state)
                {
                    if (_resolving.TryGetValue(job.Id, out var current) && current == cancellation)
                    {
                        _resolving.Remove(job.Id);
                        stale = true;
                        if (_transfers.ContainsKey(job.Id)) _transfers[job.Id] = new TorrentTransfer();
                    }
                }
                cancellation.Dispose();
                if (stale) Raise();
            }
        });
    }

    // ---------- Play and Download ----------

    /// Starts the stream and returns the URL for the libVLC player, with the saved resume position.
    public async Task<TorrentPlayback?> PlayAsync(TorrentIdentity identity, int fileIndex)
    {
        TorrentPlayback? playback = null;
        await Run(async () => playback = await SelectCoreAsync(identity, fileIndex, play: true, download: false).ConfigureAwait(false))
            .ConfigureAwait(false);
        return playback;
    }

    /// Keeps the file in the cache (Keep Download) and copies it to the download folder when it completes.
    public async Task<bool> DownloadAsync(TorrentIdentity identity, int fileIndex)
    {
        var started = false;
        await Run(async () =>
        {
            await SelectCoreAsync(identity, fileIndex, play: false, download: true).ConfigureAwait(false);
            started = true;
        }).ConfigureAwait(false);
        return started;
    }

    private async Task<TorrentPlayback?> SelectCoreAsync(TorrentIdentity identity, int fileIndex, bool play, bool download)
    {
        var job = Find(identity) ?? throw new TorrentException(TorrentErrorKind.UnsafePath);
        var file = job.Files.FirstOrDefault(f => f.Index == fileIndex);
        if (file is null || !file.IsPlayable) throw new TorrentException(TorrentErrorKind.UnsafePath);
        var session = await StartAsync(job).ConfigureAwait(false)
            ?? throw TorrentException.Database("Wait for the torrent metadata before choosing a video.");
        // Existing bytes plus the whole selected file and boundary pieces are reserved. A quota failure
        // never silently evicts a kept job.
        _cache!.ReserveVideo(identity, file);
        job = Find(identity)!;
        job = job with
        {
            SelectedFileIndex = file.Index,
            KeepDownload = job.KeepDownload || download,
            Completed = job.SelectedFileIndex == file.Index && job.Completed,
            // Saved, so a restart before completion still copies the file to Downloads.
            PendingExportIndex = download ? file.Index : play ? null : job.PendingExportIndex,
        };
        _database!.Save(job);
        Replace(job);
        lock (_state)
        {
            if (download) _downloadIntent[job.Id] = file.Index;
            else if (play) _downloadIntent.Remove(job.Id);
            _completion.Remove(identity.FileKey(file.Index));
            _completeNotified.Remove(identity.FileKey(file.Index));
        }
        _cache.Protect(identity, active: true, retained: job.KeepDownload);
        var url = await session.SelectAsync(file.Index).ConfigureAwait(false);
        SelectingJob = null;
        lock (_state)
        {
            _streams[url] = (identity, file.Index);
            _transfers[job.Id] = Transfer(job.Id) with { Paused = false, Completed = false, Exported = false, State = "Downloading" };
            if (play)
            {
                _activePlayback = (identity, file.Index);
                _playbackGeneration++;
            }
        }
        if (!play) return null;
        var progress = _database.Progress(identity, file.Index);
        return new TorrentPlayback(identity, file, url, progress?.Seconds ?? 0);
    }

    // ---------- Transfer controls ----------

    public Task PauseAsync(TorrentIdentity identity) => Run(async () =>
    {
        TorrentSession? session;
        lock (_state) _sessions.TryGetValue(identity.RawValue, out session);
        if (session is null) return;
        await session.PauseAsync().ConfigureAwait(false);
        lock (_state) _transfers[identity.RawValue] = Transfer(identity.RawValue) with { Paused = true, State = "Paused" };
    });

    /// Resumes networking for a saved or paused transfer (requires consent).
    public Task ResumeAsync(TorrentIdentity identity) => Run(async () =>
    {
        var job = Find(identity) ?? throw new TorrentException(TorrentErrorKind.UnsafePath);
        TorrentSession? session;
        lock (_state) _sessions.TryGetValue(job.Id, out session);
        if (session is not null)
        {
            await session.StartAsync().ConfigureAwait(false);
            lock (_state) _transfers[job.Id] = Transfer(job.Id) with { Paused = false };
        }
        else if (job.SelectedFile is { } file)
            await SelectCoreAsync(identity, file.Index, play: false, download: false).ConfigureAwait(false);
        else
        {
            await StartAsync(job).ConfigureAwait(false);
            SelectingJob = identity;
        }
    });

    /// Stops networking for the transfer. Cached files are kept.
    public Task CancelAsync(TorrentIdentity identity) => Run(() => StopCoreAsync(identity, "Cancelled — cached files retained"));

    private async Task StopCoreAsync(TorrentIdentity identity, string state)
    {
        TorrentSession? session;
        CancellationTokenSource? resolving;
        lock (_state)
        {
            _sessions.Remove(identity.RawValue, out session);
            _resolving.Remove(identity.RawValue, out resolving);
            if (_activePlayback?.Identity == identity) _activePlayback = null;
            foreach (var url in _streams.Where(s => s.Value.Identity == identity).Select(s => s.Key).ToList()) _streams.Remove(url);
            if (_transfers.ContainsKey(identity.RawValue))
                _transfers[identity.RawValue] = Transfer(identity.RawValue) with { State = state, Paused = true, DownloadSpeed = 0, UploadSpeed = 0, Peers = 0 };
        }
        resolving?.Cancel();
        if (session is not null)
        {
            var resume = await session.StopAsync().ConfigureAwait(false);
            if (resume is not null) _database?.SaveResume(identity, resume);
            await session.DisposeAsync().ConfigureAwait(false);
        }
        _cache?.Protect(identity, active: false, retained: Find(identity)?.KeepDownload ?? false);
    }

    /// Removes the transfer. deleteData also deletes its cache folder; that is refused while the file plays
    /// or Keep Download is on. Without deleteData the cached files stay (ClearUnusedCacheAsync removes them).
    public Task RemoveAsync(TorrentIdentity identity, bool deleteData = true) => Run(async () =>
    {
        var job = Find(identity);
        lock (_state)
        {
            if (_activePlayback?.Identity == identity || deleteData && job?.KeepDownload == true)
                throw new TorrentException(TorrentErrorKind.ProtectedDownload);
        }
        await StopCoreAsync(identity, "Removed").ConfigureAwait(false);
        if (deleteData) _cache?.Remove(identity);
        _database?.Remove(identity);
        Forget(identity);
    });

    private void Forget(TorrentIdentity identity)
    {
        lock (_state)
        {
            _jobs.RemoveAll(j => j.Identity == identity);
            _transfers.Remove(identity.RawValue);
            _metadata.Remove(identity.RawValue);
            _downloadIntent.Remove(identity.RawValue);
        }
        var import = Path.Combine(ImportsDirectory, identity.RawValue + ".torrent");
        if (File.Exists(import) && !TorrentPaths.IsLink(import)) File.Delete(import);
        if (SelectingJob == identity) SelectingJob = null;
    }

    /// Deletes cache folders that no listed transfer uses and that are not protected.
    public Task ClearUnusedCacheAsync() => Run(() =>
    {
        RequireReady();
        foreach (var identity in _cache!.Identities)
            if (Find(identity) is null && !_cache.IsProtected(identity)) _cache.Remove(identity);
    });

    public Task SetKeepAsync(TorrentIdentity identity, bool keep) => Run(() =>
    {
        var job = Find(identity) ?? throw new TorrentException(TorrentErrorKind.UnsafePath);
        job = job with { KeepDownload = keep };
        _database!.Save(job);
        Replace(job);
        bool active;
        lock (_state) active = _sessions.ContainsKey(job.Id);
        _cache!.Protect(identity, active, keep);
    });

    public Task SavePreferencesAsync(TorrentPreferences preferences) => Run(async () =>
    {
        RequireReady();
        var validated = preferences.Validated();
        _cache!.SetLimit(validated.CacheLimitBytes);
        _database!.SavePreferences(validated);
        Preferences = validated;
        List<(string Id, TorrentSession Session)> sessions;
        lock (_state) sessions = _sessions.Select(s => (s.Key, s.Value)).ToList();
        foreach (var (id, session) in sessions)
        {
            await session.ApplyPreferencesAsync(validated).ConfigureAwait(false);
            if (!Transfer(id).Completed) continue;
            if (validated.SeedAfterCompletion) await session.StartAsync().ConfigureAwait(false);
            else await session.PauseAsync().ConfigureAwait(false);
        }
        Notice = "Torrent settings saved.";
    });

    // ---------- Playback ----------

    public bool IsTorrentStream(Uri url)
    {
        lock (_state) return _streams.ContainsKey(url);
    }

    public void RecordProgress(Uri url, double seconds, double duration)
    {
        (TorrentIdentity Identity, int Index) stream;
        lock (_state)
        {
            if (!_streams.TryGetValue(url, out stream) || _completion.Contains(stream.Identity.FileKey(stream.Index))) return;
        }
        try
        {
            _database?.SaveProgress(stream.Identity, stream.Index, seconds, duration);
        }
        catch (TorrentException)
        {
        }
    }

    /// The player reached the end. Clears the position and, when autoplay is on, starts the next episode.
    public async Task<TorrentPlayback?> PlaybackEndedAsync(Uri url, bool autoplay = true)
    {
        (TorrentIdentity Identity, int Index) stream;
        lock (_state)
        {
            if (!_streams.TryGetValue(url, out stream)) return null;
            _completion.Add(stream.Identity.FileKey(stream.Index));
        }
        try
        {
            _database?.SaveProgress(stream.Identity, stream.Index, 0, 0);
        }
        catch (TorrentException)
        {
        }
        if (!autoplay || Find(stream.Identity) is not { } job) return null;
        var files = TorrentFile.PlaybackOrder(job.Files);
        var current = files.FindIndex(f => f.Index == stream.Index);
        if (current < 0 || current + 1 >= files.Count) return null;
        // The next episode takes over this playback, so closing this one must not forget the torrent.
        lock (_state) _activePlayback = null;
        return await PlayAsync(stream.Identity, files[current + 1].Index).ConfigureAwait(false);
    }

    /// The stream becomes unreachable. Without Keep Download or a download in progress, the transfer stops
    /// and its cache is deleted ("keep after watching" off).
    /// A close queued behind the next episode's start belongs to the previous playback and is ignored.
    public Task PlayerClosedAsync()
    {
        long generation;
        lock (_state) generation = _playbackGeneration;
        return PlayerClosedAsync(generation);
    }

    private Task PlayerClosedAsync(long generation) => Run(async () =>
    {
        TorrentIdentity identity;
        TorrentSession? session;
        bool forget;
        lock (_state)
        {
            if (_activePlayback is not { } playback || _playbackGeneration != generation) return;
            identity = playback.Identity;
            _activePlayback = null;
            _sessions.TryGetValue(identity.RawValue, out session);
            forget = !_downloadIntent.ContainsKey(identity.RawValue);
        }
        session?.Deselect();
        if (!forget || Find(identity)?.KeepDownload == true) return;
        await StopCoreAsync(identity, "Removed").ConfigureAwait(false);
        _cache?.Remove(identity);
        _database?.Remove(identity);
        Forget(identity);
    });

    // ---------- Consent ----------

    /// Records the one-time consent, then continues the link that asked for it.
    public async Task GrantConsentAsync()
    {
        PendingTorrentLink? pending = null;
        await Run(() =>
        {
            _consent.Grant();
            ConsentGrantedAt = _consent.GrantedAt;
            pending = ConsentRequest;
            ConsentRequest = null;
        }).ConfigureAwait(false);
        if (pending?.Magnet is { } magnet) await AddMagnetAsync(magnet).ConfigureAwait(false);
        else if (pending?.TorrentData is { } data) await ImportTorrentAsync(data).ConfigureAwait(false);
        else if (pending?.DiscoveryItem is { } item) await ImportDiscoveryAsync(item).ConfigureAwait(false);
    }

    public void DeclineConsent() => Set(() => ConsentRequest = null);

    /// Withdrawing consent stops every transfer and the engine. Cached files are kept until removed.
    public Task WithdrawConsentAsync() => Run(async () =>
    {
        _consent.Withdraw();
        ConsentGrantedAt = null;
        await StopEngineAsync().ConfigureAwait(false);
    });

    private async Task StopEngineAsync()
    {
        List<string> ids;
        lock (_state) ids = [.. _sessions.Keys, .. _resolving.Keys];
        foreach (var id in ids.Distinct()) await StopCoreAsync(TorrentIdentity.Parse(id), "Paused — ready to resume").ConfigureAwait(false);
        _status?.Cancel();
        _status = null;
        if (_engine is { } engine)
        {
            _engine = null;
            await engine.DisposeAsync().ConfigureAwait(false);
        }
    }

    // ---------- Discovery ----------

    /// Imports a discovery result: magnets directly, otherwise the .torrent is downloaded (16 MB limit).
    /// Without consent nothing is fetched: the item waits as the consent request and continues after Grant.
    public Task ImportDiscoveryAsync(TorrentDiscoveryItem item)
    {
        if (item.Magnet is null && !HasConsent)
        {
            Set(() => ConsentRequest = new PendingTorrentLink(DiscoveryItem: item));
            return Task.CompletedTask;
        }
        CancelImport();
        var cancellation = _import = new CancellationTokenSource();
        Set(() => Importing = true);
        return Task.Run(async () =>
        {
            try
            {
                if (item.Magnet is { } magnet)
                {
                    await AddMagnetAsync(magnet).ConfigureAwait(false);
                    return;
                }
                var url = item.ArchiveId is { } id
                    ? await Discovery.Service.ArchiveTorrentAsync(id, cancellation.Token).ConfigureAwait(false)
                    : item.TorrentUrl ?? throw new TorrentException(TorrentErrorKind.InvalidIdentity);
                var data = await Discovery.Service.FetchAsync(url, TorrentLinkRouter.MaximumTorrentFileBytes, cancellation.Token).ConfigureAwait(false);
                cancellation.Token.ThrowIfCancellationRequested();
                await ImportTorrentAsync(data).ConfigureAwait(false);
            }
            catch (Exception) when (!cancellation.IsCancellationRequested)
            {
                Set(() => LastError = "Could not import this torrent. Check the source and try again.");
            }
            catch (Exception)
            {
            }
            finally
            {
                if (_import == cancellation) Set(() => Importing = false);
            }
        });
    }

    public void CancelImport()
    {
        _import?.Cancel();
        _import = null;
        Set(() => Importing = false);
    }

    // ---------- Status ----------

    private async Task StatusLoopAsync(CancellationToken cancellationToken)
    {
        using var timer = new PeriodicTimer(_options.StatusInterval);
        try
        {
            while (await timer.WaitForNextTickAsync(cancellationToken).ConfigureAwait(false))
            {
                if (!await _gate.WaitAsync(0, cancellationToken).ConfigureAwait(false)) continue;
                List<(TorrentIdentity, int)> exports = [];
                try
                {
                    exports = await TickAsync().ConfigureAwait(false);
                }
                catch (Exception error) when (error is not OperationCanceledException)
                {
                    LastError = Message(error);
                }
                finally
                {
                    _gate.Release();
                }
                Raise();
                foreach (var (identity, index) in exports) _ = ExportAsync(identity, index);
            }
        }
        catch (OperationCanceledException)
        {
        }
    }

    private async Task<List<(TorrentIdentity, int)>> TickAsync()
    {
        List<(string Id, TorrentSession Session)> sessions;
        lock (_state) sessions = _sessions.Select(s => (s.Key, s.Value)).ToList();
        var exports = new List<(TorrentIdentity, int)>();
        var saveResume = DateTimeOffset.Now - _lastResumeSave > TimeSpan.FromSeconds(10);
        foreach (var (id, session) in sessions)
        {
            if (Find(TorrentIdentity.Parse(id)) is not { } job) continue;
            var status = session.Status();
            if (status.Failed)
            {
                LastError = "The torrent engine encountered a storage or network error.";
                await StopCoreAsync(job.Identity, "Paused — ready to resume").ConfigureAwait(false);
                continue;
            }
            var key = job.SelectedFileIndex is { } index ? job.Identity.FileKey(index) : null;
            bool notify;
            lock (_state) notify = status.SelectedComplete && key is not null && _completeNotified.Add(key);
            if (notify)
            {
                job = job with { Completed = true };
                _database!.Save(job);
                Replace(job);
                Notice = "Download completed: " + job.Name;
                if (!Preferences.SeedAfterCompletion) await session.PauseAsync().ConfigureAwait(false);
                lock (_state)
                {
                    if (_downloadIntent.TryGetValue(job.Id, out var intent) && intent == job.SelectedFileIndex)
                        exports.Add((job.Identity, intent));
                }
                status = session.Status();
            }
            lock (_state)
            {
                var previous = Transfer(id);
                var transfer = previous with
                {
                    Downloaded = status.Downloaded,
                    Total = status.Total,
                    DownloadSpeed = status.DownloadSpeed,
                    UploadSpeed = status.UploadSpeed,
                    Peers = status.Peers,
                    Paused = status.Paused,
                    Completed = previous.Completed || status.SelectedComplete,
                    BufferedSeconds = status.BufferedSeconds,
                    StreamPercent = status.StreamPercent,
                };
                _transfers[id] = transfer with { State = StateText(transfer, job.Identity) };
            }
            if (saveResume && await session.SaveResumeAsync().ConfigureAwait(false) is { } resume) _database!.SaveResume(job.Identity, resume);
        }
        if (saveResume) _lastResumeSave = DateTimeOffset.Now;
        return exports;
    }

    private string StateText(TorrentTransfer transfer, TorrentIdentity identity)
    {
        if (transfer.Exported) return "Saved to Downloads";
        if (transfer.Completed) return Preferences.SeedAfterCompletion && !transfer.Paused ? "Seeding" : "Completed";
        if (transfer.Paused) return "Paused";
        if (transfer.Total <= 0) return "Choose a video";
        if (_activePlayback?.Identity == identity && transfer.BufferedSeconds < 5)
            return $"Buffering · {Math.Round(transfer.BufferedSeconds):0} s ahead";
        return "Downloading";
    }

    /// Copies a completed download to the shared download folder, through the verified reader, without
    /// overwriting an existing file.
    private async Task ExportAsync(TorrentIdentity identity, int fileIndex)
    {
        TorrentSession? session;
        lock (_state) _sessions.TryGetValue(identity.RawValue, out session);
        var job = Find(identity);
        var file = job?.Files.FirstOrDefault(f => f.Index == fileIndex);
        var root = _options.DownloadDirectory?.Invoke();
        if (session is null || job is null || file is null || string.IsNullOrWhiteSpace(root))
        {
            Set(() => LastError = "Choose a download folder in Settings before downloading a torrent.");
            return;
        }
        string? temporary = null;
        try
        {
            var destination = TorrentExportPath.UniqueDestination(DestinationSafety.Destination(root, TorrentExportPath.RelativePath(job.Name, file)));
            Directory.CreateDirectory(Path.GetDirectoryName(destination)!);
            temporary = destination + ".myra-part";
            var info = session.Manager.Files[fileIndex];
            var pieceLength = session.Reader.PieceLength;
            await using (var output = new FileStream(temporary, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            {
                for (var offset = 0L; offset < info.Length;)
                {
                    var absolute = info.OffsetInTorrent + offset;
                    using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(60));
                    var piece = await session.Reader.ReadPieceAsync((int)(absolute / pieceLength), timeout.Token).ConfigureAwait(false);
                    var inPiece = (int)(absolute % pieceLength);
                    var count = (int)Math.Min(piece.Length - inPiece, info.Length - offset);
                    if (count <= 0) throw new InvalidDataException("Invalid verified piece slice.");
                    await output.WriteAsync(piece.Slice(inPiece, count)).ConfigureAwait(false);
                    offset += count;
                }
            }
            File.Move(temporary, destination);
            temporary = null;
            if (Find(identity) is { PendingExportIndex: { } pending } saved && pending == fileIndex)
            {
                saved = saved with { PendingExportIndex = null };
                _database!.Save(saved);
                Replace(saved);
            }
            Set(() =>
            {
                lock (_state)
                {
                    if (_downloadIntent.TryGetValue(identity.RawValue, out var intent) && intent == fileIndex) _downloadIntent.Remove(identity.RawValue);
                    _transfers[identity.RawValue] = Transfer(identity.RawValue) with { Exported = true, State = "Saved to Downloads" };
                }
                Notice = $"Saved {Path.GetFileName(destination)} to Downloads.";
            });
        }
        catch (Exception error)
        {
            Set(() => LastError = Message(error));
        }
        finally
        {
            if (temporary is not null && File.Exists(temporary)) File.Delete(temporary);
        }
    }

    // ---------- Shutdown ----------

    /// Stops transfers (saving resume data), the engine and the database. Safe to call more than once.
    public async Task ShutdownAsync()
    {
        if (Interlocked.Exchange(ref _shutdown, 1) != 0) return;
        CancelImport();
        Discovery.Search.Cancel();
        await _gate.WaitAsync().ConfigureAwait(false);
        try
        {
            await StopEngineAsync().ConfigureAwait(false);
            _database?.Dispose();
            _database = null;
            Ready = false;
        }
        finally
        {
            _gate.Release();
        }
    }

    public async ValueTask DisposeAsync() => await ShutdownAsync().ConfigureAwait(false);

    // ---------- Helpers ----------

    private TorrentJob? Find(TorrentIdentity identity)
    {
        lock (_state) return _jobs.FirstOrDefault(j => j.Identity == identity);
    }

    private void Replace(TorrentJob job)
    {
        lock (_state)
        {
            var index = _jobs.FindIndex(j => j.Identity == job.Identity);
            if (index >= 0) _jobs[index] = job;
        }
    }

    private TorrentTransfer Transfer(string id) => _transfers.GetValueOrDefault(id) ?? new TorrentTransfer();

    private void RequireReady()
    {
        if (!Ready || _database is null || _cache is null) throw TorrentException.Database("Torrent storage is not ready.");
        if (Volatile.Read(ref _shutdown) != 0) throw TorrentException.Database("Myra is closing.");
    }

    private static string Message(Exception error) => error switch
    {
        TorrentException torrent => torrent.Message,
        UnauthorizedAccessException or IOException => "Torrent storage: " + error.Message,
        DirectoryException directory => directory.Message,
        _ => "Torrent operation failed. Check the source, file selection and cache.",
    };

    private Task Run(Action action) => Run(() =>
    {
        action();
        return Task.CompletedTask;
    });

    /// Runs one operation at a time. A failure becomes LastError; Changed is raised afterwards.
    private async Task Run(Func<Task> action)
    {
        await _gate.WaitAsync().ConfigureAwait(false);
        try
        {
            await action().ConfigureAwait(false);
        }
        catch (Exception error)
        {
            LastError = Message(error);
        }
        finally
        {
            _gate.Release();
        }
        Raise();
    }

    private void Set(Action change)
    {
        change();
        Raise();
    }

    private void Raise() => Changed?.Invoke(this, EventArgs.Empty);
}
