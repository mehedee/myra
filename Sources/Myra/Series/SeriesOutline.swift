import Foundation

/// A whole series laid out for browsing: numbered seasons with their gaps, then Specials, then
/// files that carry no episode number. Pure, so the page, the player and tests share one answer.
struct SeriesOutline: Sendable {
  /// One episode, in the library or known to be missing from it.
  struct Entry: Identifiable, Sendable {
    let season: Int
    let number: Int
    /// Every release of the episode, best first. Empty when the episode is not in the library.
    let versions: [EntertainmentVersion]
    let info: EntertainmentEpisodeInfo?
    /// Position counted from the first episode of the series, when that is known for certain.
    let overall: Int?

    var id: String { "\(season)|\(number)" }
    var isMissing: Bool { versions.isEmpty }
    var name: String { info?.name.flatMap { $0.isEmpty ? nil : $0 } ?? "Episode \(number)" }
    /// The number and name, or only "Episode 7" while the real name is unknown.
    var numberedName: String {
      name == "Episode \(number)" ? name : "\(number). \(name)"
    }
    var code: String { "S\(season) E\(number)" }

    /// The release with playback progress that was used last.
    var played: EntertainmentVersion? {
      versions.filter { $0.lastPlayed != nil }.max {
        ($0.lastPlayed ?? .distantPast) < ($1.lastPlayed ?? .distantPast)
      }
    }
    var isFinished: Bool { played.map(SeriesOutline.isFinished) ?? false }
    /// 0 to 1 while the episode is part way through, otherwise nil.
    var progress: Double? {
      guard let played, !SeriesOutline.isFinished(played), played.progressSeconds >= 5,
        played.duration > 0
      else { return nil }
      return min(1, played.progressSeconds / played.duration)
    }
    var minutesLeft: Int? {
      guard progress != nil, let played else { return nil }
      return max(1, Int(((played.duration - played.progressSeconds) / 60).rounded()))
    }
  }

  struct Season: Identifiable, Sendable {
    /// The TMDB season number; 0 is Specials.
    let number: Int
    let entries: [Entry]

    var id: Int { number }
    var title: String { number == 0 ? "Specials" : "Season \(number)" }
    var available: Int { entries.count { !$0.isMissing } }
    var missing: Int { entries.count - available }
    var isMissing: Bool { available == 0 }
    func watched(all: Bool) -> Int { all ? available : entries.count { $0.isFinished } }
  }

  let seasons: [Season]
  let specials: Season?
  let otherFiles: [EntertainmentVersion]

  /// Seasons longer than this are split into ranges so a list never runs to hundreds of rows.
  static let rangeThreshold = 30
  static let rangeSize = 25
  /// Gaps are only filled while they stay believable; a mis-read number never creates a thousand rows.
  static let maximumGap = 400

  static func isFinished(_ version: EntertainmentVersion) -> Bool {
    version.duration > 0 && version.progressSeconds >= version.duration - 10
  }

  init(title: EntertainmentTitle, today: String = SeriesOutline.day(.now)) {
    self.init(versions: title.versions, metadata: title.metadata, today: today)
  }

  init(
    versions: [EntertainmentVersion], metadata: EntertainmentMetadata?,
    today: String = SeriesOutline.day(.now)
  ) {
    var files: [Int: [Int: [EntertainmentVersion]]] = [:]
    var other: [EntertainmentVersion] = []
    for version in versions {
      guard let episode = version.episode else {
        other.append(version)
        continue
      }
      files[version.season ?? 1, default: [:]][episode, default: []].append(version)
    }
    otherFiles = other

    func info(_ season: Int, _ episode: Int) -> EntertainmentEpisodeInfo? {
      metadata?.episodes?["\(season)|\(episode)"]
    }
    func entry(_ season: Int, _ number: Int, overall: Int?) -> Entry {
      Entry(
        season: season, number: number,
        versions: BestVersionPicker.ranked(files[season]?[number] ?? []),
        info: info(season, number), overall: overall)
    }
    /// Episodes that have not aired yet are not missing.
    func aired(_ season: Int, _ number: Int) -> Bool {
      guard let date = info(season, number)?.airDate, !date.isEmpty else { return true }
      return date <= today
    }

    var result: [Season] = []
    var countedBefore: Int? = 0
    var previousMaximum = 0
    let numbered = files.keys.filter { $0 > 0 }
    if let last = numbered.max(), last <= 200 {
      for season in 1...last {
        let present = files[season].map { Set($0.keys) } ?? []
        let known = metadata?.seasonCounts?["\(season)"]
        var numbers = present
        var absolute = false
        if let low = present.min(), let high = present.max() {
          // Files numbered through the whole run ("0958") continue from the previous season.
          absolute = season > 1 && low > max(previousMaximum, 1) && low > (known ?? 0)
          let first = absolute ? low : min(low, 1)
          let end = absolute ? high : max(high, known ?? high)
          if end - first < Self.maximumGap || end - first < present.count * 2 {
            numbers.formUnion((first...end).filter { aired(season, $0) })
          }
          previousMaximum = max(previousMaximum, high)
        } else if let known, known > 0, known <= Self.maximumGap {
          numbers = Set((1...known).filter { aired(season, $0) })
        }
        let offset = countedBefore
        result.append(
          Season(
            number: season,
            entries: numbers.sorted().map { number in
              entry(
                season, number,
                overall: absolute ? number : (last > 1 ? offset.map { $0 + number } : nil))
            }))
        // Overall numbers stay certain only while every earlier season's length is known.
        countedBefore = absolute ? nil : known.flatMap { count in countedBefore.map { $0 + count } }
      }
    }
    seasons = result
    specials = files[0].map { episodes in
      Season(number: 0, entries: episodes.keys.sorted().map { entry(0, $0, overall: nil) })
    }
  }

  var isEmpty: Bool { seasons.isEmpty && specials == nil && otherFiles.isEmpty }
  /// Numbered episodes in the library, in order across seasons.
  var playable: [Entry] { seasons.flatMap { $0.entries.filter { !$0.isMissing } } }

  func season(_ number: Int) -> Season? {
    number == 0 ? specials : seasons.first { $0.number == number }
  }

  func entry(containing versionID: String) -> Entry? {
    for season in seasons + [specials].compactMap({ $0 }) {
      if let found = season.entries.first(where: { $0.versions.contains { $0.id == versionID } }) {
        return found
      }
    }
    return nil
  }

  /// The next or previous episode in the library. Gaps are skipped, seasons are crossed, and
  /// Specials never lead into the numbered run.
  func neighbour(of versionID: String, offset: Int) -> Entry? {
    let list: [Entry]
    if let specials,
      specials.entries.contains(where: { $0.versions.contains { $0.id == versionID } })
    {
      list = specials.entries
    } else {
      list = playable
    }
    guard let index = list.firstIndex(where: { $0.versions.contains { $0.id == versionID } }),
      list.indices.contains(index + offset)
    else { return nil }
    return list[index + offset]
  }

  /// What "Resume" or "Play" starts: the unfinished episode watched last, else the one after the
  /// last finished episode, else the first episode in the library.
  var nextUp: Entry? {
    let list = playable
    let latest = list.enumerated().filter { $0.element.played != nil }.max {
      ($0.element.played?.lastPlayed ?? .distantPast)
        < ($1.element.played?.lastPlayed ?? .distantPast)
    }
    if let latest {
      if !latest.element.isFinished { return latest.element }
      if list.indices.contains(latest.offset + 1) { return list[latest.offset + 1] }
      return latest.element
    }
    return list.first ?? specials?.entries.first { !$0.isMissing }
  }

  // MARK: - Ranges

  struct Range: Identifiable, Hashable, Sendable {
    let index: Int
    let first: Int
    let last: Int
    var id: Int { index }
    var title: String { first == last ? "\(first)" : "\(first)–\(last)" }
  }

  /// Ranges of 25 for a long season; empty when the season is short enough to list whole.
  static func ranges(_ season: Season) -> [Range] {
    guard season.entries.count > rangeThreshold else { return [] }
    return stride(from: 0, to: season.entries.count, by: rangeSize).enumerated().map {
      index, start in
      let end = min(season.entries.count, start + rangeSize) - 1
      return Range(
        index: index, first: season.entries[start].number, last: season.entries[end].number)
    }
  }

  static func entries(_ season: Season, range: Int) -> [Entry] {
    guard season.entries.count > rangeThreshold else { return season.entries }
    let start = min(max(0, range), (season.entries.count - 1) / rangeSize) * rangeSize
    return Array(season.entries[start..<min(season.entries.count, start + rangeSize)])
  }

  static func rangeIndex(of number: Int, in season: Season) -> Int {
    guard season.entries.count > rangeThreshold,
      let offset = season.entries.firstIndex(where: { $0.number == number })
    else { return 0 }
    return offset / rangeSize
  }

  // MARK: - Go to Episode

  /// Finds an episode from "S14E3", "14x3" or a bare number. A bare number matches the count from
  /// the start of the series when it is known, otherwise an episode number in the current season.
  func find(_ text: String, currentSeason: Int) -> Entry? {
    let query = text.trimmingCharacters(in: .whitespaces).lowercased()
    if let match = query.wholeMatch(of: /s?\s*(\d{1,3})\s*(?:e|x|ep|episode)\s*(\d{1,4})/),
      let season = Int(match.1), let number = Int(match.2)
    {
      return self.season(season)?.entries.first { $0.number == number }
    }
    guard let number = Int(query), number > 0 else { return nil }
    if let current = season(currentSeason)?.entries.first(where: { $0.number == number }),
      number <= Self.rangeThreshold || seasons.count == 1
    {
      return current
    }
    let all = seasons.flatMap(\.entries)
    return all.first { $0.overall == number }
      ?? season(currentSeason)?.entries.first { $0.number == number }
      ?? {
        let matches = all.filter { $0.number == number }
        return matches.count == 1 ? matches[0] : nil
      }()
  }

  static func day(_ date: Date) -> String {
    let parts = Calendar.current.dateComponents([.year, .month, .day], from: date)
    return String(format: "%04d-%02d-%02d", parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
  }
}
