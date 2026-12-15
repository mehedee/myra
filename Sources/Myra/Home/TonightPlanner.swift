import Foundation

/// What fits into the evening: titles laid end to end on a four-hour line, starting now.
struct TonightPlan: Sendable {
  struct Block: Identifiable, Sendable {
    let title: EntertainmentTitle
    let minutes: Int
    /// Minutes from now when the block starts.
    let start: Int
    let isResume: Bool
    let reasons: [String]
    var id: String { title.id }
    var end: Int { start + minutes }
  }

  var blocks: [Block] = []
  var now: Date = .now
  /// Minutes available: the chosen finish time, or the whole line.
  var limit = TonightPlanner.lineMinutes
  var hasLimit = false
  /// The shortest candidate that does not fit, named when nothing can be planned.
  var blocked: Block?
  /// Candidates left out because their running time is not known.
  var unknownRuntime = 0

  var endMinute: Int { blocks.last?.end ?? 0 }
  var ends: Date { now.addingTimeInterval(Double(endMinute) * 60) }
  func date(atMinute minute: Int) -> Date { now.addingTimeInterval(Double(minute) * 60) }
}

/// Plans the Tonight line on this Mac from known running times. It never starts playback.
enum TonightPlanner {
  static let lineMinutes = 240
  static let step = 15
  static let maximumBlocks = 4

  /// Minutes a title needs: what is left of an unfinished file, else its known running time.
  static func minutes(_ title: EntertainmentTitle) -> Int? {
    if let resume = title.resumeVersion, resume.duration > 0 {
      return max(1, Int(((resume.duration - resume.progressSeconds) / 60).rounded(.up)))
    }
    return title.metadata?.runtimeMinutes.flatMap { $0 > 0 ? $0 : nil }
  }

  static func plan(
    resume: EntertainmentTitle?, ranked: [MyraRecommendation], now: Date, finishBy: Date?
  ) -> TonightPlan {
    var plan = TonightPlan(now: now)
    if let finishBy {
      plan.hasLimit = true
      plan.limit = min(lineMinutes, max(0, Int(finishBy.timeIntervalSince(now) / 60)))
    }
    var candidates: [(title: EntertainmentTitle, reasons: [String])] = []
    if let resume { candidates.append((resume, ["Continue where you left off"])) }
    candidates += ranked.filter { $0.id != resume?.id }.map { ($0.title, $0.reasons) }
    var cursor = 0
    var shortest: TonightPlan.Block?
    for candidate in candidates {
      guard let minutes = minutes(candidate.title) else {
        plan.unknownRuntime += 1
        continue
      }
      let block = TonightPlan.Block(
        title: candidate.title, minutes: minutes, start: cursor,
        isResume: candidate.title.resumeVersion != nil, reasons: candidate.reasons)
      if plan.blocks.count < maximumBlocks, cursor + minutes <= plan.limit {
        plan.blocks.append(block)
        cursor += minutes
      } else if shortest.map({ minutes < $0.minutes }) ?? true {
        shortest = TonightPlan.Block(
          title: block.title, minutes: minutes, start: 0, isResume: block.isResume, reasons: [])
      }
    }
    if plan.blocks.isEmpty { plan.blocked = shortest }
    return plan
  }

  /// The next quarter hour at or after `date`, so finish times read as 23:15 and not 23:09.
  static func quarter(after date: Date, calendar: Calendar = .current) -> Date {
    let minute = calendar.component(.minute, from: date)
    let start = calendar.dateInterval(of: .hour, for: date)?.start ?? date
    return start.addingTimeInterval(Double((minute + step - 1) / step * step) * 60)
  }

  /// Finish times offered on the line: every quarter hour from 30 minutes to four hours ahead.
  static func finishTimes(now: Date) -> [Date] {
    let first = quarter(after: now.addingTimeInterval(30 * 60))
    return (0..<16).map { first.addingTimeInterval(Double($0 * step) * 60) }
      .filter { $0.timeIntervalSince(now) <= Double(lineMinutes * 60) }
  }
}

extension TonightPlanner {
  /// The next full or half hour after `date`, where the line draws its first tick.
  static func halfHour(after date: Date, calendar: Calendar = .current) -> Date {
    let start = calendar.dateInterval(of: .hour, for: date)?.start ?? date
    return start.addingTimeInterval(calendar.component(.minute, from: date) < 30 ? 1800 : 3600)
  }
}
