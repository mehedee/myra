using Microsoft.Data.Sqlite;

namespace Myra.Core;

/// Per-source health (same table as macOS). Added beside schema 4; older builds ignore it.
public sealed partial class LibraryIndex
{
    private void CreateHealthSchema() => Execute("""
        CREATE TABLE IF NOT EXISTS source_health(category TEXT PRIMARY KEY, last_success REAL,
          last_problem REAL, last_error TEXT, latency REAL, failures INTEGER NOT NULL DEFAULT 0,
          next_retry REAL)
        """);

    public Dictionary<Guid, SourceHealthRecord> SourceHealth() => BySource(
        "SELECT category,last_success,last_problem,last_error,latency,failures,next_retry FROM source_health",
        reader => new SourceHealthRecord
        {
            LastSuccess = reader.IsDBNull(1) ? null : FromUnix(reader.GetDouble(1)),
            LastProblem = reader.IsDBNull(2) ? null : FromUnix(reader.GetDouble(2)),
            LastError = reader.IsDBNull(3) ? null : reader.GetString(3),
            Latency = reader.IsDBNull(4) ? null : TimeSpan.FromSeconds(reader.GetDouble(4)),
            ConsecutiveFailures = reader.GetInt32(5),
            NextRetry = reader.IsDBNull(6) ? null : FromUnix(reader.GetDouble(6)),
        });

    /// Indexed videos per source.
    public Dictionary<Guid, int> VideoCounts() =>
        BySource("SELECT category,COUNT(*) FROM videos GROUP BY category", reader => reader.GetInt32(1));

    /// When each source last completed a full scan.
    public Dictionary<Guid, DateTimeOffset> SourceScanDates() =>
        BySource("SELECT category,completed FROM source_scans", reader => FromUnix(reader.GetDouble(1)));

    public void SaveSourceHealth(Guid source, SourceHealthRecord record)
    {
        lock (_lock)
            Execute("INSERT OR REPLACE INTO source_health VALUES($a,$b,$c,$d,$e,$f,$g)",
                SourceKey(source),
                record.LastSuccess is { } success ? ToUnix(success) : null,
                record.LastProblem is { } problem ? ToUnix(problem) : null,
                record.LastError,
                record.Latency?.TotalSeconds,
                record.ConsecutiveFailures,
                record.NextRetry is { } retry ? ToUnix(retry) : null);
    }

    private Dictionary<Guid, T> BySource<T>(string sql, Func<SqliteDataReader, T> read)
    {
        lock (_lock)
        {
            using var command = Command(sql);
            using var reader = command.ExecuteReader();
            var result = new Dictionary<Guid, T>();
            while (reader.Read())
                if (Guid.TryParse(reader.GetString(0), out var id)) result[id] = read(reader);
            return result;
        }
    }
}
