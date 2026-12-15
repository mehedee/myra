import AppIntents
import Foundation

/// Keep the original text parameter so saved shortcuts can also ask for episodes.
struct PlayTitleIntent: AppIntent {
  static let title: LocalizedStringResource = "Play Title"
  static let description = IntentDescription(
    "Plays a title or numbered episode from your Myra library.")
  static let openAppWhenRun = true

  @Parameter(title: "Title")
  var titleName: String

  @MainActor
  func perform() async throws -> some IntentResult & ProvidesDialog {
    .result(dialog: try await PlaybackDialog.text(titleName, parameter: $titleName))
  }
}

@available(macOS 14.2, *)
struct PlayMyraVideoIntent: PlayVideoIntent {
  static let title: LocalizedStringResource = "Play Video in Myra"
  static let supportedCategories: [VideoCategory] = [.movies, .tv]
  static let openAppWhenRun = true

  @Parameter(title: "Title or Episode")
  var term: String

  @MainActor
  func perform() async throws -> some IntentResult & ProvidesDialog {
    .result(dialog: try await PlaybackDialog.text(term, parameter: $term))
  }
}

struct PlayLibraryTitleIntent: AppIntent {
  static let title: LocalizedStringResource = "Play Library Title"
  static let openAppWhenRun = true

  @Parameter(title: "Title")
  var video: LibraryTitleEntity

  @MainActor
  func perform() async throws -> some IntentResult & ProvidesDialog {
    .result(dialog: try await PlaybackDialog.selected(video.id))
  }
}

struct PlayLibraryEpisodeIntent: AppIntent {
  static let title: LocalizedStringResource = "Play Episode"
  static let openAppWhenRun = true

  @Parameter(title: "Episode")
  var episode: LibraryEpisodeEntity

  @MainActor
  func perform() async throws -> some IntentResult & ProvidesDialog {
    .result(dialog: try await PlaybackDialog.selected(episode.series.id, key: episode.key))
  }
}

struct ContinueWatchingIntent: AppIntent {
  static let title: LocalizedStringResource = "Continue Watching"
  static let openAppWhenRun = true

  @MainActor
  func perform() async throws -> some IntentResult & ProvidesDialog {
    .result(dialog: try await PlaybackDialog.run { $0.continueWatching() })
  }
}

@MainActor
private enum PlaybackDialog {
  static func text(_ text: String, parameter: IntentParameter<String>) async throws -> IntentDialog
  {
    let request = PlaybackRequest(text)
    return try await run(request: request, parameter: parameter) { $0.resolve(request) }
  }

  static func selected(_ id: String, key: EpisodeKey? = nil) async throws -> IntentDialog {
    try await run { library in
      guard let title = library.byIdentifier([id])[id] else {
        return .message("That title is no longer in your Myra library.")
      }
      return library.resolve(PlaybackOption(title: title, key: key))
    }
  }

  static func run(
    request: PlaybackRequest? = nil, parameter: IntentParameter<String>? = nil,
    resolve: @escaping @Sendable (PlaybackLibrary) -> PlaybackResolution
  ) async throws -> IntentDialog {
    let router = MyraSystemRouter.shared
    do {
      var result = try await router.readLibrary(resolve)
      while case .choose(let options) = result {
        let labels = options.map(\.label)
        guard let parameter, labels.count <= 10, Set(labels).count == labels.count else {
          return "Several matches. Please specify the year, season or episode, or choose in Myra."
        }
        let answer = try await parameter.requestDisambiguation(among: labels, dialog: "Which one?")
        guard let index = labels.firstIndex(of: answer) else { return "No title selected." }
        let choice = options[index]
        // Re-read after the prompt so a changed library cannot play a stale file.
        result = try await router.readLibrary { library in
          guard let title = library.titles.first(where: { $0.id == choice.title.id }) else {
            return .message("That title is no longer in your Myra library.")
          }
          return library.resolve(
            PlaybackOption(title: title, key: choice.key),
            request: choice.key == nil ? request : nil)
        }
      }
      switch result {
      case .play(let start, let message):
        router.post(.playRequest(start))
        return "\(message)"
      case .message(let message): return "\(message)"
      case .choose: return "Which title would you like?"
      }
    } catch let error as PlaybackLibraryError {
      return "\(error.localizedDescription)"
    }
  }
}

struct SearchLibraryIntent: AppIntent {
  static let title: LocalizedStringResource = "Search Library"
  static let description = IntentDescription("Searches your Myra library for a title.")
  static let openAppWhenRun = true

  @Parameter(title: "Search")
  var query: String

  @MainActor
  func perform() async throws -> some IntentResult {
    MyraSystemRouter.shared.post(.search(query: query))
    return .result()
  }
}

struct MyraShortcuts: AppShortcutsProvider {
  static var appShortcuts: [AppShortcut] {
    AppShortcut(
      intent: PlayTitleIntent(),
      phrases: ["Play a title in \(.applicationName)"],
      shortTitle: "Play Title",
      systemImageName: "play.rectangle")
    AppShortcut(
      intent: PlayLibraryTitleIntent(),
      phrases: [
        "Play \(\.$video) in \(.applicationName)",
        "\(.applicationName) play \(\.$video)",
        "Watch \(\.$video) in \(.applicationName)",
        "Resume \(\.$video) in \(.applicationName)",
        "Open \(.applicationName) and play \(\.$video)",
      ], shortTitle: "Play Library Title", systemImageName: "film")
    AppShortcut(
      intent: PlayLibraryEpisodeIntent(),
      phrases: [
        "Play \(\.$episode) in \(.applicationName)",
        "\(.applicationName) play \(\.$episode)",
        "Watch \(\.$episode) in \(.applicationName)",
        "Resume \(\.$episode) in \(.applicationName)",
        "Open \(.applicationName) and play \(\.$episode)",
      ], shortTitle: "Play Episode", systemImageName: "tv")
    AppShortcut(
      intent: ContinueWatchingIntent(),
      phrases: ["Continue watching in \(.applicationName)"],
      shortTitle: "Continue Watching", systemImageName: "play.circle")
    AppShortcut(
      intent: SearchLibraryIntent(),
      phrases: ["Search my library in \(.applicationName)"],
      shortTitle: "Search Library",
      systemImageName: "magnifyingglass")
  }
}
