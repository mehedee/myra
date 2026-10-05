import XCTest

@testable import SamBD

final class LibraryIndexTests: XCTestCase {
  private func databaseURL() -> URL {
    FileManager.default.temporaryDirectory.appending(path: "SamBD-index-test-\(UUID().uuidString)")
      .appending(path: "LibraryIndex.sqlite")
  }
  private func root(_ name: String = "Movies") -> GlobalSearchRoot {
    GlobalSearchRoot(id: UUID(), name: name, url: URL(string: "https://media.example/\(name)/")!)
  }
  private func video(_ root: GlobalSearchRoot, name: String, folder: String = "")
    -> GlobalSearchResult
  {
    let path = folder.isEmpty ? name : folder + "/" + name
    let url = root.url.appending(path: path)
    return GlobalSearchResult(
      categoryID: root.id, categoryName: root.name, categoryRoot: root.url,
      entry: DirectoryEntry(
        name: name, url: url, kind: .file, size: 12345,
        modifiedAt: Date(timeIntervalSince1970: 100)), relativePath: path,
      artworkURL: url.deletingLastPathComponent().appending(path: "poster.jpg"))
  }

  func testPersistentCaseInsensitiveSubstringSearchPreservesPathsAndArtwork() async throws {
    let url = databaseURL()
    defer { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
    let index = try LibraryIndex(url: url)
    let first = root()
    let second = root("Series")
    let expected = [
      video(first, name: "The.Matrix.1999.mkv", folder: "1999"),
      video(second, name: "Matrix.S01E01.mp4", folder: "Season 1"),
    ]
    try await index.upsert(expected, generation: UUID())
    let reopened = try LibraryIndex(url: url)
    let results = try await reopened.search("aTRi")
    XCTAssertEqual(Set(results), Set(expected))
    let groups = GlobalDownloadManifestBuilder.groups(for: results)
    XCTAssertEqual(groups.count, 2)
    XCTAssertEqual(
      Set(groups.flatMap { $0.manifest.map(\.relativePath) }),
      ["Movies/1999/The.Matrix.1999.mkv", "Series/Season 1/Matrix.S01E01.mp4"])
  }

  func testThreeCharacterMinimumAndLiteralQuery() async throws {
    let url = databaseURL()
    defer { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
    let index = try LibraryIndex(url: url)
    try await index.upsert([video(root(), name: "100%_Movie.mkv")], generation: UUID())
    do {
      _ = try await index.search("ab")
      XCTFail("Short query accepted")
    } catch { XCTAssertEqual(error as? GlobalSearchError, .queryTooShort) }
    let literal = try await index.search("0%_")
    XCTAssertEqual(literal.count, 1)
    let injection = try await index.search("\" OR 1=1 --")
    XCTAssertTrue(injection.isEmpty)
  }

  func testInvalidMediaAndBoundaryAreRejectedAtomically() async throws {
    let url = databaseURL()
    defer { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
    let index = try LibraryIndex(url: url)
    let source = root()
    let invalid = GlobalSearchResult(
      categoryID: source.id, categoryName: source.name,
      categoryRoot: source.url,
      entry: DirectoryEntry(
        name: "Movie.mkv",
        url: URL(string: "https://other.example/Movie.mkv")!, kind: .file),
      relativePath: "Movie.mkv", artworkURL: nil)
    do {
      try await index.upsert([video(source, name: "Movie.mkv"), invalid], generation: UUID())
      XCTFail("Cross-origin record accepted")
    } catch {}
    let results = try await index.search("Movie")
    XCTAssertTrue(results.isEmpty)
    do {
      try await index.upsert([video(source, name: "poster.jpg")], generation: UUID())
      XCTFail("Image indexed")
    } catch {}
  }

  func testDailyRefreshThresholdAndSourceChanges() async throws {
    let url = databaseURL()
    defer { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
    let index = try LibraryIndex(url: url)
    let source = root()
    let now = Date(timeIntervalSince1970: 1_000_000)
    let initiallyDue = try await index.needsRefresh([source], now: now)
    XCTAssertTrue(initiallyDue)
    try await index.completeSource(source, generation: UUID(), now: now)
    let fresh = try await index.needsRefresh([source], now: now.addingTimeInterval(86399))
    let due = try await index.needsRefresh([source], now: now.addingTimeInterval(86400))
    XCTAssertFalse(fresh)
    XCTAssertTrue(due)
    let changed = GlobalSearchRoot(
      id: source.id, name: source.name, url: URL(string: "https://media.example/New/")!)
    let changedDue = try await index.needsRefresh([changed], now: now)
    XCTAssertTrue(changedDue)
  }

  func testFailedScanKeepsRecordsAndSuccessfulScanPrunesMissingFiles() async throws {
    let url = databaseURL()
    defer { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
    let index = try LibraryIndex(url: url)
    let source = root()
    try await index.upsert([video(source, name: "Old.Movie.mkv")], generation: UUID())
    let failing = GlobalSearchService { _, _ in throw DirectoryError.badResponse(503) }
    let failure = try await LibraryIndexer(scanner: failing).refresh(
      roots: [source], index: index,
      generation: UUID(), update: { _ in })
    XCTAssertEqual(failure.failures.count, 1)
    let retained = try await index.search("Old")
    XCTAssertEqual(retained.count, 1)
    let successful = GlobalSearchService { url, _ in
      DirectoryListing(url: url, entries: [], artworkURL: nil)
    }
    _ = try await LibraryIndexer(scanner: successful).refresh(
      roots: [source], index: index,
      generation: UUID(), update: { _ in })
    let removed = try await index.search("Old")
    XCTAssertTrue(removed.isEmpty)
  }

  func testRecursiveIndexerStoresAllVideosNotJustQueryMatches() async throws {
    let url = databaseURL()
    defer { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
    let index = try LibraryIndex(url: url)
    let source = root()
    let child = source.url.appending(path: "Folder/")
    let expected = video(source, name: "Nested.Movie.mkv", folder: "Folder")
    let scanner = GlobalSearchService { requested, _ in
      if requested == source.url {
        return DirectoryListing(
          url: requested,
          entries: [
            DirectoryEntry(name: "Folder", url: child, kind: .folder),
            DirectoryEntry(
              name: "Another.mp4", url: source.url.appending(path: "Another.mp4"), kind: .file),
          ], artworkURL: nil)
      }
      return DirectoryListing(
        url: requested,
        entries: [
          expected.entry,
          DirectoryEntry(name: "poster.jpg", url: expected.artworkURL!, kind: .file),
        ], artworkURL: expected.artworkURL)
    }
    _ = try await LibraryIndexer(scanner: scanner).refresh(
      roots: [source], index: index,
      generation: UUID(), update: { _ in })
    let nested = try await index.search("Nested")
    XCTAssertEqual(nested, [expected])
    let another = try await index.search("Another")
    XCTAssertEqual(another.count, 1)
  }

  func testCancelledWriteDoesNotDeleteExistingRows() async throws {
    let url = databaseURL()
    defer { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
    let index = try LibraryIndex(url: url)
    let source = root()
    try await index.upsert([video(source, name: "Old.Movie.mkv")], generation: UUID())
    let task = Task {
      withUnsafeCurrentTask { $0?.cancel() }
      try await index.completeSource(source, generation: UUID())
    }
    do {
      try await task.value
      XCTFail("Cancellation was ignored")
    } catch is CancellationError {} catch { throw error }
    let retained = try await index.search("Old")
    XCTAssertEqual(retained.count, 1)
  }

  func testCategoryDeletionOnlyRemovesItsCache() async throws {
    let url = databaseURL()
    defer { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
    let index = try LibraryIndex(url: url)
    let first = root()
    let second = root("Series")
    try await index.upsert(
      [video(first, name: "Movie1.mkv"), video(second, name: "Movie2.mkv")], generation: UUID())
    try await index.synchronizeSources([second])
    let results = try await index.search("Movie")
    XCTAssertEqual(results.map(\.categoryID), [second.id])
  }

  func testMetadataCacheExpiryAndFilenameParsing() async throws {
    let identity = MediaIdentity.parse(filename: "The.Matrix.1999.1080p.BluRay.x264.mkv")
    XCTAssertEqual(identity.title, "The Matrix")
    XCTAssertEqual(identity.year, "1999")
    let episode = MediaIdentity.parse(filename: "Some.Show.S02E03.1080p.mkv")
    XCTAssertEqual(episode.title, "Some Show")
    XCTAssertEqual(episode.season, "2")
    XCTAssertEqual(episode.episode, "3")
    let url = databaseURL()
    defer { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
    let index = try LibraryIndex(url: url)
    try await index.saveMetadata(key: identity.cacheKey, payload: "{}")
    let cached = try await index.cachedMetadata(key: identity.cacheKey)
    let expired = try await index.cachedMetadata(
      key: identity.cacheKey, now: .now.addingTimeInterval(8 * 86400))
    XCTAssertEqual(cached, "{}")
    XCTAssertNil(expired)
  }

  func testPaginationDoesNotLoseMatches() async throws {
    let url = databaseURL()
    defer { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
    let index = try LibraryIndex(url: url)
    let source = root()
    var videos: [GlobalSearchResult] = []
    for number in 0..<501 {
      videos.append(video(source, name: String(format: "Movie%04d.mkv", number)))
    }
    try await index.upsert(videos, generation: UUID())
    let first = try await index.search("Movie")
    let second = try await index.search("Movie", offset: first.count)
    XCTAssertEqual(first.count, 500)
    XCTAssertEqual(second.count, 1)
    XCTAssertEqual(Set(first + second), Set(videos))
  }
  func testStreamingThirtyThousandVideosKeepsBatchesBounded() async throws {
    try await streamingFixture(count: 30_000)
  }

  func testStreamingHundredThousandVideosKeepsBatchesBounded() async throws {
    try await streamingFixture(count: 100_000)
  }

  private actor StreamingRecorder {
    var count = 0
    var batches = 0
    var maximum = 0
    func record(_ batch: [GlobalSearchResult]) {
      count += batch.count
      batches += 1
      maximum = max(maximum, batch.count)
    }
    func values() -> [Int] { [count, batches, maximum] }
  }

  private func streamingFixture(count: Int) async throws {
    let source = root()
    let scanner = GlobalSearchService(maximumConcurrentFolders: 2) { url, _ in
      let entries: [DirectoryEntry]
      if url == source.url {
        entries = (0..<(count / 100)).map { number in
          DirectoryEntry(
            name: "Folder\(number)", url: url.appending(path: "Folder\(number)/"), kind: .folder)
        }
      } else {
        entries = (0..<100).map { number in
          DirectoryEntry(
            name: "Movie.\(number).mkv", url: url.appending(path: "Movie.\(number).mkv"),
            kind: .file)
        }
      }
      return DirectoryListing(url: url, entries: entries, artworkURL: nil)
    }
    let recorder = StreamingRecorder()
    let started = Date.now
    let snapshot = try await scanner.search(
      query: "", roots: [source], matchAllVideos: true,
      batchSink: { batch in await recorder.record(batch) },
      update: { snapshot in
        XCTAssertTrue(snapshot.results.isEmpty, "Progress must not carry the accumulated inventory")
      })
    XCTAssertEqual(snapshot.progress.matchesFound, count)
    XCTAssertTrue(snapshot.results.isEmpty)
    let metrics = await recorder.values()
    XCTAssertEqual(metrics, [count, count / 250, 250])
    print(
      "Streaming fixture: \(count) videos, \(metrics[1]) batches, maximum \(metrics[2]), \(Date.now.timeIntervalSince(started)) seconds"
    )
  }

  func testStreamingWriteFailureRetainsPreviouslyIndexedFiles() async throws {
    let url = databaseURL()
    defer { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
    let index = try LibraryIndex(url: url)
    let source = root()
    try await index.upsert([video(source, name: "Old.Movie.mkv")], generation: UUID())
    let scanner = GlobalSearchService { requested, _ in
      DirectoryListing(
        url: requested,
        entries: [
          DirectoryEntry(
            name: "Outside.mkv", url: URL(string: "https://other.example/Outside.mkv")!, kind: .file
          )
        ], artworkURL: nil)
    }
    do {
      _ = try await LibraryIndexer(scanner: scanner).refresh(
        roots: [source], index: index, generation: UUID(), update: { _ in })
      XCTFail("Unsafe write must fail the scan before pruning")
    } catch {}
    let retained = try await index.search("Old")
    XCTAssertEqual(retained.count, 1)
  }

  func testBulkCatalogueMetadataQueriesScaleByBatchAndPreserveMetadata() async throws {
    let url = databaseURL()
    defer { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
    let index = try LibraryIndex(url: url)
    let source = root()
    let videos = (0..<1000).map { video(source, name: "UniqueMovie\($0).2025.mkv") }
    try await index.upsert(videos, generation: UUID())
    let worker = EntertainmentCatalogueWorker()
    let prepared = try await worker.prepare(index: index, personal: .init())
    XCTAssertEqual(prepared.titles.count, 1000)
    XCTAssertEqual(prepared.metadataQueryCount, 5)
    let first = try XCTUnwrap(prepared.titles.first)
    let metadata = EntertainmentMetadata(
      providerID: 1, title: "Matched", overview: "Fixture", posterURL: nil,
      rating: 8, voteCount: 100, releaseDate: "2025-01-01", genres: ["Drama"], language: "en")
    try await index.saveMetadata(
      key: first.metadataCacheKey(),
      payload: String(decoding: JSONEncoder().encode(metadata), as: UTF8.self))
    let updated = try await worker.prepare(index: index, personal: .init())
    XCTAssertEqual(updated.titles.first { $0.id == first.id }?.metadata, metadata)
    XCTAssertFalse(updated.enrichmentIDs.contains(first.id))
  }

  func testIndexingConcurrencyYieldsToPlaybackAndLowPower() {
    XCTAssertEqual(
      LibraryController.folderConcurrency(mode: .balanced, playing: false, lowPower: false), 2)
    XCTAssertEqual(
      LibraryController.folderConcurrency(mode: .lowImpact, playing: false, lowPower: false), 1)
    XCTAssertEqual(
      LibraryController.folderConcurrency(mode: .balanced, playing: true, lowPower: false), 1)
    XCTAssertEqual(
      LibraryController.folderConcurrency(mode: .balanced, playing: false, lowPower: true), 1)
  }

  func testIndexingMemoryBenchmark() async throws {
    guard let mode = ProcessInfo.processInfo.environment["SAMBD_INDEX_BENCHMARK"] else {
      throw XCTSkip("Opt-in scanner memory benchmark")
    }
    let source = root()
    let scanner = GlobalSearchService(maximumConcurrentFolders: 2) { url, _ in
      let entries: [DirectoryEntry]
      if url == source.url {
        entries = (0..<1000).map {
          DirectoryEntry(
            name: "Folder\($0)", url: url.appending(path: "Folder\($0)/"), kind: .folder)
        }
      } else {
        entries = (0..<100).map {
          DirectoryEntry(
            name: "Movie\($0).mkv", url: url.appending(path: "Movie\($0).mkv"), kind: .file)
        }
      }
      return DirectoryListing(url: url, entries: entries, artworkURL: nil)
    }
    let started = Date.now
    let sink: (@Sendable ([GlobalSearchResult]) async throws -> Void)?
    if mode == "streamed" { sink = { _ in } } else { sink = nil }
    let snapshot = try await scanner.search(
      query: "", roots: [source], matchAllVideos: true, batchSink: sink, update: { _ in })
    XCTAssertEqual(snapshot.progress.matchesFound, 100_000)
    XCTAssertEqual(snapshot.results.count, mode == "streamed" ? 0 : 100_000)
    print(
      "Memory benchmark \(mode): 100000 videos in \(Date.now.timeIntervalSince(started)) seconds")
  }

}
