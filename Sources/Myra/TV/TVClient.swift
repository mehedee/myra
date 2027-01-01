import CryptoKit
import Foundation

enum TVError: LocalizedError, Equatable {
  case keychain, notATV, needsUpdate, notPairing, badProof, badAddress, unreachable, busy,
    encryption
  /// A refusal the TV described: its reason code and its sentence.
  case refused(reason: String, message: String)

  var errorDescription: String? {
    switch self {
    case .keychain: "Could not access the TV pairing key in Keychain."
    case .notATV: "That address did not answer as Myra TV."
    case .needsUpdate: "Update Myra on the TV and this Mac to the same version, then try again."
    case .notPairing: "The TV is not showing a code. Open pairing on the TV and try again."
    case .badProof: "The TV could not prove it knows the code. Nothing was saved."
    case .badAddress: "Type the address as the TV shows it, for example 192.168.1.20:47820."
    case .unreachable: "Could not reach the TV. Keep Myra open on the TV and try again."
    case .busy: "The TV is playing. Stop the film, then try again."
    case .encryption: "The library could not be encrypted. Nothing was sent."
    case .refused(_, let message): message
    }
  }
}

struct TVHello: Decodable, Sendable {
  var app: String
  var `protocol`: Int
  var id: String
  var name: String
  var format: Int
  var nonce: String
  var pairing: Bool
  var publicKey: String?
}

struct TVStatus: Decodable, Sendable, Equatable {
  var build: String
  var busy: Bool
  var personal: Bool
}

/// What goes to the TV once, with the first library.
struct TVPersonal: Encodable, Sendable {
  struct Playback: Encodable, Sendable {
    var url: String
    var seconds: Double
    var duration: Double
    var updated: Int64
  }
  var watchlist: [String]
  var watched: [String]
  var history: [Playback]

  init(_ data: EntertainmentPersonalData) {
    watchlist = data.watchlist.sorted()
    watched = data.watched.sorted()
    history = data.history.sorted { $0.key < $1.key }.map {
      Playback(
        url: $0.key, seconds: $0.value.seconds, duration: $0.value.duration,
        updated: TVLibraryBuilder.milliseconds($0.value.updated))
    }
  }
}

/// Transfer protocol 1. Never logs: addresses, keys and titles stay out of the system log.
struct TVClient: Sendable {
  /// The port used when a typed address has none.
  static let defaultPort = 47820

  struct Pairing: Sendable {
    var mac: String
    var key: Data
  }

  let base: URL
  var session: URLSession = TVClient.makeSession()
  /// Wait between status questions after a lost connection.
  var recoveryDelay: Duration = .seconds(2)

  static func makeSession() -> URLSession {
    let configuration = URLSessionConfiguration.ephemeral
    configuration.httpCookieStorage = nil
    configuration.httpShouldSetCookies = false
    configuration.urlCache = nil
    configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
    configuration.connectionProxyDictionary = [:]
    configuration.timeoutIntervalForRequest = 10
    configuration.timeoutIntervalForResource = 15 * 60
    return URLSession(configuration: configuration)
  }

  /// A typed address: "host" or "host:port", with or without "http://".
  static func address(_ text: String) throws -> URL {
    var value = text.trimmingCharacters(in: .whitespacesAndNewlines)
    if !value.contains("://") { value = "http://" + value }
    guard var parts = URLComponents(string: value), parts.scheme == "http",
      parts.host?.isEmpty == false, parts.user == nil, parts.query == nil,
      parts.path.isEmpty || parts.path == "/"
    else { throw TVError.badAddress }
    parts.path = ""
    if parts.port == nil { parts.port = defaultPort }
    guard let url = parts.url else { throw TVError.badAddress }
    return url
  }

  func hello() async throws -> TVHello {
    let (data, response) = try await session.data(
      for: URLRequest(url: base.appending(path: "v1/hello")), delegate: TVTransferDelegate())
    let hello = try? JSONDecoder().decode(TVHello.self, from: data)
    guard (response as? HTTPURLResponse)?.statusCode == 200, let hello, hello.app == "myra-tv",
      !hello.id.isEmpty
    else { throw TVError.notATV }
    guard hello.protocol == 1, hello.format >= 1 else { throw TVError.needsUpdate }
    return hello
  }

  /// Returns the key to keep, only after the TV has proved that it knows the code.
  func pair(code: String, mac: String, macName: String) async throws -> (tv: TVHello, key: Data) {
    let hello = try await hello()
    guard hello.pairing, let tvPublic = hello.publicKey.flatMap({ Data(base64Encoded: $0) }) else {
      throw TVError.notPairing
    }
    let secret = P256.KeyAgreement.PrivateKey()
    let keys = try TVPairing.keys(private: secret, tvPublic: tvPublic, code: code)
    var request = URLRequest(url: base.appending(path: "v1/pair"))
    request.httpMethod = "POST"
    request.setValue("application/json", forHTTPHeaderField: "Content-Type")
    request.httpBody = try JSONEncoder().encode([
      "mac": mac, "name": macName,
      "publicKey": secret.publicKey.x963Representation.base64EncodedString(),
      "proof": TVPairing.hex(keys.macProof),
    ])
    let (data, response) = try await session.data(for: request, delegate: TVTransferDelegate())
    try check(data, response)
    struct Reply: Decodable { var proof: String }
    let proof = (try? JSONDecoder().decode(Reply.self, from: data))?.proof
    guard proof.flatMap(TVPairing.data(hex:)) == keys.tvProof else { throw TVError.badProof }
    return (hello, keys.key)
  }

  func status(_ pairing: Pairing) async throws -> TVStatus {
    let request = try await signed(
      "GET", "/v1/status", pairing: pairing, sha256: Self.sha256(Data()))
    let (data, response) = try await session.data(for: request, delegate: TVTransferDelegate())
    try check(data, response)
    return try JSONDecoder().decode(TVStatus.self, from: data)
  }

  /// Sends the library, encrypted with the pairing key. A lost connection is not a failure when the TV has the build; otherwise
  /// it is sent once more.
  func send(
    _ library: TVLibrary, pairing: Pairing,
    progress: @escaping @Sendable (Double) -> Void = { _ in }
  ) async throws {
    let sealed = library.file.appendingPathExtension("sealed")
    defer { try? FileManager.default.removeItem(at: sealed) }
    try TVPairing.seal(file: library.file, to: sealed, key: pairing.key)
    let sha256 = try Self.sha256(file: sealed)
    var retried = false
    var waits = 0
    while true {
      do {
        var request = try await signed(
          "PUT", "/v1/library", pairing: pairing, sha256: sha256, build: library.build,
          size: String(library.size))
        // The TV checks and swaps the whole database before it answers.
        request.timeoutInterval = 120
        request.setValue("application/gzip", forHTTPHeaderField: "Content-Type")
        let (data, response) = try await session.upload(
          for: request, fromFile: sealed, delegate: TVTransferDelegate(progress: progress))
        try check(data, response)
        return
      } catch let error as URLError {
        try Task.checkCancellation()
        guard let status = try await recoveredStatus(pairing) else { throw error }
        if status.build == library.build { return }
        if status.busy { throw TVError.busy }
        if retried { throw error }
        retried = true
      } catch let error as TVError {
        // The TV may still hold on to the connection that was lost, for up to 15 seconds.
        guard case .refused("receiving", _) = error, waits < 10 else { throw error }
        waits += 1
        try await Task.sleep(for: recoveryDelay)
        if try await recoveredStatus(pairing)?.build == library.build { return }
      }
    }
  }

  func sendPersonal(_ personal: TVPersonal, pairing: Pairing) async throws {
    let body = try TVPairing.sealed(JSONEncoder().encode(personal), key: pairing.key)
    var request = try await signed(
      "PUT", "/v1/personal", pairing: pairing, sha256: Self.sha256(body))
    request.timeoutInterval = 60
    request.setValue("application/json", forHTTPHeaderField: "Content-Type")
    let (data, response) = try await session.upload(
      for: request, from: body, delegate: TVTransferDelegate())
    do { try check(data, response) } catch TVError.refused("already_imported", _) {}
  }

  /// Nil when the TV could not be asked. Wi-Fi needs a moment to come back, so it is asked again.
  private func recoveredStatus(_ pairing: Pairing) async throws -> TVStatus? {
    for attempt in 0..<3 {
      if attempt > 0 { try await Task.sleep(for: recoveryDelay) }
      do { return try await status(pairing) } catch is URLError { try Task.checkCancellation() }
    }
    return nil
  }

  /// Every signed request takes a fresh nonce: a nonce works once.
  private func signed(
    _ method: String, _ path: String, pairing: Pairing, sha256: String, build: String = "",
    size: String = ""
  ) async throws -> URLRequest {
    let nonce = try await hello().nonce
    var request = URLRequest(url: base.appending(path: String(path.dropFirst())))
    request.httpMethod = method
    request.setValue(pairing.mac, forHTTPHeaderField: "X-Myra-Mac")
    request.setValue(nonce, forHTTPHeaderField: "X-Myra-Nonce")
    request.setValue(sha256, forHTTPHeaderField: "X-Myra-SHA256")
    if !build.isEmpty { request.setValue(build, forHTTPHeaderField: "X-Myra-Build") }
    if !size.isEmpty { request.setValue(size, forHTTPHeaderField: "X-Myra-Size") }
    request.setValue(
      TVPairing.signature(
        key: pairing.key, method: method, path: path, nonce: nonce, sha256: sha256, build: build,
        size: size), forHTTPHeaderField: "X-Myra-Signature")
    return request
  }

  private func check(_ data: Data, _ response: URLResponse) throws {
    let status = (response as? HTTPURLResponse)?.statusCode ?? 0
    if status == 200 { return }
    struct Refusal: Decodable { var error: String, reason: String }
    guard let refusal = try? JSONDecoder().decode(Refusal.self, from: data) else {
      throw TVError.notATV
    }
    if refusal.reason == "busy" { throw TVError.busy }
    throw TVError.refused(reason: refusal.reason, message: refusal.error)
  }

  static func sha256(_ data: Data) -> String { TVPairing.hex(SHA256.hash(data: data)) }

  static func sha256(file: URL) throws -> String {
    let handle = try FileHandle(forReadingFrom: file)
    defer { try? handle.close() }
    var hash = SHA256()
    while try autoreleasepool(invoking: {
      guard let chunk = try handle.read(upToCount: 1 << 20), !chunk.isEmpty else { return false }
      hash.update(data: chunk)
      return true
    }) {}
    return TVPairing.hex(hash.finalize())
  }
}

private final class TVTransferDelegate: NSObject, URLSessionTaskDelegate, Sendable {
  let progress: @Sendable (Double) -> Void
  init(progress: @escaping @Sendable (Double) -> Void = { _ in }) { self.progress = progress }

  func urlSession(
    _ session: URLSession, task: URLSessionTask, didSendBodyData bytesSent: Int64,
    totalBytesSent: Int64, totalBytesExpectedToSend: Int64
  ) {
    if totalBytesExpectedToSend > 0 {
      progress(Double(totalBytesSent) / Double(totalBytesExpectedToSend))
    }
  }

  /// The protocol has no redirects; following one would send the library somewhere else.
  func urlSession(
    _ session: URLSession, task: URLSessionTask,
    willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
    completionHandler: @escaping @Sendable (URLRequest?) -> Void
  ) {
    completionHandler(nil)
  }
}
