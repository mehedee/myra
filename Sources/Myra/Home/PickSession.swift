import Foundation

/// "Pick for Me": one suggestion at a time from a ranked list. "Suggest Another" never repeats a
/// title until every match has been shown once. It ranks on this Mac and never starts playback.
struct PickSession: Identifiable, Sendable {
  let id = UUID()
  /// Where the picks come from, shown to the user, for example "your Watchlist".
  let scope: String
  private(set) var picks: [MyraRecommendation]
  private(set) var index = 0
  /// True after the list wrapped round, so the view can say that every match was shown.
  private(set) var hasWrapped = false

  static let limit = 120

  init(scope: String, picks: [MyraRecommendation]) {
    self.scope = scope
    self.picks = picks
  }

  var current: MyraRecommendation? { picks.indices.contains(index) ? picks[index] : nil }
  var canSuggestAnother: Bool { picks.count > 1 }

  mutating func suggestAnother() {
    guard picks.count > 1 else { return }
    index += 1
    if index >= picks.count {
      index = 0
      hasWrapped = true
    }
  }

  /// Drops the current title for this evening and moves to the next one.
  mutating func dismissCurrent() {
    guard picks.indices.contains(index) else { return }
    picks.remove(at: index)
    if index >= picks.count {
      index = 0
      hasWrapped = !picks.isEmpty
    }
  }
}
