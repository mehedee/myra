import SwiftUI

/// One place the shell can show. A title page sits over the page it was opened from, so that page
/// keeps its scroll position and filters.
enum ShellRoute: Hashable, Sendable {
  case section(AppSection)
  case seeAll(SeeAllRequest)
  case title(String)

  var isTitle: Bool { if case .title = self { true } else { false } }
}

/// Back and Forward for the whole window, as in a browser: opening a page drops the forward list.
@MainActor
final class ShellNavigator: ObservableObject {
  @Published private(set) var history: [ShellRoute]
  @Published private(set) var position = 0
  static let limit = 60

  init(start: AppSection = .home) { history = [.section(start)] }

  /// Runs when the page under the title pages changes, before anything redraws.
  var onBaseChange: () -> Void = {}

  var current: ShellRoute { history[position] }
  var canGoBack: Bool { position > 0 }
  var canGoForward: Bool { position < history.count - 1 }

  /// The page under the current title, or the current page itself.
  var base: ShellRoute {
    history[...position].last { !$0.isTitle } ?? .section(.home)
  }

  /// The sidebar item the current page belongs to.
  var section: AppSection {
    for route in history[...position].reversed() {
      if case .section(let section) = route { return section }
    }
    return .home
  }

  func open(_ route: ShellRoute) {
    guard route != current else { return }
    let previous = base
    defer { if base != previous { onBaseChange() } }
    history.removeSubrange((position + 1)...)
    history.append(route)
    if history.count > Self.limit { history.removeFirst(history.count - Self.limit) }
    position = history.count - 1
  }

  func back() { move(to: position - 1) }
  func forward() { move(to: position + 1) }

  private func move(to target: Int) {
    guard history.indices.contains(target) else { return }
    let previous = base
    position = target
    if base != previous { onBaseChange() }
  }
}

private struct OpenTitleKey: EnvironmentKey {
  static let defaultValue: (@MainActor @Sendable (EntertainmentTitle) -> Void)? = nil
}
private struct PlayTrailerKey: EnvironmentKey {
  static let defaultValue: (@MainActor @Sendable (EntertainmentTitle) -> Void)? = nil
}
private struct PageActiveKey: EnvironmentKey { static let defaultValue = true }

extension EnvironmentValues {
  /// Opens a title's page in the shell. Nil outside the shell, where a sheet is used instead.
  var openTitle: (@MainActor @Sendable (EntertainmentTitle) -> Void)? {
    get { self[OpenTitleKey.self] }
    set { self[OpenTitleKey.self] = newValue }
  }
  /// Plays a title's trailer over the window. Nil outside the shell.
  var playTrailer: (@MainActor @Sendable (EntertainmentTitle) -> Void)? {
    get { self[PlayTrailerKey.self] }
    set { self[PlayTrailerKey.self] = newValue }
  }
  /// False while a page is kept alive behind another one. Such a page does no work.
  var pageIsActive: Bool {
    get { self[PageActiveKey.self] }
    set { self[PageActiveKey.self] = newValue }
  }
}
