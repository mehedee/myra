import CSQLite
import Foundation
import zlib

/// A finished library file for the TV: gzipped `library.db`, format 1.
struct TVLibrary: Sendable {
  var file: URL
  var build: String
  /// Uncompressed bytes of `library.db`.
  var size: Int
  var channels = 0
  var folders = 0
  var titles = 0
  var files = 0
  /// Files left out because their address does not start with their source's address.
  var skipped = 0
}

enum TVLibraryError: LocalizedError, Equatable {
  case empty, building, tooLarge
  case database(String)
  var errorDescription: String? {
    switch self {
    case .empty: "There is nothing to send yet. Add a source and refresh the library first."
    case .building: "Myra is still building the library. Wait a moment and try again."
    case .tooLarge: "The library is too large to send to the TV."
    case .database: "The library could not be prepared for the TV."
    }
  }
}

/// Reads the index through its own read-only connection and writes the TV's database row by row,
/// so the app stays responsive and the index is never written.
enum TVLibraryBuilder {
  static let maximumDatabaseBytes = 600 * 1_048_576
  static let maximumArchiveBytes = 200 * 1_048_576

  /// Writes `library.db` and `library.db.gz` into `directory`. `roots` gives the channels in the
  /// order the app shows them; nil takes them from the index.
  static func build(
    index: URL, roots: [GlobalSearchRoot]? = nil, directory: URL,
    progress: @Sendable (Double) -> Void = { _ in }
  ) async throws -> TVLibrary {
    let source = try TVDatabase(url: index, readOnly: true)
    // One read transaction, so that a refresh finishing meanwhile cannot mix two states.
    try source.execute("BEGIN")
    let versions = try source.integer("SELECT COUNT(*) FROM catalogue_versions")
    guard try source.integer("SELECT COUNT(*) FROM catalogue_dirty") == 0 else {
      throw TVLibraryError.building
    }
    guard try source.integer("SELECT COUNT(*) FROM catalogue_state") == 1, versions > 0 else {
      throw TVLibraryError.empty
    }

    let database = directory.appending(path: "library.db")
    let working = directory.appending(path: "working.db")
    for url in [database, working] { try? FileManager.default.removeItem(at: url) }
    let output = try TVDatabase(url: working, readOnly: false)
    try output.execute(schema)
    var library = TVLibrary(
      file: directory.appending(path: "library.db.gz"),
      build: UUID().uuidString.lowercased(), size: 0)

    try output.execute("BEGIN")
    var channels = try writeChannels(source, output, roots: roots)
    library.channels = channels.count
    var folders = try readFolders(source, channels: &channels)
    progress(0.1)
    try writeTitles(source, output)
    progress(0.2)
    library.skipped = try writeFiles(
      source, output, channels: channels, folders: &folders, total: versions
    ) { progress(0.2 + 0.5 * $0) }
    try writeFolders(output, folders)
    try output.execute(
      """
      DELETE FROM titles WHERE id NOT IN (SELECT title FROM files);
      INSERT INTO channel_titles SELECT d.channel, f.title, MAX(f.added)
        FROM files f JOIN folders d ON d.id=f.folder GROUP BY d.channel, f.title;
      INSERT INTO search(docid, name) SELECT id, name FROM titles;
      CREATE INDEX files_title ON files(title);
      CREATE INDEX files_folder ON files(folder, leaf);
      CREATE INDEX titles_added ON titles(added DESC);
      CREATE INDEX channel_titles_title ON channel_titles(title);
      """)
    library.folders = folders.count
    library.titles = try output.integer("SELECT COUNT(*) FROM titles")
    library.files = try output.integer("SELECT COUNT(*) FROM files")
    guard library.files > 0 else { throw TVLibraryError.empty }
    let meta = try output.prepare("INSERT INTO meta VALUES(?,?)")
    for (key, value) in [
      ("format", "1"), ("build", library.build), ("built", String(milliseconds(Date.now))),
      ("zone", TimeZone.current.identifier), ("channels", String(library.channels)),
      ("titles", String(library.titles)), ("files", String(library.files)),
    ] {
      try meta.run(key, value)
    }
    try output.execute("COMMIT")
    try Task.checkCancellation()
    progress(0.75)
    // Writes the compacted copy straight to disk; a plain VACUUM holds a second copy in memory.
    try output.execute(
      "VACUUM INTO '\(database.path.replacingOccurrences(of: "'", with: "''"))'")
    try? FileManager.default.removeItem(at: working)

    library.size = try bytes(database)
    guard library.size <= maximumDatabaseBytes else { throw TVLibraryError.tooLarge }
    try gzip(database, to: library.file) { progress(0.8 + 0.2 * $0) }
    guard try bytes(library.file) <= maximumArchiveBytes else { throw TVLibraryError.tooLarge }
    progress(1)
    return library
  }

  static func gzip(_ input: URL, to output: URL, progress: (Double) -> Void = { _ in }) throws {
    let total = max(1, try bytes(input))
    let reader = try FileHandle(forReadingFrom: input)
    defer { try? reader.close() }
    guard let archive = gzopen(output.path, "wb6") else { throw CocoaError(.fileWriteUnknown) }
    var isOpen = true
    defer { if isOpen { gzclose(archive) } }
    var done = 0
    // The pool frees each chunk as it goes, so the whole database is never held.
    while try autoreleasepool(invoking: {
      guard let chunk = try reader.read(upToCount: 1 << 20), !chunk.isEmpty else { return false }
      try Task.checkCancellation()
      let written = chunk.withUnsafeBytes { gzwrite(archive, $0.baseAddress, UInt32($0.count)) }
      guard written == Int32(chunk.count) else { throw CocoaError(.fileWriteOutOfSpace) }
      done += chunk.count
      progress(Double(done) / Double(total))
      return true
    }) {}
    isOpen = false
    guard gzclose(archive) == Z_OK else { throw CocoaError(.fileWriteOutOfSpace) }
  }

  static func milliseconds(_ date: Date) -> Int64 { milliseconds(date.timeIntervalSince1970) }
  private static func milliseconds(_ seconds: Double) -> Int64 { Int64((seconds * 1000).rounded()) }

  private static func bytes(_ url: URL) throws -> Int {
    try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
  }

  private static let schema = """
    PRAGMA page_size=4096;
    PRAGMA journal_mode=DELETE;
    PRAGMA user_version=1;
    CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT);
    CREATE TABLE channels(id INTEGER PRIMARY KEY, name TEXT NOT NULL, root TEXT NOT NULL UNIQUE,
      position INTEGER NOT NULL);
    CREATE TABLE folders(id INTEGER PRIMARY KEY, channel INTEGER NOT NULL, path TEXT NOT NULL,
      modified INTEGER, checked INTEGER NOT NULL, artwork TEXT, tv INTEGER NOT NULL DEFAULT 0,
      UNIQUE(channel, path));
    CREATE TABLE titles(id INTEGER PRIMARY KEY, key TEXT NOT NULL UNIQUE, name TEXT NOT NULL,
      year TEXT, series INTEGER NOT NULL, sort TEXT NOT NULL, added INTEGER NOT NULL, rating REAL,
      poster TEXT, backdrop TEXT, overview TEXT, genres TEXT, language TEXT, runtime INTEGER,
      release TEXT, details TEXT);
    CREATE TABLE files(id INTEGER PRIMARY KEY, folder INTEGER NOT NULL, title INTEGER NOT NULL,
      leaf TEXT NOT NULL, name TEXT, size INTEGER, season INTEGER, episode INTEGER,
      added INTEGER NOT NULL);
    CREATE TABLE channel_titles(channel INTEGER, title INTEGER, added INTEGER,
      PRIMARY KEY(channel, added DESC, title)) WITHOUT ROWID;
    CREATE VIRTUAL TABLE search USING fts4(name, tokenize=unicode61 "remove_diacritics=1",
      prefix="2,3");
    """

  // MARK: - Channels and folders

  private struct Channel {
    var id: Int
    /// Ends in "/".
    var root: String
  }

  private struct Folder {
    var id: Int
    var channel: Int
    var path: String
    var modified: Int64?
    var checked: Int64 = 0
    var artwork: String?
  }

  private struct FolderKey: Hashable {
    var channel: Int
    var path: String
  }

  /// Keyed by channel and path; a folder is added with all its parents.
  private struct Folders {
    var values: [Folder] = []
    private var positions: [FolderKey: Int] = [:]
    var count: Int { values.count }

    mutating func position(_ channel: Int, _ path: String) -> Int {
      let key = FolderKey(channel: channel, path: path)
      if let found = positions[key] { return found }
      if !path.isEmpty {
        let parent = path.dropLast()
        _ = position(channel, parent.lastIndex(of: "/").map { String(path[...$0]) } ?? "")
      }
      values.append(Folder(id: values.count + 1, channel: channel, path: path))
      positions[key] = values.count - 1
      return values.count - 1
    }
  }

  /// The part of `address` below `root`, byte for byte; nil when it is not below it.
  private static func below(_ root: String, _ address: String) -> String? {
    address.utf8.starts(with: root.utf8)
      ? String(decoding: address.utf8.dropFirst(root.utf8.count), as: UTF8.self) : nil
  }

  private static func slashed(_ address: String) -> String {
    address.hasSuffix("/") ? address : address + "/"
  }

  private static func folderPath(_ root: String, _ address: String) -> String? {
    below(root, slashed(address))
  }

  private static func writeChannels(
    _ source: TVDatabase, _ output: TVDatabase, roots: [GlobalSearchRoot]?
  ) throws -> [String: Channel] {
    var stored: [(category: String, name: String, root: String)] = []
    let rows = try source.prepare(
      "SELECT category, category_name, root FROM videos GROUP BY category ORDER BY category_name")
    while try rows.step() {
      stored.append((rows.text(0) ?? "", rows.text(1) ?? "", rows.text(2) ?? ""))
    }
    let wanted =
      roots?.map { root in
        let found = stored.first { $0.category == root.id.uuidString }
        return (
          category: root.id.uuidString, name: root.name,
          root: found?.root ?? root.url.absoluteString
        )
      } ?? stored
    let insert = try output.prepare("INSERT OR IGNORE INTO channels VALUES(?,?,?,?)")
    var channels: [String: Channel] = [:]
    for (position, value) in wanted.enumerated() {
      let channel = Channel(id: position + 1, root: slashed(value.root))
      try insert.run(channel.id, value.name, channel.root, position)
      // Two sources with one address cannot both be channels; the second one's files are skipped.
      if output.changes == 1 { channels[value.category] = channel }
    }
    return channels
  }

  /// Every folder that was read, and every folder a read folder lists.
  private static func readFolders(_ source: TVDatabase, channels: inout [String: Channel]) throws
    -> Folders
  {
    var folders = Folders()
    for channel in channels.values.sorted(by: { $0.id < $1.id }) {
      _ = folders.position(channel.id, "")
    }
    let read = try source.prepare(
      "SELECT category, url, checked, json_extract(payload,'$.listing.artworkURL') FROM folders")
    while try read.step() {
      try Task.checkCancellation()
      guard let channel = channels[read.text(0) ?? ""], let address = read.text(1),
        let path = folderPath(channel.root, address)
      else { continue }
      let position = folders.position(channel.id, path)
      folders.values[position].checked = milliseconds(read.double(2) ?? 0)
      folders.values[position].artwork = artwork(read.text(3), folder: channel.root + path)
    }
    // A folder's date is the one its parent lists. Saved dates count from 2001.
    let listed = try source.prepare(
      """
      SELECT f.category, json_extract(e.value,'$.url'), json_extract(e.value,'$.modifiedAt')
      FROM folders f, json_each(f.payload,'$.listing.entries') e
      WHERE json_extract(e.value,'$.kind')='folder'
      """)
    while try listed.step() {
      try Task.checkCancellation()
      guard let channel = channels[listed.text(0) ?? ""], let address = listed.text(1),
        let path = folderPath(channel.root, address), !path.isEmpty
      else { continue }
      let position = folders.position(channel.id, path)
      folders.values[position].modified = listed.double(2).map {
        milliseconds($0 + Date.timeIntervalBetween1970AndReferenceDate)
      }
    }
    return folders
  }

  /// A file name when the picture is inside the folder, otherwise the full address.
  private static func artwork(_ address: String?, folder: String) -> String? {
    guard let address else { return nil }
    if let leaf = below(folder, address), !leaf.isEmpty, !leaf.contains("/") { return leaf }
    return address
  }

  private static func writeFolders(_ output: TVDatabase, _ folders: Folders) throws {
    let insert = try output.prepare("INSERT INTO folders VALUES(?,?,?,?,?,?,0)")
    for folder in folders.values {
      try Task.checkCancellation()
      try insert.run(
        folder.id, folder.channel, folder.path, folder.modified, folder.checked, folder.artwork)
    }
  }

  // MARK: - Titles and files

  private struct Details: Encodable {
    var seasonCounts: [String: Int]?
    var episodes: [String: EntertainmentEpisodeInfo]?
  }

  /// Writes every title. `key` is kept in a temporary table for the files to find their title.
  private static func writeTitles(_ source: TVDatabase, _ output: TVDatabase) throws {
    let rows = try source.prepare("SELECT id, name, year, kind, metadata FROM catalogue_titles")
    let insert = try output.prepare(
      "INSERT INTO titles VALUES(?,?,?,?,?,?,0,?,?,?,?,?,?,?,?,?)")
    let decoder = JSONDecoder()
    let encoder = JSONEncoder()
    encoder.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
    func json(_ value: some Encodable) throws -> String {
      String(decoding: try encoder.encode(value), as: UTF8.self)
    }
    func filled(_ value: String?) -> String? { value?.isEmpty == false ? value : nil }
    var id = 0
    while try rows.step() {
      try Task.checkCancellation()
      id += 1
      let metadata = rows.text(4).flatMap {
        try? decoder.decode(EntertainmentMetadata.self, from: Data($0.utf8))
      }
      let name = filled(metadata?.title) ?? rows.text(1) ?? ""
      let genres = metadata?.genres ?? []
      let hasDetails = metadata?.seasonCounts != nil || metadata?.episodes != nil
      try insert.run(
        id, rows.text(0), name, rows.text(2), rows.text(3) == "series" ? 1 : 0,
        EntertainmentGrouping.sortKey(name),
        metadata.flatMap { $0.rating > 0 ? $0.rating : nil },
        metadata?.posterURL?.absoluteString, metadata?.backdropURL?.absoluteString,
        filled(metadata?.overview), genres.isEmpty ? nil : try json(genres),
        filled(metadata?.language), metadata?.runtimeMinutes, filled(metadata?.releaseDate),
        hasDetails
          ? try json(
            Details(seasonCounts: metadata?.seasonCounts, episodes: metadata?.episodes)) : nil)
    }
  }

  private static func writeFiles(
    _ source: TVDatabase, _ output: TVDatabase, channels: [String: Channel],
    folders: inout Folders, total: Int, progress: (Double) -> Void
  ) throws -> Int {
    var titles: [String: Int] = [:]
    let keys = try output.prepare("SELECT key, id FROM titles")
    while try keys.step() { titles[keys.text(0) ?? ""] = Int(keys.integer(1) ?? 0) }
    var added: [Int: Int64] = [:]
    let rows = try source.prepare(
      """
      SELECT v.category, v.url, v.name, v.size, v.modified, v.first_discovered, v.artwork,
        c.title_id, c.season, c.episode
      FROM catalogue_versions c CROSS JOIN videos v ON v.category=c.category AND v.url=c.url
      """)
    let insert = try output.prepare(
      "INSERT INTO files(folder,title,leaf,name,size,season,episode,added) VALUES(?,?,?,?,?,?,?,?)")
    var count = 0
    var skipped = 0
    while try rows.step() {
      count += 1
      if count % 2000 == 0 {
        try Task.checkCancellation()
        progress(Double(count) / Double(max(1, total)))
      }
      guard let channel = channels[rows.text(0) ?? ""], let address = rows.text(1),
        let relative = below(channel.root, address), !relative.isEmpty,
        let title = titles[rows.text(7) ?? ""]
      else {
        skipped += 1
        continue
      }
      let slash = relative.utf8.lastIndex(of: UInt8(ascii: "/"))
      let split = slash.map { relative.utf8.index(after: $0) } ?? relative.startIndex
      let path = String(relative[..<split])
      let leaf = String(relative[split...])
      let position = folders.position(channel.id, path)
      if folders.values[position].artwork == nil {
        folders.values[position].artwork = artwork(rows.text(6), folder: channel.root + path)
      }
      let name = rows.text(2) ?? ""
      let date = milliseconds(rows.double(4) ?? rows.double(5) ?? 0)
      added[title] = max(added[title] ?? 0, date)
      try insert.run(
        folders.values[position].id, title, leaf,
        (leaf.removingPercentEncoding ?? leaf).utf8.elementsEqual(name.utf8) ? nil : name,
        rows.integer(3), rows.integer(8), rows.integer(9), date)
    }
    let update = try output.prepare("UPDATE titles SET added=? WHERE id=?")
    for (title, date) in added { try update.run(date, title) }
    return skipped
  }
}

/// The little of SQLite the builder needs. Used by one task at a time.
private final class TVDatabase {
  private let handle: OpaquePointer
  private var statements: [OpaquePointer] = []

  init(url: URL, readOnly: Bool) throws {
    var pointer: OpaquePointer?
    let flags = readOnly ? SQLITE_OPEN_READONLY : SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE
    guard sqlite3_open_v2(url.path, &pointer, flags, nil) == SQLITE_OK, let pointer else {
      sqlite3_close(pointer)
      throw TVLibraryError.database("open")
    }
    handle = pointer
    sqlite3_busy_timeout(handle, 3000)
  }

  deinit {
    for statement in statements { sqlite3_finalize(statement) }
    sqlite3_close(handle)
  }

  var changes: Int { Int(sqlite3_changes(handle)) }

  var error: TVLibraryError { .database(String(cString: sqlite3_errmsg(handle))) }

  func execute(_ sql: String) throws {
    guard sqlite3_exec(handle, sql, nil, nil, nil) == SQLITE_OK else { throw error }
  }

  func prepare(_ sql: String) throws -> Statement {
    var pointer: OpaquePointer?
    guard sqlite3_prepare_v2(handle, sql, -1, &pointer, nil) == SQLITE_OK, let pointer else {
      throw error
    }
    statements.append(pointer)
    return Statement(database: self, pointer: pointer)
  }

  func integer(_ sql: String) throws -> Int {
    let statement = try prepare(sql)
    defer { sqlite3_reset(statement.pointer) }
    return try statement.step() ? Int(statement.integer(0) ?? 0) : 0
  }

  struct Statement {
    let database: TVDatabase
    let pointer: OpaquePointer

    func step() throws -> Bool {
      switch sqlite3_step(pointer) {
      case SQLITE_ROW: true
      case SQLITE_DONE: false
      default: throw database.error
      }
    }

    /// Binds the values in order and runs the statement once.
    func run(_ values: Any?...) throws {
      sqlite3_reset(pointer)
      for (offset, value) in values.enumerated() {
        let column = Int32(offset + 1)
        let result =
          switch value {
          case let text as String:
            sqlite3_bind_text(pointer, column, text, -1, LibraryIndex.transient)
          case let number as Int: sqlite3_bind_int64(pointer, column, Int64(number))
          case let number as Int64: sqlite3_bind_int64(pointer, column, number)
          case let number as Double: sqlite3_bind_double(pointer, column, number)
          default: sqlite3_bind_null(pointer, column)
          }
        guard result == SQLITE_OK else { throw database.error }
      }
      _ = try step()
    }

    private func isNull(_ column: Int32) -> Bool {
      sqlite3_column_type(pointer, column) == SQLITE_NULL
    }
    func text(_ column: Int32) -> String? {
      sqlite3_column_text(pointer, column).map { String(cString: $0) }
    }
    func integer(_ column: Int32) -> Int64? {
      isNull(column) ? nil : sqlite3_column_int64(pointer, column)
    }
    func double(_ column: Int32) -> Double? {
      isNull(column) ? nil : sqlite3_column_double(pointer, column)
    }
  }
}
