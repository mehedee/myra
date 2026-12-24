import AppKit
import SwiftUI
import XCTest

@testable import Myra

/// Renders the Discovery v2 views with the shared fixture library. With MYRA_UI_SNAPSHOT_DIR set,
/// the pictures are written there for review (keep them in the ignored docs/artifacts folder).
@MainActor
final class DiscoveryUISnapshotTests: XCTestCase {
  func testRowsDetailsThumbsAndPostPlayRender() async throws {
    _ = NSApplication.shared
    let folder = FileManager.default.temporaryDirectory.appending(path: "Myra-disc-ui-\(UUID())")
    defer { try? FileManager.default.removeItem(at: folder) }
    let coordinator = AppCoordinator(
      library: LibraryController(), personalStorageURL: folder.appending(path: "Personal.json"),
      automaticEnrichment: false)
    let store = coordinator.entertainment
    let titles = try DiscoveryFixtures.titles()
    let (personal, now) = try DiscoveryFixtures.personal()
    let ranking = DiscoveryRanking(DiscoveryContext(titles: titles, personal: personal, now: now))
    // The fixture library is small: (20, 4) gives only Top Picks, so (3, 2) shows every row type.
    let rows = ranking.rows(rowLength: 3, minRowItems: 2)
    XCTAssertGreaterThanOrEqual(rows.count, 4)
    let byID = Dictionary(uniqueKeysWithValues: titles.map { ($0.id, $0) })
    try await render(
      ScrollView {
        VStack(alignment: .leading, spacing: 0) {
          DiscoveryRowsSection(
            rows: rows, titles: byID, coordinator: coordinator, store: store, open: { _ in },
            seeAll: { _ in })
        }
        .padding(.horizontal, HomeLayout.pageInset)
      }, width: 1200, height: 1500, name: "discovery-rows.png")
    let dark = try XCTUnwrap(byID["dark"])
    store.setThumb("dark", .love)
    try await render(
      DiscoveryInfoSection(title: dark, store: store).padding(24), width: 520, height: 420,
      name: "discovery-info.png")
    try await render(
      PostPlayPromptView(
        prompt: PostPlayPrompt(titleID: "arrival", name: "Arrival"), store: store, close: {}
      ).padding(20), width: 480, height: 200, name: "discovery-postplay.png")
    try await render(
      HStack { DiscoveryFilterMenu(filter: .constant(DiscoveryFilter(unwatchedOnly: true))) }
        .padding(), width: 300, height: 80, name: "discovery-filter-menu.png")
    await coordinator.shutdown()
  }

  private func render<V: View>(_ view: V, width: CGFloat, height: CGFloat, name: String)
    async throws
  {
    let window = NSWindow(
      contentRect: NSRect(x: 0, y: 0, width: width, height: height),
      styleMask: [.titled], backing: .buffered, defer: false)
    let host = NSHostingView(
      rootView: view.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(Color(nsColor: .windowBackgroundColor))
        .environment(\.colorScheme, .dark))
    window.contentView = host
    window.makeKeyAndOrderFront(nil)
    defer { window.orderOut(nil) }
    try await Task.sleep(for: .milliseconds(300))
    host.layoutSubtreeIfNeeded()
    window.displayIfNeeded()
    let bitmap = try XCTUnwrap(host.bitmapImageRepForCachingDisplay(in: host.bounds))
    host.cacheDisplay(in: host.bounds, to: bitmap)
    let png = try XCTUnwrap(bitmap.representation(using: .png, properties: [:]))
    XCTAssertGreaterThan(png.count, 2000)
    if let directory = ProcessInfo.processInfo.environment["MYRA_UI_SNAPSHOT_DIR"] {
      try png.write(to: URL(fileURLWithPath: directory).appending(path: name))
    }
  }
}
