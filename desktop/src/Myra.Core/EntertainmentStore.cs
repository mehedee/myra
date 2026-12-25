using System.Text.Json;
using System.Text.RegularExpressions;

namespace Myra.Core;

/// Raised after a catalogue reload finds newly indexed episodes of followed series.
/// Notify mirrors the user's opt-in; showing a desktop notification is the UI's job.
public sealed class NewEpisodesEventArgs(IReadOnlySet<string> episodeIds, bool notify) : EventArgs
{
    public IReadOnlySet<string> EpisodeIds { get; } = episodeIds;
    public bool Notify { get; } = notify;
    public string Message => $"{EpisodeIds.Count} new episode(s) were indexed for series you follow.";
}

/// Home catalogue plus personal records (watchlist, watched, collections, follows, history,
/// corrections). Personal data lives in EntertainmentPersonal.json, outside the disposable index.
/// A corrupt personal file is preserved untouched and the store becomes read-only.
///
/// Thread-safe. Changed fires on the calling or a worker thread; the UI must marshal.
/// Personal and Catalogue return immutable-by-convention snapshots: do not modify them.
public sealed partial class EntertainmentStore
{
    public const int EnrichmentBatch = 50;

    private readonly Func<LibraryIndex> _index;
    private readonly ISecretStore _secrets;
    private readonly DiscoveryService _discovery;
    private readonly Func<bool> _isIndexing;
    private readonly bool _automaticEnrichment;
    private readonly Lock _lock = new();
    private EntertainmentPersonalData _personal = new();
    private IReadOnlyList<EntertainmentTitle> _catalogue = [];
    private IReadOnlyList<HomeCategory> _homeShelves = [];
    private HashSet<string> _newEpisodeIds = [];
    private HashSet<string> _enrichmentIds = [];
    private readonly CancellationTokenSource _stopping = new();
    private long _lastWrite = long.MinValue / 2;
    private bool _personalDirty;
    private Task? _loading;
    private bool _reloadAgain;
    private int _enriching;
    private int _clearingContinueWatching;
    private readonly HashSet<string> _clearedPlaybackIds = [];
    private readonly Dictionary<string, long> _playbackClearVersions = [];

    public EntertainmentStore(
        Func<LibraryIndex> index,
        string? storagePath = null,
        ISecretStore? secrets = null,
        DiscoveryService? discovery = null,
        bool automaticEnrichment = true,
        Func<bool>? isIndexing = null)
    {
        _index = index;
        StoragePath = storagePath ?? AppPaths.PersonalLibraryPath;
        _secrets = secrets ?? SecretStore.CreateDefault();
        _discovery = discovery ?? new DiscoveryService();
        _automaticEnrichment = automaticEnrichment;
        _isIndexing = isIndexing ?? (() => false);
        try
        {
            CompletePendingRestore();
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            // The marker stays, so a later start tries again. The two files may not match until then: do not save over them.
            CanWrite = false;
            ErrorMessage = "A restore could not be finished, so nothing is saved now. Restart Myra to try again: " + error.Message;
        }
        _keepOriginal = File.Exists(StoragePath) && !File.Exists(DiscoveryPath);
        try
        {
            var loaded = !File.Exists(StoragePath)
                ? new EntertainmentPersonalData()
                : JsonSerializer.Deserialize<EntertainmentPersonalData>(File.ReadAllText(StoragePath), SwiftJson.Options)
                  ?? throw new InvalidImportException("Empty personal library.");
            LoadDiscovery(loaded);
            loaded.Validate();
            _personal = loaded;
        }
        catch (Exception error)
        {
            // Any failure (including unexpected shapes) keeps the file untouched and the app usable.
            CanWrite = false;
            ErrorMessage = "Personal library could not be loaded. The existing file has been preserved: " + error.Message;
        }
    }

    public string StoragePath { get; }
    public bool CanWrite { get; private set; } = true;
    public string? ErrorMessage { get; private set; }
    public bool IsEnriching => Volatile.Read(ref _enriching) == 1;
    public bool IsClearingContinueWatching => Volatile.Read(ref _clearingContinueWatching) == 1;
    /// Up Next replaced Continue Watching in 4.0; these are the same operation under the new name.
    public bool IsClearingUpNext => IsClearingContinueWatching;

    /// Incremented whenever catalogue, personal data or new-episode markers change.
    public long ProjectionRevision { get; private set; }

    public EntertainmentPersonalData Personal
    {
        get { lock (_lock) return _personal; }
    }

    public IReadOnlyList<EntertainmentTitle> Catalogue
    {
        get { lock (_lock) return _catalogue; }
    }

    /// Automatic category shelves built from the whole catalogue after each reload, in the default order.
    /// Home applies its filters on top (HomeShelfBuilder.Shelves); this list feeds the Customise Home sheet.
    public IReadOnlyList<HomeCategory> HomeShelves
    {
        get { lock (_lock) return _homeShelves; }
    }

    public IReadOnlySet<string> NewEpisodeIds
    {
        get { lock (_lock) return _newEpisodeIds; }
    }

    public event EventHandler? Changed;
    public event EventHandler<NewEpisodesEventArgs>? NewEpisodesDetected;

    private void RaiseChanged()
    {
        lock (_lock) ProjectionRevision++;
        Changed?.Invoke(this, EventArgs.Empty);
    }

    /// Shutdown: cancels catalogue preparation and enrichment, then waits up to timeout for them to stop.
    public bool StopBackgroundWork(TimeSpan timeout)
    {
        _stopping.Cancel();
        Task? loading;
        Task aliases;
        lock (_lock)
        {
            loading = _loading;
            aliases = _aliasSave;
        }
        var deadline = Environment.TickCount64 + (long)timeout.TotalMilliseconds;
        try
        {
            if (loading is not null && !loading.Wait(timeout)) return false;
            if (!aliases.Wait(Math.Max(0, (int)(deadline - Environment.TickCount64)))) return false;
        }
        catch (AggregateException)
        {
        }
        while (IsEnriching && Environment.TickCount64 < deadline) Thread.Sleep(20);
        return !IsEnriching;
    }

    public void ClearError()
    {
        ErrorMessage = null;
        RaiseChanged();
    }

    // ---------- Catalogue ----------

    /// Rebuilds (or restores) the catalogue. Concurrent calls coalesce into one more pass and all
    /// callers resume when the catalogue is current. Automatic enrichment then starts in the background.
    public Task ReloadAsync(CancellationToken cancellationToken = default)
    {
        if (_stopping.IsCancellationRequested) return Task.CompletedTask;
        if (!cancellationToken.CanBeCanceled) cancellationToken = _stopping.Token;
        lock (_lock)
        {
            if (_loading is { IsCompleted: false } running)
            {
                _reloadAgain = true;
                return running;
            }
            _loading = Task.Run(() => LoadLoopAsync(cancellationToken), CancellationToken.None);
            return _loading;
        }
    }

    private async Task LoadLoopAsync(CancellationToken cancellationToken)
    {
        bool again;
        do
        {
            lock (_lock) _reloadAgain = false;
            try
            {
                var personal = Personal;
                var prepared = await Task.Run(() => EntertainmentCatalogue.Prepare(_index(), personal, cancellationToken), cancellationToken).ConfigureAwait(false);
                lock (_lock)
                {
                    again = _reloadAgain;
                    if (!again)
                    {
                        // Playback may advance during preparation. Merge the latest history records.
                        _catalogue = prepared.Titles.Select(t => WithHistory(t, _personal)).ToList();
                        _enrichmentIds = [.. prepared.EnrichmentIds];
                    }
                }
                if (!again)
                {
                    var shelves = HomeCategoryBuilder.Categories(prepared.Titles, minimum: HomeCategoryRules.MinimumBrowseCount);
                    lock (_lock) _homeShelves = shelves;
                    RaiseChanged();
                    SaveSearchAliases(prepared.Titles);
                    DiscoverEpisodes();
                }
            }
            catch (OperationCanceledException)
            {
                return;
            }
            catch (Exception error)
            {
                // Background work: report every failure in the UI instead of faulting an unobserved task.
                ErrorMessage = error.Message;
                RaiseChanged();
                lock (_lock) again = _reloadAgain;
            }
        } while (again);

        bool enrich;
        lock (_lock) enrich = _automaticEnrichment && _enrichmentIds.Count > 0;
        if (enrich && HasTmdbToken()) _ = EnrichCoreAsync(null, _stopping.Token);
    }

    /// Lets Global search find provider and corrected titles ("Amelie" for a French file name). Runs once
    /// at a time at low priority; a failure only means aliases are refreshed by the next reload.
    private Task _aliasSave = Task.CompletedTask;

    private void SaveSearchAliases(IReadOnlyList<EntertainmentTitle> titles)
    {
        lock (_lock)
        {
            var stopping = _stopping.Token;
            _aliasSave = _aliasSave.ContinueWith(_ =>
            {
                try
                {
                    _index().SaveSearchAliases(titles, stopping);
                }
                catch (Exception error) when (error is OperationCanceledException or LibraryIndexException or Microsoft.Data.Sqlite.SqliteException or ObjectDisposedException)
                {
                }
            }, CancellationToken.None, TaskContinuationOptions.None, TaskScheduler.Default);
        }
    }

    private bool HasTmdbToken()
    {
        try
        {
            return _secrets.Read(SecretNames.TmdbReadToken).Trim().Length > 0;
        }
        catch (SecretStoreException)
        {
            return false;
        }
    }

    private EntertainmentTitle WithHistory(EntertainmentTitle title, EntertainmentPersonalData personal)
    {
        if (!title.Versions.Any(v => personal.History.ContainsKey(v.Id) || _clearedPlaybackIds.Contains(v.Id))) return title;
        return title with
        {
            Versions = title.Versions.Select(v => personal.History.TryGetValue(v.Id, out var record)
                ? v with { ProgressSeconds = record.Seconds, Duration = record.Duration, LastPlayed = record.Updated }
                : _clearedPlaybackIds.Contains(v.Id) && IsUnfinished(v.ProgressSeconds, v.Duration)
                    ? v with { ProgressSeconds = 0, Duration = 0, LastPlayed = null }
                : v).ToList(),
        };
    }

    /// A new playback session may record progress again after the user cleared its previous session.
    public void BeginPlayback(GlobalSearchResult media)
    {
        lock (_lock) _clearedPlaybackIds.Remove(media.Entry.Url.AbsoluteUri);
    }

    /// Capture before queuing a save. A save from before a clear stays invalid after playback restarts.
    public long PlaybackRecordingVersion(GlobalSearchResult media)
    {
        var id = media.Entry.Url.AbsoluteUri;
        lock (_lock) return _clearedPlaybackIds.Contains(id) ? -1 : _playbackClearVersions.GetValueOrDefault(id);
    }

    /// Serializes player index writes with clearing so queued saves cannot recreate cleared entries.
    public void SavePlaybackPosition(GlobalSearchResult media, double seconds, double duration, long? recordingVersion = null)
    {
        var id = media.Entry.Url.AbsoluteUri;
        lock (_lock)
        {
            if (_clearedPlaybackIds.Contains(id)
                || (recordingVersion is { } version && version != _playbackClearVersions.GetValueOrDefault(id))) return;
            _index().SavePlaybackPosition(media.Entry.Url, seconds, duration);
        }
    }

    public Task<bool> ClearUpNextAsync() => ClearContinueWatchingAsync();

    /// Clears unfinished progress from both durable stores. Watched and finished records are retained.
    public async Task<bool> ClearContinueWatchingAsync()
    {
        if (Interlocked.CompareExchange(ref _clearingContinueWatching, 1, 0) != 0) return false;
        try
        {
            RaiseChanged();
            return await Task.Run(() =>
            {
                lock (_lock)
                {
                    if (!CanWrite)
                    {
                        ErrorMessage = "Personal data is read-only; Continue Watching was not cleared.";
                        return false;
                    }
                    var previous = _personal;
                    var wrotePersonal = false;
                    try
                    {
                        var index = _index();
                        var inventory = index.Inventory();
                        var indexedIds = inventory.Select(v => v.Id).ToHashSet();
                        var orphanHistory = previous.History.Keys.Where(id => !indexedIds.Contains(id))
                            .Select(HistoryVersion).OfType<EntertainmentVersion>();
                        var watchedUrls = EntertainmentGrouping.Group(inventory.Concat(orphanHistory), previous.MatchCorrections)
                            .Where(t => previous.Watched.Contains(t.Id)).SelectMany(t => t.Versions).Select(v => v.Id).ToHashSet();
                        var personalIds = previous.History.Where(p => !watchedUrls.Contains(p.Key) && IsUnfinished(p.Value.Seconds, p.Value.Duration))
                            .Select(p => p.Key).ToHashSet();
                        var indexIds = inventory.Where(v => !watchedUrls.Contains(v.Id) && IsUnfinished(v.ProgressSeconds, v.Duration))
                            .Select(v => v.Id).ToHashSet();
                        var ids = personalIds.Union(indexIds).ToHashSet();
                        if (ids.Count == 0) return true;
                        var updated = previous.Clone();
                        foreach (var id in personalIds) updated.History.Remove(id);
                        var retainedPlayback = inventory.Where(v => ids.Contains(v.Id) && !indexIds.Contains(v.Id))
                            .GroupBy(v => v.Id).ToDictionary(g => g.Key, g => g.First());
                        var catalogue = _catalogue.Select(t => WithHistory(t with
                        {
                            Versions = t.Versions.Select(v => ids.Contains(v.Id) ? v with
                            {
                                ProgressSeconds = retainedPlayback.GetValueOrDefault(v.Id)?.ProgressSeconds ?? 0,
                                Duration = retainedPlayback.GetValueOrDefault(v.Id)?.Duration ?? 0,
                                LastPlayed = retainedPlayback.GetValueOrDefault(v.Id)?.LastPlayed,
                            } : v).ToList(),
                        }, updated)).ToList();
                        Write(updated);
                        wrotePersonal = true;
                        index.ClearPlaybackPositions(indexIds);
                        _personal = updated;
                        _clearedPlaybackIds.UnionWith(ids);
                        foreach (var id in ids) _playbackClearVersions[id] = _playbackClearVersions.GetValueOrDefault(id) + 1;
                        _catalogue = catalogue;
                        if (_loading is { IsCompleted: false }) _reloadAgain = true;
                        ErrorMessage = null;
                        return true;
                    }
                    catch (Exception error)
                    {
                        if (wrotePersonal)
                        {
                            try { Write(previous); }
                            catch (Exception recovery)
                            {
                                ErrorMessage = "Clearing failed and personal history recovery failed: " + recovery.Message;
                                return false;
                            }
                        }
                        ErrorMessage = "Continue Watching could not be cleared: " + error.Message;
                        return false;
                    }
                }
            }).ConfigureAwait(false);
        }
        finally
        {
            Volatile.Write(ref _clearingContinueWatching, 0);
            RaiseChanged();
        }
    }

    private static bool IsUnfinished(double seconds, double duration) => seconds >= 5 && (duration == 0 || duration > seconds + 10);

    /// Recover title identity for watched history whose source file is no longer indexed.
    private static EntertainmentVersion? HistoryVersion(string id)
    {
        if (!Uri.TryCreate(id, UriKind.Absolute, out var url)
            || !(url.IsFile || url.Scheme is "http" or "https") || url.Segments.Length == 0) return null;
        var name = Uri.UnescapeDataString(url.Segments[^1]);
        var media = new GlobalSearchResult(Guid.Empty, "", url.Parent(), new DirectoryEntry(name, url, EntryKind.File), name, null);
        return new EntertainmentVersion(media, DateTimeOffset.MinValue);
    }

    /// Enriches up to 50 titles that lack fresh TMDB data. Pauses while indexing runs. Ambiguous titles
    /// are remembered for 7 days and reported so the user can Correct Match.
    /// Runs on a worker thread: it opens the index and reads the token before its first await.
    public Task EnrichAsync(CancellationToken cancellationToken = default) => Task.Run(() => EnrichCoreAsync(null, cancellationToken));

    /// Looks up one title the user asked for, also when its details are still fresh.
    public Task EnrichTitleAsync(string titleId, CancellationToken cancellationToken = default) =>
        Task.Run(() => EnrichCoreAsync(titleId, cancellationToken));

    private async Task EnrichCoreAsync(string? titleId, CancellationToken cancellationToken)
    {
        if (!cancellationToken.CanBeCanceled) cancellationToken = _stopping.Token;
        if (cancellationToken.IsCancellationRequested || _isIndexing() || Interlocked.CompareExchange(ref _enriching, 1, 0) != 0) return;
        RaiseChanged();
        try
        {
            var token = _secrets.Read(SecretNames.TmdbReadToken).Trim();
            if (token.Length == 0) throw new DiscoveryException(DiscoveryErrorKind.MissingToken);
            var index = _index();
            // Recomputed each run, so a failed title returns once its retry interval has passed.
            if (titleId is null)
            {
                var eligible = EntertainmentCatalogue.Eligible(index, Catalogue, Personal, DateTimeOffset.Now);
                lock (_lock) _enrichmentIds = eligible;
            }
            List<EntertainmentTitle> targets;
            // Titles without any metadata go first, so an upgrade's stale records never hold up new titles.
            lock (_lock)
                targets = _catalogue.Where(t => titleId is null ? _enrichmentIds.Contains(t.Id) : t.Id == titleId).OrderBy(t => t.Metadata is null ? 0 : 1)
                    .Take(EnrichmentBatch).ToList();
            var uncertain = 0;
            foreach (var target in targets)
            {
                while (_isIndexing()) await Task.Delay(500, cancellationToken).ConfigureAwait(false);
                cancellationToken.ThrowIfCancellationRequested();
                var correction = EntertainmentCatalogue.CorrectionFor(target, Personal);
                try
                {
                    var metadata = await _discovery.LookupAsync(target, correction, token, index, cancellationToken).ConfigureAwait(false);
                    metadata = EntertainmentCatalogue.WithOmdbRatings(index, target, metadata);
                    lock (_lock)
                    {
                        _catalogue = _catalogue.Select(t => t.Id == target.Id ? t with { Metadata = metadata } : t).ToList();
                        _enrichmentIds.Remove(target.Id);
                    }
                    RaiseChanged();
                    SaveSearchAliases([target with { Metadata = metadata }]);
                }
                catch (DiscoveryException error) when (error.Kind == DiscoveryErrorKind.Ambiguous)
                {
                    uncertain++;
                    await Task.Run(() => index.SaveMetadata("tmdb-attempt|" + target.MetadataCacheKey(correction?.ProviderId), "ambiguous"), cancellationToken).ConfigureAwait(false);
                    lock (_lock) _enrichmentIds.Remove(target.Id);
                }
                catch (DiscoveryException error) when (error.Kind == DiscoveryErrorKind.InvalidResponse)
                {
                    // Skip this title for a day, then stop the run as before.
                    index.SaveMetadata("tmdb-attempt|" + target.MetadataCacheKey(correction?.ProviderId), EntertainmentCatalogue.FailedAttempt);
                    lock (_lock) _enrichmentIds.Remove(target.Id);
                    throw;
                }
            }
            if (uncertain > 0)
                ErrorMessage = $"{uncertain} titles need a confident match. Use Correct Match. Enrichment processes up to {EnrichmentBatch} titles per run.";
        }
        catch (OperationCanceledException)
        {
        }
        catch (Exception error)
        {
            ErrorMessage = error.Message;
        }
        finally
        {
            Volatile.Write(ref _enriching, 0);
            RaiseChanged();
        }
    }

    public EntertainmentTitle? TitleContaining(GlobalSearchResult media)
    {
        var id = media.Entry.Url.AbsoluteUri;
        return Catalogue.FirstOrDefault(t => t.Versions.Any(v => v.Id == id));
    }

    /// Alternate releases of the same movie/episode as media (same season and episode), from the catalogue.
    public List<EntertainmentVersion> Variants(GlobalSearchResult media)
    {
        var id = media.Entry.Url.AbsoluteUri;
        if (TitleContaining(media) is not { } title || title.Versions.FirstOrDefault(v => v.Id == id) is not { } selected) return [];
        return title.Versions.Where(v => v.Season == selected.Season && v.Episode == selected.Episode).ToList();
    }

    public bool HasNewEpisode(EntertainmentVersion version) => NewEpisodeIds.Contains(FollowedEpisodes.EpisodeId(version));

    private void DiscoverEpisodes()
    {
        HashSet<string> found;
        HashSet<string> current;
        lock (_lock)
        {
            current = FollowedEpisodes.Current(_catalogue, _personal.Followed);
            found = [.. current.Except(_personal.KnownEpisodeIds)];
            if (found.Count > 0) _newEpisodeIds = [.. _newEpisodeIds.Union(found)];
        }
        if (found.Count == 0) return;
        Mutate(data => data.KnownEpisodeIds.UnionWith(current));
        NewEpisodesDetected?.Invoke(this, new NewEpisodesEventArgs(found, Personal.Preferences.Notifications));
    }

    // ---------- Personal records ----------

    public bool ToggleWatchlist(string titleId) => Mutate(data => Toggle(data.Watchlist, titleId));
    public bool ToggleWatched(string titleId) => Mutate(data => Toggle(data.Watched, titleId));

    // ---------- Recommendation feedback ----------

    /// More Like This, Less Like This and Not Tonight. Like and Dislike are exclusive toggles; Not Tonight
    /// hides the title for MyraRecommendationFeedback.DismissalLifetime. Saved in personal data.
    public bool React(MyraReaction reaction, string titleId, DateTimeOffset? at = null) => Mutate(data =>
    {
        if (reaction == MyraReaction.NotTonight)
        {
            var feedback = data.RecommendationFeedback ?? new MyraRecommendationFeedback();
            feedback.Apply(reaction, titleId, at ?? DateTimeOffset.Now);
            data.RecommendationFeedback = feedback;
            return;
        }
        // Toggles act on what the user chose here or before thumbs, never on star ratings.
        var chosen = MyraThumbs.Chosen(data, titleId);
        var on = reaction == MyraReaction.Like ? chosen is MyraThumb.Up or MyraThumb.Love : chosen == MyraThumb.Down;
        MyraThumbs.Write(data, titleId, on ? null : reaction == MyraReaction.Like ? MyraThumb.Up : MyraThumb.Down);
    });

    /// Sets or clears (null) the thumb and mirrors it into liked and disliked for older versions.
    public bool SetThumb(string titleId, MyraThumb? thumb) => Mutate(data => MyraThumbs.Write(data, titleId, thumb));

    /// Ends every "Not Tonight" at once.
    public bool BringBackNotTonight() => Mutate(data => data.RecommendationFeedback?.Dismissed.Clear());

    // ---------- Home categories (Customise Home) ----------

    /// The saved choices, or the defaults when none were saved.
    public HomeCategoryPreferences HomeCategoryPreferences => Personal.HomeCategories?.Clone() ?? new HomeCategoryPreferences();

    /// Every automatic shelf in the user's arrangement, including hidden shelves for the Customise Home sheet.
    public List<ArrangedHomeCategory> ArrangedHomeCategories() => HomeCategoryPreferences.Arrange(HomeShelves);

    public bool SetHomeCategoryHidden(string id, bool isHidden) => MutateHomeCategories(p => p.SetHidden(id, isHidden));

    public bool SetHomeCategoryPinned(string id, bool isPinned) => MutateHomeCategories(p => p.SetPinned(id, isPinned));

    /// Moves one shelf to destination in the current arrangement, then stores the full order.
    public bool MoveHomeCategory(string id, int destination)
    {
        var current = ArrangedHomeCategories().Select(c => c.Id).ToList();
        return MutateHomeCategories(p => p.Move(id, destination, current));
    }

    public bool SetHomeCategoryOrder(IEnumerable<string> ids)
    {
        var order = ids.ToList();
        return MutateHomeCategories(p => p.SetOrder(order));
    }

    /// Restores the default order, pins and visibility for every automatic shelf.
    public bool ResetHomeCategories() => Mutate(data => data.HomeCategories = new HomeCategoryPreferences());

    public bool SetHomeSectionHidden(string id, bool isHidden) => MutateHomeCategories(p => p.SetSectionHidden(id, isHidden));

    public bool MoveHomeSection(string id, int offset) => MutateHomeCategories(p => p.MoveSection(id, offset));

    private bool MutateHomeCategories(Action<HomeCategoryPreferences> change) => Mutate(data =>
    {
        var preferences = data.HomeCategories ?? new HomeCategoryPreferences();
        change(preferences);
        data.HomeCategories = preferences;
    });

    /// Following records the series' current episodes as the baseline, so only later ones are new.
    public bool ToggleFollow(string titleId)
    {
        var title = Catalogue.FirstOrDefault(t => t.Id == titleId);
        return Mutate(data =>
        {
            Toggle(data.Followed, titleId);
            if (data.Followed.Contains(titleId) && title is not null)
                data.KnownEpisodeIds.UnionWith(title.Versions.Select(FollowedEpisodes.EpisodeId));
        });
    }

    public bool CreateCollection(string name)
    {
        name = name.Trim();
        if (name.Length == 0) return false;
        return Mutate(data => data.Collections.Add(new EntertainmentCollection { Name = Truncate(name, 200) }));
    }

    public bool RenameCollection(Guid id, string name)
    {
        name = name.Trim();
        if (name.Length == 0) return false;
        return Mutate(data =>
        {
            if (data.Collections.FirstOrDefault(c => c.Id == id) is { } collection) collection.Name = Truncate(name, 200);
        });
    }

    public bool DeleteCollection(Guid id) => Mutate(data => data.Collections.RemoveAll(c => c.Id == id));

    public bool ToggleCollection(string titleId, Guid collectionId) => Mutate(data =>
    {
        if (data.Collections.FirstOrDefault(c => c.Id == collectionId) is { } collection) Toggle(collection.TitleIds, titleId);
    });

    /// Opt-in flag for followed-show notifications. Asking the OS for permission is the UI's job.
    public bool SetNotifications(bool enabled) => Mutate(data => data.Preferences.Notifications = enabled);

    /// Corrects one or more files' identity. Everything saved for a title moves with it once all its files are corrected. Reloads the catalogue. Returns false for invalid input.
    public async Task<bool> CorrectMatchAsync(
        IReadOnlyList<string> versionIds, string title, string? year, EntertainmentKind kind, int? providerId = null,
        CancellationToken cancellationToken = default)
    {
        var name = title.Trim();
        year = string.IsNullOrWhiteSpace(year) ? null : year.Trim();
        if (versionIds.Count == 0 || name.Length == 0 || name.Length > 300 || providerId is <= 0
            || (year is not null && !EntertainmentGrouping.YearPattern().IsMatch(year)))
        {
            ErrorMessage = "Enter a title, an optional four-digit year, and a positive TMDB ID.";
            RaiseChanged();
            return false;
        }
        var catalogue = Catalogue;
        var nextId = EntertainmentGrouping.TitleId(kind, name, year);
        var changed = Mutate(data =>
        {
            var corrected = versionIds.ToHashSet(StringComparer.Ordinal);
            foreach (var versionId in corrected)
                data.MatchCorrections[versionId] = new EntertainmentMatchCorrection(name, year, kind, providerId);
            // A title that keeps some of its files also keeps what the user saved for it.
            foreach (var title in catalogue)
                if (title.Id != nextId && title.Versions.Count > 0 && title.Versions.All(v => corrected.Contains(v.Id)))
                    MoveTitle(data, title.Id, nextId);
        });
        if (changed) await ReloadAsync(cancellationToken).ConfigureAwait(false);
        return changed;
    }

    /// Saves playback progress for history, Continue Watching and resume. Ignores invalid numbers.
    /// persist: false (periodic progress during playback) updates memory at once but writes the
    /// personal file at most once per PlaybackWriteInterval; FlushPersonal writes what is pending.
    public void RecordPlayback(GlobalSearchResult media, double seconds, double duration, DateTimeOffset? now = null, bool persist = true)
    {
        if (!double.IsFinite(seconds) || !double.IsFinite(duration) || seconds < 0 || duration < 0) return;
        var id = media.Entry.Url.AbsoluteUri;
        var record = new EntertainmentPlaybackRecord(seconds, duration, now ?? DateTimeOffset.Now);
        lock (_lock)
        {
            if (_clearedPlaybackIds.Contains(id)) return;
            if (!CanWrite)
            {
                ErrorMessage = "Personal data is read-only because the existing file could not be loaded.";
                return;
            }
            var updated = _personal.Clone();
            updated.History[id] = record;
            var write = persist || Environment.TickCount64 - _lastWrite >= (long)PlaybackWriteInterval.TotalMilliseconds;
            if (write)
            {
                try
                {
                    updated.Validate();
                    Write(updated);
                }
                catch (Exception error) when (error is InvalidImportException or IOException or UnauthorizedAccessException)
                {
                    ErrorMessage = error.Message;
                    return;
                }
            }
            _personal = updated;
            _personalDirty = !write;
            _catalogue = _catalogue.Select(t => t.Versions.Any(v => v.Id == id)
                ? t with { Versions = t.Versions.Select(v => v.Id == id ? v with { ProgressSeconds = seconds, Duration = duration, LastPlayed = record.Updated } : v).ToList() }
                : t).ToList();
        }
        RaiseChanged();
    }

    /// Longest delay before periodic playback progress reaches the personal file.
    public static readonly TimeSpan PlaybackWriteInterval = TimeSpan.FromSeconds(60);

    /// Writes progress that RecordPlayback kept in memory. Returns false when the write failed.
    public bool FlushPersonal()
    {
        lock (_lock)
        {
            if (!_personalDirty || !CanWrite) return true;
            try
            {
                Write(_personal);
                return true;
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException)
            {
                ErrorMessage = error.Message;
                return false;
            }
        }
    }

    /// A naturally finished movie becomes watched; the file's progress is set to its full duration.
    public void MarkPlaybackEnded(GlobalSearchResult media)
    {
        var id = media.Entry.Url.AbsoluteUri;
        if (TitleContaining(media) is not { } title) return;
        if (title.Kind == EntertainmentKind.Movie) Mutate(data => data.Watched.Add(title.Id));
        if (Personal.History.TryGetValue(id, out var record)) RecordPlayback(media, record.Duration, record.Duration);
    }

    private static void Toggle(HashSet<string> set, string value)
    {
        if (!set.Add(value)) set.Remove(value);
    }

    private static string Truncate(string value, int length) => value.Length <= length ? value : value[..length];

    /// Applies a change to a copy, validates it, writes it atomically and then publishes it.
    private bool Mutate(Action<EntertainmentPersonalData> change)
    {
        lock (_lock)
        {
            if (!CanWrite)
            {
                ErrorMessage = "Personal data is read-only because the existing file could not be loaded.";
            }
            else
            {
                var updated = _personal.Clone();
                change(updated);
                try
                {
                    updated.Validate();
                    Write(updated);
                    _personal = updated;
                    _personalDirty = false;
                    ProjectionRevision++;
                }
                catch (Exception error) when (error is InvalidImportException or IOException or UnauthorizedAccessException)
                {
                    ErrorMessage = error.Message;
                    return false;
                }
            }
        }
        Changed?.Invoke(this, EventArgs.Empty);
        return CanWrite;
    }

    private void Write(EntertainmentPersonalData data)
    {
        WriteProfile(data);
        _lastWrite = Environment.TickCount64;
        _personalDirty = false;
    }

    // ---------- Portable export / import (personal part) ----------

    /// Builds a portable archive. URL credentials, query strings and fragments are removed from every
    /// library reference, including sources and marker keys. Throws when two references collide.
    public byte[] ExportArchive(IReadOnlyList<EntertainmentSource> sources, EntertainmentAppPreferences? appPreferences, PlayerPersonalState? playerState)
    {
        var cleaned = Personal.Clone();
        cleaned.Watchlist = PortableIds(cleaned.Watchlist);
        cleaned.Watched = PortableIds(cleaned.Watched);
        cleaned.Followed = PortableIds(cleaned.Followed);
        cleaned.KnownEpisodeIds = PortableIds(cleaned.KnownEpisodeIds);
        foreach (var collection in cleaned.Collections) collection.TitleIds = PortableIds(collection.TitleIds);
        cleaned.History = PortableDictionary(cleaned.History);
        cleaned.MatchCorrections = PortableDictionary(cleaned.MatchCorrections);
        if (cleaned.RecommendationFeedback is { } feedback)
        {
            // Feedback is advisory: two references that differ only by credentials merge instead of failing the export.
            feedback.Liked = feedback.Liked.Select(PortableId).ToHashSet();
            feedback.Disliked = feedback.Disliked.Select(PortableId).ToHashSet();
            var dismissed = new Dictionary<string, DateTimeOffset>();
            foreach (var (id, date) in feedback.Dismissed)
            {
                var portable = PortableId(id);
                dismissed[portable] = dismissed.TryGetValue(portable, out var existing) && existing > date ? existing : date;
            }
            feedback.Dismissed = dismissed;
        }
        cleaned.Thumbs = PortableAdvisory(cleaned.Thumbs);
        cleaned.TitleQualities = PortableAdvisory(cleaned.TitleQualities);
        cleaned.Ratings = PortableAdvisory(cleaned.Ratings);
        cleaned.Notes = PortableAdvisory(cleaned.Notes);
        // Unknown keys can hold library references that cannot be cleaned, so they stay on this computer.
        cleaned.OtherData = null;
        cleaned.Preferences.OtherData = null;
        foreach (var collection in cleaned.SmartCollections ?? []) collection.OtherData = null;
        ArchivePlayerState? player = playerState is null ? null : ArchivePlayerState.From(playerState) with
        {
            Markers = PortableDictionary(playerState.Markers),
        };
        var archive = new EntertainmentArchive
        {
            Personal = cleaned,
            Sources = sources.Select(s => s with { Url = PortableId(s.Url) }).ToList(),
            AppPreferences = appPreferences,
            PlayerState = player,
        };
        var data = JsonSerializer.SerializeToUtf8Bytes(archive, SwiftJson.Indented);
        PreviewImport(data);
        return data;
    }

    /// Parses and validates an archive (20 MB limit, version 1, sources, personal data, player state).
    public static EntertainmentArchive PreviewImport(byte[] data)
    {
        if (data.Length > 20_000_000) throw new InvalidImportException("Backup exceeds 20 MB.");
        EntertainmentArchive? archive;
        try
        {
            archive = JsonSerializer.Deserialize<EntertainmentArchive>(data, SwiftJson.Options);
        }
        catch (Exception error) when (error is JsonException or NotSupportedException or ArgumentException)
        {
            throw new InvalidImportException("The backup is not a valid Myra personal library file: " + error.Message);
        }
        if (archive is null || archive.Personal is null || archive.Sources is null) throw new InvalidImportException("The backup is incomplete.");
        if (archive.SchemaVersion != 1) throw new InvalidImportException("Unsupported backup version.");
        archive.Personal.Validate();
        if (archive.Sources.Count > 1000 || archive.Sources.Any(s => s is null)
            || archive.Sources.Select(s => s.Id).Distinct().Count() != archive.Sources.Count)
            throw new InvalidImportException("Invalid or duplicate sources.");
        foreach (var source in archive.Sources)
        {
            if (source is null || string.IsNullOrWhiteSpace(source.Name) || source.Name.Length > 300
                || !Uri.TryCreate(source.Url, UriKind.Absolute, out var url) || url.Scheme is not ("http" or "https")
                || url.Host.Length == 0 || url.UserInfo.Length > 0)
                throw new InvalidImportException("Sources must use HTTP(S) URLs without embedded credentials.");
            try
            {
                _ = new UrlBoundary(url);
            }
            catch (DirectoryException)
            {
                throw new InvalidImportException("Sources must use HTTP(S) URLs without embedded credentials.");
            }
        }
        if (archive.PlayerState is { } state)
        {
            if (!float.IsFinite(state.Speed) || state.Speed < 0.25f || state.Speed > 4 || state.Markers is null || state.Markers.Count > 100_000
                || state.AudioLanguage is not { Length: > 0 and <= 20 } || state.SubtitleLanguage is not { Length: > 0 and <= 20 })
                throw new InvalidImportException("Invalid player preferences.");
            foreach (var markers in state.Markers.Values)
                foreach (var range in new[] { markers?.Intro, markers?.Outro })
                    if (range is not null && !(double.IsFinite(range.Start) && double.IsFinite(range.End) && range.Start >= 0 && range.End > range.Start))
                        throw new InvalidImportException("Invalid skip ranges.");
        }
        return archive;
    }

    /// Applies the personal part of an archive. The current personal file is copied to
    /// "EntertainmentPersonal.backup-{id}.json" first. Merge unions sets, adds unknown collections,
    /// prefers imported corrections and keeps the newer history record per file.
    public string? ApplyArchive(EntertainmentArchive archive, bool replace)
    {
        PreviewImport(JsonSerializer.SerializeToUtf8Bytes(archive, SwiftJson.Options));
        if (!CanWrite) throw new InvalidImportException("The personal library is unavailable; its existing file has been preserved.");
        string? backup = null;
        lock (_lock)
        {
            if (File.Exists(StoragePath))
            {
                backup = Path.Combine(Path.GetDirectoryName(StoragePath)!,
                    Path.GetFileNameWithoutExtension(StoragePath) + $".backup-{Guid.NewGuid().ToString().ToUpperInvariant()}.json");
                File.Copy(StoragePath, backup);
                if (File.Exists(DiscoveryPath))
                    File.Copy(DiscoveryPath, Path.ChangeExtension(backup, null) + "." + DiscoveryFileName);
            }
            var result = replace ? archive.Personal.Clone() : Merge(_personal, archive.Personal);
            result.Validate();
            Write(result);
            _personal = result;
            ProjectionRevision++;
        }
        Changed?.Invoke(this, EventArgs.Empty);
        return backup;
    }

    internal static EntertainmentPersonalData Merge(EntertainmentPersonalData current, EntertainmentPersonalData incoming)
    {
        var result = current.Clone();
        result.Watchlist.UnionWith(incoming.Watchlist);
        result.Watched.UnionWith(incoming.Watched);
        result.Followed.UnionWith(incoming.Followed);
        result.KnownEpisodeIds.UnionWith(incoming.KnownEpisodeIds);
        foreach (var collection in incoming.Collections)
        {
            if (result.Collections.FirstOrDefault(c => c.Id == collection.Id) is { } existing) existing.TitleIds.UnionWith(collection.TitleIds);
            else result.Collections.Add(collection.Clone());
        }
        foreach (var (key, value) in incoming.MatchCorrections) result.MatchCorrections[key] = value;
        foreach (var (key, value) in incoming.History)
            if (!result.History.TryGetValue(key, out var old) || old.Updated <= value.Updated) result.History[key] = value;
        if (incoming.RecommendationFeedback is { } feedback)
            result.RecommendationFeedback = MyraRecommendationFeedback.Merge(result.RecommendationFeedback, feedback);
        // An explicit thumb from either side beats liked, disliked and stars; the current thumb beats the incoming one.
        foreach (var (id, thumb) in incoming.Thumbs ?? []) (result.Thumbs ??= []).TryAdd(id, thumb);
        MyraThumbs.Mirror(result);
        foreach (var (id, stars) in incoming.Ratings ?? []) (result.Ratings ??= []).TryAdd(id, stars);
        foreach (var (id, note) in incoming.Notes ?? []) (result.Notes ??= []).TryAdd(id, note);
        MergeSmartCollections(result, incoming);
        foreach (var (id, quality) in incoming.TitleQualities ?? []) (result.TitleQualities ??= []).TryAdd(id, quality);
        result.Preferences.PreferredQuality ??= incoming.Preferences.PreferredQuality;
        return result;
    }

    [GeneratedRegex(@"https?://[^|\s]+", RegexOptions.IgnoreCase)]
    private static partial Regex UrlInText();

    /// Removes URL credentials, queries and fragments from every URL inside an identity reference.
    public static string PortableId(string value) => UrlInText().Replace(value, match =>
    {
        if (!Uri.TryCreate(match.Value, UriKind.Absolute, out var url))
            throw new InvalidImportException("A library URL could not be prepared for export.");
        return url.GetComponents(UriComponents.SchemeAndServer | UriComponents.Path, UriFormat.UriEscaped);
    });

    /// For advisory maps: references that differ only by credentials merge (the first one wins).
    private static Dictionary<string, TValue>? PortableAdvisory<TValue>(Dictionary<string, TValue>? values)
    {
        if (values is null) return null;
        var result = new Dictionary<string, TValue>();
        foreach (var (key, value) in values) result.TryAdd(PortableId(key), value);
        return result;
    }

    private static HashSet<string> PortableIds(HashSet<string> values)
    {
        var result = values.Select(PortableId).ToHashSet();
        if (result.Count != values.Count) throw DuplicateReferences();
        return result;
    }

    private static Dictionary<string, TValue> PortableDictionary<TValue>(Dictionary<string, TValue> values)
    {
        var result = new Dictionary<string, TValue>();
        foreach (var (key, value) in values)
            if (!result.TryAdd(PortableId(key), value)) throw DuplicateReferences();
        return result;
    }

    private static InvalidImportException DuplicateReferences() => new(
        "Two library references differ only by credentials or query tokens. Resolve duplicate sources before exporting.");
}
