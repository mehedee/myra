using System.Collections.ObjectModel;
using System.Diagnostics;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace Myra.Core;

public static class AtomicFile
{
    /// Writes to a temporary file, flushes it to disk, then renames it over the target, so a crash
    /// or power loss leaves either the old or the new document, never a half-written one.
    public static void WriteAllText(string path, string contents) => WriteAllBytes(path, new UTF8Encoding(false).GetBytes(contents));

    public static void WriteAllBytes(string path, byte[] contents)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(path))!);
        var temporary = path + ".tmp";
        using (var stream = new FileStream(temporary, FileMode.Create, FileAccess.Write, FileShare.None))
        {
            stream.Write(contents);
            stream.Flush(flushToDisk: true);
        }
        File.Move(temporary, path, overwrite: true);
    }
}

/// Replaces SwiftData: sources, downloads and settings in one JSON document.
public sealed class AppStore
{
    private static readonly JsonSerializerOptions Options = new()
    {
        WriteIndented = true,
        Converters = { new JsonStringEnumConverter() },
    };

    private readonly string _path;

    public ObservableCollection<Category> Categories { get; set; } = [];
    public ObservableCollection<DownloadBatch> Batches { get; set; } = [];
    public ObservableCollection<DownloadItem> Items { get; set; } = [];
    public AppSettings Settings { get; set; } = new();

    private sealed class Document
    {
        public int Version { get; set; } = 1;
        public ObservableCollection<Category> Categories { get; set; } = [];
        public ObservableCollection<DownloadBatch> Batches { get; set; } = [];
        public ObservableCollection<DownloadItem> Items { get; set; } = [];
        public AppSettings Settings { get; set; } = new();
    }

    private AppStore(string path) => _path = path;

    public static AppStore Load(string? path = null)
    {
        var store = new AppStore(path ?? AppPaths.StorePath);
        if (!File.Exists(store._path)) return store;
        try
        {
            var document = JsonSerializer.Deserialize<Document>(File.ReadAllText(store._path), Options) ?? new Document();
            store.Categories = document.Categories;
            store.Batches = document.Batches;
            store.Items = document.Items;
            store.Settings = document.Settings;
        }
        catch (Exception error)
        {
            // Keep the unreadable file for recovery instead of overwriting it. When even a copy
            // cannot be made, saving stays blocked so the original is never replaced.
            store.LoadError = "Myra.json could not be loaded: " + error.Message;
            try
            {
                var aside = store._path + $".corrupt-{DateTime.Now:yyyyMMddHHmmss}";
                if (!File.Exists(aside)) File.Copy(store._path, aside);
                store.LoadError += " A copy was kept at " + aside + ".";
            }
            catch (Exception)
            {
                store._saveBlocked = true;
            }
        }
        return store;
    }

    private bool _saveBlocked;

    /// Absolute path of Myra.json.
    public string FilePath => Path.GetFullPath(_path);

    /// Set when the existing document could not be read; the app continues with defaults.
    public string? LoadError { get; private set; }

    public void Save()
    {
        if (_saveBlocked) throw new IOException("Myra.json could not be read earlier and was left untouched. Restart Myra to retry.");
        var order = Interlocked.Increment(ref _saveOrder);
        Write(Serialize(), order);
    }

    private readonly Lock _writeLock = new();
    private long _saveOrder, _written;

    /// Takes the snapshot now, on the caller's thread, and writes it on a worker. A failure is logged,
    /// never thrown: the next Save writes the whole document again.
    public Task SaveInBackground()
    {
        try
        {
            if (_saveBlocked) throw new IOException("Myra.json could not be read earlier and was left untouched.");
            var order = Interlocked.Increment(ref _saveOrder);
            var contents = Serialize();
            return Task.Run(() =>
            {
                try
                {
                    Write(contents, order);
                }
                catch (Exception error)
                {
                    Trace.TraceWarning("Settings were not saved: " + error.Message);
                }
            });
        }
        catch (Exception error)
        {
            Trace.TraceWarning("Settings were not saved: " + error.Message);
            return Task.CompletedTask;
        }
    }

    /// One writer at a time, and an older snapshot never replaces a newer one.
    private void Write(string contents, long order)
    {
        lock (_writeLock)
        {
            if (order < _written) return;
            AtomicFile.WriteAllText(_path, contents);
            _written = order;
        }
    }

    /// Writes the complete current document (including credential-bearing source URLs) to path.
    public void SaveCopy(string path) => AtomicFile.WriteAllText(path, Serialize());

    private string Serialize()
    {
        var document = new Document
        {
            Categories = Categories,
            Batches = Batches,
            Items = Items,
            Settings = Settings,
        };
        return JsonSerializer.Serialize(document, Options);
    }
}
