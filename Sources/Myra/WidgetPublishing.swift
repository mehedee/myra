import Combine
import CryptoKit
import Foundation
import ImageIO
import OSLog
import UniformTypeIdentifiers
import WidgetKit

/// Some title keys include source URLs. Only a digest may leave the library.
enum WidgetTitleLink {
  private static let digits = Array("0123456789abcdef".utf8)

  static func token(_ id: String) -> String {
    var bytes: [UInt8] = []
    bytes.reserveCapacity(64)
    for byte in SHA256.hash(data: Data(id.utf8)) {
      bytes.append(digits[Int(byte >> 4)])
      bytes.append(digits[Int(byte & 15)])
    }
    return String(decoding: bytes, as: UTF8.self)
  }

  static func parse(_ url: URL) -> String? {
    guard url.scheme?.lowercased() == "myra",
      let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
      components.percentEncodedHost?.lowercased() == "play",
      components.user == nil, components.password == nil, components.port == nil,
      components.path.isEmpty, components.fragment == nil,
      let query = components.queryItems, query.count == 1, query[0].name == "id",
      let id = query[0].value, WidgetSnapshot.validID(id),
      components.percentEncodedQuery == "id=" + id
    else { return nil }
    return id
  }

  /// A cold launch wires the router before the saved catalogue has finished loading.
  @MainActor
  static func loadedTitle(_ token: String, in store: EntertainmentStore) async
    -> EntertainmentTitle?
  {
    guard WidgetSnapshot.validID(token) else { return nil }
    for await preparing in store.$isPreparingCatalogue.values {
      if !preparing { break }
    }
    guard !Task.isCancelled else { return nil }
    let titles = store.catalogue
    let key = await Task.detached(priority: .userInitiated) {
      resolve(token, in: titles)
    }.value
    guard !Task.isCancelled, let key else { return nil }
    return store.catalogue.first { $0.id == key }
  }

  static func resolve(_ token: String, in titles: [EntertainmentTitle]) -> String? {
    titles.first { self.token($0.id) == token }?.id
  }
}

/// Serialise publication and erasure so a pending write cannot undo the privacy switch.
actor WidgetPublisher {
  private let directory: URL
  private let cache: FileArtworkCacheStorage
  private let files = FileManager.default

  init(directory: URL, artwork: URL) {
    self.directory = directory
    cache = FileArtworkCacheStorage(directory: artwork)
  }

  @MainActor
  static func live(isTesting: Bool, isolated: Bool) -> WidgetPublisher? {
    guard !isTesting, !isolated,
      let root = try? FileManager.default.url(
        for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: false)
    else { return nil }
    let data = root.appending(path: AppPersistence.applicationSupportFolder)
    return WidgetPublisher(
      directory: data.appending(path: WidgetSnapshot.folder),
      artwork: data.appending(path: ArtworkDiskCache.folderName))
  }

  func publish(titles: [EntertainmentTitle], personal: EntertainmentPersonalData, enabled: Bool) {
    do {
      if try update(titles: titles, personal: personal, enabled: enabled) {
        WidgetCenter.shared.reloadTimelines(ofKind: WidgetSnapshot.kind)
      }
    } catch is CancellationError {
      return
    } catch {
      Logger(subsystem: "com.mehedee.Myra", category: "Widget").error(
        "Could not update the widget snapshot: \(error.localizedDescription, privacy: .private)")
    }
  }

  /// A single pass keeps only the newest three candidates, even for a large catalogue.
  private func selection(_ titles: [EntertainmentTitle], personal: EntertainmentPersonalData)
    -> (continuing: Bool, titles: [EntertainmentTitle])
  {
    var continuing = false
    var top: [(EntertainmentTitle, Date)] = []
    for title in titles where !title.versions.isEmpty {
      let name = title.displayName.trimmingCharacters(in: .whitespacesAndNewlines)
      guard !name.isEmpty, !name.hasPrefix("/"), !name.hasPrefix("~/"), !name.contains("://")
      else { continue }
      let played = personal.watched.contains(title.id) ? nil : title.resumeVersion?.lastPlayed
      if played != nil && !continuing {
        top.removeAll()
        continuing = true
      }
      if continuing && played == nil { continue }
      let date = played ?? title.latestDiscovered
      let position = top.firstIndex { $0.1 < date } ?? top.count
      if position < WidgetSnapshot.limit {
        top.insert((title, date), at: position)
        if top.count > WidgetSnapshot.limit { top.removeLast() }
      }
    }
    return (continuing, top.map(\.0))
  }

  /// Returns true only when WidgetKit needs a new timeline.
  func update(titles: [EntertainmentTitle], personal: EntertainmentPersonalData, enabled: Bool)
    throws -> Bool
  {
    try Task.checkCancellation()
    guard enabled else {
      guard files.fileExists(atPath: directory.path) else { return false }
      try files.removeItem(at: directory)
      return true
    }
    let selected = selection(titles, personal: personal)
    try Task.checkCancellation()
    try files.createDirectory(at: directory, withIntermediateDirectories: true)
    var items: [WidgetSnapshot.Item] = []
    for title in selected.titles {
      guard let start = TitlePlayback.start(title, personal: personal) else { continue }
      let version = start.version
      let episode: String?
      if let season = version.season, let number = version.episode {
        episode = "S\(season) E\(number)"
      } else {
        episode = nil
      }
      let timed = selected.continuing && start.isResume && version.duration > 0
      let progress =
        timed ? Int(min(100, max(0, version.progressSeconds / version.duration * 100))) : nil
      let remaining =
        timed ? max(1, Int(((version.duration - version.progressSeconds) / 60).rounded())) : nil
      items.append(
        .init(
          id: WidgetTitleLink.token(title.id), title: String(title.displayName.prefix(200)),
          episode: episode, progress: progress, minutesLeft: remaining,
          poster: thumbnail(for: title)))
    }

    let snapshot = WidgetSnapshot(continuing: selected.continuing, items: items)
    let file = directory.appending(path: WidgetSnapshot.filename)
    let previous = (try? Data(contentsOf: file)).flatMap(WidgetSnapshot.decode)
    if previous != snapshot {
      try JSONEncoder().encode(snapshot).write(to: file, options: .atomic)
    }
    let wanted = Set(items.compactMap(\.poster))
    for url in try files.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
    where url.pathExtension == "jpg"
      && !wanted.contains(url.deletingPathExtension().lastPathComponent)
    {
      try files.removeItem(at: url)
    }
    return previous != snapshot
  }

  /// Read only Myra's existing cache. ImageIO decodes at widget size and strips source metadata.
  private func thumbnail(for title: EntertainmentTitle) -> String? {
    let candidates = [
      title.posterURL, title.versions.first?.media.artworkURL, title.metadata?.backdropURL,
    ]
    for url in candidates.compactMap({ $0 }) {
      guard let bytes = try? cache.read(ArtworkDiskCache.key(for: url)) else { continue }
      let name = SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined()
      let destination = directory.appending(path: name + ".jpg")
      if files.fileExists(atPath: destination.path) { return name }
      let options: [CFString: Any] = [
        kCGImageSourceCreateThumbnailFromImageAlways: true,
        kCGImageSourceCreateThumbnailWithTransform: true,
        kCGImageSourceThumbnailMaxPixelSize: 300,
      ]
      let jpeg = NSMutableData()
      guard let source = CGImageSourceCreateWithData(bytes as CFData, nil),
        let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary),
        let writer = CGImageDestinationCreateWithData(
          jpeg, UTType.jpeg.identifier as CFString, 1, nil)
      else { continue }
      CGImageDestinationAddImage(
        writer, image, [kCGImageDestinationLossyCompressionQuality: 0.82] as CFDictionary)
      guard CGImageDestinationFinalize(writer) else { continue }
      do {
        try (jpeg as Data).write(to: destination, options: .atomic)
        return name
      } catch { continue }
    }
    return nil
  }
}
