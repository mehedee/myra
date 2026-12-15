import XCTest

@testable import Myra

final class TonightAndPickTests: XCTestCase {
  private func title(_ name: String, minutes: Int?, resume: (Double, Double)? = nil)
    -> EntertainmentTitle
  {
    var metadata = EntertainmentMetadata(
      providerID: 1, title: name, overview: "", rating: 7, voteCount: 10, genres: [], language: "en"
    )
    metadata.runtimeMinutes = minutes
    let version = SeriesOutlineTests.version(
      "\(name).mkv", season: nil, episode: nil, seconds: resume?.0 ?? 0, duration: resume?.1 ?? 0,
      played: resume == nil ? nil : .now)
    return EntertainmentTitle(
      id: name, name: name, kind: .movie, versions: [version], metadata: metadata)
  }
  private func ranked(_ titles: [EntertainmentTitle]) -> [MyraRecommendation] {
    titles.map { .init(title: $0, score: 1, reasons: []) }
  }

  func testResumeComesFirstAndUsesOnlyWhatIsLeft() {
    let now = Date()
    let resume = title("Resume", minutes: 120, resume: (3600, 7200))
    let plan = TonightPlanner.plan(
      resume: resume, ranked: ranked([resume, title("A", minutes: 90), title("B", minutes: 100)]),
      now: now, finishBy: nil)
    XCTAssertEqual(plan.blocks.map(\.id), ["Resume", "A"])
    XCTAssertEqual(plan.blocks.map(\.minutes), [60, 90])
    XCTAssertEqual(plan.ends, now.addingTimeInterval(150 * 60))
  }

  func testFinishTimeIsNeverExceededAndUnknownRuntimesAreCounted() {
    let now = Date()
    let plan = TonightPlanner.plan(
      resume: nil,
      ranked: ranked([
        title("Long", minutes: 130), title("?", minutes: nil), title("Short", minutes: 45),
      ]),
      now: now, finishBy: now.addingTimeInterval(60 * 60))
    XCTAssertEqual(plan.blocks.map(\.id), ["Short"])
    XCTAssertEqual(plan.unknownRuntime, 1)
  }

  func testNothingFitsNamesTheShortestTitle() {
    let now = Date()
    let plan = TonightPlanner.plan(
      resume: nil, ranked: ranked([title("Long", minutes: 130), title("Less", minutes: 80)]),
      now: now,
      finishBy: now.addingTimeInterval(30 * 60))
    XCTAssertTrue(plan.blocks.isEmpty)
    XCTAssertEqual(plan.blocked?.id, "Less")
  }

  func testSuggestAnotherShowsEveryMatchBeforeRepeating() {
    var session = PickSession(
      scope: "your library", picks: ranked((1...5).map { title("\($0)", minutes: 90) }))
    var seen = [session.current!.id]
    for _ in 0..<4 {
      session.suggestAnother()
      seen.append(session.current!.id)
    }
    XCTAssertEqual(Set(seen).count, 5)
    XCTAssertFalse(session.hasWrapped)
    session.suggestAnother()
    XCTAssertTrue(session.hasWrapped)
    XCTAssertEqual(session.current?.id, seen[0])
  }

  func testNotTonightRemovesTheCurrentPick() {
    var session = PickSession(
      scope: "x", picks: ranked([title("A", minutes: 1), title("B", minutes: 1)]))
    session.dismissCurrent()
    XCTAssertEqual(session.current?.id, "B")
    session.dismissCurrent()
    XCTAssertNil(session.current)
    XCTAssertFalse(session.canSuggestAnother)
  }

  func testTrailerChoiceAndKeySafety() {
    let videos = [
      TrailerCandidate(key: "teaser12345", site: "YouTube", type: "Teaser", official: true),
      TrailerCandidate(key: "fanmade1234", site: "YouTube", type: "Trailer", official: false),
      TrailerCandidate(key: "official123", site: "YouTube", type: "Trailer", official: true),
      TrailerCandidate(key: "\"><script>", site: "YouTube", type: "Trailer", official: true),
    ]
    XCTAssertEqual(
      TrailerCandidate.best(in: videos)?.absoluteString,
      "https://www.youtube.com/watch?v=official123")
    XCTAssertNil(TrailerCandidate.best(in: [videos[3]]))
    XCTAssertEqual(
      TrailerCandidate.youTubeKey(URL(string: "https://youtu.be/official123")!), "official123")
    XCTAssertNil(
      TrailerCandidate.youTubeKey(URL(string: "https://example.com/watch?v=official123")!))
  }

  func testPersonalFactsFollowASeriesToItsNewIdentity() {
    let root = URL(string: "http://library.test/")!
    func file(_ path: String) -> EntertainmentVersion {
      let url = root.appending(path: path)
      return EntertainmentVersion(
        media: GlobalSearchResult(
          categoryID: UUID(), categoryName: "TV", categoryRoot: root,
          entry: DirectoryEntry(name: url.lastPathComponent, url: url, kind: .file),
          relativePath: path, artworkURL: nil),
        firstDiscovered: .distantPast)
    }
    let files = (1...3).map { file("Naruto (TV Series 2002–2007)/Season 1/Naruto - 00\($0).mkv") }
    let titles = EntertainmentGrouping.group(files)
    XCTAssertEqual(titles.count, 1)
    let old = EntertainmentGrouping.filePlacement(
      fileName: files[0].media.entry.name, url: files[0].media.entry.url, correction: nil
    ).key
    var personal = EntertainmentPersonalData()
    personal.watchlist = [old]
    personal.watched = [old]
    personal.titleQualities = [old: "720p"]
    let result = PersonalIdentityMigration.migrate(personal, titles: titles)
    XCTAssertTrue(result.changed)
    XCTAssertEqual(result.data.watchlist, [titles[0].id])
    XCTAssertEqual(result.data.titleQualities, [titles[0].id: "720p"])
    XCTAssertTrue(result.data.watched.isEmpty, "One episode must not mark the series as watched")
    XCTAssertNotNil(result.data.history[files[0].id])
    XCTAssertEqual(result.data.identityVersion, PersonalIdentityMigration.version)
  }
}
