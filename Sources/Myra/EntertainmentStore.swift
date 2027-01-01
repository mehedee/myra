import Combine
import Foundation
import OSLog
import UserNotifications

struct EntertainmentSource: Codable, Identifiable, Sendable {
  var id: UUID
  var name: String
  var url: String
  var excludedDirectories: String? = nil
}

struct EntertainmentArchive: Codable, Sendable {
  var schemaVersion: Int = 1
  var personal: EntertainmentPersonalData
  var sources: [EntertainmentSource]
  var appPreferences: EntertainmentAppPreferences?
  var playerState: PlayerPersonalState?
}

@MainActor
final class EntertainmentStore: ObservableObject {
  private(set) var personalChangeRevision = 0
  @Published private(set) var projectionRevision = 0
  @Published private(set) var catalogue: [EntertainmentTitle] = [] {
    didSet { projectionRevision &+= 1 }
  }
  @Published private(set) var personal = EntertainmentPersonalData() {
    didSet {
      projectionRevision &+= 1
      personalChangeRevision &+= 1
    }
  }
  @Published private(set) var newEpisodeIDs: Set<String> = [] {
    didSet { projectionRevision &+= 1 }
  }
  /// Receives episodes first seen for followed series, for the automatic download queue.
  var onNewFollowedEpisodes: (([AutomaticDownloadCandidate]) -> Void)?
  @Published private(set) var isEnriching = false
  /// True until the first catalogue has been read or built after launch. Pages show a skeleton, not
  /// an empty state, while it is true.
  @Published private(set) var isPreparingCatalogue = true
  /// The Home projection for the unfiltered view, prepared off the main thread and kept for the
  /// life of the store. Home reads it synchronously, so returning to Home never shows an empty page.
  private(set) var preparedProjection = HomeCatalogueProjection()
  /// How the current catalogue was obtained (saved, incremental, built), for diagnostics.
  private(set) var catalogueRoute: CatalogueRoute?
  @Published var errorMessage: String?
  private let library: LibraryController
  private let url: URL?
  private let service = DiscoveryService()
  private let automaticEnrichment: Bool
  private let readMetadataToken: @Sendable () throws -> String
  /// False when the personal file could not be read.
  private(set) var canWrite = true
  @Published private(set) var isClearingContinueWatching = false
  private var clearedPlaybackIDs: Set<String> = []

  func beginPlayback(_ media: GlobalSearchResult) {
    clearedPlaybackIDs.remove(media.entry.url.absoluteString)
  }
  func shouldRecordPlayback(_ media: GlobalSearchResult) -> Bool {
    !isClearingContinueWatching && !clearedPlaybackIDs.contains(media.entry.url.absoluteString)
  }

  /// Clears unfinished resume records in both durable stores, without touching media or watched state.
  func clearContinueWatching() async {
    guard !isClearingContinueWatching else { return }
    guard canWrite, let url else {
      errorMessage = "Personal data is read-only; Continue Watching was not cleared."
      return
    }
    isClearingContinueWatching = true
    defer { isClearingContinueWatching = false }
    var previous = personal
    let previousSuppressed = clearedPlaybackIDs
    var clearedIDs: Set<String> = []
    var wrotePersonal = false
    do {
      let index = try await library.database()
      let inventory = try await index.inventory()
      let titles = EntertainmentGrouping.group(inventory, corrections: personal.matchCorrections)
      let watchedURLs = Set(
        titles.filter { personal.watched.contains($0.id) }.flatMap { $0.versions.map(\.id) })
      var ids = Set(
        personal.history.filter {
          !watchedURLs.contains($0.key)
            && Self.isUnfinished(seconds: $0.value.seconds, duration: $0.value.duration)
        }.keys)
      ids.formUnion(
        inventory.filter {
          !watchedURLs.contains($0.id)
            && Self.isUnfinished(seconds: $0.progressSeconds, duration: $0.duration)
        }.map(\.id))
      previous = personal
      clearedIDs = ids
      var updated = personal
      for id in ids { updated.history.removeValue(forKey: id) }
      try FileManager.default.createDirectory(
        at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
      try DiscoveryPersonalFile.write(updated, profile: url)
      wrotePersonal = true
      personal = updated
      clearedPlaybackIDs.formUnion(ids)
      try await index.clearPlaybackPositions(ids: ids)
      for title in catalogue.indices {
        for version in catalogue[title].versions.indices
        where ids.contains(catalogue[title].versions[version].id) {
          catalogue[title].versions[version].progressSeconds = 0
          catalogue[title].versions[version].duration = 0
          catalogue[title].versions[version].lastPlayed = nil
        }
      }
      if loading { reloadAgain = true }
    } catch {
      clearedPlaybackIDs = previousSuppressed
      if wrotePersonal {
        do {
          var recovered = personal
          for id in clearedIDs { recovered.history[id] = previous.history[id] }
          try DiscoveryPersonalFile.write(recovered, profile: url)
          personal = recovered
        } catch {
          errorMessage =
            "Clearing failed and personal history recovery failed: \(error.localizedDescription)"
          return
        }
      }
      errorMessage = "Continue Watching could not be cleared: \(error.localizedDescription)"
    }
  }

  /// Forgets what was watched and where each video stopped. Ratings, notes, the watchlist and
  /// collections stay.
  func clearWatchHistory() async throws {
    guard canWrite, let url else {
      throw DiscoveryError.invalidImport("Personal data is read-only.")
    }
    let index = try await library.database()
    var updated = personal
    updated.watched = []
    updated.history = [:]
    // A video that is open would otherwise save its place again a few seconds later.
    let ids = Set(personal.history.keys)
    try DiscoveryPersonalFile.write(updated, profile: url)
    let before = personal
    personal = updated
    clearedPlaybackIDs.formUnion(ids)
    do { try await index.clearAllPlayback() } catch {
      try DiscoveryPersonalFile.write(before, profile: url)
      personal = before
      clearedPlaybackIDs.subtract(ids)
      throw error
    }
    newEpisodeIDs = []
    await reload()
  }
  private static func isUnfinished(seconds: Double, duration: Double) -> Bool {
    seconds >= 5 && (duration == 0 || duration > seconds + 10)
  }
  private var enrichmentIDs: Set<String> = []
  /// Titles without metadata whose last lookup found no confident match.
  @Published private(set) var unmatchedIDs: Set<String> = []
  private let catalogueWorker = EntertainmentCatalogueWorker()
  private var loading = false
  private var reloadAgain = false
  private var reloadWaiters: [CheckedContinuation<Void, Never>] = []

  init(
    library: LibraryController, storageURL: URL? = nil, automaticEnrichment: Bool = true,
    readMetadataToken: @escaping @Sendable () throws -> String = TMDBKeyStore.read
  ) {
    self.readMetadataToken = readMetadataToken
    self.automaticEnrichment = automaticEnrichment
    self.library = library
    self.url =
      storageURL
      ?? (try? AppPersistence.persistentStoreURL().deletingLastPathComponent().appending(
        path: "EntertainmentPersonal.json"))
    if let url, FileManager.default.fileExists(atPath: url.path) {
      do {
        var loaded = try JSONDecoder().decode(
          EntertainmentPersonalData.self, from: Data(contentsOf: url))
        // Thumbs live beside the profile, so an older version cannot drop them (Discovery v2).
        if let saved = DiscoveryPersonalFile.read(besides: url) {
          DiscoveryPersonalFile.merge(saved, into: &loaded)
        }
        try Self.validate(loaded)
        personal = loaded
      } catch {
        canWrite = false
        errorMessage =
          "Personal library could not be loaded. The existing file has been preserved: \(error.localizedDescription)"
      }
    }
  }

  func reload() async {
    guard await reloadCatalogue() else { return }
    // The startup index awaits this restore. Optional metadata credentials must not gate it, and
    // the Keychain is never read on the main actor.
    if automaticEnrichment, !enrichmentIDs.isEmpty, !library.isRefreshing {
      let readToken = readMetadataToken
      let hasToken =
        (try? await Task.detached(priority: .utility) { try readToken().isEmpty }.value) == false
      if hasToken, !Task.isCancelled { await enrich() }
    }
  }

  /// Regroups the catalogue without looking up metadata. False when a reload that was already
  /// running did the work; the catalogue is current either way.
  @discardableResult
  func reloadCatalogue() async -> Bool {
    if loading {
      reloadAgain = true
      await withCheckedContinuation { reloadWaiters.append($0) }
      return false
    }
    loading = true
    repeat {
      reloadAgain = false
      do {
        let index = try await library.database()
        let prepared = try await catalogueWorker.prepare(index: index, personal: personal)
        if reloadAgain { continue }
        await carryPersonalReferences(to: prepared.titles)
        // Playback may advance while the worker is preparing a catalogue. Merge the latest records,
        // and keep the previous generation's storage for every title that did not change.
        while true {
          let revision = personalChangeRevision
          let latest = personal.history
          let previous = catalogue
          let fresh = prepared.titles
          let values = await Task.detached(priority: .userInitiated) {
            EntertainmentCatalogueWorker.settle(fresh, history: latest, reusing: previous)
          }.value
          enrichmentIDs = prepared.enrichmentIDs
          unmatchedIDs = prepared.unmatchedIDs
          catalogueRoute = prepared.route
          // Shelves, traits, sort orders and facets are derived off the main actor, once per catalogue.
          let renderMark = MyraPerformance.begin(PerfMark.homeRender)
          let projection = try await HomeProjectionWorker.shared.prepare(
            values, personal: personal, filter: Self.defaultFilter)
          let home = await HomeProjectionWorker.shared.index(for: values)
          renderMark.end("\(values.count) titles, \(home.categories.count) shelves")
          if reloadAgain { break }
          // A save during either await invalidates the projection as well as the file position.
          // Retry just the in-memory merge, without rereading the index.
          guard revision == personalChangeRevision else { continue }
          installHome(shelves: home.browseCategories)
          preparedProjection = projection
          playbackSlot = nil
          catalogue = values
          break
        }
        if reloadAgain { continue }
        isPreparingCatalogue = false
        // Title aliases for search are brought up to date in one set-based pass, and only when the
        // catalogue actually changed.
        Task(priority: .utility) { try? await index.syncSearchAliasesIfNeeded() }
        discoverEpisodes()
      } catch { errorMessage = error.localizedDescription }
    } while reloadAgain
    isPreparingCatalogue = false
    loading = false
    let waiters = reloadWaiters
    reloadWaiters.removeAll()
    for waiter in waiters { waiter.resume() }
    return true
  }

  /// 5.0 groups episodes by their series folder, so some titles have a new identity. Watchlist,
  /// ratings, notes, history flags and the rest move with them, once, after a copy of the file.
  private func carryPersonalReferences(to titles: [EntertainmentTitle]) async {
    guard canWrite, let url, !titles.isEmpty,
      personal.identityVersion != PersonalIdentityMigration.version
    else { return }
    let before = personal
    let moved = await Task.detached(priority: .userInitiated) {
      PersonalIdentityMigration.migrate(before, titles: titles)
    }.value
    // A change made meanwhile wins; the move runs again on the next reload.
    guard personal.matches(before) else { return }
    if moved.changed, FileManager.default.fileExists(atPath: url.path) {
      let copy = url.deletingLastPathComponent().appending(
        path: "EntertainmentPersonal.pre-5.0.json")
      if !FileManager.default.fileExists(atPath: copy.path) {
        do { try FileManager.default.copyItem(at: url, to: copy) } catch {
          errorMessage = "Personal data was not updated: a copy could not be saved first."
          return
        }
      }
    }
    mutate { $0 = moved.data }
  }

  func enrich() async {
    guard !isEnriching, !library.isRefreshing else { return }
    isEnriching = true
    defer { isEnriching = false }
    do {
      let readToken = readMetadataToken
      let token = try await Task.detached(priority: .utility) { try readToken() }.value
      try Task.checkCancellation()
      guard !token.isEmpty else { throw DiscoveryError.missingToken }
      let index = try await library.database()
      // A bounded batch avoids hammering providers when a large source is first indexed.
      let targets = Array(catalogue.filter { enrichmentIDs.contains($0.id) }.prefix(50))
      var uncertain = 0
      var enriched = 0
      defer {
        if enriched > 0 { Task { await refreshPreparedProjection() } }
      }
      for target in targets {
        while library.isRefreshing {
          try Task.checkCancellation()
          try await Task.sleep(for: .milliseconds(500))
        }
        try Task.checkCancellation()
        do {
          let correction = target.versions.first.flatMap { personal.matchCorrections[$0.id] }
          let metadata = try await service.lookup(
            title: target, correction: correction, token: token, index: index)
          if let offset = catalogue.firstIndex(where: { $0.id == target.id }) {
            catalogue[offset].metadata = metadata
            try await index.saveSearchAliases([catalogue[offset]])
          }
          try? await index.updateCatalogueMetadata(titleID: target.id, metadata: metadata)
          enriched += 1
          enrichmentIDs.remove(target.id)
        } catch DiscoveryError.invalidResponse where target.metadata != nil {
          // A matched title whose refetch failed keeps its metadata and waits a day.
          try? await index.markCatalogueAttempt(titleID: target.id)
          enrichmentIDs.remove(target.id)
        } catch DiscoveryError.ambiguous {
          uncertain += 1
          let correction = target.versions.first.flatMap { personal.matchCorrections[$0.id] }
          try await index.saveMetadata(
            key: "tmdb-attempt|" + target.metadataCacheKey(providerID: correction?.providerID),
            payload: "ambiguous")
          try? await index.markCatalogueAttempt(titleID: target.id)
          enrichmentIDs.remove(target.id)
          unmatchedIDs.insert(target.id)
        }
      }
      if uncertain > 0 {
        errorMessage =
          "\(uncertain) titles need a confident match. Use Correct Match. Enrichment processes up to 50 titles per run."
      }
    } catch is CancellationError {} catch { errorMessage = error.localizedDescription }
  }

  /// Looks up one title now, when the user asks for it, whatever was saved or tried before.
  func fetchDetails(titleID: String) async throws -> EntertainmentMetadata? {
    guard let title = catalogue.first(where: { $0.id == titleID }) else { return nil }
    let readToken = readMetadataToken
    let token = try await Task.detached(priority: .userInitiated) { try readToken() }.value
    let index = try await library.database()
    let correction = title.versions.first.flatMap { personal.matchCorrections[$0.id] }
    let metadata = try await service.lookup(
      title: title, correction: correction, token: token, index: index, refresh: true)
    await install(metadata, for: titleID, index: index)
    return metadata
  }

  /// Finds one title's trailer when the user asks for it. A matched title needs one small request;
  /// an unmatched title is looked up first. The answer is stored, so the next click is instant.
  func findTrailer(titleID: String) async throws -> URL? {
    guard let title = catalogue.first(where: { $0.id == titleID }) else { return nil }
    if let url = title.metadata?.trailerWebURL { return url }
    let readToken = readMetadataToken
    let token = try await Task.detached(priority: .userInitiated) { try readToken() }.value
    guard !token.isEmpty else { throw DiscoveryError.missingToken }
    let index = try await library.database()
    let correction = title.versions.first.flatMap { personal.matchCorrections[$0.id] }
    var metadata: EntertainmentMetadata
    if let known = title.metadata {
      metadata = known
      metadata.trailerURL = try await service.trailer(
        providerID: known.providerID, kind: title.kind, token: token)
      guard metadata.trailerURL != nil else { return nil }
      try await service.save(metadata, title: title, correction: correction, index: index)
    } else {
      metadata = try await service.lookup(
        title: title, correction: correction, token: token, index: index, refresh: true)
    }
    await install(metadata, for: titleID, index: index)
    return metadata.trailerWebURL
  }

  /// Fetches season lengths and episode names for a matched series saved before Myra kept them.
  /// Runs only where automatic metadata is allowed, for the one series that is open.
  func refreshSeriesDetailsIfNeeded(titleID: String) async {
    guard automaticEnrichment, let title = catalogue.first(where: { $0.id == titleID }),
      title.kind == .series, let known = title.metadata, known.seasonCounts == nil
    else { return }
    let readToken = readMetadataToken
    guard
      let token = try? await Task.detached(priority: .utility, operation: { try readToken() })
        .value,
      !token.isEmpty, let index = try? await library.database()
    else { return }
    let correction = title.versions.first.flatMap { personal.matchCorrections[$0.id] }
    if let metadata = try? await service.lookup(
      title: title, correction: correction, token: token, index: index, refresh: true)
    {
      await install(metadata, for: titleID, index: index)
    }
  }

  private func install(
    _ metadata: EntertainmentMetadata, for titleID: String, index: LibraryIndex
  ) async {
    try? await index.updateCatalogueMetadata(titleID: titleID, metadata: metadata)
    if let offset = catalogue.firstIndex(where: { $0.id == titleID }) {
      catalogue[offset].metadata = metadata
      enrichmentIDs.remove(titleID)
    }
  }

  /// The library index, for reading cached answers such as OMDb ratings.
  func libraryDatabase() async throws -> LibraryIndex { try await library.database() }

  func hasNewEpisode(_ version: EntertainmentVersion) -> Bool {
    newEpisodeIDs.contains(Self.episodeID(version))
  }

  func variants(for media: GlobalSearchResult) -> [EntertainmentVersion] {
    guard
      let title = catalogue.first(where: {
        $0.versions.contains(where: { $0.id == media.entry.url.absoluteString })
      }), let selected = title.versions.first(where: { $0.id == media.entry.url.absoluteString })
    else { return [] }
    // Files without an episode number are separate videos, not releases of one another.
    if title.kind == .series, selected.episode == nil { return [selected] }
    return title.versions.filter { $0.season == selected.season && $0.episode == selected.episode }
  }

  /// Automatic Home shelves built from the whole catalogue after each refresh. Home applies filters on top.
  private(set) var homeShelves: [HomeCategory] = []

  /// Rebuilds the automatic shelves after a library refresh and makes sure the preferences record exists.
  func rebuildHomeCategories(from titles: [EntertainmentTitle]) {
    let mark = MyraPerformance.begin(PerfMark.homeRender)
    installHome(
      shelves: HomeCategoryBuilder.categories(
        for: titles, assignments: titles.map { HomeCategoryClassifier.classify($0) },
        minimum: HomeCategoryRules.minimumBrowseCount))
    mark.end("shelves \(homeShelves.count) of \(titles.count) titles")
  }

  private func installHome(shelves: [HomeCategory]) {
    homeShelves = shelves
    if !homeShelves.isEmpty { MyraPerformance.noteFirstHomeShelf() }
    if canWrite, personal.homeCategories == nil {
      mutate { $0.homeCategories = HomeCategoryPreferences() }
    }
  }

  static let defaultFilter = HomeCatalogueFilter(
    query: "", selection: LibraryFilterSelection(), revision: 0)

  /// Filter option lists with counts, from the same unified list the Home shelves use. Titles
  /// without metadata are classified from their folders and file names. With a filter, each list
  /// counts what the other active filters leave visible.
  func facetOptions(filter: HomeCatalogueFilter = EntertainmentStore.defaultFilter) async
    -> LibraryFilterOptions
  {
    let values = catalogue
    let current = personal
    let worker = HomeProjectionWorker.shared
    let index = await worker.index(for: values)
    return HomeFilterEngine.facetOptions(
      index: index, catalogue: values, personal: current, filter: filter)
  }

  /// Re-derives the kept projection after metadata arrived, so the next Home visit starts current.
  private func refreshPreparedProjection() async {
    let values = catalogue
    if let projection = try? await HomeProjectionWorker.shared.prepare(
      values, personal: personal, filter: Self.defaultFilter)
    {
      preparedProjection = projection
    }
  }

  /// Every automatic shelf in the user's arrangement, including hidden shelves for the Customise Home sheet.
  func arrangedHomeCategories() -> [ArrangedHomeCategory] {
    (personal.homeCategories ?? HomeCategoryPreferences()).arrange(homeShelves)
  }

  func setHomeSectionHidden(_ section: HomeSection, _ isHidden: Bool) {
    mutateHomeCategories { preferences in
      var hidden = preferences.hiddenSections ?? []
      if isHidden { hidden.insert(section.rawValue) } else { hidden.remove(section.rawValue) }
      preferences.hiddenSections = hidden.isEmpty ? nil : hidden
    }
  }

  func setHomeSectionOrder(_ sections: [HomeSection]) {
    mutateHomeCategories { $0.sectionOrder = sections.map(\.rawValue) }
  }

  func moveHomeSection(_ section: HomeSection, by offset: Int) {
    mutateHomeCategories { $0.moveSection(section, by: offset) }
  }

  /// Brings back every title hidden with "Not Tonight".
  func clearNotTonight() {
    mutate { $0.recommendationFeedback?.dismissed = [:] }
  }

  func setHomeCategoryHidden(_ id: String, _ isHidden: Bool) {
    mutateHomeCategories { $0.setHidden(id, isHidden) }
  }

  func setHomeCategoryPinned(_ id: String, _ isPinned: Bool) {
    mutateHomeCategories { $0.setPinned(id, isPinned) }
  }

  /// Moves one shelf to `destination` in the current arrangement, then stores the full order.
  func moveHomeCategory(_ id: String, to destination: Int) {
    let current = arrangedHomeCategories().map(\.id)
    mutateHomeCategories { $0.move(id, to: destination, in: current) }
  }

  func setHomeCategoryOrder(_ ids: [String]) {
    mutateHomeCategories { $0.setOrder(ids) }
  }

  /// Restores the default order, pins and visibility for every automatic shelf.
  func resetHomeCategories() {
    mutate { $0.homeCategories = HomeCategoryPreferences() }
  }

  private func mutateHomeCategories(_ change: (inout HomeCategoryPreferences) -> Void) {
    mutate { data in
      var preferences = data.homeCategories ?? HomeCategoryPreferences()
      change(&preferences)
      data.homeCategories = preferences
    }
  }

  func toggleWatchlist(_ titleID: String) { mutate { Self.toggle(titleID, in: &$0.watchlist) } }
  func toggleWatched(_ titleID: String) { mutate { Self.toggle(titleID, in: &$0.watched) } }

  /// The longest private note kept for one title.
  static let maxNoteLength = 5_000

  /// Sets or clears this Mac's private 1 to 5 star rating. Keyed by title ID, which metadata
  /// refreshes never change, so a rating survives them.
  func setRating(_ titleID: String, stars: Int?) {
    mutate { data in
      var ratings = data.ratings ?? [:]
      if let stars {
        ratings[titleID] = min(5, max(1, stars))
      } else {
        ratings.removeValue(forKey: titleID)
      }
      data.ratings = ratings.isEmpty ? nil : ratings
    }
  }

  /// Saves a private note. Blank text removes the note; longer text is cut to `maxNoteLength`.
  func setNote(_ titleID: String, text: String) {
    let cleaned = String(
      text.trimmingCharacters(in: .whitespacesAndNewlines).prefix(Self.maxNoteLength))
    guard (personal.notes?[titleID] ?? "") != cleaned else { return }
    mutate { data in
      var notes = data.notes ?? [:]
      if cleaned.isEmpty {
        notes.removeValue(forKey: titleID)
      } else {
        notes[titleID] = cleaned
      }
      data.notes = notes.isEmpty ? nil : notes
    }
  }

  /// Sets or clears a Discovery v2 thumb. liked and disliked are kept in step for older versions.
  func setThumb(_ titleID: String, _ thumb: MyraThumb?) {
    mutate { MyraThumbs.write(&$0, titleID, thumb) }
  }

  /// The thumb shown for a title: an explicit thumb, else liked or disliked, else its stars.
  func thumb(for titleID: String) -> MyraThumb? { MyraThumbs.effective(personal, titleID) }

  enum RecommendationReaction { case like, dislike, notTonight }

  /// Like and dislike are exclusive toggles, kept as the thumbs up and down; "Not tonight" hides a
  /// title for one evening.
  func react(_ reaction: RecommendationReaction, to titleID: String, at date: Date = .now) {
    switch reaction {
    case .like:
      setThumb(titleID, MyraThumbs.chosen(personal, titleID) == .up ? nil : .up)
      return
    case .dislike:
      setThumb(titleID, MyraThumbs.chosen(personal, titleID) == .down ? nil : .down)
      return
    case .notTonight: break
    }
    mutate { data in
      var feedback = data.recommendationFeedback ?? .init()
      switch reaction {
      case .like, .dislike: break
      case .notTonight:
        feedback.dismissed = feedback.dismissed.filter {
          date.timeIntervalSince($0.value) < MyraRecommendationFeedback.dismissalLifetime
        }
        feedback.dismissed[titleID] = date
      }
      data.recommendationFeedback = feedback
    }
  }
  func toggleFollow(_ titleID: String) {
    mutate { data in
      Self.toggle(titleID, in: &data.followed)
      if data.followed.contains(titleID), let title = catalogue.first(where: { $0.id == titleID }) {
        data.knownEpisodeIDs.formUnion(title.versions.map(Self.episodeID))
      }
    }
  }
  func createCollection(name: String) {
    let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !name.isEmpty else { return }
    mutate { $0.collections.append(EntertainmentCollection(name: String(name.prefix(200)))) }
  }
  func renameCollection(id: UUID, name: String) {
    let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !name.isEmpty else { return }
    mutate { data in
      if let offset = data.collections.firstIndex(where: { $0.id == id }) {
        data.collections[offset].name = String(name.prefix(200))
      }
    }
  }
  func deleteCollection(id: UUID) { mutate { $0.collections.removeAll { $0.id == id } } }

  // MARK: - Smart collections, best version and personal restore

  /// The saved smart collections, or the built-in defaults until the user first changes them.
  var smartCollections: [SmartCollection] {
    personal.smartCollections ?? SmartCollectionRules.defaults
  }

  /// Adds or replaces a smart collection. Returns false, and changes nothing, when it is invalid.
  @discardableResult
  func saveSmartCollection(_ collection: SmartCollection) -> Bool {
    var value = collection
    value.name = value.name.trimmingCharacters(in: .whitespacesAndNewlines)
    guard SmartCollectionRules.isValid(value) else {
      errorMessage = "Give the collection a name and at least one complete rule."
      return false
    }
    var saved = false
    mutate { data in
      var list = data.smartCollections ?? SmartCollectionRules.defaults
      if let offset = list.firstIndex(where: { $0.id == value.id }) {
        list[offset] = value
      } else if list.count < SmartCollectionRules.maximumCollections {
        list.append(value)
      } else {
        return
      }
      data.smartCollections = list
      saved = true
    }
    return saved
  }

  func deleteSmartCollection(id: UUID) {
    mutate { data in
      data.smartCollections = (data.smartCollections ?? SmartCollectionRules.defaults)
        .filter { $0.id != id }
    }
  }

  func setSmartCollectionPinned(id: UUID, _ pinned: Bool) {
    mutate { data in
      var list = data.smartCollections ?? SmartCollectionRules.defaults
      if let offset = list.firstIndex(where: { $0.id == id }) { list[offset].pinnedToHome = pinned }
      data.smartCollections = list
    }
  }

  /// The resolution a title always plays, or nil to follow the global preference again.
  func setTitleQuality(titleID: String, quality: String?) {
    mutate { data in
      var map = data.titleQualities ?? [:]
      // Assigning nil removes the title's entry.
      map[titleID] = quality
      data.titleQualities = map.isEmpty ? nil : map
    }
  }

  func setPreferredQuality(_ quality: String?) {
    mutate { $0.preferences.preferredQuality = quality }
  }

  /// Applies personal data from a backup. Playback history and newly found episodes are kept, as
  /// they are never rolled back. Nothing else on disk changes.
  func restorePersonalBackup(_ snapshot: EntertainmentPersonalData) throws {
    guard canWrite, let url else {
      throw DiscoveryError.invalidImport("Personal data is read-only.")
    }
    var updated = snapshot
    updated.history = personal.history
    updated.knownEpisodeIDs = personal.knownEpisodeIDs
    try Self.validate(updated)
    try DiscoveryPersonalFile.write(updated, profile: url)
    let changedGrouping = updated.matchCorrections != personal.matchCorrections
    personal = updated
    if changedGrouping { Task { await reload() } }
  }
  func toggleCollection(titleID: String, collectionID: UUID) {
    mutate { data in
      if let offset = data.collections.firstIndex(where: { $0.id == collectionID }) {
        Self.toggle(titleID, in: &data.collections[offset].titleIDs)
      }
    }
  }
  func correctMatch(
    versionID: String, title: String, year: String?, kind: EntertainmentKind, providerID: Int? = nil
  ) {
    let name = title.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !name.isEmpty, name.count <= 300, providerID == nil || providerID! > 0,
      year == nil || year!.range(of: "^(19|20)[0-9]{2}$", options: .regularExpression) != nil
    else {
      errorMessage = "Enter a title, an optional four-digit year, and a positive TMDB ID."
      return
    }
    let previousID = catalogue.first(where: { $0.versions.contains { $0.id == versionID } })?.id
    let nextID = Self.correctedID(title: name, year: year, kind: kind)
    mutate { data in
      data.matchCorrections[versionID] = EntertainmentMatchCorrection(
        title: name, year: year, kind: kind, providerID: providerID)
      if let previousID, previousID != nextID {
        Self.moveTitleReferences(&data, from: previousID, to: nextID)
      }
    }
    Task { await reload() }
  }
  /// The grouping ID a file has once it is corrected to this title, year and type.
  private static func correctedID(title: String, year: String?, kind: EntertainmentKind) -> String {
    let normalized = title.folding(
      options: [.caseInsensitive, .diacriticInsensitive], locale: Locale(identifier: "en_US_POSIX"))
    return "\(kind.rawValue)|\(normalized)|\(year ?? "")"
  }
  /// Saves several corrections in one change and one regrouping. Each entry is a file, the title it
  /// should join, and its year and type. Invalid entries are skipped. Returns how many
  /// were saved: 0 when the change could not be written.
  @discardableResult
  func correctMatches(
    _ corrections: [(versionID: String, title: String, year: String?, kind: EntertainmentKind)]
  ) -> Int {
    var applied = 0
    var accepted: [(String, EntertainmentMatchCorrection)] = []
    for item in corrections {
      let name = item.title.trimmingCharacters(in: .whitespacesAndNewlines)
      guard !name.isEmpty, name.count <= 300,
        item.year == nil
          || item.year!.range(of: "^(19|20)[0-9]{2}$", options: .regularExpression) != nil
      else { continue }
      accepted.append(
        (
          item.versionID,
          EntertainmentMatchCorrection(
            title: name, year: item.year, kind: item.kind, providerID: nil)
        ))
      applied += 1
    }
    guard applied > 0 else { return 0 }
    // Watchlist, ratings, notes and the rest follow a title that gets a new identity.
    let byVersion = Dictionary(accepted, uniquingKeysWith: { _, last in last })
    let moves = catalogue.compactMap { title -> (from: String, to: String)? in
      guard let correction = title.versions.first.flatMap({ byVersion[$0.id] }) else { return nil }
      let next = Self.correctedID(
        title: correction.title, year: correction.year, kind: correction.kind)
      return next == title.id ? nil : (title.id, next)
    }
    let saved = mutate { data in
      for (versionID, correction) in accepted { data.matchCorrections[versionID] = correction }
      for move in moves { Self.moveTitleReferences(&data, from: move.from, to: move.to) }
    }
    guard saved else { return 0 }
    Task { await reload() }
    return applied
  }

  func recordPlayback(media: GlobalSearchResult, seconds: Double, duration: Double) {
    guard shouldRecordPlayback(media) else { return }
    guard seconds.isFinite, duration.isFinite, seconds >= 0, duration >= 0 else { return }
    let record = EntertainmentPlaybackRecord(seconds: seconds, duration: duration, updated: .now)
    mutate { $0.history[media.entry.url.absoluteString] = record }
    if personal.history[media.entry.url.absoluteString]?.updated == record.updated {
      apply(record, to: media.entry)
    }
  }

  /// Where the file last saved sits in the catalogue. A player saves the same file every few
  /// seconds, so the next save checks this place first instead of reading every file record.
  private var playbackSlot: (title: Int, version: Int)?

  /// Copies one saved position onto every catalogue file with this address, with one change of
  /// the published list per save.
  private func apply(_ record: EntertainmentPlaybackRecord, to entry: DirectoryEntry) {
    let address = entry.url.absoluteString
    var slots: [(title: Int, version: Int)] = []
    if let slot = playbackSlot, catalogue.indices.contains(slot.title),
      catalogue[slot.title].versions.indices.contains(slot.version),
      catalogue[slot.title].versions[slot.version].media.entry.url.absoluteString == address
    {
      slots = [slot]
    } else {
      for title in catalogue.indices {
        for version in catalogue[title].versions.indices
        where catalogue[title].versions[version].id == address {
          slots.append((title, version))
        }
      }
      playbackSlot = slots.count == 1 ? slots[0] : nil
    }
    guard !slots.isEmpty else { return }
    var changed = catalogue
    for slot in slots {
      changed[slot.title].versions[slot.version].progressSeconds = record.seconds
      changed[slot.title].versions[slot.version].duration = record.duration
      changed[slot.title].versions[slot.version].lastPlayed = record.updated
    }
    catalogue = changed
  }

  /// Saves the position while a video plays. Past the point chosen in Settings the video counts as
  /// watched: a film gets its mark, an episode is saved as finished.
  func notePlayback(
    media: GlobalSearchResult, seconds: Double, duration: Double,
    watchedPercent: Int = WatchedPoint.percent()
  ) {
    guard WatchedPoint.reached(seconds: seconds, duration: duration, percent: watchedPercent),
      shouldRecordPlayback(media)
    else { return recordPlayback(media: media, seconds: seconds, duration: duration) }
    recordPlayback(media: media, seconds: duration, duration: duration)
    guard
      let title = catalogue.first(where: { $0.versions.contains { $0.media.id == media.id } }),
      title.kind == .movie, !personal.watched.contains(title.id)
    else { return }
    mutate { $0.watched.insert(title.id) }
  }

  func markPlaybackEnded(media: GlobalSearchResult) {
    guard let title = catalogue.first(where: { $0.versions.contains { $0.media.id == media.id } })
    else { return }
    if title.kind == .movie { mutate { $0.watched.insert(title.id) } }
    if var record = personal.history[media.entry.url.absoluteString] {
      record.seconds = record.duration
      record.updated = .now
      recordPlayback(media: media, seconds: record.seconds, duration: record.duration)
    }
  }
  func setNotifications(_ enabled: Bool) {
    if enabled {
      Task {
        do {
          let allowed = try await UNUserNotificationCenter.current().requestAuthorization(options: [
            .alert, .sound,
          ])
          mutate { $0.preferences.notifications = allowed }
          if !allowed { errorMessage = "Notifications are disabled in macOS settings." }
        } catch { errorMessage = error.localizedDescription }
      }
    } else {
      mutate { $0.preferences.notifications = false }
    }
  }

  func exportArchive(sources: [EntertainmentSource], appPreferences: EntertainmentAppPreferences?)
    throws -> Data
  {
    let player = UserDefaults.standard.data(forKey: "Myra.playerPersonalState.v2").flatMap {
      try? JSONDecoder().decode(PlayerPersonalState.self, from: $0)
    }
    var cleaned = personal
    cleaned.watchlist = try Self.portableIDs(cleaned.watchlist)
    cleaned.watched = try Self.portableIDs(cleaned.watched)
    cleaned.followed = try Self.portableIDs(cleaned.followed)
    cleaned.knownEpisodeIDs = try Self.portableIDs(cleaned.knownEpisodeIDs)
    for offset in cleaned.collections.indices {
      cleaned.collections[offset].titleIDs = try Self.portableIDs(
        cleaned.collections[offset].titleIDs)
    }
    cleaned.history = try Self.portableDictionary(cleaned.history)
    cleaned.matchCorrections = try Self.portableDictionary(cleaned.matchCorrections)
    // Ratings and notes are keyed by title ID, so they travel in the backup like watched state.
    cleaned.ratings = try cleaned.ratings.map { try Self.portableDictionary($0) }
    cleaned.notes = try cleaned.notes.map { try Self.portableDictionary($0) }
    var cleanedPlayer = player
    if let player { cleanedPlayer?.markers = try Self.portableDictionary(player.markers) }
    var cleanedSources = sources
    for offset in cleanedSources.indices {
      cleanedSources[offset].url = try Self.portableID(cleanedSources[offset].url)
    }
    let archive = EntertainmentArchive(
      personal: cleaned, sources: cleanedSources, appPreferences: appPreferences,
      playerState: cleanedPlayer)
    let encoder = JSONEncoder()
    encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
    let data = try encoder.encode(archive)
    _ = try previewImport(data)
    return data
  }
  func previewImport(_ data: Data) throws -> EntertainmentArchive {
    guard data.count <= 20_000_000 else {
      throw DiscoveryError.invalidImport("Backup exceeds 20 MB.")
    }
    let archive = try JSONDecoder().decode(EntertainmentArchive.self, from: data)
    guard archive.schemaVersion == 1 else {
      throw DiscoveryError.invalidImport("Unsupported backup version.")
    }
    try Self.validate(archive.personal)
    guard archive.sources.count <= 1000,
      Set(archive.sources.map(\.id)).count == archive.sources.count
    else { throw DiscoveryError.invalidImport("Invalid or duplicate sources.") }
    for source in archive.sources {
      guard !source.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
        source.name.count <= 300,
        let url = URL(string: source.url), ["http", "https"].contains(url.scheme ?? ""),
        url.host != nil,
        url.user == nil, url.password == nil
      else {
        throw DiscoveryError.invalidImport(
          "Sources must use HTTP(S) URLs without embedded credentials.")
      }
      _ = try URLBoundary(root: url)
    }
    if let state = archive.playerState {
      guard state.speed.isFinite, state.speed >= 0.25, state.speed <= 4,
        state.markers.count <= 100_000
      else { throw DiscoveryError.invalidImport("Invalid player preferences.") }
      for markers in state.markers.values {
        for range in [markers.intro, markers.outro].compactMap({ $0 }) {
          guard range.start.isFinite, range.end.isFinite, range.start >= 0, range.end > range.start
          else { throw DiscoveryError.invalidImport("Invalid skip ranges.") }
        }
      }
    }
    return archive
  }
  func applyArchive(_ archive: EntertainmentArchive, replace: Bool) throws {
    _ = try previewImport(JSONEncoder().encode(archive))
    guard canWrite, let url else {
      throw DiscoveryError.invalidImport(
        "The personal library is unavailable; its existing file has been preserved.")
    }
    if FileManager.default.fileExists(atPath: url.path) {
      let backup = url.deletingPathExtension().appendingPathExtension(
        "backup-\(UUID().uuidString).json")
      try FileManager.default.copyItem(at: url, to: backup)
    }
    let result =
      replace
      ? archive.personal
      : Self.mergedPersonal(local: personal, imported: archive.personal)
    try Self.validate(result)
    try DiscoveryPersonalFile.write(result, profile: url)
    personal = result
    if var state = archive.playerState {
      if !replace, let oldData = UserDefaults.standard.data(forKey: "Myra.playerPersonalState.v2"),
        let old = try? JSONDecoder().decode(PlayerPersonalState.self, from: oldData)
      {
        state.markers = old.markers.merging(state.markers) { _, new in new }
      }
      let data = try JSONEncoder().encode(state)
      UserDefaults.standard.set(data, forKey: "Myra.playerPersonalState.v2")
    }
  }

  /// Removes URL credentials and transient query tokens from portable identity references.
  private static func portableID(_ value: String) throws -> String {
    let regex = try NSRegularExpression(pattern: "https?://[^|\\s]+", options: [.caseInsensitive])
    var result = value
    let range = NSRange(value.startIndex..<value.endIndex, in: value)
    for match in regex.matches(in: value, range: range).reversed() {
      guard let original = Range(match.range, in: result),
        var components = URLComponents(string: String(result[original]))
      else { throw DiscoveryError.invalidImport("A library URL could not be prepared for export.") }
      components.user = nil
      components.password = nil
      components.query = nil
      components.fragment = nil
      guard let cleaned = components.string else {
        throw DiscoveryError.invalidImport("A library URL could not be prepared for export.")
      }
      result.replaceSubrange(original, with: cleaned)
    }
    return result
  }
  private static func portableIDs(_ values: Set<String>) throws -> Set<String> {
    let result = Set(try values.map(portableID))
    guard result.count == values.count else {
      throw DiscoveryError.invalidImport(
        "Two library references differ only by credentials or query tokens. Resolve duplicate sources before exporting."
      )
    }
    return result
  }
  private static func portableDictionary<Value>(_ values: [String: Value]) throws -> [String: Value]
  {
    var result: [String: Value] = [:]
    for (key, value) in values {
      let portable = try portableID(key)
      guard result[portable] == nil else {
        throw DiscoveryError.invalidImport(
          "Two library references differ only by credentials or query tokens. Resolve duplicate sources before exporting."
        )
      }
      result[portable] = value
    }
    return result
  }

  private static func validate(_ data: EntertainmentPersonalData) throws {
    guard data.schemaVersion == 1, data.collections.count <= 5000, data.history.count <= 100_000,
      data.matchCorrections.count <= 100_000,
      Set(data.collections.map(\.id)).count == data.collections.count,
      data.collections.allSatisfy({ !$0.name.isEmpty && $0.name.count <= 200 }),
      data.history.values.allSatisfy({
        $0.seconds.isFinite && $0.duration.isFinite && $0.seconds >= 0 && $0.duration >= 0
      }),
      data.matchCorrections.values.allSatisfy({
        !$0.title.isEmpty && $0.title.count <= 300 && ($0.providerID == nil || $0.providerID! > 0)
      }),
      (data.ratings ?? [:]).count <= 100_000,
      (data.ratings ?? [:]).values.allSatisfy({ (1...5).contains($0) }),
      (data.thumbs ?? [:]).count <= 100_000,
      (data.notes ?? [:]).count <= 100_000,
      (data.notes ?? [:]).values.allSatisfy({ $0.count <= maxNoteLength }),
      (data.smartCollections ?? []).allSatisfy(SmartCollectionRules.isValid),
      (data.smartCollections ?? []).count <= SmartCollectionRules.maximumCollections
    else { throw DiscoveryError.invalidImport("Invalid personal library data.") }
  }
  /// Applies an explicit reviewed proposal atomically, without altering media files or history.
  func applyReviewedAIAction(_ action: MyraAIAction) throws {
    guard canWrite, let url else { throw MyraAIError.unsafeAction }
    let selected = catalogue.filter { action.titleIDs.contains($0.id) }
    guard selected.count == Set(action.titleIDs).count, !selected.isEmpty else {
      throw MyraAIError.unsafeAction
    }
    var updated = personal
    switch action.kind {
    case .addWatchlist: updated.watchlist.formUnion(action.titleIDs)
    case .markWatched: updated.watched.formUnion(action.titleIDs)
    case .collection:
      guard !action.value.isEmpty, action.value.count <= 200 else { throw MyraAIError.unsafeAction }
      updated.collections.append(.init(name: action.value, titleIDs: Set(action.titleIDs)))
    case .correction:
      let cleanTitle = action.value.trimmingCharacters(in: .whitespacesAndNewlines)
      guard selected.count == 1, !cleanTitle.isEmpty, cleanTitle.count <= 300,
        let kind = action.mediaKind,
        action.year == nil
          || action.year!.range(of: "^(19|20)[0-9]{2}$", options: .regularExpression) != nil
      else { throw MyraAIError.unsafeAction }
      for version in selected[0].versions {
        updated.matchCorrections[version.id] = .init(
          title: cleanTitle, year: action.year ?? selected[0].year, kind: kind, providerID: nil)
      }
      let regrouped = EntertainmentGrouping.group(
        selected[0].versions, corrections: updated.matchCorrections)
      guard regrouped.count == 1, let nextID = regrouped.first?.id else {
        throw MyraAIError.unsafeAction
      }
      Self.moveTitleReferences(&updated, from: selected[0].id, to: nextID)
    default: throw MyraAIError.unsafeAction
    }
    try Self.validate(updated)
    try DiscoveryPersonalFile.write(updated, profile: url)
    personal = updated
    if action.kind == .correction { Task { await reload() } }
  }

  func restoreReviewedAISnapshot(_ snapshot: EntertainmentPersonalData) throws {
    guard canWrite, let url else { throw MyraAIError.unsafeAction }
    var updated = snapshot
    // Playback, newly discovered episodes and personal ratings and notes are never rolled back.
    updated.history = personal.history
    updated.knownEpisodeIDs = personal.knownEpisodeIDs
    updated.ratings = personal.ratings
    updated.notes = personal.notes
    updated.thumbs = personal.thumbs
    MyraThumbs.mirror(&updated)
    try Self.validate(updated)
    try DiscoveryPersonalFile.write(updated, profile: url)
    let changedGrouping = !updated.matchCorrections.isEmpty || !personal.matchCorrections.isEmpty
    personal = updated
    if changedGrouping { Task { await reload() } }
  }

  private static func toggle(_ value: String, in set: inout Set<String>) {
    if !set.insert(value).inserted { set.remove(value) }
  }

  /// Non-replacing import: the union of both profiles. Where both hold a personal rating or note for
  /// the same title, this Mac's value is kept.
  static func mergedPersonal(
    local: EntertainmentPersonalData, imported: EntertainmentPersonalData
  ) -> EntertainmentPersonalData {
    var result = local
    result.watchlist.formUnion(imported.watchlist)
    result.watched.formUnion(imported.watched)
    result.followed.formUnion(imported.followed)
    result.knownEpisodeIDs.formUnion(imported.knownEpisodeIDs)
    for collection in imported.collections {
      if let offset = result.collections.firstIndex(where: { $0.id == collection.id }) {
        result.collections[offset].titleIDs.formUnion(collection.titleIDs)
      } else {
        result.collections.append(collection)
      }
    }
    result.matchCorrections.merge(imported.matchCorrections) { _, new in new }
    result.history.merge(imported.history) { old, new in old.updated > new.updated ? old : new }
    if let feedbackImport = imported.recommendationFeedback {
      var feedback = result.recommendationFeedback ?? .init()
      feedback.liked.formUnion(feedbackImport.liked.subtracting(feedback.disliked))
      feedback.disliked.formUnion(feedbackImport.disliked.subtracting(feedback.liked))
      feedback.dismissed.merge(feedbackImport.dismissed) { max($0, $1) }
      result.recommendationFeedback = feedback
    }
    var ratings = imported.ratings ?? [:]
    ratings.merge(local.ratings ?? [:]) { _, mine in mine }
    result.ratings = ratings.isEmpty ? nil : ratings
    var notes = imported.notes ?? [:]
    notes.merge(local.notes ?? [:]) { _, mine in mine }
    result.notes = notes.isEmpty ? nil : notes
    // Thumbs merge per title, and this Mac's thumb wins (spec 2.5).
    var thumbs = imported.thumbs ?? [:]
    thumbs.merge(local.thumbs ?? [:]) { _, mine in mine }
    result.thumbs = thumbs.isEmpty ? nil : thumbs
    MyraThumbs.mirror(&result)
    return result
  }

  /// Carries every personal fact stored against one title from its old grouping ID to the new one,
  /// after a match correction moves its files. Where both IDs hold a note, the two are kept together.
  nonisolated static func moveTitleReferences(
    _ data: inout EntertainmentPersonalData, from previousID: String, to nextID: String
  ) {
    if data.watchlist.remove(previousID) != nil { data.watchlist.insert(nextID) }
    if data.watched.remove(previousID) != nil { data.watched.insert(nextID) }
    if data.followed.remove(previousID) != nil { data.followed.insert(nextID) }
    for offset in data.collections.indices {
      if data.collections[offset].titleIDs.remove(previousID) != nil {
        data.collections[offset].titleIDs.insert(nextID)
      }
    }
    if var qualities = data.titleQualities, let quality = qualities.removeValue(forKey: previousID)
    {
      if qualities[nextID] == nil { qualities[nextID] = quality }
      data.titleQualities = qualities
    }
    if var feedback = data.recommendationFeedback {
      if feedback.liked.remove(previousID) != nil { feedback.liked.insert(nextID) }
      if feedback.disliked.remove(previousID) != nil { feedback.disliked.insert(nextID) }
      if let date = feedback.dismissed.removeValue(forKey: previousID) {
        feedback.dismissed[nextID] = date
      }
      data.recommendationFeedback = feedback
    }
    if var thumbs = data.thumbs, let thumb = thumbs.removeValue(forKey: previousID) {
      if thumbs[nextID] == nil { thumbs[nextID] = thumb }
      data.thumbs = thumbs.isEmpty ? nil : thumbs
      MyraThumbs.mirror(&data)
    }
    if var ratings = data.ratings, let stars = ratings.removeValue(forKey: previousID) {
      if ratings[nextID] == nil { ratings[nextID] = stars }
      data.ratings = ratings.isEmpty ? nil : ratings
    }
    if var notes = data.notes, let moved = notes.removeValue(forKey: previousID) {
      if let existing = notes[nextID], !existing.isEmpty {
        notes[nextID] = existing + "\n\n" + moved
      } else {
        notes[nextID] = moved
      }
      data.notes = notes.isEmpty ? nil : notes
    }
  }
  @discardableResult
  private func mutate(_ change: (inout EntertainmentPersonalData) -> Void) -> Bool {
    guard canWrite, let url else {
      errorMessage = "Personal data is read-only because the existing file could not be loaded."
      return false
    }
    var updated = personal
    change(&updated)
    do {
      try Self.validate(updated)
      try FileManager.default.createDirectory(
        at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
      try DiscoveryPersonalFile.write(updated, profile: url)
      personal = updated
      return true
    } catch {
      errorMessage = error.localizedDescription
      return false
    }
  }
  nonisolated static func episodeID(_ version: EntertainmentVersion) -> String {
    let identity = MediaIdentity.parse(filename: version.media.entry.name)
    return identity.cacheKey
  }
  private func discoverEpisodes() {
    var current: Set<String> = []
    for title in catalogue where title.kind == .series && personal.followed.contains(title.id) {
      current.formUnion(title.versions.map(Self.episodeID))
    }
    let new = current.subtracting(personal.knownEpisodeIDs)
    newEpisodeIDs.formUnion(new)
    if !new.isEmpty {
      var found: [AutomaticDownloadCandidate] = []
      for title in catalogue where title.kind == .series && personal.followed.contains(title.id) {
        for version in title.versions where new.contains(Self.episodeID(version)) {
          if let candidate = AutomaticDownloadCandidate.make(
            seriesTitle: title.displayName, media: version.media, foundAt: .now)
          {
            found.append(candidate)
          }
        }
      }
      mutate { $0.knownEpisodeIDs.formUnion(current) }
      if !found.isEmpty { onNewFollowedEpisodes?(found) }
      if personal.preferences.notifications {
        let content = UNMutableNotificationContent()
        content.title = "New episodes available"
        content.body = "\(new.count) new episode(s) were indexed for series you follow."
        let request = UNNotificationRequest(
          identifier: "Myra.episodes.\(UUID().uuidString)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request)
      }
    }
  }
}
