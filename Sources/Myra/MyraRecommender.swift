import Foundation

/// Mood presets offered on Home. Each maps to deterministic genre and runtime rules so
/// recommendations work without a language model.
enum MyraMood: String, Codable, CaseIterable, Identifiable, Sendable {
  case cosy, thrilling, funny, mindBending, feelGood, short, background, learn

  var id: String { rawValue }
  var title: String {
    switch self {
    case .cosy: "Cosy"
    case .thrilling: "Thrilling"
    case .funny: "Funny"
    case .mindBending: "Mind-bending"
    case .feelGood: "Feel-good"
    case .short: "Something short"
    case .background: "Background"
    case .learn: "Learn something"
    }
  }

  var preferredGenres: Set<String> {
    switch self {
    case .cosy: ["family", "animation", "romance", "comedy"]
    case .thrilling: ["thriller", "action", "crime", "horror", "adventure"]
    case .funny: ["comedy", "animation"]
    case .mindBending: ["science fiction", "mystery", "thriller", "fantasy"]
    case .feelGood: ["comedy", "family", "romance", "music", "adventure"]
    case .short: []
    case .background: ["comedy", "documentary", "reality", "animation"]
    case .learn: ["documentary", "history"]
    }
  }

  var avoidedGenres: Set<String> {
    switch self {
    case .cosy, .feelGood: ["horror", "war", "thriller"]
    case .funny: ["horror", "war"]
    case .background: ["mystery", "thriller"]
    default: []
    }
  }

  var keywords: [String] {
    switch self {
    case .cosy: ["heartwarming", "gentle", "charming", "friendship", "holiday"]
    case .thrilling: ["chase", "heist", "survival", "suspense", "escape"]
    case .funny: ["comedy", "hilarious", "satire", "quirky"]
    case .mindBending: ["time", "reality", "memory", "twist", "dimension"]
    case .feelGood: ["uplifting", "joy", "dream", "family", "friendship"]
    case .short, .background: []
    case .learn: ["true story", "history", "nature", "science", "biography"]
    }
  }

  var maximumMinutes: Int? { self == .short ? 95 : nil }
}

enum MyraDayPart: String, Sendable {
  case morning, afternoon, evening, lateNight

  init(date: Date, calendar: Calendar) {
    switch calendar.component(.hour, from: date) {
    case 5..<12: self = .morning
    case 12..<17: self = .afternoon
    case 17..<22: self = .evening
    default: self = .lateNight
    }
  }

  var title: String {
    switch self {
    case .morning: "morning"
    case .afternoon: "afternoon"
    case .evening: "evening"
    case .lateNight: "late night"
    }
  }
}

/// Everything the recommender knows about the moment. All values are local; nothing here
/// is sent to a model unless a caller explicitly asks for generated reasons.
struct MyraViewingContext: Sendable {
  var date: Date = .now
  var calendar: Calendar = .current
  var mood: MyraMood?
  /// Explicit minutes the user has. When nil, a budget is inferred from the time of day.
  var availableMinutes: Int?
  var avoidGenres: Set<String> = []
  var languages: Set<String> = []
  var kind: EntertainmentKind?
  var liked: Set<String> = []
  var disliked: Set<String> = []
  /// Titles dismissed with "Not tonight"; excluded for this context only.
  var dismissed: Set<String> = []
  /// Cached interpretive mood tags per title ID (from background tagging), lower-cased.
  var moodTags: [String: [String]] = [:]
  /// Varies novelty jitter so "Another" can rotate results deterministically.
  var seed: UInt64 = 0
  /// Adds the novelty term. Off in the shared fixtures, where the term is 0.
  var jitter = true

  var dayPart: MyraDayPart { MyraDayPart(date: date, calendar: calendar) }
  var isWeekend: Bool { calendar.isDateInWeekend(date) }

  /// The explicit budget, else a conservative guess: weeknight late nights are short.
  var effectiveMinutes: (minutes: Int, explicit: Bool)? {
    if let availableMinutes, availableMinutes > 0 { return (availableMinutes, true) }
    if let moodLimit = mood?.maximumMinutes { return (moodLimit, true) }
    switch (dayPart, isWeekend) {
    case (.lateNight, false): return (110, false)
    case (.lateNight, true), (.evening, false): return (160, false)
    default: return nil
    }
  }
}

struct MyraRecommendation: Identifiable, Sendable {
  var title: EntertainmentTitle
  var score: Double
  var reasons: [String]
  var id: String { title.id }
}

enum MyraRecommender {
  /// Mood picks: the six-term v1 scorer with Discovery v2 inputs (spec 4.9). Taste comes from the
  /// v2 profile, runtime is never unknown, and watched, "not for me" and dismissed titles are out.
  static func recommend(
    titles: [EntertainmentTitle], personal: EntertainmentPersonalData,
    context: MyraViewingContext, discovery: DiscoveryContext? = nil, limit: Int = 8
  ) -> [MyraRecommendation] {
    let state =
      discovery
      ?? DiscoveryContext(
        titles: titles, personal: personal, now: context.date, jitter: context.jitter,
        seed: context.seed)
    let budget = context.effectiveMinutes
    let avoided = Set(
      (context.avoidGenres.union(context.mood?.avoidedGenres ?? [])).map { $0.lowercased() })
    let avoidedOnly = Set(context.avoidGenres.map { $0.lowercased() })
    let recentCutoff = context.date.addingTimeInterval(-3 * 86_400)
    var results: [(offset: Int, value: MyraRecommendation)] = []
    for title in titles {
      guard let offset = state.indexByID[title.id] else { continue }
      // Hard constraints are never traded for score.
      if state.isExcluded(offset) || context.disliked.contains(title.id)
        || context.dismissed.contains(title.id)
      {
        continue
      }
      if let kind = context.kind, title.kind != kind { continue }
      if !context.languages.isEmpty,
        !context.languages.contains(title.metadata?.language ?? "")
      {
        continue
      }
      let genres = Set(state.genres(offset))
      if !avoidedOnly.isEmpty, !genres.isDisjoint(with: avoidedOnly) { continue }
      let runtime = state.runtime[offset]
      if let budget, runtime > budget.minutes { continue }

      var reasons: [String] = []
      let mood = moodScore(title: title, genres: genres, context: context)
      if mood >= 0.3, let name = context.mood?.title { reasons.append("Fits \(name.lowercased())") }
      let tasteScore = min(max(state.taste(offset), 0.0), 1.0)
      let genreFeatures = state.features[offset][DiscoveryFamily.genre.rawValue]
      if let best = genreFeatures.max(by: {
        state.affinity(.genre, $0) < state.affinity(.genre, $1)
      }), state.affinity(.genre, best) > 0.5 {
        reasons.append("You often watch \(state.genreKeys[best])")
      }
      var timeFit = 0.7
      if let budget {
        timeFit = 1 - Double(budget.minutes - runtime) / Double(max(budget.minutes, 1)) * 0.6
        reasons.append("\(duration(runtime)) · fits your time")
      }
      let dayFit = dayPartScore(genres: genres, runtime: runtime, part: context.dayPart)
      let rating = min(max((title.metadata?.rating ?? 5) / 10, 0), 1)
      if rating >= 0.8 { reasons.append(String(format: "Rated %.1f", rating * 10)) }
      let novelty =
        context.jitter
        ? Double(DiscoveryContext.jitterValue(title.id, seed: context.seed)) / 1000 : 0

      var score =
        0.35 * mood + 0.2 * tasteScore + 0.15 * timeFit + 0.1 * dayFit + 0.1 * rating
        + 0.1 * novelty
      if !genres.isDisjoint(with: avoided) { score -= 0.5 }
      if let latest = state.latest[offset], latest.updated > recentCutoff,
        !state.isResumable(offset)
      {
        score -= 0.2
      }
      if title.resumeVersion != nil { reasons.insert("Continue where you left off", at: 0) }
      if reasons.isEmpty {
        reasons.append(
          title.latestDiscovered > context.date.addingTimeInterval(-14 * 86_400)
            ? "New in your library" : "Unwatched in your library")
        if rating > 0.6 { reasons.append(String(format: "Rated %.1f", rating * 10)) }
      }
      results.append(
        (offset, .init(title: title, score: score, reasons: Array(reasons.prefix(3)))))
    }
    results.sort { left, right in
      if left.value.score != right.value.score { return left.value.score > right.value.score }
      let a = left.offset
      let b = right.offset
      if state.weighted[a] != state.weighted[b] { return state.weighted[a] > state.weighted[b] }
      if state.titleKeys[a] != state.titleKeys[b] {
        return DiscoveryContext.codePointLess(state.titleKeys[a], state.titleKeys[b])
      }
      return DiscoveryContext.codePointLess(state.titles[a].id, state.titles[b].id)
    }
    return Array(results.prefix(limit).map(\.value))
  }

  /// A short line for the Home banner, e.g. "Friday evening · about 2h 40m free".
  static func headline(for context: MyraViewingContext) -> String {
    let day = context.date.formatted(.dateTime.weekday(.wide))
    guard let budget = context.effectiveMinutes else { return "\(day) \(context.dayPart.title)" }
    return "\(day) \(context.dayPart.title) · about \(duration(budget.minutes)) free"
  }

  static func duration(_ minutes: Int) -> String {
    minutes >= 60 ? "\(minutes / 60)h \(minutes % 60)m" : "\(minutes)m"
  }

  private static func moodScore(
    title: EntertainmentTitle, genres: Set<String>, context: MyraViewingContext
  ) -> Double {
    guard let mood = context.mood else { return 0.5 }
    if mood == .short { return 0.7 }
    let preferred = mood.preferredGenres
    let genreMatch =
      preferred.isEmpty ? 0 : min(Double(genres.intersection(preferred).count), 2) / 2
    let tags = context.moodTags[title.id] ?? []
    let tagMatch =
      tags.contains { $0 == mood.rawValue.lowercased() || $0 == mood.title.lowercased() } ? 1.0 : 0
    let overview = (title.metadata?.overview ?? "").lowercased()
    // A TMDB keyword equal to a mood word counts as well (spec 4.9).
    let names = Set((title.metadata?.keywords ?? []).map { $0.name.lowercased() })
    let keywordMatch =
      mood.keywords.contains { overview.contains($0) || names.contains($0) } ? 1.0 : 0
    return min(0.6 * genreMatch + 0.3 * tagMatch + 0.2 * keywordMatch, 1)
  }

  private static func dayPartScore(genres: Set<String>, runtime: Int, part: MyraDayPart) -> Double {
    let heavy: Set<String> = ["horror", "war", "drama", "thriller"]
    let light: Set<String> = ["comedy", "animation", "family", "documentary"]
    switch part {
    case .morning, .afternoon:
      return genres.isDisjoint(with: light) ? (genres.isDisjoint(with: heavy) ? 0.5 : 0.3) : 0.9
    case .evening:
      return 0.7
    case .lateNight:
      var score = genres.isDisjoint(with: heavy) ? 0.6 : 0.8
      if runtime > 130 { score -= 0.3 }
      return score
    }
  }
}
