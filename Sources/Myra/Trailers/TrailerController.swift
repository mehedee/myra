import AppKit
import SwiftUI

/// Runs the trailer window-overlay: finds the link when it is not stored yet, then plays it inside
/// Myra. It never touches playback history, progress or the watched state.
@MainActor
final class TrailerController: ObservableObject {
  enum State: Equatable {
    case looking
    case playing(key: String, url: URL)
    /// A trailer that is not on YouTube opens in the browser from here.
    case external(URL)
    case missing
    case needsToken
    case failed(String)
  }

  struct Presentation: Identifiable, Equatable {
    let id = UUID()
    let title: String
    let year: String?
    var state: State
  }

  @Published private(set) var current: Presentation?
  private var task: Task<Void, Never>?
  private var keyMonitor: Any?
  private weak var previousResponder: NSResponder?

  var isOpen: Bool { current != nil }

  func open(
    title: String, year: String?, titleID: String,
    find: @escaping @MainActor (String) async throws -> URL?, pausePlayer: () -> Void
  ) {
    close()
    pausePlayer()
    previousResponder = NSApp.keyWindow?.firstResponder
    current = Presentation(title: title, year: year, state: .looking)
    let id = current?.id
    installEscape()
    task = Task { [weak self] in
      let state: State
      do {
        if let url = try await find(titleID) {
          state =
            TrailerCandidate.youTubeKey(url).map { .playing(key: $0, url: url) } ?? .external(url)
        } else {
          state = .missing
        }
      } catch DiscoveryError.missingToken {
        state = .needsToken
      } catch DiscoveryError.ambiguous {
        state = .missing
      } catch is CancellationError {
        return
      } catch {
        state = .failed(error.localizedDescription)
      }
      guard let self, self.current?.id == id else { return }
      self.current?.state = state
    }
  }

  /// YouTube refused to embed the video, or the page could not load.
  func playbackFailed(_ reason: String) {
    guard case .playing(_, let url) = current?.state else { return }
    current?.state = .failed(reason)
    failedURL = url
  }
  /// The link that could not be shown inside Myra, offered in the browser.
  @Published private(set) var failedURL: URL?

  func close() {
    task?.cancel()
    task = nil
    failedURL = nil
    if let keyMonitor { NSEvent.removeMonitor(keyMonitor) }
    keyMonitor = nil
    guard current != nil else { return }
    current = nil
    if let previousResponder { NSApp.keyWindow?.makeFirstResponder(previousResponder) }
  }

  func openInBrowser() {
    guard let current else { return }
    if case .playing(_, let url) = current.state {
      NSWorkspace.shared.open(url)
    } else if case .external(let url) = current.state {
      NSWorkspace.shared.open(url)
    } else if let failedURL {
      NSWorkspace.shared.open(failedURL)
    }
    close()
  }

  func searchTheWeb() {
    guard let current else { return }
    NSWorkspace.shared.open(Self.searchURL(title: current.title, year: current.year))
    close()
  }

  nonisolated static func searchURL(title: String, year: String?) -> URL {
    var components = URLComponents(string: "https://www.youtube.com/results")!
    components.queryItems = [
      URLQueryItem(
        name: "search_query",
        value: [title, year, "trailer"].compactMap { $0 }.joined(separator: " "))
    ]
    return components.url!
  }

  /// Escape must work while the web page has the keyboard, so it is caught before the page.
  private func installEscape() {
    keyMonitor = NSEvent.addLocalMonitorForEvents(matching: .keyDown) { [weak self] event in
      guard event.keyCode == 53, self?.isOpen == true else { return event }
      self?.close()
      return nil
    }
  }
}
