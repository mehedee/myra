import CSQLite
import XCTest

@testable import Myra

/// A small index in a temporary folder, filled through the app's own writers.
struct TVFixture {
  static let listedDate = Date(timeIntervalSince1970: 1_700_000_000)
  static let serverDate = Date(timeIntervalSince1970: 1_600_000_000)
  static let checked = Date(timeIntervalSince1970: 1_750_000_000)

  let directory = FileManager.default.temporaryDirectory.appending(
    path: "Myra-tv-test-\(UUID().uuidString)", directoryHint: .isDirectory)
  var indexURL: URL { directory.appending(path: "LibraryIndex.sqlite") }
  let films = GlobalSearchRoot(
    id: UUID(), name: "Films", url: URL(string: "http://192.0.2.1/films/")!)
  let shows = GlobalSearchRoot(
    id: UUID(), name: "Shows", url: URL(string: "http://192.0.2.1:8080/shows/")!)

  var yearFolder: URL { films.url.appending(path: "2021", directoryHint: .isDirectory) }
  var duneFolder: URL {
    yearFolder.appending(path: "Dune [4K] 100% + ♥", directoryHint: .isDirectory)
  }
  var emptyFolder: URL { films.url.appending(path: "2022", directoryHint: .isDirectory) }
  var seasonFolder: URL { shows.url.appending(path: "Dark/Season 1", directoryHint: .isDirectory) }
  var dune: URL { duneFolder.appending(path: "Dune (2021) [1080p] 100% + ♥ #1?.mkv") }
  var plain: URL { yearFolder.appending(path: "Obscure.Film.2021.mkv") }
  var episode: URL { seasonFolder.appending(path: "Dark.S01E02.mkv") }

  private func video(
    _ root: GlobalSearchRoot, _ url: URL, name: String? = nil, date: Date?, artwork: URL? = nil
  ) -> GlobalSearchResult {
    GlobalSearchResult(
      categoryID: root.id, categoryName: root.name, categoryRoot: root.url,
      entry: DirectoryEntry(
        name: name ?? url.lastPathComponent, url: url, kind: .file, size: 123, modifiedAt: date),
      relativePath: url.lastPathComponent, artworkURL: artwork)
  }

  private func folder(
    _ url: URL, _ entries: [URL], artwork: URL? = nil
  ) -> IndexedFolder {
    IndexedFolder(
      listing: DirectoryListing(
        url: url,
        entries: entries.map {
          DirectoryEntry(
            name: $0.lastPathComponent, url: $0, kind: .folder, modifiedAt: Self.listedDate)
        }, artworkURL: artwork), checked: Self.checked)
  }

  /// `build` fills the compact catalogue; without it the index has files but no catalogue.
  func make(build: Bool = true) async throws {
    let index = try LibraryIndex(url: indexURL)
    let videos = [
      video(
        films, dune, date: Self.serverDate,
        artwork: duneFolder.appending(path: "poster (1).jpg")),
      video(films, plain, name: "Obscure Film (shown name).mkv", date: nil),
      video(
        shows, episode, date: Self.serverDate,
        artwork: shows.url.appending(path: "Dark/folder.jpg")),
    ]
    try await index.upsert(videos, generation: UUID())
    for (root, url, children, artwork) in [
      (films, films.url, [yearFolder, emptyFolder], nil as URL?),
      (films, yearFolder, [duneFolder], yearFolder.appending(path: "year.jpg")),
      (shows, shows.url, [shows.url.appending(path: "Dark", directoryHint: .isDirectory)], nil),
    ] {
      try await index.saveFolder(
        folder(url, children, artwork: artwork), scope: IndexScope(root: root, folder: url))
    }
    guard build else { return }
    var titles = EntertainmentGrouping.group(
      videos.map { EntertainmentVersion(media: $0, firstDiscovered: Self.checked) })
    XCTAssertEqual(titles.count, 3)
    var metadata: [String: CatalogueMetadataEntry] = [:]
    for offset in titles.indices {
      var value = EntertainmentMetadata(
        providerID: offset + 1, title: "", overview: "", rating: 0, voteCount: 0, genres: [],
        language: "")
      if titles[offset].versions[0].media.entry.url == dune {
        value.title = "Dune: Part One"
        value.overview = "Sand."
        value.rating = 8.1
        value.posterURL = URL(string: "https://image.example/p.jpg")
        value.backdropURL = URL(string: "https://image.example/b.jpg")
        value.releaseDate = "2021-09-15"
        value.genres = ["Science Fiction"]
        value.language = "en"
        value.runtimeMinutes = 155
      } else if titles[offset].kind == .series {
        value.title = "Dark"
        value.seasonCounts = ["1": 10]
        value.episodes = ["1|2": EntertainmentEpisodeInfo(name: "Lies", minutes: 44)]
      } else {
        continue
      }
      titles[offset].metadata = value
      metadata[titles[offset].id] = CatalogueMetadataEntry(
        payload: String(decoding: try JSONEncoder().encode(value), as: UTF8.self), fetched: 1,
        attempt: 0)
    }
    try await index.replaceCatalogue(
      titles: titles, metadata: metadata, corrections: Data("{}".utf8), skipped: 0)
    try await index.clearCatalogueDirty()
  }

  func sql(_ text: String) {
    var handle: OpaquePointer?
    XCTAssertEqual(sqlite3_open(indexURL.path, &handle), SQLITE_OK)
    XCTAssertEqual(sqlite3_exec(handle, text, nil, nil, nil), SQLITE_OK)
    sqlite3_close(handle)
  }

  func remove() { try? FileManager.default.removeItem(at: directory) }
}

/// Reads all rows of a query as strings, "NULL" for null.
func tvRows(_ database: URL, _ sql: String) -> [[String]] {
  var handle: OpaquePointer?
  guard sqlite3_open_v2(database.path, &handle, SQLITE_OPEN_READONLY, nil) == SQLITE_OK else {
    XCTFail("open")
    return []
  }
  defer { sqlite3_close(handle) }
  var statement: OpaquePointer?
  guard sqlite3_prepare_v2(handle, sql, -1, &statement, nil) == SQLITE_OK else {
    XCTFail(String(cString: sqlite3_errmsg(handle)))
    return []
  }
  defer { sqlite3_finalize(statement) }
  var result: [[String]] = []
  while sqlite3_step(statement) == SQLITE_ROW {
    result.append(
      (0..<sqlite3_column_count(statement)).map {
        sqlite3_column_text(statement, $0).map { String(cString: $0) } ?? "NULL"
      })
  }
  return result
}

final class TVLibraryBuilderTests: XCTestCase {
  func testSchemaCountsAndValues() async throws {
    let fixture = TVFixture()
    defer { fixture.remove() }
    try await fixture.make()
    // An address outside its source is left out and counted.
    fixture.sql(
      """
      INSERT INTO videos(category,root,category_name,url,name,search_name,relative_path,generation)
        VALUES('\(fixture.films.id.uuidString)','\(fixture.films.url.absoluteString)','Films',
        'http://198.51.100.9/other/x.mkv','x.mkv','x.mkv','x.mkv','g');
      INSERT INTO catalogue_versions SELECT '\(fixture.films.id.uuidString)',
        'http://198.51.100.9/other/x.mkv', id, NULL, NULL FROM catalogue_titles LIMIT 1;
      DELETE FROM catalogue_dirty;
      """)
    let library = try await TVLibraryBuilder.build(
      index: fixture.indexURL, roots: [fixture.films, fixture.shows], directory: fixture.directory)
    let database = fixture.directory.appending(path: "library.db")

    XCTAssertEqual(
      [library.channels, library.folders, library.titles, library.files, library.skipped],
      [2, 7, 3, 3, 1])
    XCTAssertEqual(tvRows(database, "PRAGMA user_version"), [["1"]])
    XCTAssertEqual(tvRows(database, "PRAGMA page_size"), [["4096"]])
    XCTAssertEqual(tvRows(database, "PRAGMA journal_mode"), [["delete"]])
    XCTAssertEqual(tvRows(database, "PRAGMA integrity_check"), [["ok"]])
    let meta = Dictionary(
      uniqueKeysWithValues: tvRows(database, "SELECT key,value FROM meta").map { ($0[0], $0[1]) })
    XCTAssertEqual(meta["format"], "1")
    XCTAssertEqual(meta["build"], library.build)
    XCTAssertEqual(library.build, library.build.lowercased())
    XCTAssertEqual(meta["zone"], TimeZone.current.identifier)
    XCTAssertEqual(
      [meta["channels"], meta["titles"], meta["files"]], ["2", "3", "3"])
    XCTAssertEqual(
      tvRows(database, "SELECT id,name,root,position FROM channels ORDER BY id"),
      [
        ["1", "Films", fixture.films.url.absoluteString, "0"],
        ["2", "Shows", fixture.shows.url.absoluteString, "1"],
      ])

    // Addresses are byte for byte the Mac's.
    let addresses = tvRows(
      database,
      """
      SELECT c.root||d.path||f.leaf FROM files f JOIN folders d ON d.id=f.folder
      JOIN channels c ON c.id=d.channel
      """
    ).map { $0[0] }
    XCTAssertEqual(
      Set(addresses.map { Data($0.utf8) }),
      Set([fixture.dune, fixture.plain, fixture.episode].map { Data($0.absoluteString.utf8) }))

    // Every listed folder has a row, dated by its parent; unread ones have checked 0.
    let listed = String(TVLibraryBuilder.milliseconds(TVFixture.listedDate))
    let checked = String(TVLibraryBuilder.milliseconds(TVFixture.checked))
    func folder(_ url: URL, _ root: GlobalSearchRoot) -> [String] {
      let path = String(url.absoluteString.dropFirst(root.url.absoluteString.count))
      return tvRows(
        database,
        "SELECT modified,checked,artwork,tv FROM folders WHERE path='\(path)' AND channel="
          + (root.id == fixture.films.id ? "1" : "2")
      ).first ?? []
    }
    XCTAssertEqual(folder(fixture.films.url, fixture.films), ["NULL", checked, "NULL", "0"])
    XCTAssertEqual(folder(fixture.yearFolder, fixture.films), [listed, checked, "year.jpg", "0"])
    XCTAssertEqual(folder(fixture.emptyFolder, fixture.films), [listed, "0", "NULL", "0"])
    XCTAssertEqual(
      folder(fixture.duneFolder, fixture.films), [listed, "0", "poster%20(1).jpg", "0"])
    // Never listed by a read parent; a picture elsewhere keeps its full address.
    XCTAssertEqual(
      folder(fixture.seasonFolder, fixture.shows),
      ["NULL", "0", fixture.shows.url.appending(path: "Dark/folder.jpg").absoluteString, "0"])

    let dune = tvRows(
      database,
      """
      SELECT name,year,series,sort,added,rating,poster,backdrop,overview,genres,language,runtime,
        release,details FROM titles WHERE key='movie|dune|2021'
      """)
    XCTAssertEqual(
      dune,
      [
        [
          "Dune: Part One", "2021", "0", EntertainmentGrouping.sortKey("Dune: Part One"),
          String(TVLibraryBuilder.milliseconds(TVFixture.serverDate)), "8.1",
          "https://image.example/p.jpg", "https://image.example/b.jpg", "Sand.",
          "[\"Science Fiction\"]", "en", "155", "2021-09-15", "NULL",
        ]
      ])
    XCTAssertEqual(
      tvRows(
        database,
        "SELECT rating,poster,overview,genres,language,runtime,release,details FROM titles WHERE key LIKE '%obscure%'"
      ), [Array(repeating: "NULL", count: 8)])
    let details = try XCTUnwrap(
      tvRows(database, "SELECT details FROM titles WHERE series=1").first?.first)
    let object = try XCTUnwrap(
      JSONSerialization.jsonObject(with: Data(details.utf8)) as? [String: Any])
    XCTAssertEqual(object["seasonCounts"] as? [String: Int], ["1": 10])
    XCTAssertNotNil((object["episodes"] as? [String: Any])?["1|2"])

    // name is kept only when it differs from the decoded leaf; no server date uses discovery.
    XCTAssertEqual(
      tvRows(database, "SELECT name,season,episode,size FROM files ORDER BY name"),
      [
        ["NULL", "NULL", "NULL", "123"], ["NULL", "1", "2", "123"],
        ["Obscure Film (shown name).mkv", "NULL", "NULL", "123"],
      ])
    XCTAssertEqual(
      tvRows(database, "SELECT channel,COUNT(*) FROM channel_titles GROUP BY channel"),
      [["1", "2"], ["2", "1"]])
    XCTAssertEqual(
      tvRows(
        database,
        "SELECT t.name FROM search JOIN titles t ON t.id=search.docid WHERE search MATCH 'dun*'"),
      [["Dune: Part One"]])
    XCTAssertEqual(
      tvRows(
        database,
        "SELECT name FROM sqlite_master WHERE type='index' AND sql IS NOT NULL ORDER BY name"
      ).map { $0[0] }, ["channel_titles_title", "files_folder", "files_title", "titles_added"])

    // gzip: the system tool reads it back to the same bytes.
    let gunzip = Process()
    gunzip.executableURL = URL(fileURLWithPath: "/usr/bin/gunzip")
    gunzip.arguments = ["-c", library.file.path]
    let pipe = Pipe()
    gunzip.standardOutput = pipe
    try gunzip.run()
    let unzipped = pipe.fileHandleForReading.readDataToEndOfFile()
    gunzip.waitUntilExit()
    XCTAssertEqual(gunzip.terminationStatus, 0)
    XCTAssertEqual(unzipped, try Data(contentsOf: database))
    XCTAssertEqual(unzipped.count, library.size)
  }

  func testChannelsComeFromTheIndexWithoutRoots() async throws {
    let fixture = TVFixture()
    defer { fixture.remove() }
    try await fixture.make()
    let library = try await TVLibraryBuilder.build(
      index: fixture.indexURL, directory: fixture.directory)
    XCTAssertEqual([library.channels, library.files, library.skipped], [2, 3, 0])
  }

  func testRefusesAnUnfinishedOrEmptyCatalogue() async throws {
    let fixture = TVFixture()
    defer { fixture.remove() }
    try await fixture.make(build: false)
    func failure() async -> TVLibraryError? {
      do {
        _ = try await TVLibraryBuilder.build(
          index: fixture.indexURL, directory: fixture.directory)
        return nil
      } catch { return error as? TVLibraryError }
    }
    // Files waiting to be grouped.
    var result = await failure()
    XCTAssertEqual(result, .building)
    fixture.sql("DELETE FROM catalogue_dirty")
    result = await failure()
    XCTAssertEqual(result, .empty)
  }

  func testCancel() async throws {
    let fixture = TVFixture()
    defer { fixture.remove() }
    try await fixture.make()
    let task = Task {
      withUnsafeCurrentTask { $0?.cancel() }
      return try await TVLibraryBuilder.build(
        index: fixture.indexURL, directory: fixture.directory)
    }
    do {
      _ = try await task.value
      XCTFail("not cancelled")
    } catch is CancellationError {}
  }
}
