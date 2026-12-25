import XCTest

@testable import Myra

final class ManageLibraryTests: XCTestCase {
  private let base = URL(string: "https://media.example/Movies/")!
  private func folder(_ path: String) -> URL {
    base.appending(path: path, directoryHint: .isDirectory)
  }

  // MARK: Folders left out

  func testOneEntryCoversEverythingInsideIt() {
    var list = SourceExclusions.adding(folder("A/B"), to: [])
    list = SourceExclusions.adding(folder("A/C"), to: list)
    list = SourceExclusions.adding(folder("A"), to: list)
    XCTAssertEqual(list, [folder("A")])
    XCTAssertEqual(SourceExclusions.adding(folder("A/B"), to: list), [folder("A")])
    // A name that only starts the same is another folder.
    XCTAssertEqual(SourceExclusions.adding(folder("AB"), to: list).count, 2)
  }

  func testLettingAFolderBackInAlsoLetsInWhatIsInside() {
    let list = [folder("A/B"), folder("A/C"), folder("Z")]
    XCTAssertEqual(SourceExclusions.removing(folder("A"), from: list), [folder("Z")])
  }

  func testTheStoredListReadsBackTheSame() {
    XCTAssertEqual(SourceExclusions.parse(nil), [])
    XCTAssertNil(SourceExclusions.text([]))
    let list = [folder("A B"), folder("Z")]
    XCTAssertEqual(SourceExclusions.parse(SourceExclusions.text(list)), list)
  }

  // MARK: The list

  private func listing(exclusions: [URL] = []) -> FolderListing {
    let root = GlobalSearchRoot(id: UUID(), name: "Films", url: base, exclusions: exclusions)
    func row(_ path: String, files: Int, daysAgo: Double) -> IndexFolderRow {
      IndexFolderRow(
        scope: IndexScope(root: root, folder: path.isEmpty ? base : folder(path)),
        checked: .now.addingTimeInterval(-daysAgo * 86_400), files: files)
    }
    let top = row("", files: 3, daysAgo: 0)
    let a = row("A", files: 2, daysAgo: 3)
    let deep = row("A/Deep", files: 1, daysAgo: 0)
    let b = row("B", files: 1, daysAgo: 0)
    return FolderListing(
      root: root, rows: [top, a, deep, b],
      children: [
        LibraryController.folderKey(root: root, folder: base): [b, a],
        LibraryController.folderKey(root: root, folder: folder("A")): [deep],
      ],
      failed: [IndexScope(root: root, folder: folder("B")).prefix])
  }

  func testTheTreeShowsOnlyOpenFolders() {
    let list = listing()
    let root = IndexScope(root: list.root, folder: base).id
    let a = IndexScope(root: list.root, folder: folder("A")).id
    func names(_ expanded: Set<String>) -> [String] {
      list.visible(expanded: expanded, search: "", filter: .all).map(\.name)
    }
    XCTAssertEqual(names([]), ["Films"])
    XCTAssertEqual(names([root]), ["Films", "A", "B"])
    XCTAssertEqual(names([root, a]), ["Films", "A", "Deep", "B"])
  }

  func testSearchAndFiltersFindClosedFolders() {
    let list = listing()
    func names(_ search: String, _ filter: FolderFilter) -> [String] {
      list.visible(expanded: [], search: search, filter: filter).map(\.name)
    }
    XCTAssertEqual(names("dee", .all), ["Deep"])
    XCTAssertEqual(names("", .due), ["A"])
    XCTAssertEqual(names("", .problems), ["B"])
    XCTAssertEqual(names("", .notIndexed), [])
  }

  func testLeftOutFoldersAreListedUnderTheirParentAndCoverTheirContents() throws {
    let list = listing(exclusions: [folder("Out"), folder("A")])
    let root = IndexScope(root: list.root, folder: base).id
    let a = IndexScope(root: list.root, folder: folder("A")).id
    let shown = list.visible(expanded: [root, a], search: "", filter: .all)
    XCTAssertEqual(shown.map(\.name), ["Films", "A", "Deep", "B", "Out"])
    XCTAssertEqual(
      shown.map(\.indexing), [.indexed, .excluded, .excludedByParent, .indexed, .excluded])
    XCTAssertFalse(shown[1].isDue, "A folder that is not indexed is never due")
  }

  func testTheParentScheduleIsNamedEvenWhenAFolderHasItsOwn() throws {
    var list = listing()
    let root = IndexScope(root: list.root, folder: base)
    let a = IndexScope(root: list.root, folder: folder("A"))
    list.policies.overrides = [root.id: .weekly, a.id: .manual]
    let shown = list.visible(expanded: [root.id], search: "", filter: .all)
    XCTAssertEqual(shown[1].schedule, .manual)
    XCTAssertEqual(shown[1].parentSchedule, .weekly)
    XCTAssertNil(shown[2].schedule)
    XCTAssertEqual(shown[2].parentSchedule, .weekly)
  }
}
