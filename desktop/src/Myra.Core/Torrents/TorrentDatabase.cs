using System.Text.Json;
using Microsoft.Data.Sqlite;

namespace Myra.Core.Torrents;

/// Separate database: torrent persistence cannot migrate or corrupt the HTTP library index.
/// Jobs (identity, name, source, files, selection, state), playback progress, preferences and MonoTorrent
/// fast-resume data. Thread safe; each call is one short statement.
public sealed class TorrentDatabase : IDisposable
{
    private readonly SqliteConnection _connection;
    private readonly Lock _lock = new();

    public TorrentDatabase(string path)
    {
        TorrentPaths.CreatePrivateDirectory(Path.GetDirectoryName(Path.GetFullPath(path))!);
        _connection = new SqliteConnection(new SqliteConnectionStringBuilder
        {
            DataSource = path,
            Mode = SqliteOpenMode.ReadWriteCreate,
            Pooling = false,
        }.ToString());
        try
        {
            _connection.Open();
            Execute("""
                PRAGMA busy_timeout=3000;
                PRAGMA journal_mode=WAL;
                PRAGMA foreign_keys=ON;
                CREATE TABLE IF NOT EXISTS torrent_jobs(identity TEXT PRIMARY KEY, payload BLOB NOT NULL, added REAL NOT NULL);
                CREATE TABLE IF NOT EXISTS torrent_playback(identity TEXT NOT NULL REFERENCES torrent_jobs(identity) ON DELETE CASCADE,
                  file_index INTEGER NOT NULL, seconds REAL NOT NULL, duration REAL NOT NULL, updated REAL NOT NULL,
                  PRIMARY KEY(identity,file_index));
                CREATE TABLE IF NOT EXISTS torrent_resume(identity TEXT PRIMARY KEY REFERENCES torrent_jobs(identity) ON DELETE CASCADE,
                  data BLOB NOT NULL, updated REAL NOT NULL);
                CREATE TABLE IF NOT EXISTS torrent_settings(id INTEGER PRIMARY KEY CHECK(id=1), payload BLOB NOT NULL);
                """);
        }
        catch (SqliteException error)
        {
            _connection.Dispose();
            throw TorrentException.Database("Could not open the local store. " + error.Message, error);
        }
    }

    /// Rejects unsafe or duplicate files and a selection that is not a playable file of the job.
    public void Save(TorrentJob job)
    {
        if (!job.Files.All(f => f.HasSafePath) || !TorrentPaths.AreSafeAndDistinct(job.Files.Select(f => f.Path))
            || job.Files.Select(f => f.Index).Distinct().Count() != job.Files.Count
            || job.SelectedFileIndex is { } selected && !job.Files.Any(f => f.Index == selected && f.IsPlayable)
            || job.Source.ImportedTorrent is { } imported && imported != job.Id + ".torrent"
            || job.Source.Magnet is null == job.Source.ImportedTorrent is null)
            throw new TorrentException(TorrentErrorKind.UnsafePath);
        Run("INSERT INTO torrent_jobs VALUES($id,$payload,$added) ON CONFLICT(identity) DO UPDATE SET payload=excluded.payload", command =>
        {
            command.Parameters.AddWithValue("$id", job.Id);
            command.Parameters.AddWithValue("$payload", JsonSerializer.SerializeToUtf8Bytes(job, SwiftJson.Options));
            command.Parameters.AddWithValue("$added", SwiftJson.ToReferenceSeconds(job.AddedAt));
            command.ExecuteNonQuery();
        });
    }

    /// Newest first. A record that fails validation is skipped instead of failing every job.
    public List<TorrentJob> Jobs() => Run("SELECT identity,payload FROM torrent_jobs ORDER BY added DESC,identity", command =>
    {
        var jobs = new List<TorrentJob>();
        using var reader = command.ExecuteReader();
        while (reader.Read())
        {
            try
            {
                var job = JsonSerializer.Deserialize<TorrentJob>((byte[])reader[1], SwiftJson.Options);
                if (job is not null && job.Id == reader.GetString(0) && job.Files.All(f => f.HasSafePath)) jobs.Add(job);
            }
            catch (JsonException)
            {
            }
        }
        return jobs;
    });

    /// Removes the job, its playback progress and resume data.
    public void Remove(TorrentIdentity identity) => Run("DELETE FROM torrent_jobs WHERE identity=$id", command =>
    {
        command.Parameters.AddWithValue("$id", identity.RawValue);
        command.ExecuteNonQuery();
    });

    public void SaveProgress(TorrentIdentity identity, int fileIndex, double seconds, double duration)
    {
        if (fileIndex < 0 || !double.IsFinite(seconds) || !double.IsFinite(duration) || seconds < 0 || duration < 0) return;
        Run("""
            INSERT INTO torrent_playback SELECT $id,$index,$seconds,$duration,$updated WHERE EXISTS(SELECT 1 FROM torrent_jobs WHERE identity=$id)
            ON CONFLICT(identity,file_index) DO UPDATE SET seconds=excluded.seconds,duration=excluded.duration,updated=excluded.updated
            """, command =>
        {
            command.Parameters.AddWithValue("$id", identity.RawValue);
            command.Parameters.AddWithValue("$index", fileIndex);
            command.Parameters.AddWithValue("$seconds", duration > 0 ? Math.Min(seconds, duration) : seconds);
            command.Parameters.AddWithValue("$duration", duration);
            command.Parameters.AddWithValue("$updated", SwiftJson.ToReferenceSeconds(DateTimeOffset.Now));
            command.ExecuteNonQuery();
        });
    }

    public TorrentPlaybackProgress? Progress(TorrentIdentity identity, int fileIndex) =>
        Run("SELECT seconds,duration,updated FROM torrent_playback WHERE identity=$id AND file_index=$index", command =>
        {
            command.Parameters.AddWithValue("$id", identity.RawValue);
            command.Parameters.AddWithValue("$index", fileIndex);
            using var reader = command.ExecuteReader();
            return reader.Read()
                ? new TorrentPlaybackProgress(reader.GetDouble(0), reader.GetDouble(1), SwiftJson.FromReferenceSeconds(reader.GetDouble(2)))
                : null;
        });

    /// MonoTorrent fast-resume bytes (verified piece bitfield). Only kept while the job exists.
    public void SaveResume(TorrentIdentity identity, byte[] data)
    {
        if (data.Length > 16 * 1024 * 1024) return;
        Run("""
            INSERT INTO torrent_resume SELECT $id,$data,$updated WHERE EXISTS(SELECT 1 FROM torrent_jobs WHERE identity=$id)
            ON CONFLICT(identity) DO UPDATE SET data=excluded.data,updated=excluded.updated
            """, command =>
        {
            command.Parameters.AddWithValue("$id", identity.RawValue);
            command.Parameters.AddWithValue("$data", data);
            command.Parameters.AddWithValue("$updated", SwiftJson.ToReferenceSeconds(DateTimeOffset.Now));
            command.ExecuteNonQuery();
        });
    }

    public byte[]? Resume(TorrentIdentity identity) => Run("SELECT data FROM torrent_resume WHERE identity=$id", command =>
    {
        command.Parameters.AddWithValue("$id", identity.RawValue);
        return command.ExecuteScalar() as byte[];
    });

    public TorrentPreferences Preferences() => Run("SELECT payload FROM torrent_settings WHERE id=1", command =>
    {
        if (command.ExecuteScalar() is not byte[] payload) return new TorrentPreferences();
        try
        {
            return (JsonSerializer.Deserialize<TorrentPreferences>(payload, SwiftJson.Options) ?? new TorrentPreferences()).Validated();
        }
        catch (Exception error) when (error is JsonException or TorrentException)
        {
            return new TorrentPreferences();
        }
    });

    public void SavePreferences(TorrentPreferences preferences)
    {
        var validated = preferences.Validated();
        Run("INSERT INTO torrent_settings VALUES(1,$payload) ON CONFLICT(id) DO UPDATE SET payload=excluded.payload", command =>
        {
            command.Parameters.AddWithValue("$payload", JsonSerializer.SerializeToUtf8Bytes(validated, SwiftJson.Options));
            command.ExecuteNonQuery();
        });
    }

    public void Dispose()
    {
        lock (_lock) _connection.Dispose();
    }

    private void Execute(string sql)
    {
        using var command = _connection.CreateCommand();
        command.CommandText = sql;
        command.ExecuteNonQuery();
    }

    private void Run(string sql, Action<SqliteCommand> action) => Run<object?>(sql, command =>
    {
        action(command);
        return null;
    });

    private T Run<T>(string sql, Func<SqliteCommand, T> action)
    {
        lock (_lock)
        {
            try
            {
                using var command = _connection.CreateCommand();
                command.CommandText = sql;
                return action(command);
            }
            catch (SqliteException error)
            {
                throw TorrentException.Database(error.Message, error);
            }
        }
    }
}
