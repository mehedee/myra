import Foundation

/// The entire contract with the sandboxed extension. IDs and JPEG names are opaque digests.
struct WidgetSnapshot: Codable, Equatable, Sendable {
  static let kind = "MyraContinueWatching"
  static let folder = "Widget"
  static let filename = "snapshot.json"
  static let limit = 3
  static let version = 1

  var schemaVersion = version
  let continuing: Bool
  let items: [Item]

  struct Item: Codable, Equatable, Identifiable, Sendable {
    let id: String
    let title: String
    let episode: String?
    let progress: Int?
    let minutesLeft: Int?
    var poster: String?

    var link: URL? { URL(string: "myra://play?id=\(id)") }
  }

  static func validID(_ id: String) -> Bool {
    id.utf8.count == 64 && id.utf8.allSatisfy { (48...57).contains($0) || (97...102).contains($0) }
  }

  static func decode(_ data: Data) -> Self? {
    guard data.count <= 32768, let value = try? JSONDecoder().decode(Self.self, from: data),
      value.schemaVersion == version, value.items.count <= limit,
      Set(value.items.map(\.id)).count == value.items.count,
      value.items.allSatisfy({ item in
        validID(item.id) && !item.title.isEmpty && item.poster.map(validID) != false
          && (0...100).contains(item.progress ?? 0) && (item.minutesLeft ?? 0) >= 0
      })
    else { return nil }
    return value
  }
}
