import XCTest

@testable import Myra

/// Folder evidence for series, episode numbers and categories, using the folder shapes real media
/// servers use.
final class SeriesFolderTests: XCTestCase {
  private func place(_ path: String) -> EntertainmentPlacement {
    let url = URL(fileURLWithPath: "/srv/" + path)
    return EntertainmentGrouping.placement(
      fileName: url.lastPathComponent, url: url, correction: nil)
  }

  func testReleaseGroupNumberingJoinsOneSeriesAcrossSeasons() {
    let show = "Anime-TV Series ♦ N — S/One Piece (TV Cartoon 1999– ) 1080p [Dual Audio]/"
    let a = place(
      show + "Season 20 (Part-2) (934-1088) [Dual Audio]/[Kayoanime] One Piece - 0958.mkv")
    let b = place(
      show + "Season 10 (337-381)/[AnimeRG] One Piece - 347 [1080p] [Dual-Audio] [x265].mkv")
    XCTAssertEqual(a.key, "series|one piece|1999")
    XCTAssertEqual(a.key, b.key)
    XCTAssertEqual([a.season, a.episode], [20, 958])
    XCTAssertEqual([b.season, b.episode], [10, 347])
    XCTAssertEqual(a.kind, .series)
  }

  func testEpisodeNumberShapes() {
    let cases: [(String, Int?, Int?)] = [
      ("Ore no Imouto - Ep05.mkv", nil, 5),
      ("[Cleo]Rikei_ga_Koi_-_08_(Dual Audio_10bit_BD1080p_x265).mkv", nil, 8),
      ("Top Gear - [04x08] - 2004.07.18 [m00tv].avi", 4, 8),
      ("Power Rangers - 10x25 - Reinforcements - Part-2.mkv", 10, 25),
      ("[AniDL].Pretty.Guardian.Sailor.Moon.S.Ep.117.[BD.480p].mkv", nil, 117),
      ("Digimon Fusion - 29 - Fall of the Final Code Crown.mkv", nil, 29),
      ("[IFA1]_HnG!_S1-27.mkv", 1, 27),
      ("15. Trojan Egg.mkv", nil, 15),
      ("[NoobSubs] Amagami SS 05 (720p Blu-ray 8bit AAC).mp4", nil, 5),
      ("Devon Ke Dev... Mahadev {S18-Ep07}.mkv", 18, 7),
      ("Blood Lad 09 Sins of the Eyeglasses [1080p].mkv", nil, 9),
      ("[Hatsuyuki]_Black_Bullet_-_01_[1280x720][98616049].mkv", nil, 1),
      ("[Judas] Kishuku Gakkou no Juliet S1 - 03 [1080p].mkv", 1, 3),
      ("235 Meal Time.m4v", nil, 235),
      ("FLCL E04 [1080p x265].mkv", nil, 4),
      ("Making of 1999.mkv", nil, nil),
      ("Creditless Opening.mkv", nil, nil),
    ]
    for (name, season, episode) in cases {
      let found = EpisodeNumber.read(name)
      XCTAssertEqual(found?.season, season, name)
      XCTAssertEqual(found?.episode, episode, name)
    }
  }

  func testSpecialsAndUnnumberedFilesStayInTheSeries() {
    let special = place("One Piece (TV Cartoon 1999– )/Specials/[ASW] One Piece - 04.mkv")
    XCTAssertEqual([special.season, special.episode], [0, 4])
    let other = place("One Piece (TV Cartoon 1999– )/Season 1/Creditless Opening.mkv")
    XCTAssertEqual(other.key, special.key)
    XCTAssertNil(other.season)
    XCTAssertNil(other.episode)
  }

  func testMoviesAreNeverReadAsSeries() {
    for path in [
      "English Movies/(2017)/Base (2017) 720p WEBRip/Base.2017.720p.mkv",
      "English Movies/Season of the Witch (2011)/Season.of.the.Witch.2011.1080p.mkv",
      "English Movies/Open Season 3 (2010)/Open.Season.3.2010.mkv",
    ] {
      let result = place(path)
      XCTAssertEqual(result.kind, .movie, path)
      let url = URL(fileURLWithPath: "/srv/" + path)
      XCTAssertEqual(
        result,
        EntertainmentGrouping.filePlacement(
          fileName: url.lastPathComponent, url: url, correction: nil), path)
    }
  }

  func testGenericParentFolderFallsBackToTheFileName() {
    let result = place("TV Shows/Season 1/Example.S01E02.mkv")
    XCTAssertEqual(result.key, "series|example|")
    XCTAssertEqual(result.episode, 2)
  }

  func testFolderWordsDecideCategories() {
    let helper = HomeCategoryClassifierTests()
    func kind(_ folder: String, _ type: EntertainmentKind = .movie) -> HomeCategoryKind? {
      HomeCategoryClassifier.classify(helper.makeTitle("Film", kind: type, folder: folder)).primary
    }
    XCTAssertEqual(kind("English Movies (1080p)/(2017)/Film (2017)"), .englishMovies)
    XCTAssertEqual(kind("Hindi Movies/(2019)"), .hindiMovies)
    XCTAssertEqual(kind("Foreign Language Movies/Korean Language"), .otherLanguages)
    XCTAssertEqual(kind("Foreign Language Movies/Unlisted"), .otherLanguages)
    XCTAssertEqual(kind("SOUTH INDIAN MOVIES"), .otherLanguages)
    XCTAssertEqual(kind("Kolkata Bangla Movies"), .otherLanguages)
    XCTAssertEqual(kind("KOREAN TV & WEB Series", .series), .koreanSeries)
    XCTAssertEqual(kind("Anime-TV Series ♥ A — F", .series), .anime)
    XCTAssertEqual(kind("TV-WEB-Series/TV Series ♥ A — L", .series), .tvSeries)
    XCTAssertNil(kind("IMDb Top-250 Movies"), "No language evidence stays unknown")
    XCTAssertNil(kind("South Park Movies"), "South alone is not a language")
  }

  func testPlaceholderLanguageIsUnknown() {
    let helper = HomeCategoryClassifierTests()
    let title = helper.makeTitle("Film", metadata: helper.metadata("Film", language: "xx"))
    XCTAssertNil(HomeCategoryClassifier.classify(title).primary)
  }
}
