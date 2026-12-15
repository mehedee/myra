import AppKit
import SwiftData
import SwiftUI
import WebKit
import XCTest

@testable import Myra

/// Drives the real root window over a local HTTP fixture: indexing, navigation, Pick for Me, VLC
/// playback and the trailer page. Off by default, because it opens a window and takes a minute.
///
/// Set `MYRA_LIVE_ROOT` to the fixture's address. `MYRA_UI_SNAPSHOT_DIR` keeps the pictures, and
/// `MYRA_LIVE_TRAILER_KEY` also plays that YouTube video, which needs the internet.
final class LiveWindowTests: XCTestCase {
  @MainActor
  func testRootWindowFromIndexingToPlayback() async throws {
    let environment = ProcessInfo.processInfo.environment
    guard let text = environment["MYRA_LIVE_ROOT"], URL(string: text) != nil else {
      throw XCTSkip("Set MYRA_LIVE_ROOT to a local HTTP folder of videos.")
    }
    _ = NSApplication.shared
    NSApp.setActivationPolicy(.accessory)
    let folder = FileManager.default.temporaryDirectory.appending(
      path: "Myra-live-\(UUID().uuidString)")
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: folder) }
    let library = LibraryController(
      index: try LibraryIndex(url: folder.appending(path: "LibraryIndex.sqlite")))
    let coordinator = AppCoordinator(
      library: library, personalStorageURL: folder.appending(path: "Personal.json"),
      automaticEnrichment: false)
    let container = try AppPersistence.makeContainer(inMemory: true)
    container.mainContext.insert(Category(name: "Fixture", rootURLString: text))
    try container.mainContext.save()

    let window = AlwaysKeyWindow(
      contentRect: NSRect(x: 60, y: 60, width: 1280, height: 820),
      styleMask: [.titled, .closable, .resizable, .miniaturizable, .fullSizeContentView],
      backing: .buffered, defer: false)
    window.titlebarAppearsTransparent = true
    window.isReleasedWhenClosed = false
    window.contentView = NSHostingView(
      rootView: RootView(coordinator: coordinator).modelContainer(container))
    window.orderFront(nil)
    defer {
      coordinator.player.stop()
      window.orderOut(nil)
    }
    func shot(_ name: String, settle: Double = 0.9) async throws {
      try await Task.sleep(for: .seconds(settle))
      try snapshot(window.contentView!, name: name)
    }

    try await waitFor("indexing", seconds: 60) {
      !coordinator.entertainment.catalogue.isEmpty && !library.isRefreshing
    }
    let store = coordinator.entertainment
    let navigator = coordinator.navigator
    try await shot("live-home", settle: 2)

    // Browsing: the long series, its page, then Back and Forward.
    let series = try XCTUnwrap(store.catalogue.first { $0.displayName == "Ember Tide" })
    navigator.open(.section(.series))
    try await shot("live-series-list")
    navigator.open(.title(series.id))
    try await shot("live-series-page", settle: 1.5)
    XCTAssertTrue(coordinator.canGoBack)
    navigator.back()
    XCTAssertEqual(navigator.current, .section(.series))
    navigator.back()
    XCTAssertEqual(navigator.current, .section(.home))
    navigator.forward()
    navigator.forward()
    XCTAssertEqual(navigator.current, .title(series.id))

    MyraCommand.showMovies.post()
    try await shot("live-movies")
    XCTAssertEqual(navigator.current, .section(.movies))
    let movie = try XCTUnwrap(store.catalogue.first { $0.displayName == "Harbour Lights" })
    XCTAssertEqual(movie.versions.count, 2)
    navigator.open(.title(movie.id))
    try await shot("live-movie-page")
    MyraCommand.commandPalette.post()
    try await shot("live-palette")
    MyraCommand.commandPalette.post()
    for section in [
      AppSection.watchlist, .insights, .sources, .downloads, .collections, .attention,
    ] {
      navigator.open(.section(section))
      try await shot("live-\(section.rawValue)", settle: 0.7)
    }

    // Pick for Me: Suggest Another shows something else and starts nothing.
    navigator.open(.section(.home))
    coordinator.beginPick(from: store.catalogue, scope: "your library")
    try await waitFor("pick", seconds: 10) { coordinator.pick?.current != nil }
    let first = try XCTUnwrap(coordinator.pick?.current?.title.id)
    try await shot("live-pick-underneath")
    coordinator.pick?.suggestAnother()
    XCTAssertNotEqual(try XCTUnwrap(coordinator.pick?.current?.title.id), first)
    XCTAssertNil(coordinator.player.media)
    coordinator.pick = nil
    try await Task.sleep(for: .seconds(0.6))

    // The narrowest window, in light appearance, then back.
    window.setContentSize(NSSize(width: 1000, height: 650))
    window.appearance = NSAppearance(named: .aqua)
    MyraCommand.setAppearance(.light).post()
    try await shot("live-home-small-light", settle: 1.5)
    navigator.open(.title(series.id))
    try await shot("live-series-small-light", settle: 1.5)
    MyraCommand.toggleSidebar.post()
    try await shot("live-series-rail-light")
    MyraCommand.toggleSidebar.post()
    MyraCommand.setAppearance(.dark).post()
    window.setContentSize(NSSize(width: 1280, height: 820))

    // Real VLC playback of one episode, with its neighbours known.
    let episode = try XCTUnwrap(
      series.versions.first { $0.media.entry.name.contains("S05E07") }?.media)
    coordinator.playChosenVersion(episode)
    let player = coordinator.player
    try await waitFor("playback", seconds: 25) { player.isPlaying && player.elapsed > 1 }
    XCTAssertGreaterThan(player.duration, 500)
    try await waitFor("episode neighbours", seconds: 10) {
      player.canGoNext && player.canGoPrevious
    }
    try await shot("live-player")
    XCTAssertTrue(player.engine?.hasVideoOut == true, "VLC draws into the window.")
    // The Episodes button, by mouse: the floating panel, then Escape closes only the panel.
    click(NSPoint(x: 1098, y: 43), in: window)
    try await shot("live-player-panel")
    player.noteInteraction()
    XCTAssertTrue(player.escapeHandler?() == true, "The panel was open, so Escape closes it.")
    try await Task.sleep(for: .seconds(0.4))
    XCTAssertFalse(player.escapeHandler?() == true)
    XCTAssertNotNil(player.media)
    player.seek(to: 0.5)
    try await waitFor("seek", seconds: 10) { player.elapsed > 250 }
    player.navigate(offset: 1)
    try await waitFor("next episode", seconds: 20) {
      player.media?.entry.name.contains("S05E08") == true && player.isPlaying
    }
    player.close()
    try await waitFor("closing", seconds: 10) { player.media == nil }
    XCTAssertEqual(navigator.current, .title(series.id), "The page under the player is kept.")
    XCTAssertTrue(
      store.personal.history.contains {
        $0.key.contains("S05E07") || "\($0.value)".contains("S05E07")
      },
      "The position reached is remembered.")
    navigator.open(.section(.home))
    try await shot("live-home-after-playback", settle: 2)

    if let key = environment["MYRA_LIVE_TRAILER_KEY"],
      let url = TrailerCandidate.youTubeURL(key: key)
    {
      coordinator.trailers.open(
        title: "Trailer fixture", year: nil, titleID: "fixture", find: { _ in url }, pausePlayer: {}
      )
      try await Task.sleep(for: .seconds(14))
      if let web = descendant(WKWebView.self, of: window.contentView!) {
        // WebKit holds autoplay while other windows cover the page, so playing is only checked
        // when this window can be seen.
        let visibility = try await web.evaluateJavaScript("document.visibilityState") as? String
        let seconds = try await web.evaluateJavaScript("YT.get('p').getCurrentTime()") as? Double
        print("BENCH trailer page \(visibility ?? "?"), position \(seconds ?? -1)")
        if visibility == "visible" {
          XCTAssertGreaterThan(seconds ?? 0, 1, "The trailer plays by itself.")
        }
        let image = try await web.takeSnapshot(configuration: nil)
        try write(
          image.tiffRepresentation.flatMap(NSBitmapImageRep.init(data:)), name: "live-trailer")
      }
      try snapshot(window.contentView!, name: "live-trailer-window")
      XCTAssertEqual(coordinator.trailers.current?.state, .playing(key: key, url: url))
      coordinator.trailers.close()
      XCTAssertFalse(coordinator.trailers.isOpen)
    }
  }

  @MainActor
  private func waitFor(_ what: String, seconds: Double, _ condition: () -> Bool) async throws {
    let end = Date.now.addingTimeInterval(seconds)
    while !condition() {
      guard Date.now < end else {
        XCTFail("Timed out: \(what)")
        throw CancellationError()
      }
      try await Task.sleep(for: .milliseconds(50))
    }
  }

  @MainActor
  private func click(_ point: NSPoint, in window: NSWindow) {
    for type in [NSEvent.EventType.leftMouseDown, .leftMouseUp] {
      guard
        let event = NSEvent.mouseEvent(
          with: type, location: point, modifierFlags: [],
          timestamp: ProcessInfo.processInfo.systemUptime, windowNumber: window.windowNumber,
          context: nil, eventNumber: 0, clickCount: 1, pressure: 1)
      else { continue }
      window.sendEvent(event)
    }
  }

  @MainActor
  private func descendant<V: NSView>(_ type: V.Type, of view: NSView) -> V? {
    if let match = view as? V { return match }
    for child in view.subviews { if let match = descendant(type, of: child) { return match } }
    return nil
  }

  @MainActor
  private func snapshot(_ view: NSView, name: String) throws {
    let image = view.bitmapImageRepForCachingDisplay(in: view.bounds)
    if let image { view.cacheDisplay(in: view.bounds, to: image) }
    try write(image, name: name)
  }

  private func write(_ image: NSBitmapImageRep?, name: String) throws {
    guard let path = ProcessInfo.processInfo.environment["MYRA_UI_SNAPSHOT_DIR"],
      let data = image?.representation(using: .png, properties: [:])
    else { return }
    try data.write(to: URL(fileURLWithPath: path).appending(path: "\(name).png"))
  }
}

/// Accepts clicks as the key window would, without activating the test process.
private final class AlwaysKeyWindow: NSWindow {
  override var isKeyWindow: Bool { true }
  override var canBecomeKey: Bool { true }
}
