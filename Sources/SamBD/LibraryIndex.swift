import CSQLite
import Foundation

enum LibraryIndexError: LocalizedError {
  case database(String)
  var errorDescription: String? {
    switch self {
    case .database(let message): "Library index: \(message)"
    }
  }
}

// SQLite is only accessed by LibraryIndex's actor. FULLMUTEX also protects cleanup.
private final class IndexConnection: @unchecked Sendable {
  let handle: OpaquePointer
  init(url: URL) throws {
    var pointer: OpaquePointer?
    let result = sqlite3_open_v2(
      url.path, &pointer,
      SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE | SQLITE_OPEN_FULLMUTEX, nil)
    guard result == SQLITE_OK, let pointer else {
      let message = pointer.map { String(cString: sqlite3_errmsg($0)) } ?? "Could not open database"
      if let pointer { sqlite3_close(pointer) }
      throw LibraryIndexError.database(message)
    }
    handle = pointer
    sqlite3_busy_timeout(handle, 3000)
  }
  deinit { sqlite3_close(handle) }
}

actor LibraryIndex {
  private let connection: IndexConnection
  private var hasTrigram = false
  private static let transient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)

  init(url: URL) throws {
    try FileManager.default.createDirectory(
      at: url.deletingLastPathComponent(),
      withIntermediateDirectories: true)
    let connection = try IndexConnection(url: url)
    self.connection = connection
    var versionStatement: OpaquePointer?
    sqlite3_prepare_v2(connection.handle, "PRAGMA user_version", -1, &versionStatement, nil)
    let version =
      sqlite3_step(versionStatement) == SQLITE_ROW ? sqlite3_column_int(versionStatement, 0) : 0
    sqlite3_finalize(versionStatement)
    guard version <= 2 else {
      throw LibraryIndexError.database("This index was created by a newer SamBD version.")
    }
    if version == 1 {
      // SQLite backup includes committed WAL pages, unlike copying the database file.
      let backupURL = url.appendingPathExtension("v1-backup")
      if !FileManager.default.fileExists(atPath: backupURL.path) {
        var destination: OpaquePointer?
        guard sqlite3_open(backupURL.path, &destination) == SQLITE_OK, let destination else {
          if let destination { sqlite3_close(destination) }
          throw LibraryIndexError.database("Could not back up the index before migration.")
        }
        defer { sqlite3_close(destination) }
        guard let backup = sqlite3_backup_init(destination, "main", connection.handle, "main")
        else {
          throw LibraryIndexError.database("Could not initialize the index backup.")
        }
        let result = sqlite3_backup_step(backup, -1)
        let finished = sqlite3_backup_finish(backup)
        guard result == SQLITE_DONE, finished == SQLITE_OK else {
          try? FileManager.default.removeItem(at: backupURL)
          throw LibraryIndexError.database("Index backup failed; migration was not performed.")
        }
      }
    }
    var ftsStatement: OpaquePointer?
    sqlite3_prepare_v2(
      connection.handle, "SELECT 1 FROM sqlite_master WHERE name='video_fts'", -1, &ftsStatement,
      nil)
    let ftsExisted = sqlite3_step(ftsStatement) == SQLITE_ROW
    sqlite3_finalize(ftsStatement)
    let schema = """
      PRAGMA journal_mode=WAL;
      CREATE TABLE IF NOT EXISTS videos (
        category TEXT NOT NULL, root TEXT NOT NULL, category_name TEXT NOT NULL,
        url TEXT NOT NULL, name TEXT NOT NULL, search_name TEXT NOT NULL,
        relative_path TEXT NOT NULL, artwork TEXT, size INTEGER, modified REAL,
        generation TEXT NOT NULL, PRIMARY KEY(category, url));
      CREATE TABLE IF NOT EXISTS source_scans (
        category TEXT PRIMARY KEY, root TEXT NOT NULL, completed REAL NOT NULL);
      CREATE TABLE IF NOT EXISTS metadata (
        cache_key TEXT PRIMARY KEY, payload TEXT NOT NULL, fetched REAL NOT NULL);
      CREATE TABLE IF NOT EXISTS playback (
        url TEXT PRIMARY KEY, seconds REAL NOT NULL, duration REAL NOT NULL, updated REAL NOT NULL);

      """
    guard sqlite3_exec(connection.handle, schema, nil, nil, nil) == SQLITE_OK else {
      throw LibraryIndexError.database(String(cString: sqlite3_errmsg(connection.handle)))
    }
    if version < 2 {
      let migration = """
        BEGIN IMMEDIATE;
        ALTER TABLE videos ADD COLUMN first_discovered REAL NOT NULL DEFAULT 0;
        UPDATE videos SET first_discovered=COALESCE(
          (SELECT completed FROM source_scans WHERE source_scans.category=videos.category),
          CAST(strftime('%s','now') AS REAL));
        PRAGMA user_version=2;
        COMMIT;
        """
      guard sqlite3_exec(connection.handle, migration, nil, nil, nil) == SQLITE_OK else {
        _ = sqlite3_exec(connection.handle, "ROLLBACK", nil, nil, nil)
        throw LibraryIndexError.database(String(cString: sqlite3_errmsg(connection.handle)))
      }
    }
    // Older deployment runtimes may not support trigram. Preserve literal substring matching.
    let fts = """
      CREATE VIRTUAL TABLE IF NOT EXISTS video_fts USING fts5(search_name,
        content='videos', content_rowid='rowid', tokenize='trigram');
      CREATE TRIGGER IF NOT EXISTS videos_ai AFTER INSERT ON videos BEGIN
        INSERT INTO video_fts(rowid,search_name) VALUES(new.rowid,new.search_name); END;
      CREATE TRIGGER IF NOT EXISTS videos_ad AFTER DELETE ON videos BEGIN
        INSERT INTO video_fts(video_fts,rowid,search_name)
          VALUES('delete',old.rowid,old.search_name); END;
      CREATE TRIGGER IF NOT EXISTS videos_au AFTER UPDATE ON videos BEGIN
        INSERT INTO video_fts(video_fts,rowid,search_name)
          VALUES('delete',old.rowid,old.search_name);
        INSERT INTO video_fts(rowid,search_name) VALUES(new.rowid,new.search_name); END;
      """
    hasTrigram = sqlite3_exec(connection.handle, fts, nil, nil, nil) == SQLITE_OK
    if hasTrigram && !ftsExisted {
      _ = sqlite3_exec(
        connection.handle,
        "INSERT INTO video_fts(video_fts) VALUES('rebuild');", nil, nil, nil)
    }
  }

  static func normalized(_ value: String) -> String {
    value.folding(options: [.caseInsensitive], locale: Locale(identifier: "en_US_POSIX"))
  }

  func synchronizeSources(_ roots: [GlobalSearchRoot]) throws {
    try Task.checkCancellation()
    let active = Set(roots.map { $0.id.uuidString })
    let statement = try prepare(
      "SELECT DISTINCT category FROM videos UNION SELECT category FROM source_scans")
    var obsolete: [String] = []
    while sqlite3_step(statement) == SQLITE_ROW {
      let id = string(statement, 0)
      if !active.contains(id) { obsolete.append(id) }
    }
    sqlite3_finalize(statement)
    try transaction {
      for id in obsolete {
        try execute("DELETE FROM videos WHERE category=?", [id])
        try execute("DELETE FROM source_scans WHERE category=?", [id])
      }
      for root in roots {
        try execute(
          "DELETE FROM videos WHERE category=? AND root<>?",
          [root.id.uuidString, root.url.absoluteString])
        try execute(
          "DELETE FROM source_scans WHERE category=? AND root<>?",
          [root.id.uuidString, root.url.absoluteString])
        try execute(
          "UPDATE videos SET category_name=? WHERE category=? AND category_name<>?",
          [root.name, root.id.uuidString, root.name])
      }
    }
  }

  func needsRefresh(_ roots: [GlobalSearchRoot], now: Date = .now) throws -> Bool {
    for root in roots {
      let statement = try prepare("SELECT completed FROM source_scans WHERE category=? AND root=?")
      bind(root.id.uuidString, to: statement, at: 1)
      bind(root.url.absoluteString, to: statement, at: 2)
      let found = sqlite3_step(statement) == SQLITE_ROW
      let completed = found ? sqlite3_column_double(statement, 0) : 0
      sqlite3_finalize(statement)
      if !found || now.timeIntervalSince1970 - completed >= 86400 { return true }
    }
    return false
  }

  func lastRefresh() throws -> Date? {
    let statement = try prepare("SELECT MIN(completed) FROM source_scans")
    defer { sqlite3_finalize(statement) }
    guard sqlite3_step(statement) == SQLITE_ROW,
      sqlite3_column_type(statement, 0) != SQLITE_NULL
    else { return nil }
    return Date(timeIntervalSince1970: sqlite3_column_double(statement, 0))
  }

  func upsert(_ results: [GlobalSearchResult], generation: UUID) throws {
    try Task.checkCancellation()
    guard !results.isEmpty else { return }
    try transaction {
      let statement = try prepare(
        """
        INSERT INTO videos(category,root,category_name,url,name,search_name,relative_path,
          artwork,size,modified,generation,first_discovered) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)
        ON CONFLICT(category,url) DO UPDATE SET root=excluded.root,
          category_name=excluded.category_name,name=excluded.name,search_name=excluded.search_name,
          relative_path=excluded.relative_path,artwork=excluded.artwork,size=excluded.size,
          modified=excluded.modified,generation=excluded.generation
        """)
      defer { sqlite3_finalize(statement) }
      for result in results {
        try Task.checkCancellation()
        let boundary = try URLBoundary(root: result.categoryRoot)
        guard MediaFileType.isVideo(result.entry), boundary.contains(result.entry.url),
          !result.relativePath.split(separator: "/").contains("..")
        else {
          throw DirectoryError.outsideCategoryRoot
        }
        sqlite3_reset(statement)
        sqlite3_clear_bindings(statement)
        let values: [String?] = [
          result.categoryID.uuidString, result.categoryRoot.absoluteString,
          result.categoryName, result.entry.url.absoluteString, result.entry.name,
          Self.normalized(result.entry.name), result.relativePath,
          result.artworkURL?.absoluteString,
        ]
        for (offset, value) in values.enumerated() {
          bind(value, to: statement, at: Int32(offset + 1))
        }
        if let size = result.entry.size { sqlite3_bind_int64(statement, 9, size) }
        if let date = result.entry.modifiedAt {
          sqlite3_bind_double(statement, 10, date.timeIntervalSince1970)
        }
        bind(generation.uuidString, to: statement, at: 11)
        sqlite3_bind_double(statement, 12, Date.now.timeIntervalSince1970)
        try stepDone(statement)
      }
    }
  }

  func completeSource(_ root: GlobalSearchRoot, generation: UUID, now: Date = .now) throws {
    try Task.checkCancellation()
    try transaction {
      try execute(
        "DELETE FROM videos WHERE category=? AND generation<>?",
        [root.id.uuidString, generation.uuidString])
      let statement = try prepare("INSERT OR REPLACE INTO source_scans VALUES(?,?,?)")
      defer { sqlite3_finalize(statement) }
      bind(root.id.uuidString, to: statement, at: 1)
      bind(root.url.absoluteString, to: statement, at: 2)
      sqlite3_bind_double(statement, 3, now.timeIntervalSince1970)
      try stepDone(statement)
    }
  }

  func search(_ rawQuery: String, limit: Int = 500, offset: Int = 0) throws -> [GlobalSearchResult]
  {
    let query = rawQuery.trimmingCharacters(in: .whitespacesAndNewlines)
    guard query.count >= 3 else { throw GlobalSearchError.queryTooShort }
    // MATCH is bound, quoted, and uses a normalized literal rather than interpreting query operators.
    let useFTS = hasTrigram && !query.contains("\n")
    let source = useFTS ? "videos JOIN video_fts ON videos.rowid=video_fts.rowid" : "videos"
    let predicate = useFTS ? "video_fts MATCH ?" : "instr(search_name,?)>0"
    let statement = try prepare(
      """
      SELECT category,category_name,root,url,name,relative_path,artwork,size,modified
      FROM \(source) WHERE \(predicate) ORDER BY category_name,name,url LIMIT ? OFFSET ?
      """)
    defer { sqlite3_finalize(statement) }
    let normalized = Self.normalized(query)
    bind(
      useFTS ? "\"" + normalized.replacingOccurrences(of: "\"", with: "\"\"") + "\"" : normalized,
      to: statement, at: 1)
    sqlite3_bind_int(statement, 2, Int32(max(1, min(500, limit))))
    sqlite3_bind_int(statement, 3, Int32(max(0, offset)))
    var results: [GlobalSearchResult] = []
    var status = sqlite3_step(statement)
    while status == SQLITE_ROW {
      try Task.checkCancellation()
      if let category = UUID(uuidString: string(statement, 0)),
        let root = URL(string: string(statement, 2)), let url = URL(string: string(statement, 3)),
        (try? URLBoundary(root: root).contains(url)) == true
      {
        let size =
          sqlite3_column_type(statement, 7) == SQLITE_NULL
          ? nil : sqlite3_column_int64(statement, 7)
        let modified =
          sqlite3_column_type(statement, 8) == SQLITE_NULL
          ? nil : Date(timeIntervalSince1970: sqlite3_column_double(statement, 8))
        results.append(
          GlobalSearchResult(
            categoryID: category, categoryName: string(statement, 1),
            categoryRoot: root,
            entry: DirectoryEntry(
              name: string(statement, 4), url: url,
              kind: .file, size: size, modifiedAt: modified), relativePath: string(statement, 5),
            artworkURL: URL(string: string(statement, 6))))
      }
      status = sqlite3_step(statement)
    }
    guard status == SQLITE_DONE else { throw databaseError() }
    return results
  }

  /// Supplies all indexed videos and durable discovery dates to the Home catalogue.
  func inventory() throws -> [EntertainmentVersion] {
    let statement = try prepare(
      """
      SELECT category,category_name,root,videos.url,name,relative_path,artwork,size,modified,
        first_discovered,COALESCE(playback.seconds,0),COALESCE(playback.duration,0),playback.updated
      FROM videos LEFT JOIN playback ON playback.url=videos.url ORDER BY category_name,name
      """)
    defer { sqlite3_finalize(statement) }
    var versions: [EntertainmentVersion] = []
    var status = sqlite3_step(statement)
    while status == SQLITE_ROW {
      try Task.checkCancellation()
      if let category = UUID(uuidString: string(statement, 0)),
        let root = URL(string: string(statement, 2)), let url = URL(string: string(statement, 3)),
        (try? URLBoundary(root: root).contains(url)) == true
      {
        let media = GlobalSearchResult(
          categoryID: category, categoryName: string(statement, 1),
          categoryRoot: root,
          entry: DirectoryEntry(
            name: string(statement, 4), url: url, kind: .file,
            size: sqlite3_column_type(statement, 7) == SQLITE_NULL
              ? nil : sqlite3_column_int64(statement, 7),
            modifiedAt: sqlite3_column_type(statement, 8) == SQLITE_NULL
              ? nil : Date(timeIntervalSince1970: sqlite3_column_double(statement, 8))),
          relativePath: string(statement, 5), artworkURL: URL(string: string(statement, 6)))
        versions.append(
          EntertainmentVersion(
            media: media,
            firstDiscovered: Date(timeIntervalSince1970: sqlite3_column_double(statement, 9)),
            progressSeconds: sqlite3_column_double(statement, 10),
            duration: sqlite3_column_double(statement, 11),
            lastPlayed: sqlite3_column_type(statement, 12) == SQLITE_NULL
              ? nil : Date(timeIntervalSince1970: sqlite3_column_double(statement, 12))))
      }
      status = sqlite3_step(statement)
    }
    guard status == SQLITE_DONE else { throw databaseError() }
    return versions
  }

  func cachedMetadata(key: String, now: Date = .now, allowStale: Bool = false) throws -> String? {
    let statement = try prepare("SELECT payload,fetched FROM metadata WHERE cache_key=?")
    defer { sqlite3_finalize(statement) }
    bind(key, to: statement, at: 1)
    guard sqlite3_step(statement) == SQLITE_ROW,
      allowStale || now.timeIntervalSince1970 - sqlite3_column_double(statement, 1) < 7 * 86400
    else { return nil }
    return string(statement, 0)
  }

  struct MetadataRecord: Sendable {
    let payload: String
    let fetched: Double
    func isFresh(now: Date = .now) -> Bool { now.timeIntervalSince1970 - fetched < 7 * 86400 }
  }

  /// SQLite bindings and temporary payloads stay bounded independently of catalogue size.
  func metadataRecords(keys: [String]) throws -> [String: MetadataRecord] {
    guard !keys.isEmpty else { return [:] }
    precondition(keys.count <= 800)
    let placeholders = Array(repeating: "?", count: keys.count).joined(separator: ",")
    let statement = try prepare(
      "SELECT cache_key,payload,fetched FROM metadata WHERE cache_key IN (\(placeholders))")
    defer { sqlite3_finalize(statement) }
    for (offset, key) in keys.enumerated() { bind(key, to: statement, at: Int32(offset + 1)) }
    var records: [String: MetadataRecord] = [:]
    var status = sqlite3_step(statement)
    while status == SQLITE_ROW {
      try Task.checkCancellation()
      records[string(statement, 0)] = MetadataRecord(
        payload: string(statement, 1), fetched: sqlite3_column_double(statement, 2))
      status = sqlite3_step(statement)
    }
    guard status == SQLITE_DONE else { throw databaseError() }
    return records
  }

  func saveMetadata(key: String, payload: String) throws {
    let statement = try prepare("INSERT OR REPLACE INTO metadata VALUES(?,?,?)")
    defer { sqlite3_finalize(statement) }
    bind(key, to: statement, at: 1)
    bind(payload, to: statement, at: 2)
    sqlite3_bind_double(statement, 3, Date.now.timeIntervalSince1970)
    try stepDone(statement)
  }

  func savePlaybackPosition(url: URL, seconds: Double, duration: Double) throws {
    guard seconds.isFinite, duration.isFinite else { return }
    let statement = try prepare("INSERT OR REPLACE INTO playback VALUES(?,?,?,?)")
    defer { sqlite3_finalize(statement) }
    bind(url.absoluteString, to: statement, at: 1)
    sqlite3_bind_double(statement, 2, max(0, seconds))
    sqlite3_bind_double(statement, 3, max(0, duration))
    sqlite3_bind_double(statement, 4, Date.now.timeIntervalSince1970)
    try stepDone(statement)
  }

  func playbackPosition(url: URL) throws -> Double? {
    let statement = try prepare("SELECT seconds,duration FROM playback WHERE url=?")
    defer { sqlite3_finalize(statement) }
    bind(url.absoluteString, to: statement, at: 1)
    guard sqlite3_step(statement) == SQLITE_ROW else { return nil }
    let seconds = sqlite3_column_double(statement, 0)
    let duration = sqlite3_column_double(statement, 1)
    guard seconds >= 5, duration > seconds + 10 else { return nil }
    return seconds
  }

  private func transaction(_ body: () throws -> Void) throws {
    try execute("BEGIN IMMEDIATE")
    do {
      try body()
      try execute("COMMIT")
    } catch {
      try? execute("ROLLBACK")
      throw error
    }
  }
  private func prepare(_ sql: String) throws -> OpaquePointer {
    var statement: OpaquePointer?
    guard sqlite3_prepare_v2(connection.handle, sql, -1, &statement, nil) == SQLITE_OK,
      let statement
    else { throw databaseError() }
    return statement
  }
  private func execute(_ sql: String, _ values: [String] = []) throws {
    let statement = try prepare(sql)
    defer { sqlite3_finalize(statement) }
    for (offset, value) in values.enumerated() { bind(value, to: statement, at: Int32(offset + 1)) }
    try stepDone(statement)
  }
  private func bind(_ value: String?, to statement: OpaquePointer, at index: Int32) {
    if let value {
      value.withCString { _ = sqlite3_bind_text(statement, index, $0, -1, Self.transient) }
    } else {
      sqlite3_bind_null(statement, index)
    }
  }
  private func stepDone(_ statement: OpaquePointer) throws {
    guard sqlite3_step(statement) == SQLITE_DONE else { throw databaseError() }
  }
  private func string(_ statement: OpaquePointer, _ column: Int32) -> String {
    guard let value = sqlite3_column_text(statement, column) else { return "" }
    return String(cString: value)
  }
  private func databaseError() -> LibraryIndexError {
    .database(String(cString: sqlite3_errmsg(connection.handle)))
  }
}

actor LibraryIndexer {
  private let scanner: GlobalSearchService

  init(directoryService: DirectoryService, maximumConcurrentFolders: Int = 2) {
    scanner = GlobalSearchService(
      directoryService: directoryService, maximumConcurrentFolders: maximumConcurrentFolders)
  }
  init(scanner: GlobalSearchService) { self.scanner = scanner }

  func refresh(
    roots: [GlobalSearchRoot], index: LibraryIndex, generation: UUID,
    concurrencyLimit: (@Sendable () async -> Int)? = nil,
    update: @escaping @Sendable (GlobalSearchSnapshot) async -> Void
  ) async throws -> GlobalSearchSnapshot {
    try await index.synchronizeSources(roots)
    if roots.isEmpty { return GlobalSearchSnapshot(results: [], progress: .init(), failures: []) }
    let snapshot = try await scanner.search(
      query: "", roots: roots, matchAllVideos: true,
      batchSink: { batch in try await index.upsert(batch, generation: generation) },
      concurrencyLimit: concurrencyLimit, update: update)
    try Task.checkCancellation()
    let failed = Set(snapshot.failures.map(\.categoryID))
    for root in roots where !failed.contains(root.id) {
      try Task.checkCancellation()
      try await index.completeSource(root, generation: generation)
    }
    return snapshot
  }
}
