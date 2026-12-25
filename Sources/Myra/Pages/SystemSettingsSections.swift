import ServiceManagement
import SwiftUI

/// Settings > General. Each switch is saved at once; the system ones are read by
/// `SystemIntegrationController` through the same keys.
struct GeneralSettingsSection: View {
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject private var store: EntertainmentStore
  @AppStorage(MyraOptions.startPageKey) private var startPage = StartPage.home
  @AppStorage(MyraOptions.confirmQuitKey) private var confirmQuit = true
  @AppStorage(MyraSystemPreferences.menuBarKey) private var menuBar = true
  @AppStorage(MyraSystemPreferences.widgetKey) private var widget = true
  @AppStorage(MyraSystemPreferences.spotlightKey) private var spotlight = true
  @AppStorage(MyraSystemPreferences.dockBadgeKey) private var dockBadge = true
  @AppStorage(MyraSystemPreferences.notificationsKey) private var notifications = false
  @State private var opensAtLogin = LoginItem.isOn
  @State private var loginMessage: String?
  @State private var notificationMessage: String?

  init(coordinator: AppCoordinator) {
    self.coordinator = coordinator
    _store = ObservedObject(wrappedValue: coordinator.entertainment)
  }

  private var appVersion: String {
    Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String
      ?? "Development"
  }

  var body: some View {
    SettingsGroup(title: "Opening") {
      SettingsToggleRow(
        title: "Open Myra when you log in",
        isOn: Binding(
          get: { opensAtLogin },
          set: {
            loginMessage = LoginItem.set($0)
            opensAtLogin = LoginItem.isOn
          }))
      if let loginMessage { SettingsInlineMessage(text: loginMessage) }
      SettingsRow(title: "Start on") {
        SettingsSelect(
          title: "Start on", selection: $startPage,
          options: StartPage.allCases.map { SettingsOption(value: $0, title: $0.title) })
      }
      SettingsToggleRow(title: "Ask before quitting during a download", isOn: $confirmQuit)
    }
    // Also changed in System Settings, so it is read again when Myra comes back to the front.
    .onReceive(
      NotificationCenter.default.publisher(for: NSApplication.didBecomeActiveNotification)
    ) { _ in opensAtLogin = LoginItem.isOn }
    SettingsUpdatesGroup(updater: coordinator.updater)
    SettingsGroup(title: "Notifications") {
      SettingsToggleRow(
        title: "New episodes of series you follow",
        isOn: Binding(
          get: { store.personal.preferences.notifications },
          set: { store.setNotifications($0) }))
      SettingsToggleRow(
        title: "Finished downloads, new titles and source problems",
        isOn: Binding(get: { notifications }, set: setNotifications))
      if let notificationMessage { SettingsInlineMessage(text: notificationMessage) }
    }
    SettingsGroup(
      title: "On your Mac",
      note:
        "These features send nothing off this Mac. Play Title and Search Library are also in the Shortcuts app."
    ) {
      SettingsToggleRow(
        title: "Menu bar item", detail: "Now playing, indexing and downloads", isOn: $menuBar)
      SettingsToggleRow(
        title: "Dock badge", detail: "Number of downloads in progress", isOn: $dockBadge)
      SettingsToggleRow(
        title: "Widgets",
        detail: "Progress and recent titles. Turning this off removes the widget data.",
        isOn: $widget)
      SettingsToggleRow(
        title: "Spotlight", detail: "Find titles by name. File names and paths are not shared.",
        isOn: $spotlight)
    }
    SettingsGroup(title: "About Myra \(appVersion)") {
      TMDBAttributionView()
        .font(.ui(size: 12))
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
  }

  /// macOS permission is asked for only when the user turns notifications on.
  private func setNotifications(_ enabled: Bool) {
    guard enabled else {
      notifications = false
      notificationMessage = nil
      return
    }
    Task {
      let granted = await SystemIntegrationController.requestNotificationPermission()
      notifications = granted
      notificationMessage =
        granted
        ? nil
        : "Notifications are off for Myra in System Settings. Turn them on there to receive them."
    }
  }
}

/// Whether macOS opens Myra at login. macOS keeps the setting, so nothing is stored here.
@MainActor
enum LoginItem {
  static var isOn: Bool { SMAppService.mainApp.status == .enabled }

  /// Returns what the user must do next, or nothing when the change was made.
  static func set(_ on: Bool) -> String? {
    do {
      if on { try SMAppService.mainApp.register() } else { try SMAppService.mainApp.unregister() }
    } catch {
      // Turning it off when it was never on is not a problem to report.
      if !on, SMAppService.mainApp.status != .enabled { return nil }
      return "macOS did not accept the change. \(error.localizedDescription)"
    }
    return SMAppService.mainApp.status == .requiresApproval
      ? "Allow Myra in System Settings, General, Login Items." : nil
  }
}

/// Settings > Downloads > Automation: the switch and the off-peak window for new episodes.
struct AutomationSettingsGroup: View {
  @AppStorage(MyraSystemPreferences.automaticDownloadsKey) private var enabled = false
  @AppStorage(MyraSystemPreferences.windowStartKey) private var windowStart =
    OffPeakWindow.standard.startMinute
  @AppStorage(MyraSystemPreferences.windowEndKey) private var windowEnd =
    OffPeakWindow.standard.endMinute

  private static let hourOptions: [SettingsOption<Int>] = (0..<24).map {
    SettingsOption(value: $0 * 60, title: OffPeakWindow.clockText($0 * 60))
  }

  var body: some View {
    SettingsGroup(
      title: "New episodes", note: "Myra must be open for these downloads to start."
    ) {
      SettingsToggleRow(
        title: "Download new episodes of series you follow",
        detail: "Found during indexing, then started between the hours below",
        isOn: $enabled)
      SettingsRow(title: "Only between") {
        HStack(spacing: 8) {
          SettingsSelect(title: "Start time", selection: $windowStart, options: Self.hourOptions)
          Text("and").foregroundStyle(MyraColor.text2)
          SettingsSelect(title: "End time", selection: $windowEnd, options: Self.hourOptions)
        }
      }
      .disabled(!enabled)
      if enabled, windowStart == windowEnd {
        SettingsInlineMessage(text: "Choose two different times.")
      }
    }
  }
}
