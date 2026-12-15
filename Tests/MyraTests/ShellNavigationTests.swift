import Foundation
import XCTest

@testable import Myra

/// Navigation, the catalogue pages, Open Quickly and Home's sections. All data is made here.
@MainActor
final class ShellNavigationTests: XCTestCase {
  private let helper = HomeCategoryClassifierTests()

  private func title(
    _ name: String, kind: EntertainmentKind = .movie, file: String? = nil, language: String? = "en",
    genres: [String] = [], rating: Double = 7, folder: String = "Library"
  ) -> EntertainmentTitle {
    helper.makeTitle(
      name, kind: kind, folder: folder, file: file,
      metadata: language.map {
        helper.metadata(name, language: $0, genres: genres, rating: rating)
      })
  }

  private func list(
    _ source: SeeAllRequest.Source, in catalogue: [EntertainmentTitle], chip: String? = nil,
    sort: SeeAllSort? = .rating, query: String = "",
    personal: EntertainmentPersonalData = EntertainmentPersonalData(),
    selection: LibraryFilterSelection = LibraryFilterSelection()
  ) async throws -> CatalogueListing {
    try await HomeProjectionWorker().listing(
      source, chip: chip, sort: sort, catalogue: catalogue, personal: personal,
      filter: .init(query: query, selection: selection, revision: 1), newEpisodes: [])
  }

  // MARK: Back and Forward

  func testTitlePagesSitOverThePageTheyWereOpenedFrom() {
    let navigator = ShellNavigator()
    navigator.open(.section(.movies))
    navigator.open(.title("a"))
    navigator.open(.title("b"))
    XCTAssertEqual(navigator.base, .section(.movies))
    XCTAssertEqual(navigator.section, .movies)
    navigator.back()
    XCTAssertEqual(navigator.current, .title("a"))
    navigator.back()
    XCTAssertEqual(navigator.current, .section(.movies))
    XCTAssertTrue(navigator.canGoForward)
    navigator.open(.section(.home))
    XCTAssertFalse(navigator.canGoForward, "Opening a page drops the forward list")
  }

  func testOpeningThePageThatIsShownAddsNothing() {
    let navigator = ShellNavigator()
    navigator.open(.section(.home))
    XCTAssertFalse(navigator.canGoBack)
  }

  func testSearchIsClearedWhenThePageChangesButNotForATitle() {
    let navigator = ShellNavigator()
    var changes = 0
    navigator.onBaseChange = { changes += 1 }
    navigator.open(.title("a"))
    navigator.back()
    XCTAssertEqual(changes, 0)
    navigator.open(.section(.series))
    XCTAssertEqual(changes, 1)
    navigator.back()
    XCTAssertEqual(changes, 2)
  }

  func testHistoryIsBounded() {
    let navigator = ShellNavigator()
    for index in 0..<200 { navigator.open(.title("\(index)")) }
    XCTAssertEqual(navigator.history.count, ShellNavigator.limit)
    XCTAssertEqual(navigator.current, .title("199"))
  }

  func testBracketKeysBelongToEpisodesWhileThePlayerIsShown() {
    var context = MyraCommandContext()
    context.canGoBack = true
    XCTAssertTrue(MyraCommand.goBack.availability(in: context).isEnabled)
    XCTAssertFalse(MyraCommand.goForward.availability(in: context).isEnabled)
    context.isPlayerShown = true
    XCTAssertFalse(MyraCommand.goBack.availability(in: context).isEnabled)
    XCTAssertFalse(MyraCommand.commandPalette.availability(in: context).isEnabled)
    for command in MyraCommand.allCommands {
      XCTAssertEqual(MyraCommand(identifier: command.identifier), command)
    }
  }

  // MARK: Catalogue pages

  func testMoviesPageListsCategoriesAndUnknownLanguage() async throws {
    let catalogue = [
      title("Harbour", rating: 6), title("Summit", rating: 9),
      title("Sarai", language: "hi", rating: 8), title("Mystery Tape", language: nil),
      title("Harbour Watch", kind: .series, file: "Harbour Watch S01E01.mkv"),
    ]
    let all = try await list(.movies, in: catalogue)
    XCTAssertEqual(all.total, 4)
    XCTAssertEqual(all.titles.map(\.name), ["Summit", "Sarai", "Harbour", "Mystery Tape"])
    XCTAssertEqual(all.chips.first { $0.id == "hindi-movies" }?.count, 1)
    XCTAssertEqual(all.chips.first { $0.id == "english-movies" }?.count, 2)
    XCTAssertEqual(all.chips.first { $0.id == CatalogueChip.unknownLanguage }?.count, 1)
    XCTAssertNil(all.chips.first { $0.id == "tv-series" }, "Only categories with movies")

    let hindi = try await list(.movies, in: catalogue, chip: "hindi-movies")
    XCTAssertEqual(hindi.titles.map(\.name), ["Sarai"])
    let unknown = try await list(.movies, in: catalogue, chip: CatalogueChip.unknownLanguage)
    XCTAssertEqual(unknown.titles.map(\.name), ["Mystery Tape"])
    let series = try await list(.allSeries, in: catalogue)
    XCTAssertEqual(series.titles.map(\.name), ["Harbour Watch"])
  }

  func testHiddenAndSmallCategoriesStillHaveAPage() async throws {
    var personal = EntertainmentPersonalData()
    var preferences = HomeCategoryPreferences()
    preferences.setHidden("hindi-movies", true)
    personal.homeCategories = preferences
    let page = try await list(
      .automatic("hindi-movies"), in: [title("Sarai", language: "hi")], personal: personal)
    XCTAssertEqual(page.titles.map(\.name), ["Sarai"])
    XCTAssertEqual(page.category, .hindiMovies)
  }

  func testPageFiltersCountOnlyThePage() async throws {
    let catalogue = [
      title("One", genres: ["Drama"]), title("Two", genres: ["Comedy"]),
      title("Show", kind: .series, file: "Show S01E01.mkv", genres: ["Drama"]),
    ]
    var selection = LibraryFilterSelection()
    selection.toggle("Drama", in: .genre)
    let page = try await list(.movies, in: catalogue, selection: selection)
    XCTAssertEqual(page.titles.map(\.name), ["One"])
    XCTAssertEqual(page.total, 2)
    XCTAssertEqual(page.options.genres.first { $0.value == "Drama" }?.count, 1)
  }

  func testASuggestedListKeepsItsOrderUntilSorted() async throws {
    let catalogue = [title("A", rating: 5), title("B", rating: 9), title("C", rating: 7)]
    let ids = [catalogue[2].id, catalogue[0].id, "gone", catalogue[1].id]
    let natural = try await list(.titles(ids), in: catalogue, sort: nil)
    XCTAssertEqual(natural.titles.map(\.name), ["C", "A", "B"])
    let named = try await list(.titles(ids), in: catalogue, sort: .name)
    XCTAssertEqual(named.titles.map(\.name), ["A", "B", "C"])
  }

  func testOpenQuicklyPutsNamesThatStartWithTheWordsFirst() async throws {
    let catalogue = [
      title("The Harbour", rating: 9), title("Harbour", rating: 5), title("Harbour Lights"),
      title("Summit"),
    ]
    let found = try await HomeProjectionWorker().find("harbour", in: catalogue, limit: 8)
    XCTAssertEqual(found.map(\.name), ["Harbour", "Harbour Lights", "The Harbour"])
    let none = try await HomeProjectionWorker().find("  ", in: catalogue, limit: 8)
    XCTAssertTrue(none.isEmpty)
  }

  // MARK: Home sections

  func testSectionOrderAndVisibilitySurviveSaving() throws {
    var preferences = HomeCategoryPreferences()
    preferences.hiddenSections = [HomeSection.tonight.rawValue]
    preferences.moveSection(.recent, by: -1)
    let reopened = try JSONDecoder().decode(
      HomeCategoryPreferences.self, from: JSONEncoder().encode(preferences))
    XCTAssertEqual(reopened, preferences)
    let order = reopened.arrangedSections()
    XCTAssertEqual(order.count, HomeSection.allCases.count - 1)
    XCTAssertFalse(order.contains(.tonight), "The Tonight line keeps its place")
    XCTAssertLessThan(order.firstIndex(of: .recent)!, order.firstIndex(of: .recommended)!)
  }

  func testPreferencesFromBefore5StillLoad() throws {
    let old = Data(#"{"version":1,"order":["anime"],"hidden":[],"pinned":["anime"]}"#.utf8)
    let value = try JSONDecoder().decode(HomeCategoryPreferences.self, from: old)
    XCTAssertEqual(value.order, ["anime"])
    XCTAssertEqual(value.arrangedSections(), HomeSection.allCases.filter { $0 != .tonight })
  }
}
