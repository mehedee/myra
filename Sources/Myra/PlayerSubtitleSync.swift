import Foundation

/// Subtitle timing in whole milliseconds. Positive values show subtitles later.
enum PlayerSubtitleSync {
  static let stepMilliseconds = 100
  static let limitMilliseconds = 30_000

  static func clamped(_ milliseconds: Int) -> Int {
    min(limitMilliseconds, max(-limitMilliseconds, milliseconds))
  }

  static func adjusted(_ milliseconds: Int, by step: Int) -> Int {
    clamped(milliseconds + step)
  }

  /// VLCKit takes the subtitle delay in microseconds.
  static func microseconds(_ milliseconds: Int) -> Int { milliseconds * 1_000 }

  static func label(_ milliseconds: Int) -> String {
    let sign = milliseconds > 0 ? "+" : (milliseconds < 0 ? "−" : "")
    return "\(sign)\(abs(milliseconds)) ms"
  }

  /// One key per title. Episodes of a series and the versions of a movie share their offset.
  static func titleKey(filename: String) -> String {
    var identity = MediaIdentity.parse(filename: filename)
    identity.episode = nil
    identity.season = nil
    return identity.cacheKey
  }

  /// The remembered offset for a title. Zero is not stored, so the dictionary stays small.
  static func remembered(_ milliseconds: Int, key: String, in state: inout PlayerPersonalState) {
    var values = state.subtitleSync ?? [:]
    if milliseconds == 0 {
      values.removeValue(forKey: key)
    } else {
      values[key] = milliseconds
    }
    state.subtitleSync = values.isEmpty ? nil : values
  }

  static func stored(key: String, in state: PlayerPersonalState) -> Int {
    state.subtitleSync?[key] ?? 0
  }
}
