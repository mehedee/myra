import XCTest

@testable import Myra

final class TVTransferTests: XCTestCase {
  func testContractVector() throws {
    let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
      .appending(path: "Fixtures/contract-vector.json")
    let vector = try JSONDecoder().decode([String: String].self, from: Data(contentsOf: file))
    func data(_ name: String) throws -> Data {
      try XCTUnwrap(TVPairing.data(hex: XCTUnwrap(vector[name])))
    }
    let keys = TVPairing.keys(
      shared: try data("z"), code: try XCTUnwrap(vector["code"]),
      macPublic: try data("macPublic"), tvPublic: try data("tvPublic"))
    XCTAssertEqual(keys.k.withUnsafeBytes { Data($0) }, try data("k"))
    XCTAssertEqual(keys.macProof, try data("macProof"))
    XCTAssertEqual(keys.tvProof, try data("tvProof"))
    XCTAssertEqual(keys.key, try data("key"))
    let parts = try XCTUnwrap(vector["message"]).components(separatedBy: "\n")
    XCTAssertEqual(
      TVPairing.signature(
        key: keys.key, method: parts[0], path: parts[1], nonce: parts[2], sha256: parts[3],
        build: parts[4], size: parts[5]), vector["signature"])
    let body = try data("body")
    let sealer = try TVPairing.Sealer(key: keys.key, iv: Data(body.prefix(16)))
    // In two parts, as a file goes.
    let plain = Data(try XCTUnwrap(vector["plain"]).utf8)
    XCTAssertEqual(
      try sealer.iv + sealer.seal(Data(plain.prefix(5))) + sealer.seal(Data(plain.dropFirst(5))),
      body)
  }

  func testTypedAddress() throws {
    XCTAssertEqual(
      try TVClient.address(" 192.168.1.20:9000 ").absoluteString, "http://192.168.1.20:9000")
    XCTAssertEqual(
      try TVClient.address("sony.local").absoluteString,
      "http://sony.local:\(TVClient.defaultPort)")
    XCTAssertEqual(try TVClient.address("http://10.0.0.2:1/").absoluteString, "http://10.0.0.2:1")
    for bad in ["", "https://10.0.0.2", "10.0.0.2/path", "me@10.0.0.2", "a b"] {
      XCTAssertThrowsError(try TVClient.address(bad), bad)
    }
  }

  private func client(_ server: TVStubServer) -> TVClient {
    TVClient(base: server.url, recoveryDelay: .milliseconds(20))
  }

  private func error(_ work: () async throws -> Void) async -> Error? {
    do {
      try await work()
      return nil
    } catch { return error }
  }

  private func paired(_ server: TVStubServer) async throws -> (TVClient, TVClient.Pairing) {
    let client = client(server)
    let result = try await client.pair(code: "482716", mac: "mac-1", macName: "Test Mac")
    return (client, .init(mac: "mac-1", key: result.key))
  }

  private func library(_ directory: URL) throws -> TVLibrary {
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    let file = directory.appending(path: "library.db.gz")
    try Data((0..<3_000_000).map { UInt8($0 % 251) }).write(to: file)
    return TVLibrary(file: file, build: "11111111-2222-3333-4444-555555555555", size: 9_000_000)
  }

  private func temporary() -> URL {
    FileManager.default.temporaryDirectory.appending(path: "Myra-tv-send-\(UUID().uuidString)")
  }

  func testPairing() async throws {
    let server = try await TVStubServer()
    defer { server.stop() }
    let client = client(server)
    let wrong = await error {
      _ = try await client.pair(code: "000000", mac: "m", macName: "n")
    }
    XCTAssertEqual(
      wrong as? TVError, .refused(reason: "wrong_code", message: "Refused: wrong_code."))
    server.behaviour.wrongTVProof = true
    let proof = await error { _ = try await client.pair(code: "482716", mac: "m", macName: "n") }
    XCTAssertEqual(proof as? TVError, .badProof)
    server.behaviour.wrongTVProof = false
    server.behaviour.pairing = false
    let closed = await error { _ = try await client.pair(code: "482716", mac: "m", macName: "n") }
    XCTAssertEqual(closed as? TVError, .notPairing)
    server.behaviour.pairing = true
    let result = try await client.pair(code: "482716", mac: "m", macName: "n")
    XCTAssertEqual(result.key, server.key)
  }

  func testSignedRequestsAndBadSignature() async throws {
    let server = try await TVStubServer()
    defer { server.stop() }
    let (client, pairing) = try await paired(server)
    let status = try await client.status(pairing)
    XCTAssertEqual(status, TVStatus(build: "", busy: false, personal: false))
    let refused = await error {
      _ = try await client.status(.init(mac: "mac-1", key: Data(count: 32)))
    }
    XCTAssertEqual(
      refused as? TVError,
      .refused(reason: "bad_signature", message: "Refused: bad_signature."))
  }

  func testSendAndBusy() async throws {
    let server = try await TVStubServer()
    defer { server.stop() }
    let (client, pairing) = try await paired(server)
    let directory = temporary()
    defer { try? FileManager.default.removeItem(at: directory) }
    let library = try library(directory)
    try await client.send(library, pairing: pairing)
    XCTAssertEqual(server.build, library.build)
    XCTAssertEqual(server.opened(server.body), try Data(contentsOf: library.file))
    XCTAssertNil(
      server.body.range(of: try Data(contentsOf: library.file).prefix(64)), "sent in the clear")
    XCTAssertEqual(
      try FileManager.default.contentsOfDirectory(atPath: directory.path), ["library.db.gz"])
    server.behaviour.busy = true
    let busy = await error { try await client.send(library, pairing: pairing) }
    XCTAssertEqual(busy as? TVError, .busy)
  }

  func testLostConnectionAfterTheSwapIsSuccess() async throws {
    let server = try await TVStubServer()
    defer { server.stop() }
    let (client, pairing) = try await paired(server)
    let directory = temporary()
    defer { try? FileManager.default.removeItem(at: directory) }
    server.behaviour.dropAfterStore = 1
    try await client.send(try library(directory), pairing: pairing)
    XCTAssertEqual(server.uploads, 1)
  }

  func testLostUploadIsSentOnceMore() async throws {
    let server = try await TVStubServer()
    defer { server.stop() }
    let (client, pairing) = try await paired(server)
    let directory = temporary()
    defer { try? FileManager.default.removeItem(at: directory) }
    let library = try library(directory)
    server.behaviour.dropBeforeStore = 1
    try await client.send(library, pairing: pairing)
    XCTAssertEqual(server.uploads, 2)
    XCTAssertEqual(server.build, library.build)
    server.behaviour.dropBeforeStore = 5
    var other = library
    other.build = "another"
    let lost = await error { try await client.send(other, pairing: pairing) }
    XCTAssertTrue(lost is URLError, "\(String(describing: lost))")
    XCTAssertEqual(server.uploads, 4)
  }

  func testWaitsWhileTheTVStillHoldsTheLostTransfer() async throws {
    let server = try await TVStubServer()
    defer { server.stop() }
    let (client, pairing) = try await paired(server)
    let directory = temporary()
    defer { try? FileManager.default.removeItem(at: directory) }
    let library = try library(directory)
    server.behaviour.dropBeforeStore = 1
    server.behaviour.receiving = 3
    try await client.send(library, pairing: pairing)
    XCTAssertEqual(server.build, library.build)
    XCTAssertEqual(server.uploads, 5)
    server.behaviour.receiving = 50
    var other = library
    other.build = "another"
    let refused = await error { try await client.send(other, pairing: pairing) }
    XCTAssertEqual(
      refused as? TVError, .refused(reason: "receiving", message: "Refused: receiving."))
  }

  func testCancelDuringUpload() async throws {
    let server = try await TVStubServer()
    defer { server.stop() }
    let (client, pairing) = try await paired(server)
    let directory = temporary()
    defer { try? FileManager.default.removeItem(at: directory) }
    let library = try library(directory)
    server.behaviour.hang = true
    let task = Task { try await client.send(library, pairing: pairing) }
    while server.uploads == 0 { try await Task.sleep(for: .milliseconds(10)) }
    task.cancel()
    let result = await task.result
    guard case .failure = result else { return XCTFail("not cancelled") }
    XCTAssertTrue(task.isCancelled)
    XCTAssertEqual(server.uploads, 1)
  }

  @MainActor
  func testSenderPairsSendsPersonalOnceAndForgets() async throws {
    let server = try await TVStubServer()
    defer { server.stop() }
    let fixture = TVFixture()
    defer { fixture.remove() }
    try await fixture.make()
    let suite = "Myra-tv-test-\(UUID().uuidString)"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    var personal = EntertainmentPersonalData()
    personal.watchlist = ["movie|dune|2021"]
    personal.history[fixture.dune.absoluteString] = EntertainmentPlaybackRecord(
      seconds: 12, duration: 100, updated: Date(timeIntervalSince1970: 5))
    var readable = true
    let keys = TVMemoryKeys()
    let index = fixture.indexURL
    let sender = TVSender(
      keys: keys.store, defaults: defaults,
      makeClient: { TVClient(base: $0, recoveryDelay: .milliseconds(20)) },
      source: { (index, nil) }, personal: { readable ? personal : nil })

    await sender.connect(address: server.url.absoluteString)
    XCTAssertEqual(sender.tv?.paired, false)
    await sender.pair(code: "111111")
    XCTAssertEqual(sender.phase, .failed("Refused: wrong_code."))
    XCTAssertNil(keys["stub-tv"])
    await sender.pair(code: "482716")
    XCTAssertEqual(sender.tv?.paired, true)
    XCTAssertEqual(sender.pairedNames, ["Stub TV"])
    XCTAssertEqual(server.uploads, 0, "nothing is sent without a press")

    readable = false
    sender.send()
    await sender.work?.value
    XCTAssertEqual(sender.phase, .sent)
    XCTAssertEqual(
      server.personalBodies.count, 0, "an unreadable profile is not sent as an empty one")
    readable = true

    sender.send()
    await sender.work?.value
    XCTAssertEqual(sender.phase, .sent)
    XCTAssertNotNil(sender.lastSent)
    XCTAssertEqual(server.uploads, 2)
    let body = try XCTUnwrap(
      JSONSerialization.jsonObject(with: XCTUnwrap(server.personalBodies.first)) as? [String: Any])
    XCTAssertEqual(body["watchlist"] as? [String], ["movie|dune|2021"])
    let history = try XCTUnwrap(body["history"] as? [[String: Any]])
    XCTAssertEqual(history.first?["url"] as? String, fixture.dune.absoluteString)
    XCTAssertEqual(history.first?["updated"] as? Int, 5000)

    sender.send()
    await sender.work?.value
    XCTAssertEqual(server.uploads, 3)
    XCTAssertEqual(server.personalBodies.count, 1)

    server.behaviour.busy = true
    sender.send()
    await sender.work?.value
    XCTAssertEqual(sender.phase, .busy)
    server.behaviour.busy = false

    // Anything on the network can say this, so the key stays.
    server.behaviour.forgotten = true
    sender.send()
    await sender.work?.value
    XCTAssertEqual(sender.tv?.paired, false)
    XCTAssertNotNil(keys["stub-tv"])
    server.behaviour.forgotten = false
    await sender.retry()
    XCTAssertEqual(sender.tv?.paired, true)

    sender.forget()
    XCTAssertNil(keys["stub-tv"])
    XCTAssertEqual(sender.tv?.paired, false)
    XCTAssertEqual(sender.pairedNames, [])
  }
}
