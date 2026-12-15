import AppKit
import SwiftData
import SwiftUI
import VLCKit
import XCTest

@testable import Myra

/// Close, minimise and zoom must stay visible and clickable over the shell's own header.
///
/// The buttons live beside the content view, so pictures of the content never show them. They can
/// also vanish while their own `isHidden` is false, because SwiftUI hides the title bar around them.
final class WindowButtonsTests: XCTestCase {
  private static let kinds: [NSWindow.ButtonType] = [
    .closeButton, .miniaturizeButton, .zoomButton,
  ]

  @MainActor
  func testWindowButtonsAreVisibleAndNothingBlocksThemOrTheHeader() async throws {
    _ = NSApplication.shared
    let folder = FileManager.default.temporaryDirectory.appending(
      path: "Myra-buttons-\(UUID().uuidString)")
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: folder) }
    let coordinator = AppCoordinator(
      library: LibraryController(
        index: try LibraryIndex(url: folder.appending(path: "LibraryIndex.sqlite"))),
      personalStorageURL: folder.appending(path: "Personal.json"), automaticEnrichment: false)
    let container = try AppPersistence.makeContainer(inMemory: true)
    // Suppress first-run setup in a clean test profile.
    let category = Category(name: "Test", rootURLString: folder.absoluteString)
    coordinator.currentCategory = category
    container.mainContext.insert(category)
    try container.mainContext.save()
    let suite = "Myra-window-\(UUID())"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    defaults.set(false, forKey: SidebarState.collapsedKey)
    guard #available(macOS 26, *) else {
      throw XCTSkip("Hosting the app's own scene type in a test needs macOS 26.")
    }
    // A real scene, as in `MyraApp`: only a scene applies toolbar modifiers to its window.
    let scene = NSHostingSceneRepresentation {
      WindowGroup(id: "buttons") {
        RootView(coordinator: coordinator).modelContainer(container)
          .defaultAppStorage(defaults)
          .frame(minWidth: 1_000, minHeight: 650)
      }
      .windowStyle(.hiddenTitleBar)
    }
    NSApplication.shared.addSceneRepresentation(scene)
    let known = Set(NSApp.windows.map(ObjectIdentifier.init))
    scene.environment.openWindow(id: "buttons")
    var opened: NSWindow?
    for _ in 0..<100 where opened == nil {
      try await Task.sleep(for: .milliseconds(50))
      opened = NSApp.windows.first {
        !known.contains(ObjectIdentifier($0)) && $0.standardWindowButton(.closeButton) != nil
      }
    }
    let window = try XCTUnwrap(opened, "The scene opened no window.")
    let host = try XCTUnwrap(window.contentView)
    defer { window.close() }
    try await Task.sleep(for: .seconds(1))

    try assertButtonsWork(in: window)
    // The header shares the top row: its controls must still get the clicks.
    let header = try XCTUnwrap(
      window.contentView?.superview?.hitTest(NSPoint(x: 258, y: window.frame.height - 24)))
    XCTAssertTrue(header.isDescendant(of: host), "\(type(of: header)) covers the header")

    if let path = ProcessInfo.processInfo.environment["MYRA_UI_SNAPSHOT_DIR"],
      let frameView = host.superview,
      let image = frameView.bitmapImageRepForCachingDisplay(in: frameView.bounds)
    {
      frameView.cacheDisplay(in: frameView.bounds, to: image)
      try image.representation(using: .png, properties: [:])?
        .write(to: URL(fileURLWithPath: path).appending(path: "window-frame.png"))
    }

    XCTAssertNil(window.attachedSheet)
    try await checkZoom(window, at: [100, 365, 500])
    try assertButtonsWork(in: window)

    // Fullscreen playback hides them and gives them back.
    let chrome = PlayerFullscreenChrome()
    chrome.update(window: window, fullscreen: true)
    XCTAssertTrue(Self.kinds.allSatisfy { window.standardWindowButton($0)?.isHidden == true })
    chrome.update(window: window, fullscreen: false)
    try assertButtonsWork(in: window)

    let url = folder.appending(path: "Harbour.S01E02.mkv")
    coordinator.player.start(
      GlobalSearchResult(
        categoryID: UUID(), categoryName: "Test", categoryRoot: folder,
        entry: DirectoryEntry(name: url.lastPathComponent, url: url, kind: .file),
        relativePath: url.lastPathComponent, artworkURL: nil),
      library: coordinator.library, startPaused: true)
    defer { coordinator.player.close() }
    try await Task.sleep(for: .milliseconds(400))
    XCTAssertTrue(coordinator.player.showsPlayerInWindow)
    try await checkZoom(window, at: [147, 500])
    try assertButtonsWork(in: window)
  }

  @MainActor
  private func checkZoom(_ window: NSWindow, at positions: [CGFloat]) async throws {
    let target = try XCTUnwrap(window.screen).visibleFrame
    let original = window.frame
    let frameView = try XCTUnwrap(window.contentView?.superview)
    let preference = UserDefaults.standard.string(forKey: "AppleActionOnDoubleClick")?.lowercased()
    for x in positions {
      for expected in [target, original] {
        window.layoutIfNeeded()
        let point = NSPoint(x: x, y: window.frame.height - 27)
        // Send the click to the real hit view without activating XCTest.
        let hit = try XCTUnwrap(frameView.hitTest(point))
        XCTAssertTrue(hit is WindowDragArea.DragView, "x=\(x) hits \(type(of: hit))")
        guard hit is WindowDragArea.DragView, preference != "none", preference != "minimize" else {
          break
        }
        for count in 1...2 {
          hit.mouseDown(with: try mouse(.leftMouseDown, at: point, in: window, count: count))
          hit.mouseUp(with: try mouse(.leftMouseUp, at: point, in: window, count: count))
        }
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertEqual(window.frame, expected, "Header at x=\(x)")
      }
    }
  }

  @MainActor
  private func mouse(
    _ type: NSEvent.EventType, at point: NSPoint, in window: NSWindow,
    count: Int = 1
  ) throws -> NSEvent {
    try XCTUnwrap(
      NSEvent.mouseEvent(
        with: type, location: point, modifierFlags: [],
        timestamp: ProcessInfo.processInfo.systemUptime,
        windowNumber: window.windowNumber, context: nil, eventNumber: 1, clickCount: count,
        pressure: 1))
  }

  @MainActor
  func testWindowedPlaybackAndPanelAtMinimumSize() async throws {
    guard
      let path = ProcessInfo.processInfo.environment["MYRA_PLAYER_FIXTURE"]
        ?? ProcessInfo.processInfo.environment["MYRA_VLC_TEST_MEDIA"]
    else {
      throw XCTSkip("Supply a synthetic local video for the playback check.")
    }
    _ = NSApplication.shared
    let suite = "Myra-panel-\(UUID())"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    defaults.set(true, forKey: "myraPlayerPanelDocked")
    let folder = FileManager.default.temporaryDirectory.appending(path: suite)
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: folder) }
    let library = LibraryController(
      index: try LibraryIndex(url: folder.appending(path: "Index.sqlite")))
    let player = EmbeddedPlayerModel()
    let window = PlayerTestWindow(
      contentRect: NSRect(x: 0, y: 0, width: 1000, height: 650),
      styleMask: [.titled, .closable, .miniaturizable, .resizable, .fullSizeContentView],
      backing: .buffered, defer: false)
    window.titlebarAppearsTransparent = true
    window.titleVisibility = .hidden
    window.isReleasedWhenClosed = false
    let host = NSHostingView(
      rootView: EmbeddedPlayerView(player: player)
        .ignoresSafeArea().defaultAppStorage(defaults))
    window.contentView = host
    window.orderBack(nil)
    defer {
      player.close()
      player.setWindow(nil)
      window.close()
    }
    player.startLocal(URL(fileURLWithPath: path), library: library)
    for _ in 0..<100 where !player.isPlaying || player.elapsed < 0.3 {
      try await Task.sleep(for: .milliseconds(50))
    }
    XCTAssertTrue(player.isPlaying)
    let frame = try XCTUnwrap(host.superview)
    func snapshot(_ name: String) throws {
      guard let directory = ProcessInfo.processInfo.environment["MYRA_UI_SNAPSHOT_DIR"] else {
        return
      }
      let image = try XCTUnwrap(frame.bitmapImageRepForCachingDisplay(in: frame.bounds))
      frame.cacheDisplay(in: frame.bounds, to: image)
      try image.representation(using: .png, properties: [:])?.write(
        to:
          URL(fileURLWithPath: directory).appending(path: name + ".png"))
    }
    func find<V: NSView>(_ type: V.Type, in view: NSView) -> V? {
      if let value = view as? V { return value }
      for child in view.subviews {
        if let result = find(type, in: child) { return result }
      }
      return nil
    }
    func click(_ point: NSPoint) throws {
      for type in [NSEvent.EventType.leftMouseDown, .leftMouseUp] {
        window.sendEvent(try mouse(type, at: point, in: window))
      }
    }
    let video = try XCTUnwrap(find(VLCVideoView.self, in: host))
    let slider = try XCTUnwrap(find(SeekSlider.self, in: host))
    let original = window.frame
    let picture = video.convert(video.bounds, to: nil)
    let seekBar = slider.convert(slider.bounds, to: nil)
    if ProcessInfo.processInfo.environment["MYRA_UI_SNAPSHOT_DIR"] != nil {
      // AppKit bitmap caching misses VLC’s accelerated layer. Use one decoded frame for all renders.
      let still = folder.appending(path: "frame.png")
      player.engine?.saveVideoSnapshot(at: still.path, withWidth: 0, andHeight: 0)
      for _ in 0..<30 where !FileManager.default.fileExists(atPath: still.path) {
        try await Task.sleep(for: .milliseconds(50))
      }
      let image = try XCTUnwrap(NSImage(contentsOf: still))
      let reference = NSImageView(frame: video.bounds)
      reference.imageScaling = .scaleProportionallyUpOrDown
      reference.image = image
      video.addSubview(reference)
    }
    player.hoverControls(false)
    try snapshot("player-shown")
    try await Task.sleep(for: .milliseconds(2650))
    XCTAssertFalse(player.controlsVisible)
    XCTAssertEqual(video.convert(video.bounds, to: nil), picture)
    XCTAssertTrue(Self.kinds.allSatisfy { window.standardWindowButton($0)?.alphaValue == 0 })
    try snapshot("player-hidden")
    player.noteInteraction()
    try await Task.sleep(for: .milliseconds(350))
    try assertButtonsWork(in: window)
    let gear = NSPoint(x: 962, y: 43)
    try click(gear)
    try await Task.sleep(for: .milliseconds(2450))
    try snapshot("player-panel")
    XCTAssertTrue(player.controlsVisible)
    XCTAssertEqual(window.frame, original)
    XCTAssertEqual(video.convert(video.bounds, to: nil), picture)
    XCTAssertEqual(slider.convert(slider.bounds, to: nil), seekBar)
    try click(NSPoint(x: 240, y: 280))
    try await Task.sleep(for: .milliseconds(400))
    XCTAssertFalse(player.escapeHandler?() == true)
    XCTAssertTrue(player.isPlaying)
    try click(gear)
    try await Task.sleep(for: .milliseconds(400))
    XCTAssertTrue(player.escapeHandler?() == true)
    XCTAssertNotNil(player.media)
    player.close()
    try assertButtonsWork(in: window)
  }

  /// A window saved by another version cannot be restored, and then no window opens at all.
  /// `Scripts/check-upgrade-launch.sh` checks the launch itself.
  func testSavedWindowStateIsIgnoredAtLaunch() throws {
    let name = "MyraWindowRestorationTests"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: name))
    defer { defaults.removePersistentDomain(forName: name) }
    MyraWindowRestoration.disable(in: defaults)
    XCTAssertTrue(defaults.bool(forKey: "ApplePersistenceIgnoreState"))
  }

  @MainActor
  private func assertButtonsWork(in window: NSWindow, line: UInt = #line) throws {
    let frameView = try XCTUnwrap(window.contentView?.superview)
    for kind in Self.kinds {
      let button = try XCTUnwrap(window.standardWindowButton(kind), line: line)
      XCTAssertFalse(button.isHiddenOrHasHiddenAncestor, "button \(kind.rawValue)", line: line)
      var view: NSView? = button
      while let current = view {
        XCTAssertGreaterThan(
          current.alphaValue, 0, "\(type(of: current)) is transparent", line: line)
        view = current.superview
      }
      let frame = button.convert(button.bounds, to: frameView)
      // The narrow sidebar is 78 pt wide, and the header's own controls start after it.
      XCTAssertLessThanOrEqual(frame.maxX, SidebarState.railWidth, line: line)
      let hit = frameView.hitTest(NSPoint(x: frame.midX, y: frame.midY))
      XCTAssertTrue(hit?.isDescendant(of: button) == true, "covered by \(hit as Any)", line: line)
    }
  }
}

// Accept control clicks without bringing the test process to the front.
private final class PlayerTestWindow: NSWindow {
  override var isKeyWindow: Bool { true }
  override var canBecomeKey: Bool { true }
}
