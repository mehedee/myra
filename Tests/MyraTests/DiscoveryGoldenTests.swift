import XCTest

@testable import Myra

/// Golden tests against the shared Discovery v2 fixtures (`docs/discovery-v2`). The same
/// `cases.json` is checked by `reference.py`, the Android TV port and the desktop port.
/// Regenerate nothing here: run `python3 -I docs/discovery-v2/reference.py
/// Tests/MyraTests/Fixtures/discovery-v2 --check` to confirm the fixtures themselves.
enum DiscoveryFixtures {
  static let directory = URL(fileURLWithPath: #filePath)
    .deletingLastPathComponent()
    .appending(path: "Fixtures/discovery-v2")

  struct Library: Decodable { var titles: [Title] }
  struct Title: Decodable {
    var id: String
    var kind: String
    var name: String
    var addedAt: Date
    var versions: [Version]
    var metadata: Metadata?
  }
  struct Version: Decodable {
    var quality: String
    var source: String
  }
  struct Metadata: Decodable {
    var tmdbId: Int
    var title: String
    var overview: String
    var tagline: String?
    var certification: String?
    var rating: Double
    var voteCount: Int
    var releaseDate: String?
    var language: String
    var runtimeMinutes: Int?
    var genres: [String]
    var keywords: [EntertainmentKeyword]
    var directors: [EntertainmentPerson]
    var cast: [EntertainmentCastMember]
    var trailerKey: String?
    var tmdbRecommendationIds: [Int]
    var tmdbSimilarIds: [Int]
  }
  struct Personal: Decodable {
    struct History: Decodable {
      var titleId: String
      var updated: Date
      var seconds: Double
      var duration: Double
    }
    struct Feedback: Decodable {
      var liked: [String]
      var disliked: [String]
      var dismissed: [String: Date]
    }
    var now: Date
    var watched: [String]
    var history: [History]
    var thumbs: [String: String]
    var recommendationFeedback: Feedback
    var ratings: [String: Int]
    var notes: [String: String]
  }

  static var decoder: JSONDecoder {
    let decoder = JSONDecoder()
    decoder.dateDecodingStrategy = .iso8601
    return decoder
  }

  static func fileURL(_ titleID: String, _ offset: Int) -> URL {
    URL(string: "https://media.example/discovery/\(titleID)/\(offset).mkv")!
  }

  static func titles() throws -> [EntertainmentTitle] {
    let library = try decoder.decode(
      Library.self, from: Data(contentsOf: directory.appending(path: "library.json")))
    return library.titles.map { fixture in
      let versions = fixture.versions.enumerated().map { offset, version in
        let url = fileURL(fixture.id, offset)
        let token = version.quality == "SD" ? "" : " \(version.quality)"
        let media = GlobalSearchResult(
          categoryID: UUID(), categoryName: version.source,
          categoryRoot: URL(string: "https://media.example/")!,
          entry: DirectoryEntry(name: "\(fixture.name)\(token).mkv", url: url, kind: .file),
          relativePath: "\(fixture.id)/\(offset).mkv", artworkURL: nil)
        return EntertainmentVersion(media: media, firstDiscovered: fixture.addedAt)
      }
      let metadata = fixture.metadata.map { m in
        var value = EntertainmentMetadata(
          providerID: m.tmdbId, title: m.title, overview: m.overview, posterURL: nil,
          rating: m.rating, voteCount: m.voteCount, releaseDate: m.releaseDate, genres: m.genres,
          language: m.language, runtimeMinutes: m.runtimeMinutes)
        value.tagline = m.tagline
        value.certification = m.certification
        value.keywords = m.keywords
        value.directors = m.directors
        value.cast = m.cast
        value.trailerKey = m.trailerKey
        value.tmdbRecommendationIds = m.tmdbRecommendationIds
        value.tmdbSimilarIds = m.tmdbSimilarIds
        return value
      }
      return EntertainmentTitle(
        id: fixture.id, name: fixture.name, kind: fixture.kind == "movie" ? .movie : .series,
        versions: versions, metadata: metadata)
    }
  }

  static func personal() throws -> (EntertainmentPersonalData, Date) {
    let fixture = try decoder.decode(
      Personal.self, from: Data(contentsOf: directory.appending(path: "personal.json")))
    var data = EntertainmentPersonalData()
    data.watched = Set(fixture.watched)
    for record in fixture.history {
      data.history[fileURL(record.titleId, 0).absoluteString] = EntertainmentPlaybackRecord(
        seconds: record.seconds, duration: record.duration, updated: record.updated)
    }
    data.thumbs = fixture.thumbs
    data.recommendationFeedback = MyraRecommendationFeedback(
      liked: Set(fixture.recommendationFeedback.liked),
      disliked: Set(fixture.recommendationFeedback.disliked),
      dismissed: fixture.recommendationFeedback.dismissed)
    data.ratings = fixture.ratings
    data.notes = fixture.notes
    return (data, fixture.now)
  }

  static func cases() throws -> [String: Any] {
    let data = try Data(contentsOf: directory.appending(path: "cases.json"))
    return try JSONSerialization.jsonObject(with: data) as! [String: Any]
  }
}

final class DiscoveryGoldenTests: XCTestCase {
  private var titles: [EntertainmentTitle] = []
  private var personal = EntertainmentPersonalData()
  private var now = Date()
  private var cases: [String: Any] = [:]
  private var context: DiscoveryContext!
  private var ranking: DiscoveryRanking!
  private let tolerance = 0.00005 + 1e-12

  override func setUpWithError() throws {
    titles = try DiscoveryFixtures.titles()
    (personal, now) = try DiscoveryFixtures.personal()
    cases = try DiscoveryFixtures.cases()
    XCTAssertEqual(cases["fixtureVersion"] as? Int, 1)
    XCTAssertEqual(cases["jitter"] as? Bool, false)
    context = DiscoveryContext(titles: titles, personal: personal, now: now)
    ranking = DiscoveryRanking(context)
  }

  private func list(_ key: String) -> [[String: Any]] { cases[key] as! [[String: Any]] }
  private func ids(_ offsets: [Int]) -> [String] { offsets.map { titles[$0].id } }

  func testEffectiveThumbsDismissalsWatchedAndExclusions() {
    let expected = cases["effectiveThumbs"] as! [String: String]
    var actual: [String: String] = [:]
    for (offset, thumb) in context.thumbs.enumerated() {
      if let thumb { actual[titles[offset].id] = thumb.rawValue }
    }
    XCTAssertEqual(actual, expected)
    XCTAssertEqual(context.dismissed.sorted(), cases["activeDismissals"] as! [String])
    XCTAssertEqual(
      titles.indices.filter { context.watched[$0] }.map { titles[$0].id }.sorted(),
      cases["effectiveWatched"] as! [String])
    XCTAssertEqual(
      titles.indices.filter { context.isExcluded($0) }.map { titles[$0].id }.sorted(),
      cases["excluded"] as! [String])
  }

  func testTasteProfileAndAffinity() {
    let expected = cases["tasteProfile"] as! [String: Double]
    var actual: [String: Double] = [:]
    for family in DiscoveryFamily.allCases {
      for (feature, value) in context.profile[family.rawValue] {
        let name = family == .genre ? context.genreKeys[feature] : String(feature)
        actual["\(family.name):\(name)"] = value
      }
    }
    XCTAssertEqual(Set(actual.keys), Set(expected.keys))
    for (key, value) in expected {
      XCTAssertEqual(actual[key] ?? .nan, value, accuracy: tolerance, key)
    }
    for item in list("tasteAffinity") {
      let id = item["id"] as! String
      XCTAssertEqual(
        context.taste(context.indexByID[id]!), item["value"] as! Double, accuracy: tolerance, id)
    }
  }

  func testSimilarityPairs() {
    for item in list("similarity") {
      let a = item["a"] as! String
      let b = item["b"] as! String
      XCTAssertEqual(
        context.similarity(a, b)!, item["value"] as! Double, accuracy: tolerance, "\(a)→\(b)")
    }
  }

  func testPersonalScoreAndMatchForEveryTitle() {
    let expected = list("personalScore")
    XCTAssertEqual(expected.count, titles.count)
    for item in expected {
      let id = item["id"] as! String
      let offset = context.indexByID[id]!
      XCTAssertEqual(ranking.scores[offset], item["score"] as! Double, accuracy: tolerance, id)
      XCTAssertEqual(ranking.matches[offset], item["match"] as! Int, id)
    }
  }

  func testSeedsAndRowsForEveryParameterSet() {
    XCTAssertEqual(ids(ranking.seeds()), cases["seeds"] as! [String])
    for set in list("rows") {
      let length = set["rowLength"] as! Int
      let minimum = set["minRowItems"] as! Int
      let expected = set["rows"] as! [[String: Any]]
      let actual = ranking.rows(rowLength: length, minRowItems: minimum)
      XCTAssertEqual(actual.map(\.id), expected.map { $0["id"] as! String }, "\(length)/\(minimum)")
      for (row, wanted) in zip(actual, expected) {
        XCTAssertEqual(row.title, wanted["title"] as! String)
        let items = wanted["items"] as! [[String: Any]]
        XCTAssertEqual(row.items.map(\.id), items.map { $0["id"] as! String }, row.id)
        XCTAssertEqual(row.items.map(\.match), items.map { $0["match"] as! Int }, row.id)
        XCTAssertEqual(row.items.map(\.reason), items.map { $0["reason"] as! String }, row.id)
      }
    }
  }

  func testMoreLikeThis() {
    for item in list("moreLikeThis") {
      let id = item["id"] as! String
      XCTAssertEqual(ids(ranking.moreLikeThis(id)), item["items"] as! [String], id)
    }
  }

  func testMoodPicksUseTheV1ScorerWithV2Inputs() {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(identifier: "UTC")!
    for item in list("moodPicks") {
      let mood = MyraMood(rawValue: item["mood"] as! String)!
      let context = MyraViewingContext(
        date: now, calendar: calendar, mood: mood,
        availableMinutes: item["availableMinutes"] as? Int,
        seed: UInt64(item["seed"] as! Int), jitter: false)
      let picks = MyraRecommender.recommend(
        titles: titles, personal: personal, context: context, discovery: self.context)
      let expected = item["items"] as! [[String: Any]]
      XCTAssertEqual(picks.map(\.id), expected.map { $0["id"] as! String }, mood.rawValue)
      for (pick, wanted) in zip(picks, expected) {
        XCTAssertEqual(pick.score, wanted["score"] as! Double, accuracy: tolerance, pick.id)
      }
    }
  }

  func testSortsInBothDirections() {
    let all = Array(titles.indices)
    for item in list("sorts") {
      let key = DiscoverySortKey(rawValue: item["key"] as! String)!
      let reverse = item["reverse"] as! Bool
      XCTAssertEqual(
        ids(DiscoveryBrowse.sort(all, by: key, reverse: reverse, ranking: ranking)),
        item["ids"] as! [String], "\(key) reverse \(reverse)")
    }
  }

  func testFiltersKeepOrderThenSort() {
    for item in list("filters") {
      let raw = item["filter"] as! [String: Any]
      var filter = DiscoveryFilter()
      filter.kinds = Set(
        (raw["kind"] as? [String] ?? []).map { $0 == "movie" ? EntertainmentKind.movie : .series })
      filter.genres = Set(raw["genre"] as? [String] ?? [])
      filter.languages = Set(raw["language"] as? [String] ?? [])
      filter.yearFrom = raw["yearFrom"] as? Int
      filter.yearTo = raw["yearTo"] as? Int
      filter.qualities = Set(raw["quality"] as? [String] ?? [])
      filter.sources = Set(raw["source"] as? [String] ?? [])
      filter.runtimeMin = raw["runtimeMin"] as? Int
      filter.runtimeMax = raw["runtimeMax"] as? Int
      filter.minRating = raw["minRating"] as? Double
      filter.unwatchedOnly = raw["unwatchedOnly"] as? Bool ?? false
      let kept = DiscoveryBrowse.filter(Array(titles.indices), filter, context: context)
      let key = DiscoverySortKey(rawValue: item["sort"] as! String)!
      XCTAssertEqual(
        ids(DiscoveryBrowse.sort(kept, by: key, ranking: ranking)), item["ids"] as! [String],
        item["name"] as! String)
    }
  }

  func testJitterVectorsAndTrailerURLs() {
    for item in list("jitterVectors") {
      XCTAssertEqual(
        DiscoveryContext.jitterValue(item["id"] as! String, seed: UInt64(item["seed"] as! Int)),
        item["value"] as! Int)
    }
    for item in list("trailerUrls") {
      let title = titles.first { $0.id == item["id"] as! String }!
      XCTAssertEqual(title.metadata?.trailerWebURL?.absoluteString, item["web"] as? String)
    }
  }

  func testJitterAddsAtMostFivePointsAndRollsAtFiveInTheMorning() {
    let seed: UInt64 = 20_444
    let jittered = DiscoveryRanking(
      DiscoveryContext(titles: titles, personal: personal, now: now, jitter: true, seed: seed))
    for offset in titles.indices {
      let added = jittered.scores[offset] - ranking.scores[offset]
      XCTAssertEqual(
        added, 0.05 * Double(DiscoveryContext.jitterValue(titles[offset].id, seed: seed)) / 1000,
        accuracy: 1e-12)
    }
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(identifier: "UTC")!
    let evening = calendar.date(from: DateComponents(year: 2026, month: 12, day: 20, hour: 23))!
    let lateNight = calendar.date(from: DateComponents(year: 2026, month: 12, day: 21, hour: 4))!
    let morning = calendar.date(from: DateComponents(year: 2026, month: 12, day: 21, hour: 6))!
    XCTAssertEqual(
      DiscoveryContext.eveningSeed(now: evening, calendar: calendar),
      DiscoveryContext.eveningSeed(now: lateNight, calendar: calendar))
    XCTAssertEqual(
      DiscoveryContext.eveningSeed(now: morning, calendar: calendar),
      DiscoveryContext.eveningSeed(now: evening, calendar: calendar) + 1)
    // 2026-12-20 is epoch day 20807.
    XCTAssertEqual(DiscoveryContext.eveningSeed(now: evening, calendar: calendar), 20_807)
  }
}
