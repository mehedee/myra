import SwiftData
import SwiftUI
import XCTest

@testable import Myra

final class ProviderTests: XCTestCase {
  let base = URL(string: "https://one.test/")!
  let parent = URL(string: "https://two.test/Films/")!
  let child = URL(string: "https://two.test/Films/1999/")!

  func testPortal() throws {
    let links = try ProviderDiscovery.links(
      """
      <a href="/Local/">Local</a><a href="https://two.test/Films/">Films</a>
      <a href="https://two.test/Films/">Films</a><a href="https://two.test/Films/1999/">Year</a>
      <a href="../">Up</a><a href="/bad%252Fpath/">Bad</a><a href="file:///tmp/">File</a>
      <a href="/video.mp4">Movie</a><a href="https://user:password@two.test/">Secret</a>
      """, base: base)
    XCTAssertEqual(links.map(\.url), [base.appending(path: "Local/"), parent, child])
  }

  func testPartialSelection() {
    var rules = ProviderSelection()
    rules.set(child, true)
    XCTAssertEqual(rules.roots, [child])
    rules.set(parent, true)
    XCTAssertEqual(rules.roots, [parent])
    rules.set(child, false)
    XCTAssertEqual(rules.excluded(from: parent), [child])
    XCTAssertFalse(rules.includes(child))
    rules.set(parent, false)
    XCTAssertTrue(rules.roots.isEmpty)
  }

  func testExcludedFoldersNeverCrawled() async throws {
    let root = GlobalSearchRoot(id: UUID(), name: "Films", url: parent, exclusions: [child])
    let skip = child
    let service = GlobalSearchService { url, _ in
      XCTAssertNotEqual(url, skip)
      return DirectoryListing(
        url: url, entries: [DirectoryEntry(name: "1999", url: skip, kind: .folder)], artworkURL: nil
      )
    }
    let result = try await service.search(query: "", roots: [root], matchAllVideos: true) { _ in }
    XCTAssertEqual(result.progress.foldersVisited, 1)
  }

  func testBrowsableListingAndFailure() async throws {
    let server = FixtureDirectoryServer()
    let root = server.rootURL("Movies")
    server.publish(root: root, files: ["1999/Title.mkv", "2025/Title.mkv"])
    let service = ProviderDiscovery(session: server.session())
    let links = try await service.load(root, portal: true)
    XCTAssertEqual(links.count, 3)
    let folder = root.appending(path: "1999/")
    XCTAssertEqual(server.requests(for: folder), 0)
    let sub = try await service.load(folder)
    XCTAssertTrue(sub.isEmpty)
    server.setFault(.status(503), forPrefix: root)
    do {
      _ = try await service.load(root)
      XCTFail("Unavailable server accepted")
    } catch DirectoryError.badResponse(503) {}
  }

  @MainActor func testPersistenceAndDuplicateProtection() throws {
    let store = try AppPersistence.makeContainer(inMemory: true)
    let context = store.mainContext
    var selection = ProviderSelection()
    selection.set(parent, true)
    selection.set(child, false)
    selection.set(base, true)
    let additions = try selection.persist(in: context, existingRoots: [])
    XCTAssertEqual(additions.count, 2)
    let rows = try ModelContext(store).fetch(FetchDescriptor<Myra.Category>())
    XCTAssertEqual(rows.first { $0.rootURL == parent }?.excludedDirectories, child.absoluteString)
    let existing = GlobalSearchRoot(id: UUID(), name: "Films", url: parent)
    XCTAssertThrowsError(try selection.persist(in: context, existingRoots: [existing]))
    XCTAssertEqual(try context.fetchCount(FetchDescriptor<Myra.Category>()), 2)
  }

  @MainActor func testPickerLayout() throws {
    _ = NSApplication.shared
    let coordinator = AppCoordinator(
      personalStorageURL: FileManager.default.temporaryDirectory.appending(path: UUID().uuidString),
      automaticEnrichment: false)
    let view = NSHostingView(rootView: ProviderPicker(coordinator: coordinator))
    XCTAssertEqual(view.fittingSize.width, 680, accuracy: 1)
    XCTAssertGreaterThan(view.fittingSize.height, 120)
  }
}
