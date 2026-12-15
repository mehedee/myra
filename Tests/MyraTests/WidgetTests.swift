import AppKit
import SwiftUI
import XCTest

@testable import Myra

@MainActor
final class WidgetTests: XCTestCase {
  private let key = "file|https://user:secret@example.test/videos/private.mkv"

  func testSnapshotContract() throws {
    let item = WidgetSnapshot.Item(
      id: WidgetTitleLink.token(key), title: "Harbour", episode: "S1 E4",
      progress: 50, minutesLeft: 22)
    var snapshot = WidgetSnapshot(continuing: true, items: [item])
    let data = try JSONEncoder().encode(snapshot)
    XCTAssertEqual(WidgetSnapshot.decode(data), snapshot)
    XCTAssertNil(WidgetSnapshot.decode(data.dropLast()))
    snapshot.schemaVersion += 1
    XCTAssertNil(WidgetSnapshot.decode(try JSONEncoder().encode(snapshot)))
    var invalid = item
    invalid.poster = "../private"
    let unsafe = WidgetSnapshot(continuing: false, items: [invalid])
    XCTAssertNil(WidgetSnapshot.decode(try JSONEncoder().encode(unsafe)))
  }

  func testIsolatedProfilesAndTestsCannotCreateLivePublisher() {
    XCTAssertNil(WidgetPublisher.live(isTesting: false, isolated: true))
    XCTAssertNil(WidgetPublisher.live(isTesting: true, isolated: false))
    XCTAssertTrue(SystemIntegrationController.isRunningTests)
  }

  func testLinksAcceptOnlyKnownActionAndOpaqueID() throws {
    let token = WidgetTitleLink.token(key)
    let router = MyraSystemRouter()
    var routes: [MyraSystemRoute] = []
    var torrents: [URL] = []
    router.handler = { routes.append($0) }
    for text in [
      "myra://unknown?id=\(token)", "myra://play/path?id=\(token)",
      "myra://play?id=file:///tmp/x", "myra://play?id=https%3A%2F%2Fexample.org",
      "myra://play?id=\(token)&id=\(token)", "myra://play?id=\(token)&file=x",
      "myra://user@play?id=\(token)", "myra://play:8888?id=\(token)",
      "myra://play?id=\(token)#fragment", "myra://play", "myra://play?id=..%2Fsecret",
    ] {
      router.open(try XCTUnwrap(URL(string: text))) { torrents.append($0) }
    }
    XCTAssertTrue(routes.isEmpty)
    XCTAssertTrue(torrents.isEmpty)
    router.open(try XCTUnwrap(URL(string: "myra://play?id=\(token)"))) { torrents.append($0) }
    XCTAssertEqual(routes, [.playTitle(id: token)])
    XCTAssertNil(WidgetTitleLink.resolve(token, in: []))
    let magnet = try XCTUnwrap(URL(string: "magnet:?xt=urn:btih:123"))
    let file = URL(filePath: "/tmp/isolated.torrent")
    for url in [magnet, file] { router.open(url) { torrents.append($0) } }
    XCTAssertEqual(torrents, [magnet, file])
  }

  func testColdLinkWaitsForCatalogueAndRejectsStaleIDs() async throws {
    let library = try await LibraryFixtureBuilder.build(spec: .small(titles: 10))
    defer { library.remove() }
    let store = EntertainmentStore(
      library: LibraryController(index: library.index),
      storageURL: library.directory.appending(path: "personal.json"), automaticEnrichment: false)
    let titles = EntertainmentGrouping.group(try await library.index.inventory(), corrections: [:])
    let id = try XCTUnwrap(titles.first?.id)
    let lookup = Task { await WidgetTitleLink.loadedTitle(WidgetTitleLink.token(id), in: store) }
    await Task.yield()
    XCTAssertTrue(store.isPreparingCatalogue)
    await store.reload()
    let found = await lookup.value
    XCTAssertEqual(found?.id, id)
    let removed = await WidgetTitleLink.loadedTitle(WidgetTitleLink.token(key), in: store)
    XCTAssertNil(removed)
  }

  func testPublicationResumesSeriesAndErasesOldThumbnails() async throws {
    let root = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
    defer { try? FileManager.default.removeItem(at: root) }
    let folder = root.appending(path: "Widget")
    let artwork = root.appending(path: "Artwork")
    let publisher = WidgetPublisher(directory: folder, artwork: artwork)
    let source = try XCTUnwrap(URL(string: "https://image.tmdb.org/t/p/w500/private.jpg"))
    var metadata = QualityFixture.metadata(title: "Harbour")
    metadata.posterURL = source
    let image = try XCTUnwrap(
      NSBitmapImageRep(
        bitmapDataPlanes: nil, pixelsWide: 500,
        pixelsHigh: 750, bitsPerSample: 8, samplesPerPixel: 3, hasAlpha: false, isPlanar: false,
        colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0))
    let png = try XCTUnwrap(image.representation(using: .png, properties: [:]))
    try FileArtworkCacheStorage(directory: artwork).write(
      png, for: ArtworkDiskCache.key(for: source), at: .now)
    var episode = QualityFixture.version("private.mkv", season: 1, episode: 4)
    episode.lastPlayed = .now
    episode.duration = 2400
    episode.progressSeconds = 600
    var title = QualityFixture.title(
      "Harbour", kind: .series,
      versions: [
        QualityFixture.version("first.mkv", season: 1, episode: 1), episode,
        QualityFixture.version("next.mkv", season: 1, episode: 5),
      ], metadata: metadata)
    title.id = key
    var personal = EntertainmentPersonalData()
    personal.watchlist.insert(key)
    let changed = try await publisher.update(titles: [title], personal: personal, enabled: true)
    XCTAssertTrue(changed)
    let file = folder.appending(path: WidgetSnapshot.filename)
    let bytes = try Data(contentsOf: file)
    let text = String(decoding: bytes, as: UTF8.self)
    for forbidden in [
      "private", "secret", "https", "file", "watchlist", "url", "path", "example.test",
    ] {
      XCTAssertFalse(text.lowercased().contains(forbidden))
    }
    let snapshot = try XCTUnwrap(WidgetSnapshot.decode(bytes))
    XCTAssertTrue(snapshot.continuing)
    let item = try XCTUnwrap(snapshot.items.first)
    XCTAssertEqual(item.episode, "S1 E4")
    XCTAssertEqual(item.progress, 25)
    XCTAssertEqual(item.minutesLeft, 30)
    XCTAssertEqual(WidgetTitleLink.resolve(item.id, in: [title]), key)
    XCTAssertEqual(WidgetTitleLink.parse(try XCTUnwrap(item.link)), item.id)
    let jpeg = folder.appending(path: try XCTUnwrap(item.poster) + ".jpg")
    let thumbnail = try XCTUnwrap(NSBitmapImageRep(data: Data(contentsOf: jpeg)))
    XCTAssertEqual(thumbnail.pixelsHigh, 300)
    let unchanged = try await publisher.update(titles: [title], personal: personal, enabled: true)
    XCTAssertFalse(unchanged)
    title.versions[1].progressSeconds = episode.duration
    title.metadata = nil
    _ = try await publisher.update(titles: [title], personal: personal, enabled: true)
    XCTAssertFalse(FileManager.default.fileExists(atPath: jpeg.path))
    let recent = try XCTUnwrap(WidgetSnapshot.decode(Data(contentsOf: file)))
    XCTAssertFalse(recent.continuing)
    XCTAssertEqual(recent.items.first?.episode, "S1 E5")
    XCTAssertNil(recent.items.first?.progress)
    _ = try await publisher.update(titles: [], personal: personal, enabled: true)
    XCTAssertEqual(WidgetSnapshot.decode(try Data(contentsOf: file))?.items, [])
    _ = try await publisher.update(titles: [], personal: personal, enabled: false)
    XCTAssertFalse(FileManager.default.fileExists(atPath: folder.path))
  }

  func testOrdersProgressBeforeRecentAndHonoursWatchedState() async throws {
    let root = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
    defer { try? FileManager.default.removeItem(at: root) }
    let publisher = WidgetPublisher(directory: root, artwork: root.appending(path: "Cache"))
    let file = root.appending(path: WidgetSnapshot.filename)
    let titles = (1...5).map { number -> EntertainmentTitle in
      var file = QualityFixture.version(
        "movie-\(number).mkv", discovered: Date(timeIntervalSince1970: Double(number)))
      if number < 3 {
        file.progressSeconds = 300
        file.duration = 1200
        file.lastPlayed = Date(timeIntervalSince1970: Double(number))
      }
      return QualityFixture.title("Movie \(number)", versions: [file])
    }
    var personal = EntertainmentPersonalData()
    _ = try await publisher.update(titles: titles, personal: personal, enabled: true)
    let progress = try XCTUnwrap(WidgetSnapshot.decode(Data(contentsOf: file)))
    XCTAssertEqual(progress.items.map(\.title), ["Movie 2", "Movie 1"])
    personal.watched = Set(titles.prefix(2).map(\.id))
    _ = try await publisher.update(titles: titles, personal: personal, enabled: true)
    let recent = try XCTUnwrap(WidgetSnapshot.decode(Data(contentsOf: file)))
    XCTAssertEqual(recent.items.map(\.title), ["Movie 5", "Movie 4", "Movie 3"])
  }

  func testMotionPolicy() {
    let tap = PosterTap(id: key, point: CGPoint(x: 100, y: 300))
    XCTAssertEqual(tap.anchor(in: CGSize(width: 400, height: 400)), UnitPoint(x: 0.25, y: 0.75))
    XCTAssertNil(MyraMotion.animation(.default, reduceMotion: true))
    XCTAssertEqual(MyraMotion.animation(MyraMotion.page, reduceMotion: false), MyraMotion.page)
  }
}
