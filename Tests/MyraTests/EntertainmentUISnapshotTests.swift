import AppKit
import SwiftData
import SwiftUI
import XCTest

@testable import Myra

final class EntertainmentUISnapshotTests: XCTestCase {
  @MainActor
  func testHomeAndOfflineRenderWithGroupedTitlesAndMissingDownload() async throws {
    _ = NSApplication.shared
    let directory = FileManager.default.temporaryDirectory.appending(
      path: "Myra-home-render-\(UUID().uuidString)")
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: directory) }
    let index = try LibraryIndex(url: directory.appending(path: "LibraryIndex.sqlite"))
    let library = LibraryController(index: index)
    let coordinator = AppCoordinator(
      library: library, personalStorageURL: directory.appending(path: "Personal.json"),
      automaticEnrichment: false)
    let container = try AppPersistence.makeContainer(inMemory: true)
    let batch = DownloadBatch(title: "Snapshot downloads", status: .completed)
    container.mainContext.insert(batch)
    let localFiles = [
      "Dune.2021.1080p.WEB-DL.mkv", "Dune.2021.2160p.BluRay.mkv", "Missing.Movie.2024.1080p.mkv",
    ]
    for (offset, filename) in localFiles.enumerated() {
      let local = directory.appending(path: filename)
      if offset < 2 { try Data("snapshot file".utf8).write(to: local) }
      let manifest = DownloadManifestItem(
        sourceURL: URL(string: "https://media.example/Movies/\(filename)")!, relativePath: filename,
        size: 13)
      let item = DownloadItem(batchID: batch.id, manifest: manifest, destinationPath: local.path)
      item.status = .completed
      item.completedBytes = 13
      container.mainContext.insert(item)
    }
    try container.mainContext.save()
    coordinator.configure(modelContext: container.mainContext)
    // Cancel startup refresh before seeding the fixture: no provider or directory requests are made.
    library.cancel()
    let source = GlobalSearchRoot(
      id: UUID(), name: "Personal Movies & Series",
      url: URL(string: "https://media.example/Movies/")!)
    let filenames = [
      "Dune.2021.1080p.WEB-DL.mkv", "Dune.2021.2160p.BluRay.mkv", "Arrival.2016.1080p.mkv",
      "Severance.S01E01.1080p.mkv", "Severance.S01E02.1080p.mkv",
      "Severance.S02E01.1080p.mkv", "Severance.S01E01.720p.mkv",
    ]
    let results = filenames.map { filename in
      GlobalSearchResult(
        categoryID: source.id, categoryName: source.name, categoryRoot: source.url,
        entry: DirectoryEntry(
          name: filename, url: source.url.appending(path: filename), kind: .file,
          size: 4_000_000_000),
        relativePath: filename, artworkURL: nil)
    }
    try await index.upsert(results, generation: UUID())
    await coordinator.entertainment.reload()
    XCTAssertEqual(coordinator.entertainment.catalogue.count, 3)
    let dune = try XCTUnwrap(coordinator.entertainment.catalogue.first { $0.name == "Dune" })
    XCTAssertEqual(dune.versions.count, 2)
    for title in coordinator.entertainment.catalogue {
      let metadata = EntertainmentMetadata(
        providerID: title.kind == .movie ? 438631 : 95396,
        title: title.name,
        overview: "A fixture synopsis used to verify readable discovery cards and details.",
        posterURL: nil, rating: 8.2, voteCount: 1000,
        releaseDate: title.kind == .movie ? "2021-09-15" : "2022-02-18",
        genres: ["Science Fiction", "Drama"], language: "en",
        episodeReleaseDates: ["1:1": "2022-02-18", "1:2": "2022-02-25"])
      let payload = try XCTUnwrap(String(data: JSONEncoder().encode(metadata), encoding: .utf8))
      try await index.saveMetadata(key: title.metadataCacheKey(), payload: payload)
    }
    coordinator.entertainment.recordPlayback(media: results[0], seconds: 1200, duration: 9000)
    coordinator.entertainment.toggleWatchlist(dune.id)
    coordinator.entertainment.createCollection(name: "Weekend Movies")
    await coordinator.entertainment.reload()
    XCTAssertNotNil(coordinator.entertainment.catalogue.first { $0.id == dune.id }?.resumeVersion)
    let enrichedPick = try XCTUnwrap(coordinator.entertainment.catalogue.first { $0.id == dune.id })
    // Home reads the shell's shared search text from the coordinator.
    coordinator.searchText = "Dune"
    try await renderHosted(
      HomeView(coordinator: coordinator, store: coordinator.entertainment),
      width: 1200, height: 1100, name: "home-search-matches.png")
    coordinator.searchText = "NoMatchingMovie"
    try await renderHosted(
      HomeView(coordinator: coordinator, store: coordinator.entertainment),
      width: 1200, height: 850, name: "home-search-empty.png")
    coordinator.searchText = ""
    try await renderHosted(
      ScrollView { SettingsUpdatesGroup(updater: coordinator.updater) }, width: 620, height: 400,
      name: "update-settings.png")
    coordinator.pick = PickSession(
      scope: "your library",
      picks: MyraRecommender.recommend(
        titles: coordinator.entertainment.catalogue, personal: coordinator.entertainment.personal,
        context: MyraViewingContext()))
    XCTAssertEqual(coordinator.pick?.canSuggestAnother, true)
    try await renderHosted(
      PickView(coordinator: coordinator, store: coordinator.entertainment, openTitle: { _ in }),
      width: 720, height: 420, name: "pick-suggestion.png")
    coordinator.pick = PickSession(scope: "your library", picks: [])
    try await renderHosted(
      PickView(coordinator: coordinator, store: coordinator.entertainment, openTitle: { _ in }),
      width: 720, height: 420, name: "pick-empty.png")
    coordinator.pick = nil
    for title in coordinator.entertainment.catalogue {
      try await renderHosted(
        TitlePage(
          coordinator: coordinator, store: coordinator.entertainment, titleID: title.id
        ) { _, _ in },
        width: 1000, height: 800, name: "title-\(title.name).png")
    }
    // Cover both the single-file summary and the resumable, multi-release movie at minimum width.
    for movie in coordinator.entertainment.catalogue where movie.kind == .movie {
      try await renderHosted(
        MoviePage(
          coordinator: coordinator, store: coordinator.entertainment, title: movie, showDetails: {}),
        width: 768, height: 590, name: "movie-compact-\(movie.name).png", light: true)
    }
    try await renderHosted(
      SeeAllPage(
        coordinator: coordinator, store: coordinator.entertainment,
        filters: LibraryFilterModel(), request: .init(name: "Movies", source: .movies)),
      width: 1100, height: 760, name: "movies-page.png")
    try await renderHosted(
      CustomiseHomeSheet(store: coordinator.entertainment), width: 620, height: 620,
      name: "customise-home.png")
    try await renderHosted(
      CommandPalette(
        coordinator: coordinator, store: coordinator.entertainment, askMyra: { _ in }, close: {}),
      width: 900, height: 620, name: "open-quickly.png")
    try await renderHosted(
      HomeView(coordinator: coordinator, store: coordinator.entertainment), width: 780,
      height: 1400, name: "home-compact.png")
    try await renderHosted(
      HomeView(coordinator: coordinator, store: coordinator.entertainment), width: 1200,
      height: 1100, name: "home-wide.png")
    try await renderHosted(
      HomeView(
        coordinator: coordinator, store: coordinator.entertainment, initialMood: .mindBending),
      width: 1200, height: 1100, name: "home-tonight-mood.png")
    let tonight = try XCTUnwrap(
      MyraRecommender.recommend(
        titles: coordinator.entertainment.catalogue, personal: coordinator.entertainment.personal,
        context: MyraViewingContext(mood: .mindBending)
      ).first)
    coordinator.entertainment.react(.like, to: tonight.id)
    try await renderHosted(
      VStack(alignment: .leading, spacing: 10) {
        RecommendationFeedbackItems(titleID: tonight.id, store: coordinator.entertainment)
      }.buttonStyle(.borderless).padding(),
      width: 260, height: 140, name: "tonight-feedback-items.png")
    coordinator.entertainment.react(.like, to: tonight.id)
    try await renderHosted(
      RootView(coordinator: coordinator).modelContainer(container),
      width: 1100, height: 850, name: "home-native-toolbar.png")
    try await renderHosted(
      RootView(coordinator: coordinator).modelContainer(container), width: 1100,
      height: 850, name: "home-header-scrolled.png", scroll: true)
    try await renderHosted(
      OfflineLibraryView(coordinator: coordinator), width: 900, height: 640,
      name: "offline-library.png")
    try await renderHosted(
      EmbeddedPlayerView(player: coordinator.player), width: 1000, height: 650,
      name: "player-controls.png")
    try await renderHosted(
      HomeView(coordinator: coordinator, store: coordinator.entertainment), width: 780,
      height: 900, name: "home-light.png", light: true)
    coordinator.player.start(results[0], library: library, startPaused: true)
    try await renderHosted(
      RootView(coordinator: coordinator).modelContainer(container), width: 1100,
      height: 850, name: "player-native-toolbar.png")
    coordinator.player.stop()
    await coordinator.shutdown()
  }

  @MainActor
  func testIndexManagementRendersSchedulesAndSelectionControls() async throws {
    _ = NSApplication.shared
    let directory = FileManager.default.temporaryDirectory.appending(
      path: "Myra-index-ui-\(UUID())")
    defer { try? FileManager.default.removeItem(at: directory) }
    let index = try LibraryIndex(url: directory.appending(path: "Index.sqlite"))
    let library = LibraryController(index: index)
    let container = try AppPersistence.makeContainer(inMemory: true)
    let category = Category(name: "Movies", rootURLString: "https://media.example/Movies/")
    category.excludedDirectories = "https://media.example/Movies/Samples/"
    container.mainContext.insert(category)
    try container.mainContext.save()
    let root = GlobalSearchRoot(
      id: category.id, name: "Movies", url: URL(string: "https://media.example/Movies/")!)
    library.setRoots([root])
    let scope = IndexScope(root: root, folder: root.url)
    for name in ["Action", "Drama", "World Cinema"] {
      let url = root.url.appending(path: name, directoryHint: .isDirectory)
      try await index.saveFolder(
        IndexedFolder(
          listing: DirectoryListing(url: url, entries: [], artworkURL: nil),
          checked: .now.addingTimeInterval(name == "Drama" ? -86_400 * 9 : 0)),
        scope: IndexScope(root: root, folder: url))
    }
    try await index.saveFolder(
      IndexedFolder(
        listing: DirectoryListing(url: root.url, entries: [], artworkURL: nil), checked: .now),
      scope: scope)
    library.setSchedule(.weekly, scope: scope)
    let coordinator = AppCoordinator(
      library: library, personalStorageURL: directory.appending(path: "Personal.json"),
      automaticEnrichment: false)
    coordinator.configure(modelContext: container.mainContext)
    library.cancel()
    await library.manage(root.id)
    XCTAssertEqual(library.folderRows.count, 4)
    try await renderHosted(
      ManageLibraryView(coordinator: coordinator, library: library), width: 900, height: 620,
      name: "manage-library.png")
    await coordinator.shutdown()
  }

  @MainActor
  func testSettingsHasEightTabsAndPreservesSaveBehavior() async throws {
    _ = NSApplication.shared
    let directory = FileManager.default.temporaryDirectory.appending(
      path: "Myra-settings-tabs-\(UUID())")
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: directory) }

    let library = LibraryController(
      index: try LibraryIndex(url: directory.appending(path: "LibraryIndex.sqlite")))
    let coordinator = AppCoordinator(
      library: library, personalStorageURL: directory.appending(path: "Personal.json"),
      automaticEnrichment: false)
    let container = try AppPersistence.makeContainer(inMemory: true)
    coordinator.configure(modelContext: container.mainContext)
    library.cancel()
    let settings = try XCTUnwrap(coordinator.settings)
    settings.downloadDirectory = "/Volumes/Media/Movies"

    let host = NSHostingView(
      rootView: SettingsView(coordinator: coordinator, settings: settings)
        .modelContainer(container)
        .frame(minWidth: 760, minHeight: 600))
    let window = NSWindow(
      contentRect: NSRect(x: 100, y: 100, width: 920, height: 700),
      styleMask: [.titled, .resizable, .closable], backing: .buffered, defer: false)
    window.contentView = host
    window.isReleasedWhenClosed = false
    window.makeKeyAndOrderFront(nil)
    defer { window.close() }
    try await Task.sleep(for: .milliseconds(300))
    host.layoutSubtreeIfNeeded()
    // The Settings tab bar is the preview's icon-over-label bar (SettingsTabBar), not a native
    // segmented control, so its tabs are checked in SettingsLayoutTests instead.
    XCTAssertEqual(MyraSettingsTab.allCases.count, 8)
    settings.connectionsPerFile = 13
    host.layoutSubtreeIfNeeded()
    XCTAssertEqual(settings.connectionsPerFile, 13)

    settings.concurrentDownloads = 99
    coordinator.saveSettings()
    let savedSettings = try container.mainContext.fetch(FetchDescriptor<AppSettings>()).first
    XCTAssertEqual(savedSettings?.concurrentDownloads, 20)
    await coordinator.shutdown()
  }

  @MainActor
  func testEverySettingsTabRendersInLightAndDark() async throws {
    _ = NSApplication.shared
    let directory = FileManager.default.temporaryDirectory.appending(
      path: "Myra-settings-render-\(UUID())")
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    let previous = UserDefaults.standard.string(forKey: MyraSettingsTab.key)
    defer {
      UserDefaults.standard.set(previous, forKey: MyraSettingsTab.key)
      try? FileManager.default.removeItem(at: directory)
    }
    let library = LibraryController(
      index: try LibraryIndex(url: directory.appending(path: "LibraryIndex.sqlite")))
    let coordinator = AppCoordinator(
      library: library, personalStorageURL: directory.appending(path: "Personal.json"),
      automaticEnrichment: false)
    let container = try AppPersistence.makeContainer(inMemory: true)
    coordinator.configure(modelContext: container.mainContext)
    library.cancel()
    let settings = try XCTUnwrap(coordinator.settings)
    settings.downloadDirectory = "/Volumes/Media/Movies"
    for tab in MyraSettingsTab.allCases {
      UserDefaults.standard.set(tab.rawValue, forKey: MyraSettingsTab.key)
      for light in [true, false] {
        try await renderHosted(
          SettingsView(coordinator: coordinator, settings: settings).modelContainer(container),
          width: 780, height: 1250,
          name: "settings-\(tab.rawValue)-\(light ? "light" : "dark").png",
          light: light)
      }
    }
    await coordinator.shutdown()
  }

  /// A covered Home lets go of its rows, and comes back at the same height and scroll position.
  @MainActor
  func testCoveredHomeReleasesItsRowsAndKeepsItsPlace() async throws {
    let fixture = try await LibraryFixtureBuilder.build(spec: .small(titles: 120))
    defer { fixture.remove() }
    let coordinator = AppCoordinator(
      library: LibraryController(index: fixture.index),
      personalStorageURL: fixture.directory.appending(path: "Personal.json"),
      automaticEnrichment: false)
    await coordinator.entertainment.reload()
    func root(active: Bool, away: Bool) -> some View {
      HomeView(coordinator: coordinator, store: coordinator.entertainment, isAway: away)
        .environment(\.pageIsActive, active)
    }
    let window = NSWindow(
      contentRect: NSRect(x: 100, y: 100, width: 1000, height: 700),
      styleMask: [.titled], backing: .buffered, defer: false)
    let host = NSHostingView(rootView: root(active: true, away: false))
    window.contentView = host
    window.orderFront(nil)
    defer { window.orderOut(nil) }
    // The page itself comes first, then one scroll view for each row on it.
    func scrolls(_ view: NSView) -> [NSScrollView] {
      [view as? NSScrollView].compactMap { $0 } + view.subviews.flatMap(scrolls)
    }
    func rows() -> Int { scrolls(host).count - 1 }
    try await Task.sleep(for: .seconds(2))
    let page = try XCTUnwrap(scrolls(host).first)
    let height = try XCTUnwrap(page.documentView).frame.height
    XCTAssertGreaterThan(height, 1200)
    XCTAssertGreaterThan(rows(), 0)
    page.contentView.scroll(to: NSPoint(x: 0, y: 400))
    page.reflectScrolledClipView(page.contentView)

    // A title page covers Home but Home keeps its rows, so Back finds them as they were.
    let shown = rows()
    host.rootView = root(active: false, away: false)
    try await Task.sleep(for: .seconds(1))
    XCTAssertEqual(rows(), shown)

    host.rootView = root(active: false, away: true)
    try await Task.sleep(for: .seconds(1))
    XCTAssertEqual(rows(), 0)
    XCTAssertEqual(try XCTUnwrap(page.documentView).frame.height, height, accuracy: 1)

    host.rootView = root(active: true, away: false)
    try await Task.sleep(for: .seconds(1))
    XCTAssertGreaterThan(rows(), 0)
    XCTAssertEqual(try XCTUnwrap(page.documentView).frame.height, height, accuracy: 1)
    XCTAssertEqual(page.contentView.bounds.minY, 400, accuracy: 1)
  }

  @MainActor
  private func renderHosted<V: View>(
    _ view: V, width: CGFloat, height: CGFloat, name: String, light: Bool = false,
    scroll: Bool = false
  )
    async throws
  {
    let window = NSWindow(
      contentRect: NSRect(x: 100, y: 100, width: width, height: height),
      styleMask: [.titled], backing: .buffered, defer: false)
    window.appearance = NSAppearance(named: light ? .aqua : .darkAqua)
    let host = NSHostingView(
      rootView:
        view
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(nsColor: .windowBackgroundColor))
        .environment(\.colorScheme, light ? .light : .dark))
    window.contentView = host
    window.makeKeyAndOrderFront(nil)
    defer { window.orderOut(nil) }
    try await Task.sleep(for: .milliseconds(200))
    host.layoutSubtreeIfNeeded()
    window.displayIfNeeded()
    if scroll {
      func homeScrollView(_ view: NSView) -> NSScrollView? {
        if let scroll = view as? NSScrollView, scroll.bounds.width > 500,
          (scroll.documentView?.bounds.height ?? 0) > scroll.bounds.height + 200
        {
          return scroll
        }
        for child in view.subviews {
          if let found = homeScrollView(child) { return found }
        }
        return nil
      }
      let scrolling = try XCTUnwrap(homeScrollView(host))
      let originalHeight = host.bounds.height
      scrolling.contentView.scroll(to: NSPoint(x: 0, y: 300))
      scrolling.reflectScrolledClipView(scrolling.contentView)
      try await Task.sleep(for: .milliseconds(200))
      host.layoutSubtreeIfNeeded()
      window.displayIfNeeded()
      XCTAssertGreaterThan(scrolling.contentView.bounds.origin.y, 200)
      XCTAssertEqual(host.bounds.height, originalHeight, accuracy: 1)
      // The shell draws its header inside the content, so the native toolbar is hidden here; the
      // unchanged host height above is the fixed-header check.
    }
    XCTAssertEqual(host.bounds.width, width, accuracy: 1)
    // SwiftUI installs a native toolbar on RootView; its titlebar inset is part of the hosting bounds.
    if window.toolbar == nil {
      XCTAssertEqual(host.bounds.height, height, accuracy: 1)
    } else {
      XCTAssertGreaterThanOrEqual(host.bounds.height, height)
      XCTAssertLessThanOrEqual(host.bounds.height, height + 52)
      XCTAssertTrue(window.toolbar?.isVisible == true)
    }
    let capture: NSView = window.toolbar != nil ? (host.superview ?? host) : host
    let bitmap = try XCTUnwrap(capture.bitmapImageRepForCachingDisplay(in: capture.bounds))
    capture.cacheDisplay(in: capture.bounds, to: bitmap)
    XCTAssertGreaterThanOrEqual(bitmap.colorAt(x: 0, y: 0)?.alphaComponent ?? 0, 0.99)
    let png = try XCTUnwrap(bitmap.representation(using: .png, properties: [:]))
    XCTAssertGreaterThan(png.count, 5000)
    if let directory = ProcessInfo.processInfo.environment["MYRA_UI_SNAPSHOT_DIR"] {
      try png.write(to: URL(fileURLWithPath: directory).appending(path: name))
    }
  }

}
