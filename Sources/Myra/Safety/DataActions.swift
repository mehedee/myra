import Foundation

/// The two Settings > Data actions that touch several parts of Myra. Both save a backup first and
/// change nothing when that fails. Each returns the sentence shown beside its button.
extension AppCoordinator {
  func clearWatchHistory() async -> String {
    guard await backups.backUpNow() else {
      return "Nothing was cleared, because the backup could not be saved."
    }
    do {
      try await entertainment.clearWatchHistory()
      return "Watch history cleared. A backup was saved first."
    } catch { return "Nothing was cleared. \(error.localizedDescription)" }
  }

  func resetSettings() async -> String {
    guard await backups.backUpNow() else {
      return "Nothing was reset, because the backup could not be saved."
    }
    MyraOptions.reset()
    MyraTextSize.current = .standard
    MyraAppearance.apply()
    fuzzyGlobalSearch = true
    library.indexingMode = .balanced
    // Skip markers and subtitle timing were set for single titles, so they are data, not settings.
    var playing = PlayerPersonalState()
    playing.markers = player.personalState.markers
    playing.subtitleSync = player.personalState.subtitleSync
    player.personalState = playing
    player.setSpeed(playing.speed)
    player.savePersonalState()
    var ai = MyraAISettings()
    ai.feedback = MyraAIStore.shared.settings.feedback
    MyraAIStore.shared.settings = ai
    entertainment.setNotifications(false)
    entertainment.setPreferredQuality(nil)
    updater.setAutomaticChecks(true)
    if LoginItem.isOn { _ = LoginItem.set(false) }
    if let settings {
      let standard = AppSettings()
      settings.themeRaw = standard.themeRaw
      settings.concurrentDownloads = standard.concurrentDownloads
      settings.connectionsPerFile = standard.connectionsPerFile
      settings.splitCount = standard.splitCount
      settings.retryCount = standard.retryCount
      settings.speedLimit = standard.speedLimit
      saveSettings()
    }
    return "Settings reset. A library backup was saved first."
  }
}
