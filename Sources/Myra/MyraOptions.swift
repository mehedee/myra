import Foundation

/// Preferences added in 5.3.1. Each has its own key, and leaving it unset keeps the behaviour that
/// 5.3.0 had, so going back to 5.3.0 only ignores them.
enum MyraOptions {
  static let startPageKey = "myraStartPage"
  static let lastPageKey = "myraLastPage"
  static let confirmQuitKey = "myraConfirmQuit"
  static let compactSidebarKey = "myraSidebarCompact"
  static let badgeQualityKey = "myraBadgeQuality"
  static let badgeRatingKey = "myraBadgeRating"
  static let badgeWatchedKey = "myraBadgeWatched"
  static let newFolderScheduleKey = "myraNewFolderSchedule"
  static let pauseIndexingKey = "myraPauseIndexingDuringVideo"
  static let skipSecondsKey = "myraSkipSeconds"
  static let resumeKey = "myraResumeBehaviour"
  static let watchedPointKey = "myraWatchedPoint"
  static let countdownKey = "myraNextCountdown"
  static let subtitleSizeKey = "myraSubtitleSize"
  static let subtitleColourKey = "myraSubtitleColour"
  static let subtitleShadedKey = "myraSubtitleShaded"
  static let lowDiskKey = "myraLowDiskGB"
  static let whenFinishedKey = "myraWhenDownloadsFinish"

  /// The keys Reset Settings forgets. Schedules, keys, folders and per-title choices are not here.
  @MainActor static let resettable: [String] = [
    startPageKey, lastPageKey, confirmQuitKey, compactSidebarKey, badgeQualityKey, badgeRatingKey,
    badgeWatchedKey, newFolderScheduleKey, pauseIndexingKey, skipSecondsKey, resumeKey,
    watchedPointKey, countdownKey, subtitleSizeKey, subtitleColourKey, subtitleShadedKey,
    lowDiskKey, whenFinishedKey, MyraGlass.styleKey, MyraGlass.transparencyKey,
    MyraGlass.windowKey, MyraGlass.settingsKey, MyraGlass.playerKey, MyraGlass.simplerKey,
    MyraGlass.oldKey, TabMotion.key, SidebarHideStyle.key, SidebarState.collapsedKey,
    TitleGridLayout.cellKey, MyraAccent.defaultsKey, MyraTextSize.defaultsKey,
    MyraAppearance.familyKey, MyraAppearance.appearanceKey,
    MyraSystemPreferences.automaticDownloadsKey, MyraSystemPreferences.windowStartKey,
    MyraSystemPreferences.windowEndKey, MyraSystemPreferences.menuBarKey,
    MyraSystemPreferences.widgetKey, MyraSystemPreferences.spotlightKey,
    MyraSystemPreferences.dockBadgeKey, MyraSystemPreferences.notificationsKey,
    LibraryBackupService.keepKey, LibraryBackupService.dailyKey, "subtitlePreferredLanguage",
    "subtitleFallbackLanguage",
  ]

  @MainActor static func reset(_ defaults: UserDefaults = .standard) {
    for key in resettable { defaults.removeObject(forKey: key) }
  }

  static func bool(_ key: String, default value: Bool, _ defaults: UserDefaults = .standard)
    -> Bool
  {
    defaults.object(forKey: key) as? Bool ?? value
  }

  static func skipSeconds(_ defaults: UserDefaults = .standard) -> Int {
    let value = defaults.integer(forKey: skipSecondsKey)
    return [5, 10, 15, 30].contains(value) ? value : 10
  }

  static func countdown(_ defaults: UserDefaults = .standard) -> Int {
    min(30, max(0, defaults.integer(forKey: countdownKey)))
  }

  static func lowDiskGB(_ defaults: UserDefaults = .standard) -> Int {
    max(0, defaults.object(forKey: lowDiskKey) as? Int ?? 10)
  }
}

/// The page shown when Myra opens.
enum StartPage: String, CaseIterable, Identifiable, Sendable {
  case home, last, watchlist, downloads

  var id: String { rawValue }
  var title: String {
    switch self {
    case .home: "Home"
    case .last: "Last page"
    case .watchlist: "Watchlist"
    case .downloads: "Downloads"
    }
  }

  static func section(_ defaults: UserDefaults = .standard) -> AppSection {
    switch StartPage(rawValue: defaults.string(forKey: MyraOptions.startPageKey) ?? "") ?? .home {
    case .home: .home
    case .last:
      AppSection(rawValue: defaults.string(forKey: MyraOptions.lastPageKey) ?? "") ?? .home
    case .watchlist: .watchlist
    case .downloads: .downloads
    }
  }
}

/// What happens when a video that was started before is opened again.
enum ResumeBehaviour: String, CaseIterable, Identifiable, Sendable {
  case ask, resume, restart

  var id: String { rawValue }
  var title: String {
    switch self {
    case .ask: "Ask each time"
    case .resume: "Continue"
    case .restart: "Start again"
    }
  }

  static func current(_ defaults: UserDefaults = .standard) -> ResumeBehaviour {
    ResumeBehaviour(rawValue: defaults.string(forKey: MyraOptions.resumeKey) ?? "") ?? .ask
  }
}

/// How far into a video counts as watched. 0 keeps Myra's own rule: a film at its end, an episode
/// in its last ten seconds.
enum WatchedPoint {
  static let choices = [0, 85, 90, 95]

  static func title(_ value: Int) -> String { value == 0 ? "The end" : "\(value)%" }

  static func percent(_ defaults: UserDefaults = .standard) -> Int {
    let value = defaults.integer(forKey: MyraOptions.watchedPointKey)
    return choices.contains(value) ? value : 0
  }

  /// True when a chosen point has been passed. The standard rule is applied elsewhere.
  static func reached(seconds: Double, duration: Double, percent: Int) -> Bool {
    percent > 0 && duration > 0 && seconds / duration >= Double(percent) / 100
  }
}

/// Subtitle looks for text subtitles, as options for the bundled VLC engine.
struct SubtitleLook: Equatable, Sendable {
  /// Percent of the normal size.
  var size = 100
  var yellow = false
  var shaded = false

  static func current(_ defaults: UserDefaults = .standard) -> SubtitleLook {
    let size = defaults.object(forKey: MyraOptions.subtitleSizeKey) as? Int ?? 100
    return SubtitleLook(
      size: min(200, max(60, size)),
      yellow: defaults.string(forKey: MyraOptions.subtitleColourKey) == "yellow",
      shaded: defaults.bool(forKey: MyraOptions.subtitleShadedKey))
  }

  /// Nothing for the standard look, so an untouched setting plays exactly as before.
  var engineOptions: [String] {
    var options: [String] = []
    // VLC divides the picture height by this number: 16 is its normal size.
    if size != 100 {
      options.append("--freetype-rel-fontsize=\(Int((1600 / Double(size)).rounded()))")
    }
    if yellow { options.append("--freetype-color=16769098") }
    if shaded {
      options.append("--freetype-background-opacity=166")
      options.append("--freetype-background-color=0")
    }
    return options
  }
}

/// When downloads stop because the disk is nearly full.
enum LowDiskRule {
  /// Unknown free space, such as a drive that is not connected, never pauses anything.
  static func shouldPause(freeBytes: Int64?, limitGB: Int) -> Bool {
    guard limitGB > 0, let freeBytes else { return false }
    return freeBytes < Int64(limitGB) * 1_000_000_000
  }

  /// Free space where files would be written, from the nearest folder that exists. A missing
  /// external volume gives nil instead of the start-up disk's space.
  static func freeBytes(at path: String) -> Int64? {
    var url = URL(fileURLWithPath: (path as NSString).expandingTildeInPath)
    let parts = url.pathComponents
    if parts.count > 2, parts[1] == "Volumes",
      !FileManager.default.fileExists(atPath: "/Volumes/\(parts[2])")
    {
      return nil
    }
    while !FileManager.default.fileExists(atPath: url.path), url.path != "/" {
      url.deleteLastPathComponent()
    }
    return try? url.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey])
      .volumeAvailableCapacityForImportantUsage
  }
}

enum WhenDownloadsFinish: String, CaseIterable, Identifiable, Sendable {
  case nothing, showInFinder, sleep

  var id: String { rawValue }
  var title: String {
    switch self {
    case .nothing: "Do nothing"
    case .showInFinder: "Show in Finder"
    case .sleep: "Put the Mac to sleep"
    }
  }

  static func current(_ defaults: UserDefaults = .standard) -> WhenDownloadsFinish {
    WhenDownloadsFinish(rawValue: defaults.string(forKey: MyraOptions.whenFinishedKey) ?? "")
      ?? .nothing
  }
}
