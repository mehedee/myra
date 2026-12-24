import Foundation

/// Discovery v2 feedback on one title (spec section 2).
enum MyraThumb: String, Codable, CaseIterable, Sendable {
  case down, up, love

  var title: String {
    switch self {
    case .down: "Not for Me"
    case .up: "I Like This"
    case .love: "Love This!"
    }
  }

  var systemImage: String {
    switch self {
    case .down: "hand.thumbsdown"
    case .up: "hand.thumbsup"
    case .love: "heart"
    }
  }

  var filledSystemImage: String { systemImage + ".fill" }

  /// Stars: 1 or 2 is down, 4 is up, 5 is love. 3 gives no thumb.
  static func fromStars(_ stars: Int) -> MyraThumb? {
    switch stars {
    case ...2: .down
    case 4: .up
    case 5: .love
    default: nil
    }
  }
}

/// Thumbs feedback. Older data (liked, disliked and star ratings) is read, never rewritten.
enum MyraThumbs {
  /// An explicit thumb, else the older liked and disliked sets.
  static func chosen(_ personal: EntertainmentPersonalData, _ titleID: String) -> MyraThumb? {
    if let raw = personal.thumbs?[titleID], let thumb = MyraThumb(rawValue: raw) { return thumb }
    if personal.recommendationFeedback?.liked.contains(titleID) == true { return .up }
    if personal.recommendationFeedback?.disliked.contains(titleID) == true { return .down }
    return nil
  }

  /// The effective thumb (spec 2.2): explicit thumb, then liked or disliked, then stars.
  static func effective(_ personal: EntertainmentPersonalData, _ titleID: String) -> MyraThumb? {
    if let chosen = chosen(personal, titleID) { return chosen }
    return personal.ratings?[titleID].flatMap(MyraThumb.fromStars)
  }

  /// Sets or clears a thumb, and mirrors it into liked and disliked for older versions.
  static func write(_ data: inout EntertainmentPersonalData, _ titleID: String, _ thumb: MyraThumb?)
  {
    var feedback = data.recommendationFeedback ?? .init()
    feedback.liked.remove(titleID)
    feedback.disliked.remove(titleID)
    var thumbs = data.thumbs ?? [:]
    if let thumb {
      thumbs[titleID] = thumb.rawValue
      if thumb == .down {
        feedback.disliked.insert(titleID)
      } else {
        feedback.liked.insert(titleID)
      }
    } else {
      thumbs.removeValue(forKey: titleID)
    }
    data.thumbs = thumbs.isEmpty ? nil : thumbs
    data.recommendationFeedback = feedback
  }

  /// True when liked and disliked still say what `write` recorded with this thumb. A thumb that no
  /// longer agrees was changed by an older version, which only knows liked and disliked.
  static func agrees(_ feedback: MyraRecommendationFeedback?, _ titleID: String, _ raw: String)
    -> Bool
  {
    guard let thumb = MyraThumb(rawValue: raw) else { return false }
    let liked = feedback?.liked.contains(titleID) == true
    let disliked = feedback?.disliked.contains(titleID) == true
    return thumb == .down ? disliked && !liked : liked && !disliked
  }

  /// Copies every explicit thumb into liked and disliked, so an older version reads the same taste.
  static func mirror(_ data: inout EntertainmentPersonalData) {
    guard let thumbs = data.thumbs, !thumbs.isEmpty else { return }
    var feedback = data.recommendationFeedback ?? .init()
    for (id, raw) in thumbs {
      guard let thumb = MyraThumb(rawValue: raw) else { continue }
      if thumb == .down {
        feedback.liked.remove(id)
        feedback.disliked.insert(id)
      } else {
        feedback.disliked.remove(id)
        feedback.liked.insert(id)
      }
    }
    data.recommendationFeedback = feedback
  }
}

/// Discovery v2 personal data in `DiscoveryPersonal.json`, beside `EntertainmentPersonal.json`.
/// Older versions rewrite the profile without the keys they do not know, and never open this file,
/// so a rollback keeps the profile readable and an upgrade again finds the thumbs.
struct DiscoveryPersonalFile: Codable, Sendable, Equatable {
  var schemaVersion = 1
  var thumbs: [String: String] = [:]

  static let fileName = "DiscoveryPersonal.json"
  /// The copy of the profile written once, before the first thumb is saved.
  static let backupSuffix = ".pre-discovery-v2.bak"

  static func url(besides profile: URL) -> URL {
    profile.deletingLastPathComponent().appending(path: fileName)
  }

  static func backupURL(for profile: URL) -> URL {
    profile.deletingLastPathComponent().appending(
      path: profile.lastPathComponent + backupSuffix)
  }

  /// Adds the saved thumbs to a profile just read. A thumb already in the profile wins (it came from
  /// an import), and a thumb that liked and disliked no longer agree with was changed by an older
  /// version and is dropped.
  static func merge(_ saved: DiscoveryPersonalFile, into data: inout EntertainmentPersonalData) {
    var thumbs = data.thumbs ?? [:]
    for (id, raw) in saved.thumbs where thumbs[id] == nil {
      guard MyraThumbs.agrees(data.recommendationFeedback, id, raw) else { continue }
      thumbs[id] = raw
    }
    data.thumbs = thumbs.isEmpty ? nil : thumbs
  }

  /// Reads the sidecar. A damaged file is kept under a new name and the profile stays usable.
  static func read(besides profile: URL) -> DiscoveryPersonalFile? {
    let url = url(besides: profile)
    guard let data = try? Data(contentsOf: url) else { return nil }
    if let decoded = try? JSONDecoder().decode(DiscoveryPersonalFile.self, from: data) {
      return decoded
    }
    // Unknown thumb values from a newer version are kept as text; only broken JSON lands here.
    let copy = url.deletingLastPathComponent().appending(
      path: url.lastPathComponent + ".corrupt-\(UUID().uuidString)")
    try? FileManager.default.copyItem(at: url, to: copy)
    return nil
  }

  /// Writes the sidecar, then the profile without thumbs and with liked and disliked mirrored.
  /// Before the first thumb is written, the profile as an older version left it is copied once.
  static func write(_ data: EntertainmentPersonalData, profile url: URL) throws {
    let manager = FileManager.default
    try manager.createDirectory(
      at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
    let sidecar = Self.url(besides: url)
    let thumbs = data.thumbs ?? [:]
    if !thumbs.isEmpty || manager.fileExists(atPath: sidecar.path) {
      let backup = backupURL(for: url)
      if manager.fileExists(atPath: url.path), !manager.fileExists(atPath: backup.path) {
        try manager.copyItem(at: url, to: backup)
      }
      let encoder = JSONEncoder()
      encoder.outputFormatting = [.sortedKeys]
      try encoder.encode(DiscoveryPersonalFile(thumbs: thumbs)).write(to: sidecar, options: .atomic)
    }
    var profile = data
    MyraThumbs.mirror(&profile)
    profile.thumbs = nil
    try JSONEncoder().encode(profile).write(to: url, options: .atomic)
  }
}
