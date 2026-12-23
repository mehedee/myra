import XCTest

@testable import Myra

/// Discovery v2 on a large synthetic library: runtime budget and post-play rules. Isolated data only.
final class DiscoveryScaleTests: XCTestCase {
  /// 5,000 titles, 600 of them watched or thumbed, with overlapping genres, keywords and people.
  private func library(count: Int) -> ([EntertainmentTitle], EntertainmentPersonalData) {
    let genres = ["Drama", "Comedy", "Thriller", "Science Fiction", "Mystery", "Family", "Horror"]
    var titles: [EntertainmentTitle] = []
    var personal = EntertainmentPersonalData()
    let root = URL(string: "https://media.example/scale/")!
    for n in 0..<count {
      let id = "movie|title \(n)|\(1980 + n % 45)"
      let url = root.appending(path: "\(n).mkv")
      let media = GlobalSearchResult(
        categoryID: UUID(), categoryName: n % 2 == 0 ? "NAS" : "Seedbox", categoryRoot: root,
        entry: DirectoryEntry(name: "Title \(n) 1080p.mkv", url: url, kind: .file),
        relativePath: "\(n).mkv", artworkURL: nil)
      var metadata = EntertainmentMetadata(
        providerID: 10_000 + n, title: "Title \(n)", overview: "", posterURL: nil,
        rating: Double(n % 40) / 5 + 2, voteCount: n % 900, releaseDate: "2001-01-01",
        genres: [genres[n % 7], genres[(n / 7) % 7]], language: "en",
        runtimeMinutes: n % 5 == 0 ? nil : 80 + n % 90)
      metadata.keywords = (0..<8).map {
        EntertainmentKeyword(id: (n * 7 + $0 * 13) % 400, name: "k")
      }
      metadata.cast = (0..<8).map { EntertainmentCastMember(id: (n + $0 * 31) % 1500, name: "c") }
      metadata.directors = [EntertainmentPerson(id: n % 300, name: "d")]
      metadata.tmdbRecommendationIds = (1...20).map { 10_000 + (n + $0 * 17) % count }
      titles.append(
        EntertainmentTitle(
          id: id, name: "Title \(n)", kind: .movie,
          versions: [EntertainmentVersion(media: media, firstDiscovered: .distantPast)],
          metadata: metadata))
      if n % 10 == 0 { personal.watched.insert(id) }
      if n % 50 == 1 { MyraThumbs.write(&personal, id, n % 100 == 1 ? .love : .down) }
      if n % 25 == 3 {
        personal.history[url.absoluteString] = .init(seconds: 600, duration: 6000, updated: .now)
      }
    }
    return (titles, personal)
  }

  func testRankingRowsAndSortStayWithinBudgetForFiveThousandTitles() {
    let (titles, personal) = library(count: 5000)
    let start = Date()
    let ranking = DiscoveryRanking(
      DiscoveryContext(titles: titles, personal: personal, now: .now, jitter: true, seed: 7))
    let rows = ranking.rows()
    let sorted = DiscoveryBrowse.sort(Array(titles.indices), by: .match, ranking: ranking)
    let similar = ranking.moreLikeThis(titles[42].id)
    let elapsed = Date().timeIntervalSince(start)
    XCTAssertFalse(rows.isEmpty)
    XCTAssertEqual(rows.first?.id, "topPicks")
    XCTAssertEqual(sorted.count, 5000)
    XCTAssertFalse(similar.isEmpty)
    // Unoptimised test build on the host: measured 1.48 s on 2026-12-23. The work runs off the
    // main actor; the budget leaves room for slower machines.
    XCTAssertLessThan(elapsed, 5, "ranking 5,000 titles took \(elapsed) s")
    print("Discovery v2 ranking of 5,000 titles took \(String(format: "%.3f", elapsed)) s")
  }

  func testTheIndexedHistorySimilarityEqualsTheFullScan() {
    let (titles, personal) = library(count: 400)
    let context = DiscoveryContext(titles: titles, personal: personal, now: .now)
    let ranking = DiscoveryRanking(context)
    for c in stride(from: 0, to: titles.count, by: 7) {
      var best = 0.0
      for p in context.positive where p != c { best = max(best, context.similarity(p, c)) }
      XCTAssertEqual(ranking.historySimilarity[c], best, "title \(c)")
    }
  }

  func testPostPlayAsksAfterSeventyPercentOrTheEnd() {
    XCTAssertFalse(PostPlayPrompt.qualifies(seconds: 690, duration: 1000, ended: false))
    XCTAssertTrue(PostPlayPrompt.qualifies(seconds: 700, duration: 1000, ended: false))
    XCTAssertFalse(PostPlayPrompt.qualifies(seconds: 700, duration: 0, ended: false))
    XCTAssertTrue(PostPlayPrompt.qualifies(seconds: 0, duration: 0, ended: true))
  }
}
