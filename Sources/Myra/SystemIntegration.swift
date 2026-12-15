import AppIntents
import AppKit
import Combine
@preconcurrency import CoreSpotlight
import Foundation
import UniformTypeIdentifiers
import UserNotifications

/// The Settings > Advanced and Downloads > Automation switches. Each reads UserDefaults with the
/// same keys `@AppStorage` writes, so the views and the coordinator always agree.
enum MyraSystemPreferences {
  static let automaticDownloadsKey = "automaticDownloads.enabled"
  static let windowStartKey = "automaticDownloads.windowStartMinute"
  static let windowEndKey = "automaticDownloads.windowEndMinute"
  static let menuBarKey = "system.menuBar.enabled"
  static let widgetKey = "system.widget.enabled"
  static let spotlightKey = "system.spotlight.enabled"
  static let dockBadgeKey = "system.dockBadge.enabled"
  static let notificationsKey = "system.notifications.enabled"

  /// Off by default: automatic downloads start network transfers without a prompt.
  static func automaticDownloadsEnabled(_ defaults: UserDefaults = .standard) -> Bool {
    defaults.object(forKey: automaticDownloadsKey) as? Bool ?? false
  }

  static func offPeakWindow(_ defaults: UserDefaults = .standard) -> OffPeakWindow {
    let start =
      defaults.object(forKey: windowStartKey) as? Int ?? OffPeakWindow.standard.startMinute
    let end = defaults.object(forKey: windowEndKey) as? Int ?? OffPeakWindow.standard.endMinute
    let window = OffPeakWindow(startMinute: start, endMinute: end)
    return window.isValid ? window : .standard
  }

  static func menuBarEnabled(_ defaults: UserDefaults = .standard) -> Bool {
    defaults.object(forKey: menuBarKey) as? Bool ?? true
  }

  static func spotlightEnabled(_ defaults: UserDefaults = .standard) -> Bool {
    defaults.object(forKey: spotlightKey) as? Bool ?? true
  }

  static func dockBadgeEnabled(_ defaults: UserDefaults = .standard) -> Bool {
    defaults.object(forKey: dockBadgeKey) as? Bool ?? true
  }

  /// Off by default; macOS permission is requested only when the user turns this on.
  static func notificationsEnabled(_ defaults: UserDefaults = .standard) -> Bool {
    defaults.object(forKey: notificationsKey) as? Bool ?? false
  }
}

/// The Dock badge text: the number of downloads in progress, or nothing when there are none.
enum DockBadge {
  static func label(activeDownloads: Int) -> String? {
    activeDownloads > 0 ? "\(activeDownloads)" : nil
  }
}

/// Events worth a notification. Each is posted only when its setting is on and macOS allows it.
enum SystemNotice: Equatable, Sendable {
  case downloadFinished(title: String)
  /// Posted only when the index changed, so a refresh with no new titles stays quiet.
  case indexingFinished
  case sourceFailures(summary: String)
}

struct SystemNoticeContent: Equatable, Sendable {
  let identifier: String
  let title: String
  let body: String
}

enum SystemNoticeFormatter {
  static func content(for notice: SystemNotice) -> SystemNoticeContent {
    switch notice {
    case .downloadFinished(let title):
      SystemNoticeContent(
        identifier: "Myra.download.\(title)", title: "Download finished", body: title)
    case .indexingFinished:
      SystemNoticeContent(
        identifier: "Myra.indexing", title: "Library updated",
        body: "New titles were added to your library.")
    case .sourceFailures(let summary):
      SystemNoticeContent(
        identifier: "Myra.sources", title: "Source problem",
        body: summary.isEmpty ? "A source could not be scanned." : summary)
    }
  }
}

/// One title offered to Spotlight. Only the display name and kind are sent: never file paths or contents.
struct SpotlightTitleEntry: Equatable, Sendable {
  let identifier: String
  let title: String
  let contentDescription: String
}

enum SpotlightTitleIndex {
  static let domainIdentifier = "com.mehedee.Myra.titles"
  private static let prefix = "myra.title."

  static func identifier(for titleID: String) -> String { prefix + titleID }

  static func titleID(from identifier: String) -> String? {
    identifier.hasPrefix(prefix) ? String(identifier.dropFirst(prefix.count)) : nil
  }

  static func entries(for titles: [EntertainmentTitle]) -> [SpotlightTitleEntry] {
    titles.map { title in
      let kind = title.kind == .series ? "TV Series" : "Movie"
      let description = [kind, title.year].compactMap { $0 }.joined(separator: " · ")
      return SpotlightTitleEntry(
        identifier: identifier(for: title.id), title: title.displayName,
        contentDescription: "Myra · " + description)
    }
  }
}

/// A route requested from outside the window: an App Intent, or a Spotlight result.
enum MyraSystemRoute: Equatable, Sendable {
  case play(title: String)
  case playTitle(id: String)
  case playRequest(TitleStart)
  case search(query: String)
  case openTitle(id: String)
}

/// Holds routes requested before the coordinator is ready, and delivers them once it is.
@MainActor
final class MyraSystemRouter {
  static let shared = MyraSystemRouter()

  var catalogue: (@MainActor () -> PlaybackLibrary?)?
  private var refresh: AnyCancellable?
  private var lastSuggestions: PlaybackSuggestions?
  private var refreshTask: Task<Void, Never>?

  func connect(_ store: EntertainmentStore) {
    catalogue = { [weak store] in
      guard let store, !store.isPreparingCatalogue else { return nil }
      return PlaybackLibrary(titles: store.catalogue, personal: store.personal)
    }
    guard !SystemIntegrationController.isRunningTests, NSClassFromString("XCTestCase") == nil else {
      return
    }
    refresh = store.$projectionRevision
      .debounce(for: .seconds(2), scheduler: RunLoop.main)
      .sink { [weak self] _ in
        guard let self, let snapshot = self.catalogue?() else { return }
        self.refreshTask?.cancel()
        self.refreshTask = Task {
          let suggestions = await Task.detached(priority: .utility) { snapshot.suggestions() }.value
          guard !Task.isCancelled, suggestions != self.lastSuggestions else { return }
          self.lastSuggestions = suggestions
          MyraShortcuts.updateAppShortcutParameters()
        }
      }
  }

  /// Startup can precede both the window and the first catalogue, even for entity queries.
  func readLibrary<T: Sendable>(
    timeout: Duration = .seconds(8), _ work: @escaping @Sendable (PlaybackLibrary) -> T
  ) async throws -> T {
    let deadline = ContinuousClock.now.advanced(by: timeout)
    while ContinuousClock.now < deadline {
      try Task.checkCancellation()
      if let library = catalogue?() {
        let result = await Task.detached(priority: .userInitiated) { work(library) }.value
        try Task.checkCancellation()
        return result
      }
      try await Task.sleep(for: .milliseconds(50))
    }
    throw PlaybackLibraryError.loading
  }

  private var pending: [MyraSystemRoute] = []

  var handler: (@MainActor (MyraSystemRoute) -> Void)? {
    didSet {
      guard let handler else { return }
      let routes = pending
      pending.removeAll()
      routes.forEach(handler)
    }
  }

  /// Never forward a malformed Myra link to another handler.
  func open(_ url: URL, torrent: (URL) -> Void) {
    guard url.scheme?.lowercased() == "myra" else { return torrent(url) }
    if let token = WidgetTitleLink.parse(url) { post(.playTitle(id: token)) }
  }

  func post(_ route: MyraSystemRoute) {
    if let handler {
      handler(route)
    } else {
      pending.append(route)
    }
  }
}

/// System glue owned by the coordinator: the menu bar item, Dock badge, notifications and Spotlight.
/// Each feature is applied only when its setting is on, and turned off by removing what it added.
@MainActor
final class SystemIntegrationController {
  private weak var coordinator: AppCoordinator?
  private var menuBar: MenuBarController?
  private let widget = WidgetPublisher.live(
    isTesting: SystemIntegrationController.isRunningTests,
    isolated: AppPersistence.isUsingProfileOverride)
  private var appliedWidget: Bool?
  private var widgetTask: Task<Void, Never>?
  private var appliedMenuBar = false
  private var appliedSpotlight: Bool?
  /// The entries last sent to Spotlight. Catalogue reloads during indexing are skipped when nothing changed.
  private var indexedSpotlightEntries: [SpotlightTitleEntry]?

  init(coordinator: AppCoordinator) {
    self.coordinator = coordinator
  }

  /// True inside the XCTest host. Status items, Spotlight and Dock state are left alone there.
  static var isRunningTests: Bool {
    ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil
      || NSClassFromString("XCTestCase") != nil
  }

  /// Applies every switch once at launch, and again whenever a switch changes.
  func apply() {
    guard !Self.isRunningTests else { return }
    applyMenuBar()
    applyDockBadge()
    applySpotlightState()
    let enabled =
      UserDefaults.standard.object(forKey: MyraSystemPreferences.widgetKey) as? Bool ?? true
    if enabled != appliedWidget {
      appliedWidget = enabled
      refreshWidget()
    }
  }

  /// Saved progress, watched state and catalogue edits share a projection revision.
  func refreshWidget() {
    guard let widget, let store = coordinator?.entertainment, let enabled = appliedWidget else {
      return
    }
    widgetTask?.cancel()
    widgetTask = Task(priority: .utility) {
      if enabled {
        try? await Task.sleep(for: .milliseconds(650))
        guard !Task.isCancelled, !store.isPreparingCatalogue else { return }
      }
      await widget.publish(titles: store.catalogue, personal: store.personal, enabled: enabled)
    }
  }

  func downloadsChanged() {
    applyDockBadge()
  }

  func titlesChanged(_ titles: [EntertainmentTitle]) {
    guard MyraSystemPreferences.spotlightEnabled() else { return }
    let entries = SpotlightTitleIndex.entries(for: titles)
    guard entries != indexedSpotlightEntries else { return }
    indexedSpotlightEntries = entries
    let items = zip(entries, titles).map { entry, title -> CSSearchableItem in
      let attributes = CSSearchableItemAttributeSet(contentType: UTType.movie)
      attributes.title = entry.title
      attributes.displayName = entry.title
      attributes.contentDescription = entry.contentDescription
      if #available(macOS 15, *) { attributes.associateAppEntity(LibraryTitleEntity(title)) }
      return CSSearchableItem(
        uniqueIdentifier: entry.identifier,
        domainIdentifier: SpotlightTitleIndex.domainIdentifier, attributeSet: attributes)
    }
    let index = CSSearchableIndex.default()
    index.deleteSearchableItems(withDomainIdentifiers: [SpotlightTitleIndex.domainIdentifier]) {
      _ in
      guard !items.isEmpty else { return }
      index.indexSearchableItems(items) { _ in }
    }
  }

  func deliver(_ notice: SystemNotice) {
    guard MyraSystemPreferences.notificationsEnabled() else { return }
    let content = SystemNoticeFormatter.content(for: notice)
    Task {
      let center = UNUserNotificationCenter.current()
      let settings = await center.notificationSettings()
      guard
        settings.authorizationStatus == .authorized
          || settings.authorizationStatus == .provisional
      else { return }
      let message = UNMutableNotificationContent()
      message.title = content.title
      message.body = content.body
      let request = UNNotificationRequest(
        identifier: content.identifier, content: message, trigger: nil)
      try? await center.add(request)
    }
  }

  /// Called from the Settings switch. macOS permission is requested only from here, when the user enables notifications.
  static func requestNotificationPermission() async -> Bool {
    (try? await UNUserNotificationCenter.current().requestAuthorization(options: [
      .alert, .sound,
    ])) ?? false
  }

  private func applyMenuBar() {
    let wanted = MyraSystemPreferences.menuBarEnabled()
    guard wanted != appliedMenuBar else {
      if wanted { menuBar?.refresh() }
      return
    }
    appliedMenuBar = wanted
    if wanted {
      guard let coordinator else { return }
      let controller = MenuBarController(coordinator: coordinator)
      controller.install()
      menuBar = controller
    } else {
      menuBar?.remove()
      menuBar = nil
    }
  }

  private func applyDockBadge() {
    guard let coordinator else { return }
    let active = ShellBadges.downloads(coordinator.batches)
    let label =
      MyraSystemPreferences.dockBadgeEnabled() ? DockBadge.label(activeDownloads: active) : nil
    let dockTile = NSApplication.shared.dockTile
    guard dockTile.badgeLabel != label else { return }
    dockTile.badgeLabel = label
  }

  private func applySpotlightState() {
    let enabled = MyraSystemPreferences.spotlightEnabled()
    guard enabled != appliedSpotlight else { return }
    appliedSpotlight = enabled
    if enabled {
      if let titles = coordinator?.entertainment.catalogue { titlesChanged(titles) }
    } else {
      indexedSpotlightEntries = nil
      CSSearchableIndex.default().deleteSearchableItems(
        withDomainIdentifiers: [SpotlightTitleIndex.domainIdentifier]) { _ in }
    }
  }
}
