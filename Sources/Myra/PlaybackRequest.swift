import Foundation

/// Retain the literal readings so a film called “Play” or “Blade Runner 2049” wins.
struct PlaybackRequest: Sendable {
  enum Action: Sendable { case play, resume, next, latest }

  let spoken: String
  private(set) var subject: String
  private(set) var title: String
  private(set) var year: String?
  private(set) var season: Int?
  private(set) var episode: Int?
  private(set) var action: Action = .play

  var needsSeries: Bool {
    season != nil || episode != nil || action == .next || action == .latest
  }

  init(_ text: String) {
    spoken = FuzzySearch.normalize(text)
    var words = spoken
    if words.hasSuffix(" in myra") { words.removeLast(" in myra".count) }
    for prefix in ["open myra and ", "myra "] where words.hasPrefix(prefix) {
      words.removeFirst(prefix.count)
      break
    }
    for verb in ["continue watching", "resume", "watch", "play"] where words.hasPrefix(verb + " ") {
      action = verb == "resume" || verb == "continue watching" ? .resume : .play
      words.removeFirst(verb.count + 1)
      break
    }
    subject = words
    title = words

    if let match = words.firstMatch(of: /^(?:the )?(next|latest) episode of (.+)$/) {
      action = match.1 == "next" ? .next : .latest
      title = String(match.2)
    } else if let match = words.firstMatch(of: /(?:^| )(?:s(\d{1,3}) ?e|(\d{1,3})x)(\d{1,4})$/) {
      season = (match.1 ?? match.2).flatMap { Int($0) }
      episode = Int(match.3)
      title = String(words[..<match.range.lowerBound])
    } else if let match = words.firstMatch(of: /^episode (.+?) of season (.+?) of (.+)$/),
      let e = Self.number(match.1), let s = Self.number(match.2)
    {
      season = s
      episode = e
      title = String(match.3)
    } else {
      // Consume only complete numeric suffixes. “Season of the Witch” stays intact.
      if let match = title.firstMatch(of: /(?:^| )episode ([^ ]+(?: [^ ]+)?)$/),
        let value = Self.number(match.1)
      {
        episode = value
        title.removeSubrange(match.range)
      }
      if let match = title.firstMatch(of: /(?:^| )season ([^ ]+(?: [^ ]+)?)$/),
        let value = Self.number(match.1)
      {
        season = value
        title.removeSubrange(match.range)
      } else if episode != nil, title.hasSuffix(" specials") {
        season = 0
        title.removeLast(" specials".count)
      }
    }
    if let match = title.firstMatch(of: /[ ]((?:19|20)\d\d)$/) {
      year = String(match.1)
      title.removeSubrange(match.range)
    }
  }

  private static let small = [
    "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
    "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen",
    "eighteen", "nineteen",
  ]
  private static let tens = [
    "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety",
  ]

  static func number(_ text: Substring) -> Int? {
    if let value = Int(text) { return value }
    if let value = small.firstIndex(of: String(text)) { return value }
    let parts = text.split(separator: " ")
    guard let first = parts.first, let index = tens.firstIndex(of: String(first)) else {
      return nil
    }
    let base = (index + 2) * 10
    if parts.count == 1 { return base }
    guard parts.count == 2, let unit = small.firstIndex(of: String(parts[1])),
      (1...9).contains(unit)
    else { return nil }
    return base + unit
  }

  static func titleKey(_ name: String) -> String {
    let words = name.split(separator: " ")
    var result = [String]()
    var i = words.count > 1 && words.first == "the" ? 1 : 0
    while i < words.count {
      let word = words[i]
      if word == "hundred", let last = result.last, let hundreds = Int(last),
        (1...9).contains(hundreds)
      {
        result[result.count - 1] = String(hundreds * 100)
      } else if i + 1 < words.count, tens.contains(String(word)),
        let value = number(name[word.startIndex..<words[i + 1].endIndex])
      {
        result.append(String(value))
        i += 1
      } else {
        result.append(number(word).map(String.init) ?? String(word))
      }
      i += 1
    }
    return result.joined()
  }
}
