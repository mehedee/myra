import XCTest

@testable import Myra

@MainActor
final class MyraOptionsTests: XCTestCase {
  private var defaults: UserDefaults!
  private var suite = ""

  override func setUp() {
    suite = "myra-options-\(UUID().uuidString)"
    defaults = UserDefaults(suiteName: suite)
  }
  override func tearDown() { defaults.removePersistentDomain(forName: suite) }

  func testUnsetOptionsKeepTheBehaviourOf530() {
    XCTAssertEqual(StartPage.section(defaults), .home)
    XCTAssertEqual(MyraOptions.skipSeconds(defaults), 10)
    XCTAssertEqual(MyraOptions.countdown(defaults), 0)
    XCTAssertEqual(ResumeBehaviour.current(defaults), .ask)
    XCTAssertEqual(WatchedPoint.percent(defaults), 0)
    XCTAssertEqual(WhenDownloadsFinish.current(defaults), .nothing)
    XCTAssertEqual(SubtitleLook.current(defaults).engineOptions, [])
    XCTAssertEqual(HomeLayout.posterWidth(chosen: 0), 148)
  }

  func testUnusableStoredValuesFallBack() {
    defaults.set(7, forKey: MyraOptions.skipSecondsKey)
    defaults.set(-4, forKey: MyraOptions.countdownKey)
    defaults.set("nowhere", forKey: MyraOptions.lastPageKey)
    defaults.set("last", forKey: MyraOptions.startPageKey)
    XCTAssertEqual(MyraOptions.skipSeconds(defaults), 10)
    XCTAssertEqual(MyraOptions.countdown(defaults), 0)
    XCTAssertEqual(StartPage.section(defaults), .home)
    defaults.set("series", forKey: MyraOptions.lastPageKey)
    XCTAssertEqual(StartPage.section(defaults), .series)
  }

  func testWatchedPoint() {
    XCTAssertFalse(WatchedPoint.reached(seconds: 99, duration: 100, percent: 0))
    XCTAssertFalse(WatchedPoint.reached(seconds: 89, duration: 100, percent: 90))
    XCTAssertTrue(WatchedPoint.reached(seconds: 90, duration: 100, percent: 90))
    XCTAssertFalse(WatchedPoint.reached(seconds: 90, duration: 0, percent: 90))
  }

  func testLowDiskNeverPausesForAnUnknownDisk() {
    XCTAssertTrue(LowDiskRule.shouldPause(freeBytes: 9_999_999_999, limitGB: 10))
    XCTAssertFalse(LowDiskRule.shouldPause(freeBytes: 10_000_000_000, limitGB: 10))
    XCTAssertFalse(LowDiskRule.shouldPause(freeBytes: 0, limitGB: 0))
    XCTAssertFalse(LowDiskRule.shouldPause(freeBytes: nil, limitGB: 10))
    XCTAssertNil(LowDiskRule.freeBytes(at: "/Volumes/Myra-not-connected/Movies"))
    XCTAssertNotNil(LowDiskRule.freeBytes(at: NSTemporaryDirectory() + "not/created/yet"))
  }

  func testResetForgetsSettingsAndKeepsEverythingElse() {
    let kept = ["indexFolderPolicies", "myraIndexCleared", "myra.ai.day"]
    for key in MyraOptions.resettable + kept { defaults.set("x", forKey: key) }
    MyraOptions.reset(defaults)
    for key in MyraOptions.resettable { XCTAssertNil(defaults.object(forKey: key), key) }
    for key in kept { XCTAssertNotNil(defaults.object(forKey: key), key) }
  }

  func testEveryAIFeatureHasASwitch() {
    let listed = MyraAISettingsSection.featureGroups.flatMap(\.1)
    XCTAssertEqual(listed.count, MyraAIFeature.allCases.count)
    XCTAssertEqual(Set(listed), Set(MyraAIFeature.allCases))
  }

  func testAFilmPastTheChosenPointCountsAsWatched() async throws {
    let fixture = try await LibraryFixtureBuilder.build(spec: .small(titles: 12))
    defer { fixture.remove() }
    let store = EntertainmentStore(
      library: LibraryController(index: fixture.index),
      storageURL: fixture.directory.appending(path: "Personal.json"), automaticEnrichment: false)
    await store.reload()
    let film = try XCTUnwrap(store.catalogue.first { $0.kind == .movie })
    let media = film.versions[0].media
    store.notePlayback(media: media, seconds: 800, duration: 1000, watchedPercent: 90)
    XCTAssertFalse(store.personal.watched.contains(film.id))
    store.notePlayback(media: media, seconds: 950, duration: 1000, watchedPercent: 0)
    XCTAssertFalse(store.personal.watched.contains(film.id))
    store.notePlayback(media: media, seconds: 950, duration: 1000, watchedPercent: 90)
    XCTAssertTrue(store.personal.watched.contains(film.id))
    XCTAssertEqual(store.personal.history[media.entry.url.absoluteString]?.seconds, 1000)

    store.toggleWatchlist(film.id)
    try await store.clearWatchHistory()
    XCTAssertTrue(store.personal.watched.isEmpty && store.personal.history.isEmpty)
    XCTAssertTrue(store.personal.watchlist.contains(film.id), "Only the history goes")
  }
}
