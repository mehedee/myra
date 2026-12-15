import AppKit
import Darwin
import Foundation
import SwiftUI
import XCTest

@testable import Myra

/// Opt-in memory harness against a generated library of about 33,000 titles and 200,000 files. It
/// never touches a personal profile. For window measurements use MYRA_MEMORY=window and
/// set MYRA_PROFILE_DIR to a fresh temporary directory. MYRA_MEMORY_EXTENDED=1 adds 40 saves.
///
///     MYRA_MEMORY=prep MYRA_MEMORY_DIR=/path swift test -c release -Xswiftc -enable-testing \
///       --filter MemoryHarnessTests      # once: writes the fixture library and its catalogue
///     MYRA_MEMORY=run  MYRA_MEMORY_DIR=/path ...                       # measures
final class MemoryHarnessTests: XCTestCase {
  private var directory: URL? {
    ProcessInfo.processInfo.environment["MYRA_MEMORY_DIR"].map { URL(fileURLWithPath: $0) }
  }

  private static func footprintMegabytes() -> Double {
    var info = task_vm_info_data_t()
    var count = mach_msg_type_number_t(
      MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<integer_t>.size)
    let result = withUnsafeMutablePointer(to: &info) {
      $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
        task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count)
      }
    }
    guard result == KERN_SUCCESS else { return -1 }
    return Double(info.phys_footprint) / 1_048_576
  }

  /// Live instance counts from `heap` on this very process.
  private static func heapCounts() -> String {
    let output = run("/usr/bin/heap", ["\(getpid())"])
    var found: [String: (Int, Int)] = [:]
    for line in output.split(separator: "\n") {
      for key in [
        "Swift._ContiguousArrayStorage<Myra.EntertainmentVersion>",
        "Swift._ContiguousArrayStorage<Myra.EntertainmentTitle>", "Swift.StringStorage",
        "URLParseInfo", "_SwiftURL",
      ] where line.contains(" " + key + " ") && found[key] == nil {
        let fields = line.split(separator: " ", omittingEmptySubsequences: true)
        if fields.count > 1, let count = Int(fields[0]), let bytes = Int(fields[1]) {
          found[key] = (count, bytes / 1_048_576)
        }
      }
    }
    return found.sorted { $0.key < $1.key }.map {
      "\($0.key.replacingOccurrences(of: "Swift.", with: "")): \($0.value.0) / \($0.value.1) MB"
    }.joined(separator: "; ")
  }

  static func run(_ path: String, _ arguments: [String]) -> String {
    let process = Process()
    process.executableURL = URL(fileURLWithPath: path)
    process.arguments = arguments
    let pipe = Pipe()
    process.standardOutput = pipe
    process.standardError = FileHandle.nullDevice
    do { try process.run() } catch {
      XCTFail("Could not run \(path): \(error)")
      return ""
    }
    let data = pipe.fileHandleForReading.readDataToEndOfFile()
    process.waitUntilExit()
    return String(decoding: data, as: UTF8.self)
  }

  /// The largest `footprint` categories of this process, for the report.
  static func categories() -> String {
    let output = run("/usr/bin/footprint", ["\(getpid())"])
    var rows: [String] = []
    for line in output.split(separator: "\n") {
      let fields = line.split(separator: " ", omittingEmptySubsequences: true)
      guard fields.count >= 8, let last = fields.last, !last.contains("---") else { continue }
      guard Int(fields[0]) != nil, ["MB", "GB"].contains(String(fields[1])) else { continue }
      let name = fields[7...].joined(separator: " ")
      rows.append("\(name) \(fields[0])\(fields[1])")
      if rows.count == 7 { break }
    }
    return rows.joined(separator: ", ")
  }

  private static func peakMegabytes() -> Double {
    var info = task_vm_info_data_t()
    var count = mach_msg_type_number_t(
      MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<integer_t>.size)
    _ = withUnsafeMutablePointer(to: &info) {
      $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
        task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count)
      }
    }
    return Double(info.ledger_phys_footprint_peak) / 1_048_576
  }

  /// Footprint right now and the peak so far, without the heavier per-category report.
  private func quick(_ label: String) {
    let line = String(
      format: "MEM   %@: footprint %.0f MB, peak %.0f MB", label, Self.footprintMegabytes(),
      Self.peakMegabytes())
    print(line)
    if let path = ProcessInfo.processInfo.environment["MYRA_MEMORY_OUT"],
      let handle = FileHandle(forWritingAtPath: path)
    {
      handle.seekToEndOfFile()
      handle.write(Data((line + "\n").utf8))
      try? handle.close()
    }
  }

  private func sample(_ label: String) {
    malloc_zone_pressure_relief(nil, 0)
    let line =
      String(
        format: "MEM %@: footprint %.0f MB, peak %.0f MB | %@", label, Self.footprintMegabytes(),
        Self.peakMegabytes(),
        Self.heapCounts()) + "\n    " + Self.categories()
    print(line)
    if let path = ProcessInfo.processInfo.environment["MYRA_MEMORY_OUT"] {
      if let handle = FileHandle(forWritingAtPath: path) {
        handle.seekToEndOfFile()
        handle.write(Data((line + "\n").utf8))
        try? handle.close()
      } else {
        try? (line + "\n").write(toFile: path, atomically: true, encoding: .utf8)
      }
    }
  }

  func testPrepareFixture() async throws {
    guard ProcessInfo.processInfo.environment["MYRA_MEMORY"] == "prep", let directory else {
      throw XCTSkip("Opt-in: MYRA_MEMORY=prep MYRA_MEMORY_DIR=...")
    }
    var spec = LibraryFixtureSpec()
    spec.movies = 26_000
    spec.series = 7_000
    spec.episodesPerSeries = 25
    let fixture = try await LibraryFixtureBuilder.build(spec: spec)
    let target = directory.appending(path: "LibraryIndex.sqlite")
    defer { fixture.remove() }
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    XCTAssertFalse(FileManager.default.fileExists(atPath: target.path))
    guard !FileManager.default.fileExists(atPath: target.path) else { return }
    try await fixture.index.backup(to: target)
    let copy = try LibraryIndex(url: target)
    let prepared = try await EntertainmentCatalogueWorker().prepare(index: copy, personal: .init())
    print("MEM fixture \(prepared.titles.count) titles \(fixture.videos.count) files")
  }

  @MainActor
  func testMemoryProfile() async throws {
    guard ProcessInfo.processInfo.environment["MYRA_MEMORY"] == "run", let directory else {
      throw XCTSkip("Opt-in: MYRA_MEMORY=run MYRA_MEMORY_DIR=...")
    }
    let work = FileManager.default.temporaryDirectory.appending(
      path: "Myra-memory-\(UUID().uuidString)", directoryHint: .isDirectory)
    try FileManager.default.createDirectory(at: work, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: work) }
    let databaseURL = work.appending(path: "LibraryIndex.sqlite")
    try FileManager.default.copyItem(
      at: directory.appending(path: "LibraryIndex.sqlite"), to: databaseURL)
    let index = try LibraryIndex(url: databaseURL)
    let controller = LibraryController(index: index)
    let store = EntertainmentStore(
      library: controller, storageURL: work.appending(path: "Personal.json"),
      automaticEnrichment: false)
    sample("0 start")
    let clock = ContinuousClock()
    var started = clock.now
    await store.reload()
    print("MEM first reload \(started.duration(to: clock.now))")
    sample("1 loaded (\(store.catalogue.count) titles)")
    started = clock.now
    for _ in 0..<20 { await store.reload() }
    print("MEM 20 reloads \(started.duration(to: clock.now))")
    sample("2 after 20 reloads")

    // Progress saves on titles spread over the catalogue.
    let media = store.catalogue.enumerated().filter { $0.offset % 1500 == 0 }.map {
      $0.element.versions[0].media
    }
    started = clock.now
    for round in 0..<20 {
      let item = media[round % media.count]
      store.beginPlayback(item)
      store.recordPlayback(media: item, seconds: Double(100 + round), duration: 7_200)
    }
    print("MEM 20 saves \(started.duration(to: clock.now))")
    sample("3 after 20 progress saves")
    for _ in 0..<5 { await store.reload() }
    sample("3b after 5 more reloads with history")

    // Browsing: filters, pages and the palette search.
    let worker = HomeProjectionWorker.shared
    var revision = 10
    for genre in ["Action", "Comedy", "Drama", "Horror", "Thriller", "Animation"] {
      var selection = LibraryFilterSelection()
      selection.toggle(genre, in: .genre)
      revision += 1
      let filter = HomeCatalogueFilter(query: "", selection: selection, revision: revision)
      _ = try await worker.prepare(store.catalogue, personal: store.personal, filter: filter)
      _ = await store.facetOptions(filter: filter)
    }
    for source: SeeAllRequest.Source in [
      .movies, .allSeries, .recent, .latest, .topRated, .unfinished,
    ] {
      _ = try await worker.listing(
        source, chip: nil, sort: .name, catalogue: store.catalogue, personal: store.personal,
        filter: EntertainmentStore.defaultFilter, newEpisodes: [])
    }
    for word in ["amber", "harbor", "silent winter", "kingdom"] {
      _ = try await worker.find(word, in: store.catalogue, limit: 8)
    }
    sample("4 after browsing")
    quick("end")
    withExtendedLifetime(store) {}
  }

  /// The real root window over the same library: pages are opened, left and reloaded under it.
  @MainActor
  func testMemoryProfileWithWindow() async throws {
    guard ProcessInfo.processInfo.environment["MYRA_MEMORY"] == "window", let directory else {
      throw XCTSkip("Opt-in: MYRA_MEMORY=window MYRA_MEMORY_DIR=...")
    }
    try XCTSkipUnless(
      AppPersistence.isUsingProfileOverride, "Set MYRA_PROFILE_DIR to a temporary directory")
    _ = NSApplication.shared
    NSApp.setActivationPolicy(.accessory)
    let work = FileManager.default.temporaryDirectory.appending(
      path: "Myra-memory-\(UUID().uuidString)", directoryHint: .isDirectory)
    try FileManager.default.createDirectory(at: work, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: work) }
    let databaseURL = work.appending(path: "LibraryIndex.sqlite")
    try FileManager.default.copyItem(
      at: directory.appending(path: "LibraryIndex.sqlite"), to: databaseURL)
    let library = LibraryController(index: try LibraryIndex(url: databaseURL))
    let coordinator = AppCoordinator(
      library: library, personalStorageURL: work.appending(path: "Personal.json"),
      automaticEnrichment: false)
    let container = try AppPersistence.makeContainer(inMemory: true)
    for row in Self.run(
      "/usr/bin/sqlite3",
      [
        databaseURL.path,
        "select distinct category||'|'||category_name||'|'||root from videos",
      ]
    ).split(separator: "\n") {
      let parts = row.split(separator: "|").map(String.init)
      if parts.count == 3, let id = UUID(uuidString: parts[0]) {
        container.mainContext.insert(Category(id: id, name: parts[1], rootURLString: parts[2]))
      }
    }
    try container.mainContext.save()
    let window = NSWindow(
      contentRect: NSRect(x: 60, y: 60, width: 1280, height: 820),
      styleMask: [.titled, .closable, .resizable, .miniaturizable, .fullSizeContentView],
      backing: .buffered, defer: false)
    window.isReleasedWhenClosed = false
    window.contentView = NSHostingView(
      rootView: RootView(coordinator: coordinator).modelContainer(container))
    window.orderFront(nil)
    defer { window.orderOut(nil) }
    let store = coordinator.entertainment
    let navigator = coordinator.navigator
    sample("w0 window up")
    await store.reload()
    try await Task.sleep(for: .seconds(3))
    sample("w1 loaded home (\(store.catalogue.count) titles)")

    func settle(_ seconds: Double = 1.5) async throws {
      try await Task.sleep(for: .seconds(seconds))
    }
    let sections: [AppSection] = [
      .movies, .series, .watchlist, .insights, .collections, .attention, .sources, .home,
    ]
    let only = ProcessInfo.processInfo.environment["MYRA_MEMORY_SECTIONS"]?.split(separator: ",")
      .map(String.init)
    for section in sections where only?.contains(section.rawValue) ?? true {
      navigator.open(.section(section))
      try await settle()
      quick("section \(section.rawValue)")
      if only != nil { sample("after \(section.rawValue)") }
    }
    if only != nil { return }
    sample("w2 after visiting every section")
    for source: SeeAllRequest.Source in [.recent, .topRated, .latest, .series] {
      navigator.open(.seeAll(SeeAllRequest(name: "\(source)", source: source)))
      try await settle()
      quick("see all \(source)")
    }
    for offset in stride(from: 0, to: store.catalogue.count, by: 4_000) {
      navigator.open(.title(store.catalogue[offset].id))
      try await settle(0.8)
    }
    sample("w3 after see-all pages and 9 title pages")
    for round in 0..<20 {
      navigator.open(.section(round % 2 == 0 ? .movies : .home))
      await store.reload()
      try await settle(0.4)
      if round % 5 == 4 { quick("reload \(round + 1)") }
    }
    sample("w4 after 20 reloads while browsing")
    let media = store.catalogue.enumerated().filter { $0.offset % 1500 == 0 }.map {
      $0.element.versions[0].media
    }
    for round in 0..<20 {
      let item = media[round % media.count]
      store.beginPlayback(item)
      store.recordPlayback(media: item, seconds: Double(100 + round), duration: 7_200)
      try await settle(0.3)
    }
    sample("w5 after 20 progress saves")
    navigator.open(.section(.home))
    try await settle()
    sample("w6 back on Home")
    if ProcessInfo.processInfo.environment["MYRA_MEMORY_EXTENDED"] == "1" {
      for round in 0..<40 {
        let item = media[round % media.count]
        store.recordPlayback(media: item, seconds: Double(200 + round), duration: 7_200)
        try await settle(0.3)
        if round == 19 { sample("w7 after 40 saves") }
      }
      try await settle(3)
      sample("w8 after 60 saves")
    }
    if let graph = ProcessInfo.processInfo.environment["MYRA_MEMORY_GRAPH"] {
      _ = Self.run("/usr/bin/leaks", ["--outputGraph=\(graph)", "\(getpid())"])
    }
    withExtendedLifetime(coordinator) {}
  }

}
