import Combine
import Foundation
import OSLog

@MainActor
final class LibraryController: ObservableObject {
  @Published private(set) var isRefreshing = false
  @Published private(set) var progress = GlobalSearchProgress()
  @Published private(set) var failures: [GlobalSearchFailure] = []
  @Published private(set) var lastRefresh: Date?
  @Published var errorMessage: String?
  @Published var completionMessage: String?
  private(set) var index: LibraryIndex?
  private var openTask: Task<LibraryIndex, Error>?
  private var refreshTask: Task<Void, Never>?
  private var refreshID = UUID()
  enum IndexingMode: String, CaseIterable {
    case balanced = "Balanced"
    case lowImpact = "Low Impact"
  }
  @Published var indexingMode: IndexingMode =
    IndexingMode(rawValue: UserDefaults.standard.string(forKey: "indexingMode") ?? "") ?? .balanced
  {
    didSet { UserDefaults.standard.set(indexingMode.rawValue, forKey: "indexingMode") }
  }
  nonisolated static func folderConcurrency(mode: IndexingMode, playing: Bool, lowPower: Bool)
    -> Int
  {
    mode == .lowImpact || playing || lowPower ? 1 : 2
  }
  var isPlaying: (() -> Bool)?
  private var lastProgressUpdate = Date.distantPast
  private let logger = Logger(subsystem: "SamBD", category: "Indexing")
  var didUpdate: (() -> Void)?

  init(index: LibraryIndex? = nil) { self.index = index }

  func database() async throws -> LibraryIndex {
    if let index { return index }
    if openTask == nil {
      openTask = Task.detached {
        let url = try AppPersistence.persistentStoreURL().deletingLastPathComponent()
          .appending(path: "LibraryIndex.sqlite")
        return try LibraryIndex(url: url)
      }
    }
    do {
      let opened = try await openTask!.value
      index = opened
      return opened
    } catch {
      openTask = nil
      throw error
    }
  }

  func refresh(roots: [GlobalSearchRoot], manual: Bool = false, onlyIfDue: Bool = false) {
    let previous = refreshTask
    previous?.cancel()
    refreshID = UUID()
    let id = refreshID
    isRefreshing = true
    progress = GlobalSearchProgress(sourcesTotal: roots.count)
    errorMessage = nil
    refreshTask = Task(priority: .utility) { [weak self] in
      await previous?.value
      guard let self, !Task.isCancelled, refreshID == id else { return }
      do {
        let index = try await database()
        try Task.checkCancellation()
        try await index.synchronizeSources(roots)
        lastRefresh = try await index.lastRefresh()
        let due = try await index.needsRefresh(roots)
        if onlyIfDue && !due {
          isRefreshing = false
          refreshTask = nil
          return
        }
        failures = []
        let indexer = LibraryIndexer(directoryService: DirectoryService())
        let started = Date.now
        let snapshot = try await indexer.refresh(
          roots: roots, index: index, generation: id,
          concurrencyLimit: { [weak self] in
            await MainActor.run {
              guard let self else { return 1 }
              return Self.folderConcurrency(
                mode: self.indexingMode, playing: self.isPlaying?() == true,
                lowPower: ProcessInfo.processInfo.isLowPowerModeEnabled)
            }
          }
        ) {
          [weak self] snapshot in
          await MainActor.run {
            guard let self, self.refreshID == id else { return }
            guard Date.now.timeIntervalSince(self.lastProgressUpdate) >= 0.5 else { return }
            self.lastProgressUpdate = .now
            if self.progress != snapshot.progress { self.progress = snapshot.progress }
            if self.failures != snapshot.failures { self.failures = snapshot.failures }
          }
        }
        try Task.checkCancellation()
        guard refreshID == id else { return }
        logger.info(
          "Index completed: \(snapshot.progress.matchesFound) videos, \(snapshot.progress.foldersVisited) folders, \(Date.now.timeIntervalSince(started)) seconds"
        )
        progress = snapshot.progress
        failures = snapshot.failures
        lastRefresh = try await index.lastRefresh()
        if manual {
          let suffix =
            failures.isEmpty
            ? ""
            : " \(failures.count) source(s) could not be fully refreshed; previous records were retained."
          completionMessage =
            "Indexed \(progress.matchesFound) videos across \(progress.foldersVisited) folders."
            + suffix
        }
      } catch is CancellationError {
        // Partially indexed rows remain searchable; no missing-file cleanup is performed.
      } catch {
        guard refreshID == id else { return }
        errorMessage = error.localizedDescription
        if manual { completionMessage = "Refresh failed: \(error.localizedDescription)" }
      }
      guard refreshID == id else { return }
      isRefreshing = false
      refreshTask = nil
      didUpdate?()
    }
  }

  func cancel() {
    let previous = refreshTask
    previous?.cancel()
    refreshTask = nil
    refreshID = UUID()
    isRefreshing = false
    let id = refreshID
    Task { [weak self] in
      await previous?.value
      guard let self, self.refreshID == id else { return }
      self.didUpdate?()
    }
  }
}
