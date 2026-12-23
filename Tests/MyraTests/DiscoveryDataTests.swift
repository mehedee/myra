import XCTest

@testable import Myra

/// Discovery v2 personal data, rollback safety and TMDB parsing. Isolated temporary profiles only;
/// nothing here reads the real profile or the network.
@MainActor
final class DiscoveryDataTests: XCTestCase {
  private var folder: URL!

  override func setUp() {
    folder = FileManager.default.temporaryDirectory.appending(path: "Myra-discovery-\(UUID())")
  }

  override func tearDown() {
    try? FileManager.default.removeItem(at: folder)
  }

  private var profile: URL { folder.appending(path: "EntertainmentPersonal.json") }
  private var sidecar: URL { DiscoveryPersonalFile.url(besides: profile) }
  private var backup: URL { DiscoveryPersonalFile.backupURL(for: profile) }

  private func store() -> EntertainmentStore {
    EntertainmentStore(
      library: LibraryController(), storageURL: profile, automaticEnrichment: false)
  }

  private func json(_ url: URL) throws -> [String: Any] {
    try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
  }

  /// The profile as Myra 5.1.1 wrote it: watched, a like and stars.
  private func writeOlderProfile() throws -> Data {
    var data = EntertainmentPersonalData()
    data.watched = ["movie|arrival|2016"]
    data.recommendationFeedback = .init(liked: ["movie|zodiac|2007"])
    data.ratings = ["movie|arrival|2016": 5]
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    let bytes = try JSONEncoder().encode(data)
    try bytes.write(to: profile)
    return bytes
  }

  func testThumbsLiveInTheSidecarAndTheProfileKeepsOnlyKeysOlderVersionsKnow() throws {
    _ = try writeOlderProfile()
    let store = store()
    store.setThumb("series|dark|2017", .love)
    store.setThumb("movie|hereditary|2018", .down)

    let saved = try json(profile)
    XCTAssertNil(saved["thumbs"], "an older version would drop it on its next save")
    let feedback = try XCTUnwrap(saved["recommendationFeedback"] as? [String: Any])
    XCTAssertEqual(
      Set(feedback["liked"] as? [String] ?? []), ["movie|zodiac|2007", "series|dark|2017"])
    XCTAssertEqual(feedback["disliked"] as? [String], ["movie|hereditary|2018"])
    // Ratings, notes, watched and the schema version are never rewritten.
    XCTAssertEqual(saved["ratings"] as? [String: Int], ["movie|arrival|2016": 5])
    XCTAssertEqual(saved["schemaVersion"] as? Int, 1)
    XCTAssertEqual(
      try json(sidecar)["thumbs"] as? [String: String],
      ["series|dark|2017": "love", "movie|hereditary|2018": "down"])

    // The profile still decodes as an older version reads it, and a reopen finds the thumbs.
    XCTAssertNoThrow(
      try JSONDecoder().decode(EntertainmentPersonalData.self, from: Data(contentsOf: profile)))
    let reopened = self.store()
    XCTAssertEqual(reopened.thumb(for: "series|dark|2017"), .love)
    XCTAssertEqual(reopened.thumb(for: "movie|hereditary|2018"), .down)
  }

  func testTheOneTimeBackupIsTheUntouchedProfileAndIsWrittenOnce() throws {
    let original = try writeOlderProfile()
    let store = store()
    store.toggleWatchlist("movie|tenet|2020")
    XCTAssertFalse(FileManager.default.fileExists(atPath: backup.path), "no thumb yet")

    let beforeThumb = try Data(contentsOf: profile)
    store.setThumb("series|dark|2017", .up)
    XCTAssertEqual(try Data(contentsOf: backup), beforeThumb)
    XCTAssertNotEqual(beforeThumb, original, "the watchlist change came first")

    store.setThumb("series|dark|2017", .love)
    store.setThumb("movie|tenet|2020", .down)
    XCTAssertEqual(try Data(contentsOf: backup), beforeThumb, "never rewritten")
    XCTAssertEqual(backup.lastPathComponent, "EntertainmentPersonal.json.pre-discovery-v2.bak")
  }

  func testAThumbChangedByAnOlderVersionGivesWayToLikedAndDisliked() throws {
    _ = try writeOlderProfile()
    store().setThumb("series|dark|2017", .love)
    store().setThumb("movie|tenet|2020", .up)
    // An older version un-likes Dark and saves its profile, unaware of the sidecar.
    var older = try JSONDecoder().decode(
      EntertainmentPersonalData.self, from: Data(contentsOf: profile))
    older.recommendationFeedback?.liked.remove("series|dark|2017")
    older.recommendationFeedback?.disliked.insert("series|dark|2017")
    try JSONEncoder().encode(older).write(to: profile)

    let reopened = store()
    XCTAssertEqual(reopened.thumb(for: "series|dark|2017"), .down, "the older dislike wins")
    XCTAssertNil(reopened.personal.thumbs?["series|dark|2017"])
    XCTAssertEqual(reopened.thumb(for: "movie|tenet|2020"), .up)
  }

  func testEffectiveThumbReadsExplicitThenLegacyThenStars() {
    var data = EntertainmentPersonalData()
    data.ratings = ["a": 5, "b": 4, "c": 3, "d": 2, "e": 1, "f": 5]
    data.recommendationFeedback = .init(liked: ["g"], disliked: ["f"])
    data.thumbs = ["a": "down"]
    XCTAssertEqual(MyraThumbs.effective(data, "a"), .down, "explicit beats five stars")
    XCTAssertEqual(MyraThumbs.effective(data, "b"), .up)
    XCTAssertNil(MyraThumbs.effective(data, "c"))
    XCTAssertEqual(MyraThumbs.effective(data, "d"), .down)
    XCTAssertEqual(MyraThumbs.effective(data, "e"), .down)
    XCTAssertEqual(MyraThumbs.effective(data, "f"), .down, "disliked beats stars")
    XCTAssertEqual(MyraThumbs.effective(data, "g"), .up)
    XCTAssertNil(MyraThumbs.effective(data, "unknown"))

    MyraThumbs.write(&data, "f", nil)
    XCTAssertEqual(MyraThumbs.effective(data, "f"), .love, "clearing lets the stars apply again")
    XCTAssertFalse(data.recommendationFeedback!.disliked.contains("f"))
    XCTAssertEqual(data.ratings?["f"], 5, "stars are never rewritten")
  }

  func testImportMergesThumbsAndThisMacWins() {
    var local = EntertainmentPersonalData()
    MyraThumbs.write(&local, "a", .love)
    var imported = EntertainmentPersonalData()
    MyraThumbs.write(&imported, "a", .down)
    MyraThumbs.write(&imported, "b", .up)
    let merged = EntertainmentStore.mergedPersonal(local: local, imported: imported)
    XCTAssertEqual(merged.thumbs, ["a": "love", "b": "up"])
    XCTAssertEqual(merged.recommendationFeedback?.liked, ["a", "b"])
    XCTAssertEqual(merged.recommendationFeedback?.disliked, [])
  }

  func testThumbsTravelInTheBackupArchive() throws {
    var data = EntertainmentPersonalData()
    MyraThumbs.write(&data, "a", .love)
    let archive = EntertainmentArchive(personal: data, sources: [], appPreferences: nil)
    let restored = try JSONDecoder().decode(
      EntertainmentArchive.self, from: JSONEncoder().encode(archive))
    XCTAssertEqual(restored.personal.thumbs, ["a": "love"])
  }

  func testACorruptSidecarIsKeptAndTheProfileStillOpens() throws {
    _ = try writeOlderProfile()
    try Data("{not json".utf8).write(to: sidecar)
    let store = store()
    XCTAssertTrue(store.personal.watched.contains("movie|arrival|2016"))
    XCTAssertNil(store.errorMessage)
    let names = try FileManager.default.contentsOfDirectory(atPath: folder.path)
    XCTAssertTrue(names.contains { $0.hasPrefix("DiscoveryPersonal.json.corrupt-") })
    store.setThumb("a", .up)
    XCTAssertEqual(try json(sidecar)["thumbs"] as? [String: String], ["a": "up"])
  }

  func testMatchCorrectionsMoveThumbs() {
    var data = EntertainmentPersonalData()
    MyraThumbs.write(&data, "old", .love)
    EntertainmentStore.moveTitleReferences(&data, from: "old", to: "new")
    XCTAssertEqual(data.thumbs, ["new": "love"])
    XCTAssertEqual(data.recommendationFeedback?.liked, ["new"])
  }

  // MARK: - Metadata

  func testMetadataCachedBeforeDiscoveryV2DecodesAndIsQueuedForRefresh() throws {
    let legacy = """
      {"providerID":603,"title":"The Matrix","overview":"","rating":8.2,"voteCount":20000,
       "genres":["Action"],"language":"en","trailerURL":"https://www.youtube.com/watch?v=vKQi3bBA1y8"}
      """
    let decoded = try JSONDecoder().decode(EntertainmentMetadata.self, from: Data(legacy.utf8))
    XCTAssertTrue(decoded.needsDiscoveryRefresh)
    XCTAssertNil(decoded.keywords)
    XCTAssertEqual(
      decoded.trailerWebURL?.absoluteString, "https://www.youtube.com/watch?v=vKQi3bBA1y8")
  }

  private func apply(_ json: String, kind: EntertainmentKind) throws -> EntertainmentMetadata {
    let details = try JSONDecoder().decode(TMDBDiscoveryDetails.self, from: Data(json.utf8))
    var metadata = EntertainmentMetadata(
      providerID: 1, title: "T", overview: "", posterURL: nil, rating: 7, voteCount: 10,
      releaseDate: nil, genres: [], language: "en")
    details.apply(to: &metadata, kind: kind, now: Date(timeIntervalSince1970: 1000))
    return metadata
  }

  func testMovieDetailsGiveCertificationKeywordsPeopleTrailerAndRecommendations() throws {
    let keywords = (1...25).map { #"{"id":\#($0),"name":"k\#($0)"}"# }.joined(separator: ",")
    let metadata = try apply(
      """
      {"tagline":"","imdb_id":"tt0133093",
       "keywords":{"keywords":[{"id":1,"name":"dup"},\(keywords)]},
       "credits":{"cast":[{"id":9,"name":"Late","order":5},{"id":8,"name":"Lead","character":"Neo","order":0},
                          {"id":7,"name":"NoOrder"}],
                  "crew":[{"id":3,"name":"A","job":"Director"},{"id":3,"name":"A","job":"Director"},
                          {"id":4,"name":"B","job":"Writer"},{"id":5,"name":"C","job":"Director"}]},
       "release_dates":{"results":[{"iso_3166_1":"GB","release_dates":[{"certification":"15","type":3}]},
          {"iso_3166_1":"US","release_dates":[{"certification":"","type":3},{"certification":"PG","type":1},
                                              {"certification":"R","type":4}]}]},
       "videos":{"results":[{"key":"bad key!","site":"YouTube","type":"Trailer","official":true},
          {"key":"teaser12345","site":"YouTube","type":"Teaser"},
          {"key":"vimeo123456","site":"Vimeo","type":"Trailer","official":true},
          {"key":"trailer1234","site":"YouTube","type":"Trailer","official":false}]},
       "recommendations":{"results":[{"id":11},{"id":12}]},"similar":{"results":[{"id":13}]}}
      """, kind: .movie)
    XCTAssertNil(metadata.tagline, "an empty tagline is absent")
    XCTAssertEqual(metadata.certification, "R", "type 3 is empty, so type 4 comes next")
    XCTAssertEqual(metadata.keywords?.count, 20)
    XCTAssertEqual(metadata.keywords?.first, EntertainmentKeyword(id: 1, name: "dup"))
    XCTAssertEqual(metadata.directors?.map(\.id), [3, 5])
    XCTAssertEqual(metadata.cast?.map(\.id), [8, 9, 7])
    XCTAssertEqual(metadata.cast?.first?.character, "Neo")
    XCTAssertEqual(metadata.trailerKey, "trailer1234")
    XCTAssertEqual(
      metadata.trailerURL?.absoluteString, "https://www.youtube.com/watch?v=trailer1234")
    XCTAssertEqual(metadata.tmdbRecommendationIds, [11, 12])
    XCTAssertEqual(metadata.tmdbSimilarIds, [13])
    XCTAssertEqual(metadata.imdbID, "tt0133093")
    XCTAssertEqual(metadata.discoveryFetchedAt, Date(timeIntervalSince1970: 1000))
  }

  func testSeriesDetailsUseContentRatingsCreatorsAndExternalIDs() throws {
    let metadata = try apply(
      """
      {"tagline":"Everything is connected.","created_by":[{"id":21,"name":"Baran"},{"id":22,"name":"Jantje"}],
       "keywords":{"results":[{"id":90,"name":"time travel"}]},
       "content_ratings":{"results":[{"iso_3166_1":"DE","rating":"16"},{"iso_3166_1":"US","rating":"TV-MA"}]},
       "external_ids":{"imdb_id":"tt5753856"},"videos":{"results":[]}}
      """, kind: .series)
    XCTAssertEqual(metadata.tagline, "Everything is connected.")
    XCTAssertEqual(metadata.certification, "TV-MA")
    XCTAssertEqual(metadata.directors?.map(\.name), ["Baran", "Jantje"])
    XCTAssertEqual(metadata.keywords?.map(\.name), ["time travel"])
    XCTAssertNil(metadata.trailerKey)
    XCTAssertEqual(metadata.imdbID, "tt5753856")
  }

  func testNoUSCertificationLeavesTheBadgeHidden() throws {
    let metadata = try apply(
      #"{"release_dates":{"results":[{"iso_3166_1":"GB","release_dates":[{"certification":"15","type":3}]}]}}"#,
      kind: .movie)
    XCTAssertNil(metadata.certification)
    XCTAssertEqual(
      TMDBDiscoveryDetails.append(for: .series),
      "videos,credits,keywords,content_ratings,recommendations,similar,external_ids")
  }

  func testCachedOMDbAnswerGivesIMDbAndRottenTomatoes() {
    let ratings = OMDbRatings.parse(
      #"{"imdbRating":"8.7","Ratings":[{"Source":"Internet Movie Database","Value":"8.7/10"},{"Source":"Rotten Tomatoes","Value":"83%"}]}"#
    )
    XCTAssertEqual(ratings, OMDbRatings(imdb: 8.7, rottenTomatoes: 83))
    XCTAssertNil(OMDbRatings.parse(#"{"imdbRating":"N/A"}"#))
  }
}
