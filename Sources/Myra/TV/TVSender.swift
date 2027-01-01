import Combine
import Foundation
import Network

/// The state behind Settings > Library > Send to TV. Nothing is sent without a press.
@MainActor
final class TVSender: ObservableObject {
  struct TV: Equatable {
    var id: String
    var name: String
    var address: URL
    var paired: Bool
  }

  enum Step: Equatable {
    case preparing, uploading, checking, personal
    var title: String {
      switch self {
      case .preparing: "Preparing the library"
      case .uploading: "Sending to the TV"
      case .checking: "The TV is checking the library"
      case .personal: "Sending Watchlist and history"
      }
    }
  }

  enum Phase: Equatable {
    case idle, connecting
    case sending(Step, Double?)
    case sent, busy
    case failed(String)
  }

  @Published private(set) var tv: TV?
  @Published private(set) var phase = Phase.idle
  /// macOS refused local network access.
  @Published private(set) var isBlocked = false

  private let keys: TVKeyStore
  private let defaults: UserDefaults
  private let source: @MainActor () async throws -> (index: URL, roots: [GlobalSearchRoot]?)
  /// Nil when it could not be read: the TV takes it once, so an empty one must not go.
  private let personal: @MainActor () -> EntertainmentPersonalData?
  private let makeClient: (URL) -> TVClient
  private var browser: NWBrowser?
  private var found: [NWEndpoint] = []
  /// The shown TV came from discovery, so it goes when discovery loses it.
  private var isDiscovered = false
  private var connecting: Task<Void, Never>?
  private(set) var work: Task<Void, Never>?

  init(
    keys: TVKeyStore = .keychain, defaults: UserDefaults = .standard,
    makeClient: @escaping (URL) -> TVClient = { TVClient(base: $0) },
    source: @escaping @MainActor () async throws -> (index: URL, roots: [GlobalSearchRoot]?),
    personal: @escaping @MainActor () -> EntertainmentPersonalData?
  ) {
    self.keys = keys
    self.defaults = defaults
    self.makeClient = makeClient
    self.source = source
    self.personal = personal
  }

  var isWorking: Bool {
    if case .sending = phase { return true }
    return false
  }

  var lastSent: Date? {
    tv.flatMap { defaults.object(forKey: "tvLastSent." + $0.id) as? Date }
  }

  private var macID: String {
    if let id = defaults.string(forKey: "tvMacID") { return id }
    let id = UUID().uuidString.lowercased()
    defaults.set(id, forKey: "tvMacID")
    return id
  }

  private var names: [String: String] {
    get { defaults.dictionary(forKey: "tvNames") as? [String: String] ?? [:] }
    set { defaults.set(newValue, forKey: "tvNames") }
  }

  // MARK: - Finding the TV

  /// Looks for TVs while the section is visible.
  func startBrowsing() {
    guard browser == nil else { return }
    let browser = NWBrowser(
      for: .bonjour(type: "_myra-tv._tcp", domain: nil), using: NWParameters())
    browser.stateUpdateHandler = { [weak self] state in
      // Delivered on the main queue.
      MainActor.assumeIsolated {
        guard let self else { return }
        switch state {
        case .ready: self.isBlocked = false
        // -65570 is the DNS answer for a refused local network permission.
        case .waiting(.dns(-65570)), .failed(.dns(-65570)): self.isBlocked = true
        default: break
        }
      }
    }
    browser.browseResultsChangedHandler = { [weak self] results, _ in
      MainActor.assumeIsolated {
        self?.discovered(results.map(\.endpoint))
      }
    }
    browser.start(queue: .main)
    self.browser = browser
  }

  func stopBrowsing() {
    browser?.cancel()
    browser = nil
    found = []
    dropDiscovered()
  }

  private func dropDiscovered() {
    guard isDiscovered, !isWorking else { return }
    isDiscovered = false
    tv = nil
    phase = .idle
  }

  private func discovered(_ endpoints: [NWEndpoint]) {
    found = endpoints
    if endpoints.isEmpty { dropDiscovered() }
    guard tv == nil, !isWorking, !endpoints.isEmpty else { return }
    connecting?.cancel()
    connecting = Task {
      // shortcut: one household TV. The first paired one wins, else the first that answers; add a
      // list when there is a second TV.
      var first: TV?
      var outdated = false
      for endpoint in endpoints {
        do {
          let candidate = try await probe(Self.resolve(endpoint))
          if candidate.paired {
            first = candidate
            break
          }
          first = first ?? candidate
        } catch { outdated = outdated || error as? TVError == .needsUpdate }
      }
      guard !Task.isCancelled, tv == nil else { return }
      guard let first else {
        if outdated { fail(TVError.needsUpdate) }
        return
      }
      tv = first
      isDiscovered = true
      if first.paired { await refreshStatus() }
    }
  }

  func connect(address: String) async {
    guard !isWorking else { return }
    connecting?.cancel()
    phase = .connecting
    do {
      tv = try await probe(TVClient.address(address))
      isDiscovered = false
      phase = .idle
      if tv?.paired == true { await refreshStatus() }
    } catch { fail(error) }
  }

  private func probe(_ address: URL) async throws -> TV {
    let hello = try await makeClient(address).hello()
    return TV(
      id: hello.id, name: hello.name, address: address, paired: try keys.read(hello.id) != nil)
  }

  /// The address behind a discovered service.
  private static func resolve(_ endpoint: NWEndpoint) async throws -> URL {
    let parameters = NWParameters.tcp
    (parameters.defaultProtocolStack.internetProtocol as? NWProtocolIP.Options)?.version = .v4
    let connection = NWConnection(to: endpoint, using: parameters)
    let (states, continuation) = AsyncStream.makeStream(of: NWConnection.State.self)
    connection.stateUpdateHandler = { continuation.yield($0) }
    connection.start(queue: .global(qos: .userInitiated))
    let timeout = Task {
      try await Task.sleep(for: .seconds(5))
      connection.cancel()
    }
    defer {
      timeout.cancel()
      connection.cancel()
    }
    for await state in states {
      switch state {
      case .ready:
        if case .hostPort(let host, let port) = connection.currentPath?.remoteEndpoint {
          let name = "\(host)".prefix { $0 != "%" }
          return try TVClient.address("\(name):\(port.rawValue)")
        }
        throw TVError.unreachable
      case .failed, .cancelled: throw TVError.unreachable
      default: continue
      }
    }
    throw TVError.unreachable
  }

  // MARK: - Pairing and sending

  func pair(code: String) async {
    guard var target = tv, !isWorking else { return }
    phase = .connecting
    do {
      let paired = try await makeClient(target.address).pair(
        code: code, mac: macID, macName: Host.current().localizedName ?? "Mac")
      try keys.save(paired.key, paired.tv.id)
      target.id = paired.tv.id
      target.name = paired.tv.name
      target.paired = true
      names[target.id] = target.name
      tv = target
      phase = .idle
    } catch { fail(error) }
  }

  /// Shows a playing TV, or a forgotten pairing, before the button is pressed.
  private func refreshStatus() async {
    guard let tv, let key = try? keys.read(tv.id), !isWorking else { return }
    do {
      let status = try await makeClient(tv.address).status(.init(mac: macID, key: key))
      guard !isWorking else { return }
      if status.busy { phase = .busy } else if phase == .busy { phase = .idle }
    } catch { fail(error) }
  }

  func send() {
    guard let tv, !isWorking else { return }
    phase = .sending(.preparing, 0)
    work = Task {
      do {
        try await send(to: tv)
        defaults.set(Date.now, forKey: "tvLastSent." + tv.id)
        phase = .sent
      } catch {
        if Task.isCancelled { phase = .idle } else { fail(error) }
      }
    }
  }

  func cancel() { work?.cancel() }

  private func send(to tv: TV) async throws {
    guard let key = try keys.read(tv.id) else {
      throw TVError.refused(reason: "not_paired", message: "Pair with the TV first.")
    }
    let client = makeClient(tv.address)
    let pairing = TVClient.Pairing(mac: macID, key: key)
    let status = try await client.status(pairing)
    if status.busy { throw TVError.busy }

    let directory = FileManager.default.temporaryDirectory
      .appending(path: "Myra-tv-\(UUID().uuidString)", directoryHint: .isDirectory)
    try FileManager.default.createDirectory(
      at: directory, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
    defer { try? FileManager.default.removeItem(at: directory) }
    let (index, roots) = try await source()
    let library = try await TVLibraryBuilder.build(
      index: index, roots: roots, directory: directory,
      progress: reporter { [weak self] in self?.advance(.preparing, $0) })
    try Task.checkCancellation()
    phase = .sending(.uploading, 0)
    try await client.send(
      library, pairing: pairing,
      progress: reporter { [weak self] in
        self?.advance($0 < 1 ? .uploading : .checking, $0 < 1 ? $0 : nil)
      })
    if !status.personal, let personal = personal() {
      phase = .sending(.personal, nil)
      try await client.sendPersonal(TVPersonal(personal), pairing: pairing)
    }
  }

  private func reporter(
    _ report: @escaping @MainActor @Sendable (Double) -> Void
  ) -> @Sendable (Double) -> Void {
    { value in Task { @MainActor in report(value) } }
  }

  /// Progress arrives late; one that belongs to a finished step must not bring it back.
  private func advance(_ step: Step, _ value: Double?) {
    // A second attempt goes from checking back to uploading.
    let transfer: Set<Step> = [.uploading, .checking]
    guard case .sending(let current, _) = phase,
      current == step || (transfer.contains(current) && transfer.contains(step))
    else { return }
    phase = .sending(step, value)
  }

  private func fail(_ error: Error) {
    if case TVError.refused("not_paired", _) = error, var target = tv {
      // The answer is not signed, so the key stays until a new pairing replaces it.
      target.paired = false
      tv = target
    }
    if error as? TVError == .busy {
      phase = .busy
    } else if error is URLError {
      phase = .failed(TVError.unreachable.localizedDescription)
    } else {
      phase = .failed(error.localizedDescription)
    }
  }

  func forget() {
    guard let target = tv, !isWorking else { return }
    do {
      try keys.save(nil, target.id)
      names[target.id] = nil
      defaults.removeObject(forKey: "tvLastSent." + target.id)
      tv?.paired = false
      phase = .idle
    } catch { fail(error) }
  }

  /// "Try Again": clears the message and looks again.
  func retry() async {
    phase = .idle
    guard let current = tv else {
      discovered(found)
      return
    }
    do {
      tv = try await probe(current.address)
      await refreshStatus()
    } catch {
      // The TV may have a new address; look for it again.
      tv = nil
      discovered(found)
      fail(error)
    }
  }

  /// The paired TVs that are not in sight.
  var pairedNames: [String] { names.values.sorted() }
}
