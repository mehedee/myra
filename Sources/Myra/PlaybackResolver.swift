import Foundation

struct EpisodeKey: Hashable, Sendable, Comparable {
  let season: Int
  let episode: Int
  var spoken: String { "season \(season) episode \(episode)" }

  static func < (lhs: Self, rhs: Self) -> Bool {
    (lhs.season, lhs.episode) < (rhs.season, rhs.episode)
  }

  /// Combined releases can have no catalogue episode, or only the first number.
  static func all(in version: EntertainmentVersion) -> [Self] {
    let name = version.media.entry.name
    if let match = name.firstMatch(
      of: /(?i)(?:^|[^a-z0-9])s(\d{1,3})e(\d{1,4})e(\d{1,4})(?![a-z0-9])/),
      let s = Int(match.1), let first = Int(match.2), let second = Int(match.3)
    {
      return [Self(season: s, episode: first), Self(season: s, episode: second)]
    }
    guard let episode = version.episode else { return [] }
    return [Self(season: version.season ?? 1, episode: episode)]
  }
}

struct PlaybackOption: Sendable {
  let title: EntertainmentTitle
  var key: EpisodeKey?
  var label: String {
    [title.displayName, title.year, title.kind == .series ? "series" : "film", key?.spoken]
      .compactMap { $0 }.joined(separator: ", ")
  }
}

enum PlaybackResolution: Sendable {
  case play(TitleStart, String)
  case choose([PlaybackOption])
  case message(String)
}

/// A value snapshot. Scanning the catalogue never needs a hop back to the UI or a provider.
struct PlaybackLibrary: Sendable {
  let titles: [EntertainmentTitle]
  var personal = EntertainmentPersonalData()

  func matches(_ request: PlaybackRequest) -> [PlaybackOption] {
    guard !request.spoken.isEmpty, request.spoken.count <= 256 else { return [] }
    let key = PlaybackRequest.titleKey(request.title)
    let tolerance = key.count >= 12 ? 2 : (key.count >= 5 ? 1 : 0)
    let digits = key.filter(\.isNumber)
    let candidates: [(Int, EntertainmentTitle)] = ParallelChunks.map(count: titles.count) { range in
      range.compactMap { i in
        let title = titles[i]
        func rank(_ name: String) -> Int? {
          let normal = FuzzySearch.normalize(name)
          if normal == request.spoken { return 0 }
          if normal == request.subject { return 1 }
          guard !key.isEmpty, !request.needsSeries || title.kind == .series,
            request.year == nil
              || request.year
                == (title.year ?? title.metadata?.releaseDate.map { String($0.prefix(4)) })
          else { return nil }
          if normal == request.title { return 2 }
          let candidate = PlaybackRequest.titleKey(normal)
          if candidate == key { return 3 }
          // Never fuzzy-match a different sequel number or a short, easily confused name.
          guard tolerance > 0, abs(candidate.utf8.count - key.utf8.count) <= tolerance,
            candidate.filter(\.isNumber) == digits,
            FuzzySearch.editDistance(key, candidate, maximum: tolerance) <= tolerance
          else { return nil }
          return 4
        }
        var score = rank(title.displayName)
        if title.name != title.displayName, let alternate = rank(title.name) {
          score = min(score ?? alternate, alternate)
        }
        return score.map { ($0, title) }
      }
    }
    guard let best = candidates.map(\.0).min() else { return [] }
    return candidates.filter { $0.0 == best }.map { _, title in
      PlaybackOption(title: title)
    }
  }

  func resolve(_ request: PlaybackRequest) -> PlaybackResolution {
    let choices = matches(request)
    guard let choice = choices.first else {
      if request.title.isEmpty, request.needsSeries {
        return .message("Which series would you like to watch?")
      }
      return .message("I couldn’t find that in your Myra library.")
    }
    if choices.count > 1 { return .choose(choices) }
    return resolve(choice, request: request)
  }

  func resolve(_ option: PlaybackOption, request: PlaybackRequest? = nil) -> PlaybackResolution {
    let title = option.title
    let name = title.displayName
    var key = option.key
    if let request, request.needsSeries, !literal(title, request) {
      let keys = Set(title.versions.flatMap(EpisodeKey.all)).sorted()
      if request.action == .latest {
        key = keys.last
      } else if request.action == .next {
        let outline = SeriesOutline(title: title)
        let latest = title.versions.filter { $0.lastPlayed != nil }
          .max { ($0.lastPlayed ?? .distantPast) < ($1.lastPlayed ?? .distantPast) }
        let next = latest.map { outline.neighbour(of: $0.id, offset: 1) } ?? outline.nextUp
        guard let next else { return .message("There’s no next episode of \(name) in Myra.") }
        key = EpisodeKey(season: next.season, episode: next.number)
      } else {
        let available = keys.filter { request.season == nil || $0.season == request.season }
        let options = available.filter { request.episode == nil || $0.episode == request.episode }
        if options.count > 1 {
          return .choose(options.map { PlaybackOption(title: title, key: $0) })
        }
        guard let found = options.first else {
          return .message(
            missing(title, season: request.season, episode: request.episode, keys: keys))
        }
        key = found
      }
      guard key != nil else { return .message("No numbered episodes of \(name) are available.") }
    }

    let start: TitleStart?
    if let key {
      let releases = title.versions.filter { EpisodeKey.all(in: $0).contains(key) }
      guard !releases.isEmpty else {
        return .message(
          missing(
            title, season: key.season, episode: key.episode,
            keys: Set(title.versions.flatMap(EpisodeKey.all)).sorted()))
      }
      let entry = SeriesOutline.Entry(
        season: key.season, number: key.episode, versions: releases,
        info: nil, overall: nil)
      start = TitlePlayback.start(entry, titleID: title.id, personal: personal)
    } else {
      start = TitlePlayback.start(title, personal: personal)
    }
    guard let start else { return .message("There’s no playable file for \(name) in Myra.") }
    let episode = key ?? EpisodeKey.all(in: start.version).first
    return .play(start, "Playing \(name)" + (episode.map { ", \($0.spoken)" } ?? ""))
  }

  func literal(_ title: EntertainmentTitle, _ request: PlaybackRequest) -> Bool {
    [title.displayName, title.name].contains {
      let normal = FuzzySearch.normalize($0)
      return normal == request.spoken || normal == request.subject
    }
  }

  private func missing(_ title: EntertainmentTitle, season: Int?, episode: Int?, keys: [EpisodeKey])
    -> String
  {
    let wanted = [season.map { "season \($0)" }, episode.map { "episode \($0)" }]
      .compactMap { $0 }.joined(separator: " ")
    let episodes = keys.filter { $0.season == season }.map(\.episode)
    let seasons = Set(keys.map(\.season)).sorted()
    var message = "I couldn’t find \(wanted) of \(title.displayName) in Myra."
    if !episodes.isEmpty {
      message += " Available episodes in season \(season ?? 0): \(list(episodes))."
    } else if !seasons.isEmpty {
      message += " Available seasons: \(list(seasons))."
    }
    return message
  }

  private func list(_ numbers: [Int]) -> String {
    numbers.prefix(12).map(String.init).joined(separator: ", ")
      + (numbers.count > 12 ? " and more" : "")
  }
}

enum PlaybackLibraryError: LocalizedError {
  case loading
  var errorDescription: String? { "Myra is still loading your library. Please try again shortly." }
}

extension TitleStart: Equatable {
  static func == (lhs: TitleStart, rhs: TitleStart) -> Bool {
    lhs.version == rhs.version && lhs.isResume == rhs.isResume && lhs.label == rhs.label
  }
}
