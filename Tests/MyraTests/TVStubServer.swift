import CryptoKit
import Foundation
import Network

@testable import Myra

/// A Myra TV receiver on a local socket, for the Mac side of the protocol.
final class TVStubServer: @unchecked Sendable {
  struct Behaviour {
    var code = "482716"
    var pairing = true
    var wrongTVProof = false
    var busy = false
    /// Uploads to refuse because another transfer still runs.
    var receiving = 0
    /// Answers every signed request as a TV that does not know this Mac.
    var forgotten = false
    var personal = false
    /// Uploads to close without an answer, after or before keeping the build.
    var dropAfterStore = 0
    var dropBeforeStore = 0
    /// Never answer an upload.
    var hang = false
  }

  private let lock = NSLock()
  private let queue = DispatchQueue(label: "TVStubServer")
  private var listener: NWListener!
  private var nonces: Set<String> = []
  private var connections: [NWConnection] = []
  private let secret = P256.KeyAgreement.PrivateKey()

  private(set) var url = URL(string: "http://127.0.0.1")!
  var behaviour = Behaviour()
  private(set) var key: Data?
  private(set) var build = ""
  private(set) var body = Data()
  private(set) var uploads = 0
  private(set) var personalBodies: [Data] = []

  init() async throws {
    let parameters = NWParameters.tcp
    parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
    listener = try NWListener(using: parameters)
    listener.newConnectionHandler = { [weak self] connection in
      guard let self else { return }
      self.lock.withLock { self.connections.append(connection) }
      connection.start(queue: self.queue)
      self.read(connection, Data())
    }
    let states = AsyncStream<NWListener.State> { continuation in
      listener.stateUpdateHandler = { continuation.yield($0) }
    }
    listener.start(queue: queue)
    for await state in states where state == .ready { break }
    url = URL(string: "http://127.0.0.1:\(listener.port!.rawValue)")!
  }

  /// The content of an encrypted body. CTR opens with the same operation that seals.
  func opened(_ body: Data) -> Data {
    guard let key, body.count >= 16,
      let sealer = try? TVPairing.Sealer(key: key, iv: Data(body.prefix(16)))
    else { return Data() }
    return (try? sealer.seal(Data(body.dropFirst(16)))) ?? Data()
  }

  func stop() {
    listener.cancel()
    lock.withLock { for connection in connections { connection.cancel() } }
  }

  private func read(_ connection: NWConnection, _ buffer: Data) {
    connection.receive(minimumIncompleteLength: 1, maximumLength: 1 << 20) {
      [weak self] data, _, done, error in
      guard let self else { return }
      let buffer = buffer + (data ?? Data())
      if let end = buffer.range(of: Data("\r\n\r\n".utf8)) {
        let lines = String(decoding: buffer[..<end.lowerBound], as: UTF8.self)
          .components(separatedBy: "\r\n")
        var headers: [String: String] = [:]
        for line in lines.dropFirst() {
          guard let colon = line.firstIndex(of: ":") else { continue }
          headers[line[..<colon].lowercased()] = line[line.index(after: colon)...]
            .trimmingCharacters(in: .whitespaces)
        }
        let body = buffer[end.upperBound...]
        if body.count >= Int(headers["content-length"] ?? "") ?? 0 {
          let first = lines[0].split(separator: " ").map(String.init)
          self.answer(connection, first[0], first[1], headers, Data(body))
          return
        }
      }
      if error == nil, !done { self.read(connection, buffer) }
    }
  }

  private func reply(_ connection: NWConnection, _ status: Int, _ object: [String: Any]) {
    let json = try! JSONSerialization.data(withJSONObject: object)
    let head =
      "HTTP/1.1 \(status) X\r\nContent-Type: application/json\r\nContent-Length: \(json.count)\r\nConnection: close\r\n\r\n"
    connection.send(
      content: Data(head.utf8) + json, completion: .contentProcessed { _ in connection.cancel() })
  }

  private func refuse(_ connection: NWConnection, _ reason: String, _ status: Int = 403) {
    reply(connection, status, ["ok": false, "error": "Refused: \(reason).", "reason": reason])
  }

  private func answer(
    _ connection: NWConnection, _ method: String, _ path: String, _ headers: [String: String],
    _ body: Data
  ) {
    lock.lock()
    defer { lock.unlock() }
    switch (method, path) {
    case ("GET", "/v1/hello"):
      let nonce = TVPairing.hex((0..<16).map { _ in UInt8.random(in: 0...255) })
      nonces.insert(nonce)
      var hello: [String: Any] = [
        "ok": true, "app": "myra-tv", "protocol": 1, "id": "stub-tv", "name": "Stub TV",
        "format": 1, "nonce": nonce, "pairing": behaviour.pairing,
      ]
      if behaviour.pairing {
        hello["publicKey"] = secret.publicKey.x963Representation.base64EncodedString()
      }
      reply(connection, 200, hello)
    case ("POST", "/v1/pair"):
      guard let request = try? JSONSerialization.jsonObject(with: body) as? [String: String],
        let mac = request["publicKey"].flatMap({ Data(base64Encoded: $0) }),
        let shared = try? secret.sharedSecretFromKeyAgreement(
          with: P256.KeyAgreement.PublicKey(x963Representation: mac))
      else { return refuse(connection, "bad_request", 400) }
      let keys = TVPairing.keys(
        shared: shared.withUnsafeBytes { Data($0) }, code: behaviour.code, macPublic: mac,
        tvPublic: secret.publicKey.x963Representation)
      guard request["proof"] == TVPairing.hex(keys.macProof) else {
        return refuse(connection, "wrong_code")
      }
      key = keys.key
      let proof = behaviour.wrongTVProof ? Data(count: 32) : keys.tvProof
      reply(connection, 200, ["ok": true, "proof": TVPairing.hex(proof)])
    default:
      guard let key, !behaviour.forgotten else { return refuse(connection, "not_paired") }
      let nonce = headers["x-myra-nonce"] ?? ""
      let sha256 = headers["x-myra-sha256"] ?? ""
      let message = [
        method, path, nonce, sha256, headers["x-myra-build"] ?? "", headers["x-myra-size"] ?? "",
      ].joined(separator: "\n")
      let expected = TVPairing.hex(
        HMAC<SHA256>.authenticationCode(for: Data(message.utf8), using: SymmetricKey(data: key)))
      guard nonces.remove(nonce) != nil, headers["x-myra-signature"] == expected,
        sha256 == TVClient.sha256(body)
      else { return refuse(connection, "bad_signature") }
      switch (method, path) {
      case ("GET", "/v1/status"):
        reply(
          connection, 200,
          ["ok": true, "build": build, "busy": behaviour.busy, "personal": behaviour.personal])
      case ("PUT", "/v1/library"):
        uploads += 1
        if behaviour.hang { return }
        if behaviour.dropBeforeStore > 0 {
          behaviour.dropBeforeStore -= 1
          return connection.cancel()
        }
        if behaviour.busy { return refuse(connection, "busy", 409) }
        if behaviour.receiving > 0 {
          behaviour.receiving -= 1
          return refuse(connection, "receiving", 409)
        }
        build = headers["x-myra-build"] ?? ""
        self.body = body
        if behaviour.dropAfterStore > 0 {
          behaviour.dropAfterStore -= 1
          return connection.cancel()
        }
        reply(connection, 200, ["ok": true, "build": build])
      case ("PUT", "/v1/personal"):
        if behaviour.personal { return refuse(connection, "already_imported", 409) }
        behaviour.personal = true
        personalBodies.append(opened(body))
        reply(connection, 200, ["ok": true])
      default: refuse(connection, "bad_request", 404)
      }
    }
  }
}

/// Pairing keys in memory, so that tests never touch the Keychain.
final class TVMemoryKeys: @unchecked Sendable {
  private let lock = NSLock()
  private var values: [String: Data] = [:]
  subscript(tv: String) -> Data? { lock.withLock { values[tv] } }
  var store: TVKeyStore {
    TVKeyStore(
      read: { [self] tv in self[tv] },
      save: { [self] key, tv in lock.withLock { values[tv] = key } })
  }
}
