import XCTest

@testable import Myra

final class SeriesOutlineTests: XCTestCase {
  static func version(
    _ name: String, season: Int?, episode: Int?, size: Int64? = nil, seconds: Double = 0,
    duration: Double = 0, played: Date? = nil
  ) -> EntertainmentVersion {
    let root = URL(string: "http://library.test/")!
    let url = root.appending(path: name)
    return EntertainmentVersion(
      media: GlobalSearchResult(
        categoryID: UUID(), categoryName: "Test", categoryRoot: root,
        entry: DirectoryEntry(name: name, url: url, kind: .file, size: size), relativePath: name,
        artworkURL: nil),
      firstDiscovered: .distantPast, progressSeconds: seconds, duration: duration,
      lastPlayed: played, season: season, episode: episode)
  }

  private func series(_ seasons: [Int: ClosedRange<Int>]) -> [EntertainmentVersion] {
    seasons.flatMap { season, range in
      range.map { Self.version("S\(season)E\($0).mkv", season: season, episode: $0) }
    }
  }

  func testTwentyTwoSeasonsStayInOrderWithSpecialsLast() {
    var files = series(Dictionary(uniqueKeysWithValues: (1...22).map { ($0, 1...24) }))
    files.append(Self.version("S0E1.mkv", season: 0, episode: 1))
    files.append(Self.version("Interview.mkv", season: nil, episode: nil))
    let outline = SeriesOutline(versions: files, metadata: nil)
    XCTAssertEqual(outline.seasons.map(\.number), Array(1...22))
    XCTAssertEqual(outline.specials?.entries.count, 1)
    XCTAssertEqual(outline.otherFiles.count, 1)
  }

  func testMissingEpisodesAndSeasonsAreShownNotRenumbered() {
    let files = series([1: 1...2, 3: 1...1]) + [Self.version("S1E5.mkv", season: 1, episode: 5)]
    let outline = SeriesOutline(versions: files, metadata: nil)
    XCTAssertEqual(outline.season(1)?.entries.map(\.number), [1, 2, 3, 4, 5])
    XCTAssertEqual(outline.season(1)?.missing, 2)
    XCTAssertEqual(outline.season(2)?.isMissing, true)
  }

  func testNextSkipsGapsAndCrossesSeasons() {
    let files =
      series([1: 1...2, 3: 1...1]) + [
        Self.version("S1E5.mkv", season: 1, episode: 5),
        Self.version("S0E1.mkv", season: 0, episode: 1),
      ]
    let outline = SeriesOutline(versions: files, metadata: nil)
    let second = outline.season(1)!.entries[1].versions[0].id
    let next = outline.neighbour(of: second, offset: 1)
    XCTAssertEqual(next?.code, "S1 E5")
    XCTAssertEqual(outline.neighbour(of: next!.versions[0].id, offset: 1)?.code, "S3 E1")
    let last = outline.season(3)!.entries[0].versions[0].id
    XCTAssertNil(outline.neighbour(of: last, offset: 1))
    XCTAssertNil(outline.neighbour(of: outline.specials!.entries[0].versions[0].id, offset: 1))
  }

  func testAbsoluteNumbersContinueFromThePreviousSeason() {
    let outline = SeriesOutline(
      versions: series([1: 1...61, 2: 62...77, 21: 892...1088]), metadata: nil)
    XCTAssertEqual(outline.season(2)?.entries.first?.number, 62)
    XCTAssertEqual(outline.season(21)?.entries.count, 197)
    XCTAssertEqual(outline.find("958", currentSeason: 1)?.code, "S21 E958")
  }

  func testLongSeasonsUseRangesOfTwentyFive() {
    let outline = SeriesOutline(versions: series([1: 1...57]), metadata: nil)
    let season = outline.season(1)!
    XCTAssertEqual(SeriesOutline.ranges(season).map(\.title), ["1–25", "26–50", "51–57"])
    XCTAssertEqual(SeriesOutline.entries(season, range: 2).first?.number, 51)
    XCTAssertEqual(SeriesOutline.rangeIndex(of: 50, in: season), 1)
    XCTAssertTrue(
      SeriesOutline.ranges(SeriesOutline(versions: series([1: 1...30]), metadata: nil).season(1)!)
        .isEmpty)
  }

  func testGoToEpisodeUnderstandsCommonForms() {
    let outline = SeriesOutline(versions: series([1: 1...13, 14: 1...22]), metadata: nil)
    for text in ["S14E3", "s14 e3", "14x3", "14x03"] {
      XCTAssertEqual(outline.find(text, currentSeason: 1)?.code, "S14 E3", text)
    }
    XCTAssertEqual(outline.find("9", currentSeason: 14)?.code, "S14 E9")
    XCTAssertNil(outline.find("S30E1", currentSeason: 1))
    XCTAssertNil(outline.find("hello", currentSeason: 1))
  }

  func testNextUpFollowsTheLastEpisodeWatched() {
    let now = Date()
    let files = [
      Self.version("1.mkv", season: 1, episode: 1, seconds: 1200, duration: 1200, played: now),
      Self.version("2.mkv", season: 1, episode: 2),
    ]
    XCTAssertEqual(SeriesOutline(versions: files, metadata: nil).nextUp?.number, 2)
    let half = [
      Self.version("1.mkv", season: 1, episode: 1, seconds: 600, duration: 1200, played: now),
      Self.version("2.mkv", season: 1, episode: 2),
    ]
    let next = SeriesOutline(versions: half, metadata: nil).nextUp
    XCTAssertEqual(next?.number, 1)
    XCTAssertEqual(next?.minutesLeft, 10)
  }

  func testUnairedEpisodesAreNotMissing() {
    var metadata = EntertainmentMetadata(
      providerID: 1, title: "Show", overview: "", rating: 0, voteCount: 0, genres: [],
      language: "en")
    metadata.seasonCounts = ["1": 4]
    metadata.episodes = ["1|4": .init(name: "Finale", airDate: "2999-01-01")]
    let outline = SeriesOutline(versions: series([1: 1...2]), metadata: metadata)
    XCTAssertEqual(outline.season(1)?.entries.map(\.number), [1, 2, 3])
  }

  func testReleasesRankByResolutionThenSmallestKnownSize() {
    let files = [
      Self.version("Film.mkv", season: nil, episode: nil, size: 10),
      Self.version("Film.1080p.big.mkv", season: nil, episode: nil, size: 9),
      Self.version("Film.1080p.unknown.mkv", season: nil, episode: nil),
      Self.version("Film.1080p.small.mkv", season: nil, episode: nil, size: 3),
      Self.version("Film.2160p.mkv", season: nil, episode: nil, size: 40),
    ]
    XCTAssertEqual(
      BestVersionPicker.ranked(files).map(\.media.entry.name),
      [
        "Film.2160p.mkv", "Film.1080p.small.mkv", "Film.1080p.big.mkv", "Film.1080p.unknown.mkv",
        "Film.mkv",
      ])
  }
}
