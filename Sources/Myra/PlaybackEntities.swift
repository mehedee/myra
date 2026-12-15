import AppIntents
import CryptoKit
import Foundation

extension EntertainmentTitle {
  // Some catalogue IDs contain source URLs. Never donate those to Shortcuts.
  var shortcutID: String { Data(SHA256.hash(data: Data(id.utf8))).base64EncodedString() }

  var episodeKeys: [EpisodeKey] { Set(versions.flatMap(EpisodeKey.all)).sorted() }
}

struct LibraryTitleEntity: AppEntity, Equatable {
  static let typeDisplayRepresentation: TypeDisplayRepresentation = "Myra Title"
  static let defaultQuery = LibraryTitleQuery()
  let id: String
  let name: String
  let year: String?
  let kind: String

  init(_ title: EntertainmentTitle) {
    id = title.shortcutID
    name = title.displayName
    year = title.year
    kind = title.kind == .series ? "Series" : "Film"
  }

  var displayRepresentation: DisplayRepresentation {
    var synonyms: [LocalizedStringResource] = []
    if let year { synonyms.append("\(name) \(year)") }
    if name.lowercased().hasPrefix("the ") { synonyms.append("\(String(name.dropFirst(4)))") }
    let detail = [kind, year].compactMap { $0 }.joined(separator: " · ")
    return DisplayRepresentation(title: "\(name)", subtitle: "\(detail)", synonyms: synonyms)
  }
}

@available(macOS 15.0, *)
extension LibraryTitleEntity: IndexedEntity {}

struct LibraryEpisodeEntity: AppEntity, Equatable {
  static let typeDisplayRepresentation: TypeDisplayRepresentation = "Myra Episode"
  static let defaultQuery = LibraryEpisodeQuery()
  let series: LibraryTitleEntity
  let key: EpisodeKey
  var id: String { "\(series.id):\(key.season):\(key.episode)" }

  var displayRepresentation: DisplayRepresentation {
    let name = series.name
    var synonyms: [LocalizedStringResource] = [
      "\(name) S\(key.season)E\(key.episode)",
      "episode \(key.episode) of season \(key.season) of \(name)",
    ]
    if name.lowercased().hasPrefix("the ") {
      synonyms.append("\(String(name.dropFirst(4))) \(key.spoken)")
    }
    return DisplayRepresentation(
      title: "\(name) \(key.spoken)", subtitle: series.year.map { "\($0)" },
      synonyms: synonyms)
  }
}

struct LibraryTitleQuery: EntityStringQuery {
  func entities(for identifiers: [String]) async throws -> [LibraryTitleEntity] {
    try await MyraSystemRouter.shared.readLibrary { library in
      let titles = library.byIdentifier(Set(identifiers))
      return identifiers.compactMap { titles[$0].map(LibraryTitleEntity.init) }
    }
  }

  func entities(matching string: String) async throws -> [LibraryTitleEntity] {
    try await MyraSystemRouter.shared.readLibrary { library in
      let request = PlaybackRequest(string)
      return library.matches(request).compactMap { option in
        // An episode request must never degrade to “resume the series”.
        guard !request.needsSeries || library.literal(option.title, request) else { return nil }
        return LibraryTitleEntity(option.title)
      }
    }
  }

  func suggestedEntities() async throws -> [LibraryTitleEntity] {
    try await MyraSystemRouter.shared.readLibrary { $0.suggestions().titles }
  }
}

struct LibraryEpisodeQuery: EntityStringQuery {
  func entities(for identifiers: [String]) async throws -> [LibraryEpisodeEntity] {
    try await MyraSystemRouter.shared.readLibrary { library in
      let titles = library.byIdentifier(Set(identifiers.map { String($0.prefix { $0 != ":" }) }))
      return identifiers.compactMap { id in
        let parts = id.split(separator: ":")
        guard parts.count == 3, let title = titles[String(parts[0])],
          let season = Int(parts[1]), let episode = Int(parts[2])
        else { return nil }
        let key = EpisodeKey(season: season, episode: episode)
        guard title.episodeKeys.contains(key) else { return nil }
        return LibraryEpisodeEntity(series: LibraryTitleEntity(title), key: key)
      }
    }
  }

  func entities(matching string: String) async throws -> [LibraryEpisodeEntity] {
    try await MyraSystemRouter.shared.readLibrary { library in
      let request = PlaybackRequest(string)
      return library.matches(request).flatMap { option -> [LibraryEpisodeEntity] in
        let title = option.title
        guard title.kind == .series, request.episode != nil, !library.literal(title, request) else {
          return []
        }
        let series = LibraryTitleEntity(title)
        return title.episodeKeys.filter {
          $0.episode == request.episode && (request.season == nil || request.season == $0.season)
        }.map { LibraryEpisodeEntity(series: series, key: $0) }
      }
    }
  }

  func suggestedEntities() async throws -> [LibraryEpisodeEntity] {
    try await MyraSystemRouter.shared.readLibrary { $0.suggestions().episodes }
  }
}

struct PlaybackSuggestions: Equatable, Sendable {
  // Bound the vocabulary Siri needs to refresh. Text queries always use the full catalogue.
  static let titleLimit = 100
  static let episodeLimit = 100
  var titles = [LibraryTitleEntity]()
  var episodes = [LibraryEpisodeEntity]()
}

extension PlaybackLibrary {
  func byIdentifier(_ ids: Set<String>) -> [String: EntertainmentTitle] {
    var result = [String: EntertainmentTitle]()
    for title in titles {
      if result.count == ids.count { break }
      let id = title.shortcutID
      if ids.contains(id) { result[id] = title }
    }
    return result
  }

  func suggestions() -> PlaybackSuggestions {
    let ranked = titles.indices.map { index -> (index: Int, priority: Int, date: Date) in
      let title = titles[index]
      if !personal.watched.contains(title.id), let played = title.resumeVersion?.lastPlayed {
        return (index, 0, played)
      }
      return (index, personal.watchlist.contains(title.id) ? 1 : 2, title.latestDiscovered)
    }.sorted { lhs, rhs in
      if lhs.priority != rhs.priority { return lhs.priority < rhs.priority }
      if lhs.date != rhs.date { return lhs.date > rhs.date }
      return lhs.index < rhs.index
    }
    var result = PlaybackSuggestions()
    for item in ranked {
      let title = titles[item.index]
      if result.titles.count < PlaybackSuggestions.titleLimit {
        result.titles.append(LibraryTitleEntity(title))
      }
      let remaining = PlaybackSuggestions.episodeLimit - result.episodes.count
      if remaining == 0 && result.titles.count == PlaybackSuggestions.titleLimit { break }
      guard title.kind == .series, remaining > 0 else { continue }
      let series = LibraryTitleEntity(title)
      var keys = title.episodeKeys
      if let version = title.resumeVersion, let key = EpisodeKey.all(in: version).first,
        let index = keys.firstIndex(of: key)
      {
        keys = Array(keys[index...] + keys[..<index])
      }
      result.episodes += keys.prefix(remaining).map {
        LibraryEpisodeEntity(series: series, key: $0)
      }
    }
    return result
  }

  func continueWatching() -> PlaybackResolution {
    let latest = titles.compactMap { title -> (EntertainmentTitle, Date)? in
      guard !personal.watched.contains(title.id), let date = title.resumeVersion?.lastPlayed else {
        return nil
      }
      return (title, date)
    }.max { $0.1 < $1.1 }
    guard let latest else { return .message("There’s nothing in Continue Watching.") }
    return resolve(PlaybackOption(title: latest.0))
  }
}
