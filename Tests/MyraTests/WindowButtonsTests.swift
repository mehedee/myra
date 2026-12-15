import AppKit
import SwiftData
import SwiftUI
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
    guard #available(macOS 26, *) else {
      throw XCTSkip("Hosting the app's own scene type in a test needs macOS 26.")
    }
    // A real scene, as in `MyraApp`: only a scene applies toolbar modifiers to its window.
    let scene = NSHostingSceneRepresentation {
      WindowGroup(id: "buttons") {
        RootView(coordinator: coordinator).modelContainer(container)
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

    // Fullscreen playback hides them and gives them back.
    let chrome = PlayerFullscreenChrome()
    chrome.update(window: window, fullscreen: true)
    XCTAssertTrue(Self.kinds.allSatisfy { window.standardWindowButton($0)?.isHidden == true })
    chrome.update(window: window, fullscreen: false)
    try assertButtonsWork(in: window)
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
