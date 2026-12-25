using System.Text.Json;
using System.Text.Json.Serialization;

namespace Myra.Core;

/// The queue of automatic downloads, persisted in the profile folder and started only while Myra is open.
/// Call it from one thread. A failed download is never retried by itself.
public sealed class AutomaticDownloadQueue
{
    public const string FileName = "AutomaticDownloads.json";

    private static readonly JsonSerializerOptions Json = new()
    {
        WriteIndented = true, PropertyNameCaseInsensitive = true, Converters = { new JsonStringEnumConverter() },
    };

    private readonly string _path;
    private readonly HashSet<Guid> _starting = [];
    private List<AutomaticDownloadItem> _items = [];
    private bool _loaded;
    private bool _unsaved;

    public AutomaticDownloadQueue(string path)
    {
        _path = path;
        Load();
    }

    public IReadOnlyList<AutomaticDownloadItem> Items => _items;
    public Func<DateTimeOffset> Now { get; set; } = () => DateTimeOffset.Now;
    public TimeZoneInfo Zone { get; set; } = TimeZoneInfo.Local;

    /// Hands one item to the shared download queue under the given batch id. It throws when the download
    /// did not start.
    public Func<AutomaticDownloadItem, Guid, Task>? StartDownload { get; set; }
    /// True when the download list already has this file, so it is not queued a second time.
    public Func<AutomaticDownloadItem, bool>? AlreadyListed { get; set; }

    /// Why an episode that is due must not start by itself any more (its source is gone, the series is no
    /// longer followed), or null when it may. "Run now" is the user's own choice and is not asked.
    public Func<AutomaticDownloadItem, string?>? NotWanted { get; set; }
    /// The shared download batches, read again when a start has finished.
    public Func<IEnumerable<DownloadBatch>>? Batches { get; set; }

    public event Action? Changed;
    /// The queue file could not be read or written.
    public event Action<string>? Failed;

    /// Queues newly found episodes. Ignored while automatic downloads are off, so turning them on later
    /// does not queue episodes that were found in the meantime.
    public void Enqueue(IReadOnlyList<AutomaticDownloadCandidate> candidates, bool enabled)
    {
        if (!enabled || candidates.Count == 0) return;
        Load();
        var merged = AutomaticDownloadPolicy.Merging(candidates, _items);
        if (merged.Count != _items.Count) Commit(merged);
    }

    /// Starts an item now, outside the window.
    public Task RunNowAsync(Guid id) => StartAsync(id);

    public void Skip(Guid id)
    {
        if (Find(id) is { Status: AutomaticDownloadStatus.Pending } item && !_starting.Contains(id))
            Replace(item with { Status = AutomaticDownloadStatus.Skipped });
    }

    public Task TickAsync(bool enabled, OffPeakWindow window) => TickAsync(() => (enabled, window));

    /// Starts every due item. Called on each timer tick, and once when the queue starts. A start takes time,
    /// so the clock and the settings are read again before each one.
    public async Task TickAsync(Func<(bool Enabled, OffPeakWindow Window)> settings)
    {
        Load();
        if (_unsaved) Save();
        var tried = new HashSet<Guid>();
        while (true)
        {
            var (enabled, window) = settings();
            var due = AutomaticDownloadPolicy.DueIds(_items, enabled, window, Now(), Zone).Where(tried.Add).Take(1).ToList();
            if (due.Count == 0) return;
            if (Find(due[0]) is { } item && NotWanted?.Invoke(item) is { } reason)
                Replace(item with { Status = AutomaticDownloadStatus.Skipped, Message = reason });
            else await StartAsync(due[0]);
        }
    }

    /// Brings items up to date with the shared download batches.
    public void Reconcile(IEnumerable<DownloadBatch> batches)
    {
        var statuses = new Dictionary<Guid, TransferStatus>();
        foreach (var batch in batches) statuses[batch.Id] = batch.Status;
        var updated = AutomaticDownloadPolicy.Reconciled(_items, statuses)
            .Select((item, index) => _starting.Contains(item.Id) ? _items[index] : item).ToList();
        if (!updated.SequenceEqual(_items)) Commit(updated);
    }

    private async Task StartAsync(Guid id)
    {
        if (StartDownload is null || Find(id) is not { Status: AutomaticDownloadStatus.Pending, ManifestItem: not null } item) return;
        if (AlreadyListed?.Invoke(item) == true)
        {
            Replace(item with { Status = AutomaticDownloadStatus.Skipped, Message = AutomaticDownloadPolicy.AlreadyListed });
            return;
        }
        if (!_starting.Add(id)) return;
        try
        {
            // Recorded before the download starts, so that a restart can never start it a second time.
            var running = item with { Status = AutomaticDownloadStatus.Running, BatchId = Guid.NewGuid(), Message = null };
            Replace(running);
            if (_unsaved)
            {
                Replace(item);
                return;
            }
            try
            {
                await StartDownload(running, running.BatchId!.Value);
                Replace(running with { HandedOver = true });
            }
            catch (Exception error)
            {
                Replace(running with { Status = AutomaticDownloadStatus.Failed, Message = error.Message });
            }
        }
        finally
        {
            _starting.Remove(id);
        }
        // The batch may have finished during the start, when its news was not used.
        if (Batches is not null) Reconcile(Batches());
    }

    private AutomaticDownloadItem? Find(Guid id) => _items.FirstOrDefault(i => i.Id == id);

    private void Replace(AutomaticDownloadItem item) => Commit(_items.Select(i => i.Id == item.Id ? item : i).ToList());

    private void Commit(IReadOnlyList<AutomaticDownloadItem> updated)
    {
        _items = AutomaticDownloadPolicy.Pruned(updated);
        Save();
        Changed?.Invoke();
    }

    private void Load()
    {
        if (_loaded) return;
        List<AutomaticDownloadItem> stored = [];
        try
        {
            if (File.Exists(_path))
                stored = JsonSerializer.Deserialize<List<AutomaticDownloadItem?>>(File.ReadAllText(_path), Json)?
                    .OfType<AutomaticDownloadItem>().Where(i => i.SourceUrl is not null && i.RelativePath is not null).ToList() ?? [];
        }
        catch (JsonException)
        {
            // Keep the damaged file for the user and start an empty queue.
            try
            {
                File.Move(_path, _path + ".damaged", overwrite: true);
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException)
            {
                Failed?.Invoke($"Myra could not read the automatic download list: {error.Message}");
                return;
            }
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            // A locked file is read again later. Until then nothing is written over it.
            Failed?.Invoke($"Myra could not read the automatic download list: {error.Message}");
            return;
        }
        _loaded = true;
        // Items that arrived while the file could not be read are kept behind the stored ones.
        var known = stored.Select(i => i.SourceUrl).ToHashSet(StringComparer.Ordinal);
        _items = [.. stored, .. _items.Where(i => known.Add(i.SourceUrl))];
    }

    private void Save()
    {
        if (!_loaded)
        {
            _unsaved = true;
            return;
        }
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(_path)!);
            AtomicFile.WriteAllText(_path, JsonSerializer.Serialize(_items, Json));
            _unsaved = false;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            _unsaved = true;
            Failed?.Invoke($"Myra could not save the automatic download list: {error.Message}");
        }
    }
}
