import Foundation

/// Sort keys of See All (spec 8.1).
enum DiscoverySortKey: String, CaseIterable, Identifiable, Sendable {
  case recommended, match, yourRating, tmdbRating, recentlyAdded, releaseDate, runtime, title

  var id: String { rawValue }
}

/// Filters of See All (spec 8.3). AND across facets, OR within one. Empty means no filter.
struct DiscoveryFilter: Hashable, Sendable {
  var kinds: Set<EntertainmentKind> = []
  var genres: Set<String> = []
  var languages: Set<String> = []
  var yearFrom: Int?
  var yearTo: Int?
  var qualities: Set<String> = []
  var sources: Set<String> = []
  var runtimeMin: Int?
  var runtimeMax: Int?
  var minRating: Double?
  var unwatchedOnly = false

  var isEmpty: Bool { self == DiscoveryFilter() }

  /// The runtime, rating, year range and unwatched filters, for the "More filters" count.
  var extraCount: Int {
    (yearFrom != nil || yearTo != nil ? 1 : 0) + (runtimeMin != nil || runtimeMax != nil ? 1 : 0)
      + (minRating != nil ? 1 : 0) + (unwatchedOnly ? 1 : 0)
  }
}

enum DiscoveryBrowse {
  /// The quality label of one file: 2160p, 1080p, 720p, else SD.
  static func qualityLabel(_ version: EntertainmentVersion) -> String {
    let tokens = EntertainmentVersion.qualityTokens(in: version.media.entry.name)
    if tokens.contains("2160p") || tokens.contains("4K") { return "2160p" }
    if tokens.contains("1080p") { return "1080p" }
    if tokens.contains("720p") { return "720p" }
    return "SD"
  }

  static func releaseYear(_ title: EntertainmentTitle) -> Int? {
    guard let date = title.metadata?.releaseDate, date.count >= 4 else { return nil }
    return Int(date.prefix(4))
  }

  /// Release date as seconds, for sorting. Missing or unreadable dates sort last.
  private static func releaseTime(_ title: EntertainmentTitle) -> Double? {
    guard let date = title.metadata?.releaseDate, !date.isEmpty else { return nil }
    let formatter = ISO8601DateFormatter()
    formatter.formatOptions = [.withFullDate]
    return formatter.date(from: String(date.prefix(10)))?.timeIntervalSince1970
  }

  /// Keeps library order; sorting comes after (spec 8.4).
  static func filter(_ offsets: [Int], _ filter: DiscoveryFilter, context: DiscoveryContext)
    -> [Int]
  {
    guard !filter.isEmpty else { return offsets }
    let genres = Set(filter.genres.map { $0.lowercased() })
    return offsets.filter { offset in
      let title = context.titles[offset]
      let metadata = title.metadata
      if !filter.kinds.isEmpty, !filter.kinds.contains(title.kind) { return false }
      if !genres.isEmpty, genres.isDisjoint(with: context.genres(offset)) { return false }
      if !filter.languages.isEmpty {
        guard let metadata, filter.languages.contains(metadata.language) else { return false }
      }
      if filter.yearFrom != nil || filter.yearTo != nil {
        guard let year = releaseYear(title) else { return false }
        if let from = filter.yearFrom, year < from { return false }
        if let to = filter.yearTo, year > to { return false }
      }
      if !filter.qualities.isEmpty,
        filter.qualities.isDisjoint(with: title.versions.map(qualityLabel))
      {
        return false
      }
      if !filter.sources.isEmpty,
        filter.sources.isDisjoint(with: title.versions.map(\.media.categoryName))
      {
        return false
      }
      if let low = filter.runtimeMin, context.runtime[offset] < low { return false }
      if let high = filter.runtimeMax, context.runtime[offset] > high { return false }
      if let minimum = filter.minRating {
        guard let metadata, metadata.rating >= minimum else { return false }
      }
      if filter.unwatchedOnly, context.watched[offset] { return false }
      return true
    }
  }

  /// One primary key, then the standard tie-break. Reverse flips only the primary key, and a
  /// missing value stays last either way (spec 8.2).
  static func sort(
    _ offsets: [Int], by key: DiscoverySortKey, reverse: Bool = false, ranking: DiscoveryRanking
  ) -> [Int] {
    let c = ranking.context
    let codeLess = DiscoveryContext.codePointLess
    func titleThenID(_ a: Int, _ b: Int) -> Bool {
      if c.titleKeys[a] != c.titleKeys[b] { return codeLess(c.titleKeys[a], c.titleKeys[b]) }
      return codeLess(c.titles[a].id, c.titles[b].id)
    }
    if key == .title {
      return offsets.sorted { a, b in
        if c.titleKeys[a] != c.titleKeys[b] {
          return reverse
            ? codeLess(c.titleKeys[b], c.titleKeys[a]) : codeLess(c.titleKeys[a], c.titleKeys[b])
        }
        return codeLess(c.titles[a].id, c.titles[b].id)
      }
    }
    /// Primary value, larger first unless reversed; nil sorts last.
    func primary(_ offset: Int) -> Double? {
      switch key {
      case .recommended: ranking.scores[offset]
      case .match: Double(ranking.matches[offset])
      case .yourRating: c.stars[offset].map(Double.init)
      case .tmdbRating: c.weighted[offset]
      case .recentlyAdded: c.addedAt[offset].timeIntervalSince1970
      case .releaseDate: releaseTime(c.titles[offset])
      // Shortest first by default.
      case .runtime: -Double(c.runtime[offset])
      case .title: nil
      }
    }
    let values = offsets.map { ($0, primary($0)) }
    return values.sorted { left, right in
      let (a, va) = left
      let (b, vb) = right
      switch (va, vb) {
      case (nil, .some): return false
      case (.some, nil): return true
      case (.some(let x), .some(let y)) where x != y: return reverse ? x < y : x > y
      default: break
      }
      if key == .match, ranking.scores[a] != ranking.scores[b] {
        return ranking.scores[a] > ranking.scores[b]
      }
      if c.weighted[a] != c.weighted[b] { return c.weighted[a] > c.weighted[b] }
      if key == .tmdbRating {
        let votesA = c.titles[a].metadata?.voteCount ?? 0
        let votesB = c.titles[b].metadata?.voteCount ?? 0
        if votesA != votesB { return votesA > votesB }
      }
      return titleThenID(a, b)
    }.map(\.0)
  }
}
