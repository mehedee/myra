import AppIntents
import XCTest

@testable import Myra

@MainActor
final class PlaybackIntentTests: XCTestCase {
  private func file(
    _ name: String, _ season: Int? = nil, _ episode: Int? = nil, progress: Double = 0
  )
    -> EntertainmentVersion
  {
    let root = URL(fileURLWithPath: "/fixture/")
    return EntertainmentVersion(
      media: GlobalSearchResult(
        categoryID: UUID(), categoryName: "Fixture", categoryRoot: root,
        entry: DirectoryEntry(name: name, url: root.appending(path: name), kind: .file),
        relativePath: name, artworkURL: nil),
      firstDiscovered: .distantPast, progressSeconds: progress, duration: 120,
      lastPlayed: progress > 0 ? .now : nil, season: season, episode: episode)
  }

  private func film(_ name: String, _ year: String? = nil) -> EntertainmentTitle {
    EntertainmentTitle(
      id: name + (year ?? ""), name: name, year: year, kind: .movie,
      versions: [file("\(name) \(year ?? "").mkv")])
  }

  private var show: EntertainmentTitle {
    EntertainmentTitle(
      id: "series", name: "The Big Bang Theory", kind: .series,
      versions: [
        file("Special.mkv", 0, 1), file("Pilot.mkv", 1, 1, progress: 30),
        file("S01E17.720p.mkv", 1, 17), file("S01E17.1080p.mkv", 1, 17),
        file("S02E01.mkv", 2, 1),
      ])
  }

  func testRequestGrammar() {
    for input in [
      "Dune", "play dune in myra", "Myra play Dune", "Open Myra and play Dune", "watch Dune",
    ] {
      XCTAssertEqual(PlaybackRequest(input).title, "dune", input)
    }
    for input in [
      "Big Bang Theory season 1 episode 17", "Big Bang Theory S1E17", "Big Bang Theory s01e17",
      "Big Bang Theory 1x17", "Big Bang Theory season one episode seventeen",
      "episode 17 of season 1 of Big Bang Theory",
      "Myra play Big Bang Theory, season 1, episode 17",
    ] {
      let request = PlaybackRequest(input)
      XCTAssertEqual(request.title, "big bang theory", input)
      XCTAssertEqual(request.season, 1, input)
      XCTAssertEqual(request.episode, 17, input)
    }
    for token in ["S1E17", "s01e17", "1x17"] {
      XCTAssertEqual(PlaybackRequest(token).season, 1)
      XCTAssertEqual(PlaybackRequest(token).episode, 17)
    }
    XCTAssertEqual(PlaybackRequest("Dune 2021").year, "2021")
    XCTAssertEqual(PlaybackRequest("resume Dune").action, .resume)
    XCTAssertEqual(PlaybackRequest("the next episode of Friends").action, .next)
    XCTAssertEqual(PlaybackRequest("latest episode of Friends").action, .latest)
    XCTAssertEqual(PlaybackRequest("Friends season two episode twenty-one").episode, 21)
  }

  func testLiteralsBeatParsedReadings() {
    for name in [
      "1917", "24", "Season of the Witch", "Episode", "Se7en", "The 100",
      "Blade Runner 2049", "Play", "Play Misty for Me", "Dune 2021", "Friends Season 1 Episode 2",
    ] {
      let library = PlaybackLibrary(titles: [
        film(name), film("Dune", "2021"), film("Blade Runner", "2049"),
      ])
      guard case .play(let start, _) = library.resolve(PlaybackRequest(name)) else {
        XCTFail(name)
        continue
      }
      XCTAssertEqual(start.version.id, library.titles[0].versions[0].id)
    }
  }

  func testConservativeMatchingAndRemakes() {
    let library = PlaybackLibrary(titles: [
      film("Dune", "1984"), film("Dune", "2021"), film("Amélie"),
      film("The 100"), film("Spider-Man"), film("24"), film("Arrival"), film("Rocky 2"),
    ])
    for input in ["amelie", "one hundred", "Spider Man", "twenty four", "Arival", "Rocky two"] {
      guard case .play = library.resolve(PlaybackRequest(input)) else {
        XCTFail(input)
        continue
      }
    }
    for input in ["Du", "Dune 2000", "Rocky 3", "Arrival of", "", "S01E17", "Rock"] {
      guard case .message = library.resolve(PlaybackRequest(input)) else {
        XCTFail(input)
        continue
      }
    }
    guard case .choose(let options) = library.resolve(PlaybackRequest("Dune")) else {
      return XCTFail()
    }
    XCTAssertEqual(options.map(\.title.year), ["1984", "2021"])
    guard case .play(let start, _) = library.resolve(PlaybackRequest("Play Dune 2021 in Myra"))
    else { return XCTFail() }
    XCTAssertEqual(start.version.media.entry.name, "Dune 2021.mkv")
  }

  func testExactEpisodePreferenceSpecialAndMissing() {
    var library = PlaybackLibrary(titles: [show])
    for (input, expected) in [
      ("S1E17", "S01E17.1080p.mkv"), ("season zero episode one", "Special.mkv"),
      ("specials episode 1", "Special.mkv"), ("S2E1", "S02E01.mkv"),
    ] {
      guard
        case .play(let start, let dialog) = library.resolve(
          PlaybackRequest("Big Bang Theory " + input))
      else {
        XCTFail(input)
        continue
      }
      XCTAssertEqual(start.version.media.entry.name, expected)
      if input == "S1E17" {
        XCTAssertEqual(dialog, "Playing The Big Bang Theory, season 1 episode 17")
      }
    }
    library.personal.titleQualities = [show.id: "720p"]
    guard case .play(let start, _) = library.resolve(PlaybackRequest("Big Bang Theory 1x17")) else {
      return XCTFail()
    }
    XCTAssertEqual(start.version.media.entry.name, "S01E17.720p.mkv")
    for (input, expected) in [("S1E2", "1, 17"), ("S3E17", "0, 1, 2")] {
      guard
        case .message(let message) = library.resolve(PlaybackRequest("Big Bang Theory " + input))
      else {
        XCTFail(input)
        continue
      }
      XCTAssertTrue(message.contains(expected), message)
    }
    guard case .choose(let options) = library.resolve(PlaybackRequest("Big Bang Theory episode 1"))
    else { return XCTFail() }
    XCTAssertEqual(options.count, 3)
  }

  func testCombinedFileAndSavedPosition() {
    var title = show
    title.versions = [file("Show.S01E17E18.1080p.mkv", progress: 57)]
    let library = PlaybackLibrary(titles: [title])
    for number in [17, 18] {
      guard
        case .play(let start, let message) = library.resolve(
          PlaybackRequest("Big Bang Theory S1E\(number)"))
      else {
        XCTFail()
        continue
      }
      XCTAssertEqual(start.version.progressSeconds, 57)
      XCTAssertTrue(start.isResume)
      XCTAssertTrue(message.hasSuffix("episode \(number)"))
    }
    guard case .message = library.resolve(PlaybackRequest("Big Bang Theory S1E19")) else {
      return XCTFail()
    }
  }

  func testResumeNextAndLatest() {
    let library = PlaybackLibrary(titles: [show])
    guard case .play(let start, _) = library.resolve(PlaybackRequest("Big Bang Theory")) else {
      return XCTFail()
    }
    XCTAssertEqual(start, TitlePlayback.start(library.titles[0], personal: library.personal))
    XCTAssertTrue(start.isResume)
    guard
      case .play(let next, _) = library.resolve(
        PlaybackRequest("the next episode of Big Bang Theory")),
      case .play(let latest, _) = library.resolve(
        PlaybackRequest("latest episode of Big Bang Theory"))
    else { return XCTFail() }
    XCTAssertEqual(next.version.episode, 17)
    XCTAssertEqual(latest.version.season, 2)
    var finished = show
    finished.versions[1].progressSeconds = 120
    guard
      case .play(let nextUp, _) = PlaybackLibrary(titles: [finished]).resolve(
        PlaybackRequest("Big Bang Theory"))
    else { return XCTFail() }
    XCTAssertEqual(nextUp.version.episode, 17)
  }

  func testColdLoadAndTimeout() async throws {
    let router = MyraSystemRouter()
    let library = PlaybackLibrary(titles: [show])
    Task {
      try await Task.sleep(for: .milliseconds(25))
      router.catalogue = { library }
    }
    let count = try await router.readLibrary(timeout: .seconds(1)) { $0.titles.count }
    XCTAssertEqual(count, 1)
    router.catalogue = nil
    do {
      _ = try await router.readLibrary(timeout: .milliseconds(20)) { $0.titles.count }
      XCTFail("A timeout must not masquerade as an empty library")
    } catch PlaybackLibraryError.loading {}
    router.catalogue = { PlaybackLibrary(titles: []) }
    let empty = try await router.readLibrary { $0.titles.isEmpty }
    XCTAssertTrue(empty)
  }

  func testQueriesAndPerformAgainstFixture() async throws {
    let router = MyraSystemRouter.shared
    let oldCatalogue = router.catalogue
    let oldHandler = router.handler
    defer {
      router.catalogue = oldCatalogue
      router.handler = oldHandler
    }
    var routes = [MyraSystemRoute]()
    router.handler = { routes.append($0) }
    let library = PlaybackLibrary(titles: [show, film("Dune", "2021")])
    router.catalogue = { library }
    let movies = try await LibraryTitleQuery().entities(matching: "Dune")
    let movie = try XCTUnwrap(movies.first)
    let roundTrip = try await LibraryTitleQuery().entities(for: [movie.id])
    XCTAssertEqual(roundTrip, movies)
    let query = LibraryEpisodeQuery()
    let episodes = try await query.entities(
      matching: "Big Bang Theory season one episode seventeen")
    let exact = try XCTUnwrap(episodes.first)
    let episodeRoundTrip = try await query.entities(for: [exact.id])
    XCTAssertEqual(episodeRoundTrip, episodes)
    let missing = try await LibraryTitleQuery().entities(matching: "Big Bang Theory S1E99")
    XCTAssertTrue(missing.isEmpty)
    let text = PlayTitleIntent()
    text.titleName = "Play Big Bang Theory S1E17 in Myra"
    _ = try await text.perform()
    guard case .playRequest(let played) = routes.last else { return XCTFail() }
    XCTAssertEqual(played.version.episode, 17)
    let episode = PlayLibraryEpisodeIntent()
    episode.episode = exact
    _ = try await episode.perform()
    XCTAssertEqual(routes, [.playRequest(played), .playRequest(played)])
    let title = PlayLibraryTitleIntent()
    title.video = movie
    _ = try await title.perform()
    guard case .playRequest(let movieStart) = routes.last else { return XCTFail() }
    XCTAssertEqual(movieStart.version.id, library.titles[1].versions.first?.id)
    _ = try await ContinueWatchingIntent().perform()
    guard case .playRequest(let resumed) = routes.last else { return XCTFail() }
    XCTAssertTrue(resumed.isResume)
    if #available(macOS 14.2, *) {
      let video = PlayMyraVideoIntent()
      video.term = "Big Bang Theory 1x17"
      _ = try await video.perform()
      XCTAssertEqual(routes.last, .playRequest(played))
    }
    let previous = routes
    text.titleName = "Big Bang Theory S1E99"
    _ = try await text.perform()
    router.catalogue = { PlaybackLibrary(titles: []) }
    _ = try await episode.perform()
    XCTAssertEqual(routes, previous)
  }

  /// The spoken words must end with that exact episode open in the app's own player.
  func testSpokenEpisodeOpensThePlayer() async throws {
    let folder = FileManager.default.temporaryDirectory.appending(path: "Myra-\(UUID())")
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: folder) }
    let router = MyraSystemRouter.shared
    let oldCatalogue = router.catalogue
    let oldHandler = router.handler
    defer {
      router.catalogue = oldCatalogue
      router.handler = oldHandler
    }
    // Configuring the coordinator installs its real handler, as when the window opens.
    let coordinator = AppCoordinator(
      library: LibraryController(index: try LibraryIndex(url: folder.appending(path: "i.sqlite"))),
      personalStorageURL: folder.appending(path: "Personal.json"), automaticEnrichment: false)
    defer { coordinator.player.close() }
    let container = try AppPersistence.makeContainer(inMemory: true)
    coordinator.configure(modelContext: container.mainContext)
    let library = PlaybackLibrary(titles: [show, film("Dune", "2021")])
    router.catalogue = { library }
    let intent = PlayTitleIntent()
    for (words, expected) in [
      ("Play Big Bang Theory Season 1 episode 17", "S01E17."), ("Myra Play Dune", "Dune 2021"),
    ] {
      intent.titleName = words
      _ = try await intent.perform()
      for _ in 0..<60 where coordinator.player.media?.entry.name.hasPrefix(expected) != true {
        try await Task.sleep(for: .milliseconds(50))
      }
      XCTAssertEqual(coordinator.player.media?.entry.name.hasPrefix(expected), true, words)
      XCTAssertTrue(coordinator.player.showsPlayerInWindow, words)
    }
  }

  func testSuggestionsAndUnboundedLookup() async throws {
    var recent = film("Recent")
    recent.versions[0].firstDiscovered = .now
    var longSeries = show
    longSeries.name = "Other"
    longSeries.id = "other"
    longSeries.versions = (1...150).map { file("S1E\($0).mkv", 1, $0) }
    var library = PlaybackLibrary(
      titles: [longSeries, recent, show] + (1...150).map { film("Film \($0)") })
    library.personal.watchlist = ["Film 1"]
    let suggestions = library.suggestions()
    XCTAssertEqual(suggestions.titles.count, 100)
    XCTAssertEqual(suggestions.episodes.count, 100)
    XCTAssertEqual(suggestions.titles.prefix(3).map(\.name), [show.name, "Film 1", "Recent"])
    XCTAssertEqual(suggestions.episodes.first?.series.name, show.name)
    let router = MyraSystemRouter.shared
    let previous = router.catalogue
    defer { router.catalogue = previous }
    router.catalogue = { library }
    let episodes = try await LibraryEpisodeQuery().entities(matching: "Other S1E150")
    XCTAssertEqual(episodes.first?.key.episode, 150)
    let films = try await LibraryTitleQuery().entities(matching: "Film 150")
    XCTAssertEqual(films.first?.name, "Film 150")
  }

  func testLargeLibraryResolution() async throws {
    let sample = film("Fixture")
    let titles = (0..<78_000).map { i -> EntertainmentTitle in
      var item = sample
      item.name = "Sample Library Film \(i)"
      item.id = item.name
      return item
    }
    let router = MyraSystemRouter()
    router.catalogue = { PlaybackLibrary(titles: titles) }
    let clock = ContinuousClock()
    let before = clock.now
    let name = try await router.readLibrary { library in
      XCTAssertFalse(Thread.isMainThread)
      return library.matches(PlaybackRequest("Sample Library Film 77999")).first?.title.name
    }
    let elapsed = before.duration(to: clock.now)
    print("BENCH playback 78000 titles \(elapsed)")
    XCTAssertEqual(name, "Sample Library Film 77999")
    XCTAssertLessThan(elapsed, .seconds(1))
  }
}
