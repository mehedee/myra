import Foundation

/// Discovery v2 (shared spec `discovery-v2/spec.md`): taste profile, similarity, personal score,
/// match, reasons and rows. Pure and deterministic. Sums are evaluated in the order the spec and
/// `reference.py` write them, so the results equal the shared fixtures to the last digit.
/// Nothing here sends data anywhere.
enum DiscoveryFamily: Int, CaseIterable, Sendable {
  case genre, keyword, cast, director

  var name: String {
    switch self {
    case .genre: "genre"
    case .keyword: "keyword"
    case .cast: "cast"
    case .director: "director"
    }
  }

  /// Weights of taste(c) (spec 3.9).
  var tasteWeight: Double {
    switch self {
    case .genre: 0.45
    case .keyword: 0.25
    case .cast: 0.15
    case .director: 0.15
    }
  }
}

enum DiscoveryConstants {
  static let dismissalSeconds: TimeInterval = 18 * 3600
  static let completeFraction = 0.9
  static let topK = 3
  static let movieEstimate = 110
  static let episodeEstimate = 45
  static let tmdbBonus = 0.10
  static let rowLength = 20
  static let minRowItems = 4
  static let genreRows = 5
  static let shortMinutes = 100
  static let seedMinSimilarity = 0.20
  static let moreLikeMinSimilarity = 0.10
  static let reasonMinSimilarity = 0.30
  static let day: TimeInterval = 86_400
}

/// One row on Home: Top Picks, Because you watched, a genre row or Short on Time.
struct DiscoveryRow: Identifiable, Sendable, Equatable {
  struct Item: Sendable, Equatable {
    var index: Int
    var id: String
    var match: Int
    var reason: String
  }
  var id: String
  var title: String
  var items: [Item]
}

/// The personal state and features of one library, computed once. Rankings, rows, sorts and mood
/// picks read from it.
struct DiscoveryContext: Sendable {
  let titles: [EntertainmentTitle]
  let indexByID: [String: Int]
  let now: Date
  let jitter: Bool
  let seed: UInt64

  /// Effective thumb per title (spec 2.2).
  let thumbs: [MyraThumb?]
  let stars: [Int?]
  let dismissed: Set<String>
  /// The latest history record with seconds > 0, per title.
  let latest: [PlaybackFact?]
  let watched: [Bool]
  let played: [Bool]
  let completed: [Bool]
  /// Positive titles (watched or up/love, never down), by id in code-point order.
  let positive: [Int]

  /// Deduplicated features per title and family, in TMDB order. Genre features are interned keys.
  let features: [[[Int]]]
  /// The same features sorted, for set intersections.
  let sortedFeatures: [[[Int]]]
  let genreKeys: [String]
  /// The TMDB name of each genre key as first found in library order.
  let genreDisplay: [String]
  /// Normalised affinity per family and feature (spec 3.7).
  let profile: [[Int: Double]]

  /// TMDB id per title (nil without metadata), and the ids it recommends or calls similar.
  let tmdbIDs: [Int?]
  let tmdbRelated: [Set<Int>]
  let kinds: [EntertainmentKind]

  let weighted: [Double]
  let runtime: [Int]
  let titleKeys: [String]
  let addedAt: [Date]

  struct PlaybackFact: Sendable, Equatable {
    var seconds: Double
    var duration: Double
    var updated: Date
  }

  init(
    titles: [EntertainmentTitle], personal: EntertainmentPersonalData, now: Date,
    jitter: Bool = false, seed: UInt64 = 0
  ) {
    self.titles = titles
    self.now = now
    self.jitter = jitter
    self.seed = seed
    var indexByID: [String: Int] = [:]
    indexByID.reserveCapacity(titles.count)
    for (offset, title) in titles.enumerated() where indexByID[title.id] == nil {
      indexByID[title.id] = offset
    }
    self.indexByID = indexByID

    thumbs = titles.map { MyraThumbs.effective(personal, $0.id) }
    stars = titles.map { personal.ratings?[$0.id] }
    let feedback = personal.recommendationFeedback
    dismissed = Set(
      (feedback?.dismissed ?? [:]).filter {
        now.timeIntervalSince($0.value) < DiscoveryConstants.dismissalSeconds
      }.keys)

    // History is keyed by file. Map each file to its title, keep the latest record.
    var fileOwner: [String: Int] = [:]
    var latest = [PlaybackFact?](repeating: nil, count: titles.count)
    func consider(_ fact: PlaybackFact, _ offset: Int) {
      guard fact.seconds > 0 else { return }
      if let current = latest[offset], current.updated >= fact.updated { return }
      latest[offset] = fact
    }
    for (offset, title) in titles.enumerated() {
      for version in title.versions {
        fileOwner[version.id] = fileOwner[version.id] ?? offset
        // The library index keeps positions too; older history may live only there.
        if let played = version.lastPlayed {
          consider(
            PlaybackFact(
              seconds: version.progressSeconds, duration: version.duration, updated: played),
            offset)
        }
      }
    }
    for (file, record) in personal.history {
      guard let offset = fileOwner[file] else { continue }
      consider(
        PlaybackFact(seconds: record.seconds, duration: record.duration, updated: record.updated),
        offset)
    }
    self.latest = latest
    played = latest.map { $0 != nil }
    let completed = latest.map { fact -> Bool in
      guard let fact, fact.duration > 0 else { return false }
      return fact.seconds / fact.duration >= DiscoveryConstants.completeFraction
    }
    self.completed = completed
    watched = titles.indices.map { personal.watched.contains(titles[$0].id) || completed[$0] }
    var positive: [Int] = []
    for offset in titles.indices where thumbs[offset] != .down {
      if watched[offset] || thumbs[offset] == .up || thumbs[offset] == .love {
        positive.append(offset)
      }
    }
    positive.sort { Self.codePointLess(titles[$0].id, titles[$1].id) }
    self.positive = positive

    // Features (spec 3.5).
    var genreIndex: [String: Int] = [:]
    var genreKeys: [String] = []
    var genreDisplay: [String] = []
    var features: [[[Int]]] = []
    features.reserveCapacity(titles.count)
    for title in titles {
      guard let metadata = title.metadata else {
        features.append([[], [], [], []])
        continue
      }
      var genres: [Int] = []
      for raw in metadata.genres {
        let shown = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        let key = shown.lowercased()
        let id: Int
        if let known = genreIndex[key] {
          id = known
        } else {
          id = genreKeys.count
          genreIndex[key] = id
          genreKeys.append(key)
          genreDisplay.append(shown)
        }
        if !genres.contains(id) { genres.append(id) }
      }
      features.append([
        genres,
        Self.unique((metadata.keywords ?? []).map(\.id)),
        Self.unique((metadata.cast ?? []).prefix(8).map(\.id)),
        Self.unique((metadata.directors ?? []).map(\.id)),
      ])
    }
    self.features = features
    sortedFeatures = features.map { $0.map { $0.sorted() } }
    self.genreKeys = genreKeys
    self.genreDisplay = genreDisplay

    // Taste profile (spec 3.4 to 3.7).
    var raw = [[Int: Double]](repeating: [:], count: DiscoveryFamily.allCases.count)
    for offset in titles.indices {
      var weight = 0.0
      if watched[offset] { weight += 1.0 }
      if played[offset] { weight += 0.5 }
      switch thumbs[offset] {
      case .love: weight += 3.0
      case .up: weight += 2.0
      case .down: weight += -2.0
      case nil: break
      }
      if weight == 0.0 { continue }
      for family in DiscoveryFamily.allCases {
        for feature in features[offset][family.rawValue] {
          raw[family.rawValue][feature, default: 0.0] += weight
        }
      }
    }
    profile = raw.map { values in
      let maximum = values.values.map(abs).max() ?? 0.0
      return maximum == 0 ? [:] : values.mapValues { $0 / maximum }
    }

    tmdbIDs = titles.map { $0.metadata?.providerID }
    tmdbRelated = titles.map { title in
      guard let metadata = title.metadata else { return [] }
      return Set((metadata.tmdbRecommendationIds ?? []) + (metadata.tmdbSimilarIds ?? []))
    }
    kinds = titles.map(\.kind)
    weighted = titles.map(Self.weightedRating)
    runtime = titles.map(Self.effectiveRuntime)
    titleKeys = titles.map { $0.displayName.lowercased() }
    addedAt = titles.map(\.latestDiscovered)
  }

  // MARK: - Shared rules

  /// Seed for jitter: the epoch day of the local evening. The evening runs to 05:00.
  static func eveningSeed(now: Date, calendar: Calendar = .current) -> UInt64 {
    let shifted = now.addingTimeInterval(-5 * 3600)
    let parts = calendar.dateComponents([.year, .month, .day], from: shifted)
    var utc = Calendar(identifier: .gregorian)
    utc.timeZone = TimeZone(identifier: "UTC")!
    guard let midnight = utc.date(from: parts) else { return 0 }
    return UInt64(max(0, Int(midnight.timeIntervalSince1970 / DiscoveryConstants.day)))
  }

  /// FNV-1a 64 of the UTF-8 id, offset basis XOR seed, then mod 1000 (spec 4.7).
  static func jitterValue(_ id: String, seed: UInt64) -> Int {
    var hash: UInt64 = 0xcbf2_9ce4_8422_2325 ^ seed
    for byte in id.utf8 {
      hash ^= UInt64(byte)
      hash = hash &* 0x0000_0100_0000_01b3
    }
    return Int(hash % 1000)
  }

  /// `(v·R + 50·6.5) / (v + 50)`; 0 without metadata (spec 4.3).
  static func weightedRating(_ title: EntertainmentTitle) -> Double {
    guard let metadata = title.metadata else { return 0 }
    let votes = Double(metadata.voteCount)
    return (votes * metadata.rating + 50 * 6.5) / (votes + 50)
  }

  /// The metadata runtime when known, else 110 for a movie and 45 for an episode (spec 4.2).
  static func effectiveRuntime(_ title: EntertainmentTitle) -> Int {
    if let minutes = title.metadata?.runtimeMinutes, minutes > 0 { return minutes }
    return title.kind == .movie
      ? DiscoveryConstants.movieEstimate
      : DiscoveryConstants.episodeEstimate
  }

  static func codePointLess(_ left: String, _ right: String) -> Bool {
    left.unicodeScalars.lexicographicallyPrecedes(right.unicodeScalars)
  }

  private static func unique<S: Sequence>(_ values: S) -> [Int] where S.Element == Int {
    var seen = Set<Int>()
    return values.filter { seen.insert($0).inserted }
  }

  // MARK: - Per-title facts

  var count: Int { titles.count }

  func isExcluded(_ offset: Int) -> Bool {
    watched[offset] || thumbs[offset] == .down || dismissed.contains(titles[offset].id)
  }

  func isResumable(_ offset: Int) -> Bool { latest[offset] != nil && !completed[offset] }

  func genres(_ offset: Int) -> [String] {
    features[offset][DiscoveryFamily.genre.rawValue].map { genreKeys[$0] }
  }

  func affinity(_ family: DiscoveryFamily, _ feature: Int) -> Double {
    profile[family.rawValue][feature] ?? 0
  }

  /// Mean of the top three affinities of the title's features in one family (spec 3.8).
  func familyAffinity(_ offset: Int, _ family: DiscoveryFamily) -> Double {
    let values = features[offset][family.rawValue].map { affinity(family, $0) }
      .sorted(by: >).prefix(DiscoveryConstants.topK)
    guard !values.isEmpty else { return 0 }
    var sum = 0.0
    for value in values { sum += value }
    return sum / Double(values.count)
  }

  /// taste(c) in −1…1 (spec 3.9).
  func taste(_ offset: Int) -> Double {
    var sum = 0.0
    for family in DiscoveryFamily.allCases {
      sum += family.tasteWeight * familyAffinity(offset, family)
    }
    return sum
  }

  func recency(_ offset: Int) -> Double {
    let age = now.timeIntervalSince(addedAt[offset]) / DiscoveryConstants.day
    return min(max(1.0 - age / 180.0, 0.0), 1.0)
  }

  // MARK: - Similarity (spec 6)

  private static func intersection(_ left: [Int], _ right: [Int]) -> Int {
    var i = 0
    var j = 0
    var shared = 0
    while i < left.count, j < right.count {
      if left[i] == right[j] {
        shared += 1
        i += 1
        j += 1
      } else if left[i] < right[j] {
        i += 1
      } else {
        j += 1
      }
    }
    return shared
  }

  private static func jaccard(_ left: [Int], _ right: [Int]) -> Double {
    let shared = intersection(left, right)
    let union = left.count + right.count - shared
    return union == 0 ? 0 : Double(shared) / Double(union)
  }

  private static func overlap(_ left: [Int], _ right: [Int]) -> Double {
    guard !left.isEmpty, !right.isEmpty else { return 0 }
    return Double(intersection(left, right)) / Double(min(left.count, right.count))
  }

  /// similarity(a, b). The TMDB bonus makes it asymmetric.
  func similarity(_ a: Int, _ b: Int) -> Double {
    if a == b { return 1.0 }
    let fa = sortedFeatures[a]
    let fb = sortedFeatures[b]
    var sum = 0.35 * Self.jaccard(fa[0], fb[0])
    sum += 0.30 * Self.jaccard(fa[1], fb[1])
    sum += 0.15 * Self.overlap(fa[2], fb[2])
    sum += 0.10 * Self.overlap(fa[3], fb[3])
    if tmdbIDs[a] != nil, let idB = tmdbIDs[b], kinds[a] == kinds[b], tmdbRelated[a].contains(idB) {
      sum += DiscoveryConstants.tmdbBonus
    }
    return min(sum, 1.0)
  }

  func similarity(_ a: String, _ b: String) -> Double? {
    guard let left = indexByID[a], let right = indexByID[b] else { return nil }
    return similarity(left, right)
  }

  /// For each title, the positive titles that can be similar to it: those that share a feature,
  /// or that list it as a TMDB recommendation. Every other positive title scores exactly 0.
  func positiveNeighbours() -> [[Int]] {
    var postings: [[Int: [Int]]] = Array(repeating: [:], count: DiscoveryFamily.allCases.count)
    var bonus: [String: [Int]] = [:]
    for p in positive {
      for family in DiscoveryFamily.allCases {
        for feature in features[p][family.rawValue] {
          postings[family.rawValue][feature, default: []].append(p)
        }
      }
      if let metadata = titles[p].metadata {
        for id in Set((metadata.tmdbRecommendationIds ?? []) + (metadata.tmdbSimilarIds ?? [])) {
          bonus["\(titles[p].kind.rawValue)|\(id)", default: []].append(p)
        }
      }
    }
    var mark = [Int](repeating: -1, count: titles.count)
    return titles.indices.map { c in
      var found: [Int] = []
      func add(_ p: Int) {
        guard p != c, mark[p] != c else { return }
        mark[p] = c
        found.append(p)
      }
      for family in DiscoveryFamily.allCases {
        for feature in features[c][family.rawValue] {
          for p in postings[family.rawValue][feature] ?? [] { add(p) }
        }
      }
      if let metadata = titles[c].metadata {
        for p in bonus["\(titles[c].kind.rawValue)|\(metadata.providerID)"] ?? [] { add(p) }
      }
      return found
    }
  }
}

/// Personal scores, matches and reasons for every title of a context (spec 4, 5 and 7.4).
struct DiscoveryRanking: Sendable {
  let context: DiscoveryContext
  let scores: [Double]
  let matches: [Int]
  let historySimilarity: [Double]
  /// The positive title most similar to each title, and that similarity.
  let closestPositive: [(index: Int, similarity: Double)?]

  init(_ context: DiscoveryContext) {
    self.context = context
    let neighbours = context.positiveNeighbours()
    var history = [Double](repeating: 0, count: context.count)
    var closest = [(index: Int, similarity: Double)?](repeating: nil, count: context.count)
    for c in 0..<context.count {
      var best = 0.0
      var bestIndex: Int?
      for p in neighbours[c] {
        let value = context.similarity(p, c)
        if value > best
          || (value == best && value > 0
            && bestIndex.map {
              DiscoveryContext.codePointLess(context.titles[p].id, context.titles[$0].id)
            } ?? false)
        {
          best = value
          bestIndex = p
        }
      }
      history[c] = best
      closest[c] = bestIndex.map { ($0, best) }
    }
    historySimilarity = history
    closestPositive = closest
    var scores: [Double] = []
    scores.reserveCapacity(context.count)
    for c in 0..<context.count {
      var score = 0.40 * ((context.taste(c) + 1.0) / 2.0)
      score += 0.30 * history[c]
      score += 0.20 * (context.weighted[c] / 10.0)
      score += 0.10 * context.recency(c)
      if context.jitter {
        score +=
          0.05
          * (Double(DiscoveryContext.jitterValue(context.titles[c].id, seed: context.seed))
            / 1000.0)
      }
      scores.append(score)
    }
    self.scores = scores
    matches = scores.map(Self.match)
  }

  /// `floor(50 + 49·clamp((score − 0.25)/0.5, 0, 1) + 0.5)` (spec 5).
  static func match(_ score: Double) -> Int {
    let x = min(max((score - 0.25) / 0.5, 0.0), 1.0)
    return Int(floor(50.0 + 49.0 * x + 0.5))
  }

  func match(for id: String) -> Int? { context.indexByID[id].map { matches[$0] } }

  /// Weighted rating desc, title key asc, id asc (spec 4.8).
  func tieBreakLess(_ a: Int, _ b: Int) -> Bool {
    let c = context
    if c.weighted[a] != c.weighted[b] { return c.weighted[a] > c.weighted[b] }
    if c.titleKeys[a] != c.titleKeys[b] {
      return DiscoveryContext.codePointLess(c.titleKeys[a], c.titleKeys[b])
    }
    return DiscoveryContext.codePointLess(c.titles[a].id, c.titles[b].id)
  }

  func byPersonalScore(_ offsets: [Int]) -> [Int] {
    offsets.sorted {
      scores[$0] != scores[$1] ? scores[$0] > scores[$1] : tieBreakLess($0, $1)
    }
  }

  // MARK: Reasons (spec 7.4)

  static func oneDecimal(_ value: Double) -> String {
    let tenths = Int(floor(value * 10 + 0.5))
    return "\(tenths / 10).\(tenths % 10)"
  }

  func reason(_ c: Int) -> String {
    let context = context
    if let closest = closestPositive[c],
      closest.similarity >= DiscoveryConstants.reasonMinSimilarity
    {
      let p = closest.index
      let liked = context.thumbs[p] == .up || context.thumbs[p] == .love
      return "Because you \(liked ? "liked" : "watched") \(context.titles[p].displayName)"
    }
    let genres = context.features[c][DiscoveryFamily.genre.rawValue]
    if let best = genres.map({ (context.affinity(.genre, $0), context.genreKeys[$0]) }).min(by: {
      $0.0 != $1.0 ? $0.0 > $1.0 : DiscoveryContext.codePointLess($0.1, $1.1)
    }), best.0 >= 0.5 {
      return "You often watch \(best.1)"
    }
    if let metadata = context.titles[c].metadata, context.weighted[c] >= 7.5 {
      return "Rated \(Self.oneDecimal(metadata.rating)) on TMDB"
    }
    if context.now.timeIntervalSince(context.addedAt[c]) < 14 * DiscoveryConstants.day {
      return "New in your library"
    }
    return "Unwatched in your library"
  }

  // MARK: Rows (spec 7)

  /// Watched or loved titles, not down, by latest activity, then id; at most three.
  func seeds() -> [Int] {
    let c = context
    var candidates: [(activity: Double, index: Int)] = []
    for offset in 0..<c.count where c.thumbs[offset] != .down {
      guard c.watched[offset] || c.thumbs[offset] == .love else { continue }
      let activity = c.latest[offset]?.updated.timeIntervalSince1970 ?? -.infinity
      candidates.append((activity, offset))
    }
    candidates.sort {
      $0.activity != $1.activity
        ? $0.activity > $1.activity
        : DiscoveryContext.codePointLess(c.titles[$0.index].id, c.titles[$1.index].id)
    }
    return candidates.prefix(3).map(\.index)
  }

  func rows(
    rowLength: Int = DiscoveryConstants.rowLength,
    minRowItems: Int = DiscoveryConstants.minRowItems
  ) -> [DiscoveryRow] {
    let c = context
    var used = Set<Int>()
    var result: [DiscoveryRow] = []
    let pool = (0..<c.count).filter { !c.isExcluded($0) }

    @discardableResult
    func emit(_ id: String, _ title: String, _ ordered: [Int]) -> Bool {
      let picked = Array(ordered.lazy.filter { !used.contains($0) }.prefix(rowLength))
      guard picked.count >= minRowItems else { return false }
      used.formUnion(picked)
      result.append(
        DiscoveryRow(
          id: id, title: title,
          items: picked.map {
            .init(index: $0, id: c.titles[$0].id, match: matches[$0], reason: reason($0))
          }))
      return true
    }

    emit("topPicks", "Top Picks for You", byPersonalScore(pool))
    for seed in seeds() {
      var candidates: [(Int, Double)] = []
      for offset in pool where offset != seed {
        let value = c.similarity(seed, offset)
        if value >= DiscoveryConstants.seedMinSimilarity { candidates.append((offset, value)) }
      }
      candidates.sort { $0.1 != $1.1 ? $0.1 > $1.1 : tieBreakLess($0.0, $1.0) }
      let verb = c.thumbs[seed] == .love ? "loved" : "watched"
      emit(
        "because:\(c.titles[seed].id)", "Because you \(verb) \(c.titles[seed].displayName)",
        candidates.map(\.0))
    }
    let liked = c.profile[DiscoveryFamily.genre.rawValue].filter { $0.value > 0 }
      .sorted {
        $0.value != $1.value
          ? $0.value > $1.value
          : DiscoveryContext.codePointLess(c.genreKeys[$0.key], c.genreKeys[$1.key])
      }
    var shown = 0
    for genre in liked {
      if shown == DiscoveryConstants.genreRows { break }
      let members = pool.filter {
        c.features[$0][DiscoveryFamily.genre.rawValue].contains(genre.key)
      }
      if emit(
        "genre:\(c.genreKeys[genre.key])", "\(c.genreDisplay[genre.key]) for You",
        byPersonalScore(members))
      {
        shown += 1
      }
    }
    emit(
      "shortOnTime", "Short on Time",
      byPersonalScore(pool.filter { c.runtime[$0] <= DiscoveryConstants.shortMinutes }))
    return result
  }

  /// Similar library titles for a detail page (spec 7.3). Watched titles are allowed.
  func moreLikeThis(_ id: String, limit: Int = DiscoveryConstants.rowLength) -> [Int] {
    let c = context
    guard let a = c.indexByID[id] else { return [] }
    var candidates: [(Int, Double)] = []
    for offset in 0..<c.count where offset != a && c.titles[offset].id != id {
      guard c.thumbs[offset] != .down, !c.dismissed.contains(c.titles[offset].id) else { continue }
      let value = c.similarity(a, offset)
      if value >= DiscoveryConstants.moreLikeMinSimilarity { candidates.append((offset, value)) }
    }
    candidates.sort { $0.1 != $1.1 ? $0.1 > $1.1 : tieBreakLess($0.0, $1.0) }
    return candidates.prefix(limit).map(\.0)
  }
}
