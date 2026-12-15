import Foundation

/// What the folders above a file say about the series it belongs to.
///
/// Media servers commonly keep a show as `Show Name (TV Series 2010–2014) 720p/Season 2/file.mkv`
/// and name the files with a release group's own scheme ("[Group] Show - 0958.mkv"). The file name
/// alone then reads as hundreds of unrelated movies; the folders say exactly what it is.
struct SeriesFolder: Equatable, Sendable {
  var name: String
  var year: String?
  /// The season folder's number; 0 for a Specials folder, nil when the show has no season folders.
  var season: Int?

  /// Reads the two folders above a file. Nil when they do not describe a series.
  static func read(_ url: URL) -> SeriesFolder? {
    let path = url.path(percentEncoded: false)
    // Cheap rejection: nearly every movie path ends here without any further work.
    guard
      path.range(of: "Season", options: .caseInsensitive) != nil || path.contains("(TV")
        || path.contains("(Web")
    else { return nil }
    return read(folders: path.split(separator: "/").dropLast().suffix(3).map(String.init))
  }

  /// `folders` are the folder names above the file, outermost first.
  static func read(folders: [String]) -> SeriesFolder? {
    for offset in folders.indices.reversed() {
      if let season = seasonNumber(folders[offset]), offset > 0 {
        return show(folders[offset - 1], season: season)
      }
      if isSpecials(folders[offset]), offset > 0, hasSeriesMarker(folders[offset - 1]) {
        return show(folders[offset - 1], season: 0)
      }
      if hasSeriesMarker(folders[offset]) { return show(folders[offset], season: nil) }
    }
    return nil
  }

  private static let seasonExpression = try! NSRegularExpression(
    pattern: "^\\s*season[ ._-]*0*(\\d{1,3}|all)\\b", options: [.caseInsensitive])
  private static let markerExpression = try! NSRegularExpression(
    pattern: "\\((?:TV|Web)[^)]*\\)", options: [.caseInsensitive])
  private static let yearExpression = try! NSRegularExpression(pattern: "(?:19|20)\\d{2}")
  private static let releaseExpression = try! NSRegularExpression(
    pattern:
      "\\b(?:2160p|1080p|720p|576p|480p|4k|bluray|blu-ray|webrip|web-dl|hdtv|dvdrip|x264|x265)\\b",
    options: [.caseInsensitive])

  /// "Season 20 (Part-2) (934-1088)" is 20. "Season ALL" holds one unnumbered run, so it is 1.
  static func seasonNumber(_ folder: String) -> Int? {
    let range = NSRange(folder.startIndex..., in: folder)
    guard let match = seasonExpression.firstMatch(in: folder, range: range),
      let digits = Range(match.range(at: 1), in: folder)
    else { return nil }
    return Int(folder[digits]) ?? 1
  }

  private static func isSpecials(_ folder: String) -> Bool {
    let name = folder.lowercased()
    return ["special", "ova", "ona", "extras"].contains { name.hasPrefix($0) }
  }

  private static func hasSeriesMarker(_ folder: String) -> Bool {
    folder.contains("(")
      && markerExpression.firstMatch(
        in: folder, range: NSRange(folder.startIndex..., in: folder)) != nil
  }

  private static let genericNames: Set<String> = [
    "tv", "tv shows", "tv show", "tv series", "series", "shows", "anime", "media", "video",
    "videos",
    "downloads", "movies",
  ]

  /// The show's clean name and first year, from a folder such as "Naruto (TV Cartoon 2002–2007) 1080p".
  private static func show(_ folder: String, season: Int?) -> SeriesFolder? {
    var name = folder
    var year: String?
    if let bracket = folder.firstIndex(where: { $0 == "(" || $0 == "[" }),
      bracket > folder.startIndex
    {
      let rest = String(folder[bracket...])
      if let match = yearExpression.firstMatch(
        in: rest, range: NSRange(rest.startIndex..., in: rest)),
        let range = Range(match.range, in: rest)
      {
        year = String(rest[range])
      }
      name = String(folder[..<bracket])
    }
    name = name.replacingOccurrences(of: "_", with: " ")
    // "Show.Name.2010.720p" uses dots for spaces; "St. Elsewhere" does not.
    if !name.contains(" ") { name = name.replacingOccurrences(of: ".", with: " ") }
    if let match = releaseExpression.firstMatch(
      in: name, range: NSRange(name.startIndex..., in: name)),
      let range = Range(match.range, in: name), range.lowerBound > name.startIndex
    {
      name = String(name[..<range.lowerBound])
    }
    name = name.trimmingCharacters(in: CharacterSet(charactersIn: " -–—_"))
    guard !name.isEmpty, !genericNames.contains(name.lowercased()) else { return nil }
    return SeriesFolder(name: name, year: year, season: season)
  }
}

/// Reads an episode number from a file that a series folder already vouches for. Never used on its
/// own: a bare number in a movie's file name means nothing.
enum EpisodeNumber {
  struct Found: Equatable, Sendable {
    var season: Int?
    var episode: Int
  }

  private static func expression(_ pattern: String) -> NSRegularExpression {
    try! NSRegularExpression(pattern: pattern, options: [.caseInsensitive])
  }
  private static let crossed = expression("(?<![0-9])(\\d{1,2})x(\\d{2,3})(?![0-9])")
  private static let seasoned = expression("\\bS(\\d{1,2})[ -]*(?:EP?|Episode)?[ -]*(\\d{1,4})\\b")
  private static let labelled = expression("\\b(?:EP?|Episode)[ -]*(\\d{1,4})(?:v\\d)?\\b")
  private static let dashed = expression("(?:^| )- ?(\\d{1,4})(?:v\\d)?(?= |$)")
  private static let leading = expression("^(\\d{1,4})(?= |$)")
  private static let loose = expression("(?<= )(\\d{2,4})(?:v\\d)?(?= |$)")
  private static let brackets = expression("\\[[^\\]]*\\]|\\([^)]*\\)")

  static func read(_ fileName: String) -> Found? {
    var name = (fileName as NSString).deletingPathExtension
      .replacingOccurrences(of: "_", with: " ").replacingOccurrences(of: ".", with: " ")
      .replacingOccurrences(of: "{", with: " ").replacingOccurrences(of: "}", with: " ")
    if let pair = numbers(crossed, in: name) { return Found(season: pair[0], episode: pair[1]) }
    if let pair = numbers(seasoned, in: name) { return Found(season: pair[0], episode: pair[1]) }
    // Release groups, checksums and quality sit in brackets and are full of unrelated numbers.
    name = brackets.stringByReplacingMatches(
      in: name, range: NSRange(name.startIndex..., in: name), withTemplate: " ")
    name = name.split(separator: " ").joined(separator: " ")
    for pattern in [labelled, dashed, leading, loose] {
      if let found = numbers(pattern, in: name)?.first, !(1900...2099).contains(found) {
        return Found(season: nil, episode: found)
      }
    }
    return nil
  }

  private static func numbers(_ pattern: NSRegularExpression, in text: String) -> [Int]? {
    guard let match = pattern.firstMatch(in: text, range: NSRange(text.startIndex..., in: text))
    else { return nil }
    let values = (1..<match.numberOfRanges).compactMap {
      Range(match.range(at: $0), in: text).flatMap { Int(text[$0]) }
    }
    return values.count == match.numberOfRanges - 1 ? values : nil
  }
}
