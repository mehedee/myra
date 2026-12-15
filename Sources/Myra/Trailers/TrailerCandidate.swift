import Foundation

/// One video TMDB lists for a title. Only YouTube trailers and teasers are offered.
struct TrailerCandidate: Codable, Sendable, Equatable {
  var key: String?
  var site: String?
  var type: String?
  var official: Bool?

  /// The best trailer: an official Trailer, then any Trailer, then a Teaser.
  static func best(in videos: [TrailerCandidate]) -> URL? {
    let usable = videos.filter { $0.site == "YouTube" && youTubeURL(key: $0.key ?? "") != nil }
    let chosen =
      usable.first { $0.type == "Trailer" && $0.official == true }
      ?? usable.first { $0.type == "Trailer" } ?? usable.first { $0.type == "Teaser" }
    return chosen.flatMap { youTubeURL(key: $0.key ?? "") }
  }

  /// A watch link for a well-formed video key. Anything else is refused, because the key is later
  /// placed into the player page.
  static func youTubeURL(key: String) -> URL? {
    guard key.wholeMatch(of: /[A-Za-z0-9_-]{6,20}/) != nil else { return nil }
    return URL(string: "https://www.youtube.com/watch?v=\(key)")
  }

  /// The video key of a YouTube link, or nil when the link is not one the in-app player can show.
  static func youTubeKey(_ url: URL) -> String? {
    guard let parts = URLComponents(url: url, resolvingAgainstBaseURL: false),
      let host = parts.host?.lowercased()
    else { return nil }
    let key: String?
    if host == "youtu.be" {
      key = parts.path.split(separator: "/").first.map(String.init)
    } else if host == "youtube.com" || host.hasSuffix(".youtube.com") {
      key = parts.queryItems?.first { $0.name == "v" }?.value
    } else {
      key = nil
    }
    return key.flatMap { youTubeURL(key: $0) == nil ? nil : $0 }
  }
}
