import CSQLite
import Darwin
import XCTest

@testable import Myra

/// Opt-in checks against real things. Both are skipped unless their variables are set.
final class TVEndToEndTests: XCTestCase {
  private var environment: [String: String] { ProcessInfo.processInfo.environment }

  /// MYRA_TV_E2E_URL, MYRA_TV_E2E_CODE and MYRA_TV_E2E_INDEX: pairs with a running receiver and
  /// sends the library of that index, which is opened read-only.
  func testSendToRunningReceiver() async throws {
    guard let address = environment["MYRA_TV_E2E_URL"] else {
      throw XCTSkip("MYRA_TV_E2E_URL is not set")
    }
    let code = try XCTUnwrap(environment["MYRA_TV_E2E_CODE"])
    let index = URL(fileURLWithPath: try XCTUnwrap(environment["MYRA_TV_E2E_INDEX"]))
    let directory = FileManager.default.temporaryDirectory.appending(
      path: "Myra-tv-e2e-\(UUID().uuidString)")
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: directory) }

    let client = TVClient(base: try TVClient.address(address))
    let mac = UUID().uuidString.lowercased()
    let paired = try await client.pair(code: code, mac: mac, macName: "Myra test")
    let pairing = TVClient.Pairing(mac: mac, key: paired.key)
    let before = try await client.status(pairing)

    var start = Date.now
    let library = try await TVLibraryBuilder.build(index: index, directory: directory)
    print(
      "TV build: \(-start.timeIntervalSinceNow) s, \(library.size) bytes, \(try size(library.file)) gzipped"
    )
    start = .now
    try await client.send(library, pairing: pairing)
    print("TV send: \(-start.timeIntervalSinceNow) s")
    if !before.personal {
      var personal = EntertainmentPersonalData()
      personal.watchlist = ["movie|dune|2021"]
      personal.watched = ["movie|heat|1995"]
      personal.history["http://192.0.2.1/films/test.mkv"] = EntertainmentPlaybackRecord(
        seconds: 60, duration: 600, updated: .now)
      start = .now
      try await client.sendPersonal(TVPersonal(personal), pairing: pairing)
      print("TV personal: \(-start.timeIntervalSinceNow) s")
    }
    let after = try await client.status(pairing)
    XCTAssertEqual(after.build, library.build)
  }

  /// MYRA_TV_BUILD_INDEX and MYRA_TV_BUILD_OUT (a folder): builds the library file of a real index
  /// and prints counts, sizes, time and peak memory.
  func testBuildFromIndex() async throws {
    guard let path = environment["MYRA_TV_BUILD_INDEX"],
      let out = environment["MYRA_TV_BUILD_OUT"]
    else { throw XCTSkip("MYRA_TV_BUILD_INDEX and MYRA_TV_BUILD_OUT are not set") }
    let directory = URL(fileURLWithPath: out, isDirectory: true)
    func peak() -> Int {
      var usage = rusage()
      getrusage(RUSAGE_SELF, &usage)
      return usage.ru_maxrss / 1_048_576
    }
    let baseline = peak()
    let start = Date.now
    let library = try await TVLibraryBuilder.build(
      index: URL(fileURLWithPath: path), directory: directory)
    print(
      """
      TV library: \(-start.timeIntervalSinceNow) s; channels \(library.channels), folders \
      \(library.folders), titles \(library.titles), files \(library.files), skipped \
      \(library.skipped); db \(library.size) bytes, gz \(try size(library.file)) bytes; peak memory \
      \(peak()) MB (\(baseline) MB before the build)
      """)
  }

  private func size(_ url: URL) throws -> Int {
    try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
  }
}
