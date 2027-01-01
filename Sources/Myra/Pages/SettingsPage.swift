import AppKit
import SwiftUI

/// Inline validation rules for values typed into Settings. Changes are applied as they are valid.
enum MyraSettingsValidation {
  /// aria2 speed limits: 0 for unlimited, or a whole number with an optional K or M suffix.
  static func isValidSpeedLimit(_ text: String) -> Bool {
    text.range(of: #"^(0|[1-9][0-9]*)[KkMm]?$"#, options: .regularExpression) != nil
  }

  static func speedLimitMessage(_ text: String) -> String? {
    isValidSpeedLimit(text)
      ? nil : "Use 0 for no limit, or a number with K or M, such as 500K or 10M."
  }

  /// A TMDB read access token is one unbroken string. Empty input is handled by the caller.
  static func tokenMessage(_ token: String) -> String? {
    let trimmed = token.trimmingCharacters(in: .whitespacesAndNewlines)
    if trimmed.isEmpty { return nil }
    return trimmed.rangeOfCharacter(from: .whitespacesAndNewlines) == nil
      ? nil : "Paste the read access token without spaces or line breaks."
  }
}

/// The Settings window: a tab bar, and one page of groups that slides in the direction of the tab
/// chosen. Everything saves as it changes.
struct SettingsView: View {
  @ObservedObject var coordinator: AppCoordinator
  @Bindable var settings: AppSettings
  @AppStorage(MyraAccent.defaultsKey) private var accentRaw = MyraAccent.default.rawValue
  @AppStorage(MyraTextSize.defaultsKey) private var textSize = MyraTextSize.standard.rawValue
  @AppStorage(MyraSettingsTab.key) private var selected = MyraSettingsTab.defaultTab
  @AppStorage(TabMotion.key) private var motionChoice = TabMotion.droplets
  @AppStorage(MyraGlass.simplerKey) private var simpler = true
  @ObservedObject private var conditions = GlassConditions.shared
  @StateObject private var accounts = AccountsModel()
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  /// The page on screen. It follows `selected` one step later, once the direction is known.
  @State private var shown = MyraSettingsTab.remembered()
  @State private var forward = true

  init(coordinator: AppCoordinator, settings: AppSettings) {
    self.coordinator = coordinator
    self.settings = settings
  }

  private var accent: MyraAccent { MyraAccent(rawValue: accentRaw) ?? .default }
  private var motion: TabMotion {
    motionChoice.resolved(
      reduceMotion: reduceMotion, simpler: simpler && conditions.isDemanding,
      liquidAvailable: MyraGlass.liquidAvailable)
  }

  var body: some View {
    VStack(spacing: 0) {
      SettingsTabBar(selection: $selected, accent: accent.color, motion: motion)
      Rectangle().fill(MyraColor.line).frame(height: 1)
      ZStack {
        ScrollView {
          VStack(alignment: .leading, spacing: 20) { page }
            .padding(.horizontal, 22)
            .padding(.vertical, 18)
            .frame(maxWidth: SettingsMetrics.windowWidth)
            .frame(maxWidth: .infinity)
        }
        .id(shown)
        .transition(
          .asymmetric(
            insertion: .move(edge: forward ? .trailing : .leading),
            removal: .move(edge: forward ? .leading : .trailing)))
      }
      .frame(maxWidth: .infinity, maxHeight: .infinity)
      .clipped()
    }
    .id(textSize)
    .foregroundStyle(MyraColor.text)
    .background {
      // Escape closes the window, as Command-W does.
      Button("Close") { NSApp.keyWindow?.performClose(nil) }
        .keyboardShortcut(.cancelAction).opacity(0).accessibilityHidden(true)
    }
    .glassWindow(MyraGlass.settingsKey)
    .navigationTitle(selected.title)
    // The Settings window is its own scene, so it needs the accent the main window applies.
    .environment(\.myraAccent, accent)
    .tint(accent.color)
    .task { await accounts.load() }
    .sheet(item: $accounts.editing) { account in
      AccountSheet(account: account, accounts: accounts, changed: accountChanged)
        .environment(\.myraAccent, accent)
        .tint(accent.color)
    }
    .onChange(of: selected) { _, new in
      forward = new.isAfter(shown)
      guard motion != .none else {
        shown = new
        return
      }
      // The page leaving reads its direction from the last drawing, so the move starts one turn
      // later. Reading `selected` then means quick clicks land on the last one.
      Task { @MainActor in withAnimation(.smooth(duration: 0.32)) { shown = selected } }
    }
    .onChange(of: settingsSnapshot) { _, _ in coordinator.saveSettings() }
  }

  @ViewBuilder private var page: some View {
    switch shown {
    case .general: GeneralSettingsSection(coordinator: coordinator)
    case .appearance:
      AppearanceSettingsSection(store: coordinator.entertainment, settings: settings)
    case .library: LibrarySettingsSection(coordinator: coordinator, library: coordinator.library)
    case .playback:
      PlaybackSettingsSection(
        player: coordinator.player, store: coordinator.entertainment, accounts: accounts)
    case .downloads: DownloadsSettingsSection(coordinator: coordinator, settings: settings)
    case .accounts: AccountsSettingsSection(accounts: accounts)
    case .ai: MyraAISettingsSection(accounts: accounts)
    case .data: DataSettingsSection(coordinator: coordinator, backups: coordinator.backups)
    }
  }

  private func accountChanged(_ account: MyraAccount) {
    Task {
      await accounts.load(account)
      switch account {
      case .tmdb:
        if accounts.state(.tmdb) == .connected { await coordinator.entertainment.enrich() }
      case .subtitles: await OpenSubtitlesService.shared.resetSession()
      case .openAI, .claude:
        MyraAIStore.shared.clearCache()
        MyraAIStore.shared.refreshAvailability()
      case .omdb: break
      }
    }
  }

  /// Every stored download and appearance value. A change to any of them is saved at once.
  private var settingsSnapshot: [String] {
    [
      settings.themeRaw, settings.downloadDirectory, settings.aria2PathOverride,
      String(settings.concurrentDownloads), String(settings.connectionsPerFile),
      String(settings.splitCount), String(settings.retryCount), settings.speedLimit,
    ]
  }
}

// MARK: - Appearance

struct AppearanceSettingsSection: View {
  @ObservedObject var store: EntertainmentStore
  @Bindable var settings: AppSettings
  @AppStorage(MyraAccent.defaultsKey) private var accent = MyraAccent.default
  @AppStorage(MyraTextSize.defaultsKey) private var textSize = MyraTextSize.standard.rawValue
  @AppStorage(MyraAppearance.appearanceKey) private var iconAppearance = MyraIconAppearance
    .automatic.rawValue
  @AppStorage(MyraGlass.styleKey) private var glassStyle = ""
  @AppStorage(MyraGlass.transparencyKey) private var transparency = -1.0
  @AppStorage(MyraGlass.windowKey) private var glassInWindow = true
  @AppStorage(MyraGlass.settingsKey) private var glassInSettings = true
  @AppStorage(MyraGlass.playerKey) private var glassInPlayer = true
  @AppStorage(MyraGlass.simplerKey) private var simpler = true
  @AppStorage(TabMotion.key) private var motion = TabMotion.droplets
  @AppStorage(TitleGridLayout.cellKey) private var posterSize = TitleGridLayout.defaultCell
  @AppStorage(MyraOptions.compactSidebarKey) private var compactSidebar = false
  @AppStorage(SidebarHideStyle.key) private var hideStyle = SidebarHideStyle.hidden
  @AppStorage(MyraOptions.badgeQualityKey) private var qualityBadge = false
  @AppStorage(MyraOptions.badgeRatingKey) private var ratingBadge = true
  @AppStorage(MyraOptions.badgeWatchedKey) private var watchedBadge = true
  @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
  @Environment(\.colorSchemeContrast) private var contrast
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var customisingHome = false

  private var glass: MyraGlass {
    _ = (glassStyle, transparency)
    return MyraGlass.load()
  }
  /// Why macOS is keeping glass off, if it is.
  private var glassOffReason: String? {
    if reduceTransparency { return "Glass is off now because Reduce Transparency is on in macOS." }
    if contrast == .increased {
      return "Glass is off now because Increase Contrast is on in macOS."
    }
    return nil
  }

  var body: some View {
    SettingsGroup(title: "Look") {
      SettingsRow(title: "Theme") {
        SegmentedControl(
          options: AppThemeMode.allCases.map { SegmentOption(value: $0, title: $0.displayName) },
          selection: $settings.theme
        )
        .accessibilityLabel("Theme")
      }
      SettingsRow(title: "Text size", detail: "An open player changes with the next video") {
        SegmentedControl(
          options: MyraTextSize.allCases.map { SegmentOption(value: $0, title: $0.title) },
          selection: Binding(
            get: { MyraTextSize(rawValue: textSize) ?? .standard },
            set: {
              MyraTextSize.current = $0
              textSize = $0.rawValue
            })
        )
        .accessibilityLabel("Text size")
      }
      SettingsRow(title: "Accent colour") { MyraAccentPicker(selection: $accent) }
    }
    SettingsGroup(
      title: "Glass",
      note: glassOffReason
        ?? "Glass turns off when Reduce Transparency or Increase Contrast is on in macOS."
    ) {
      SettingsRow(
        title: "Style",
        detail: MyraGlass.liquidAvailable
          ? nil : "Liquid Glass needs macOS 26 or later. This Mac shows Frosted instead."
      ) {
        SegmentedControl(
          options: MyraGlass.Style.allCases.map { SegmentOption(value: $0, title: $0.title) },
          selection: Binding(
            get: { glass.style },
            set: {
              // Both are written together, so an older choice cannot fill in half of a new one.
              transparency = glass.transparency
              glassStyle = $0.rawValue
            })
        )
        .accessibilityLabel("Glass style")
      }
      SettingsSliderRow(
        title: "Transparency",
        value: Binding(
          get: { glass.transparency * 100 },
          set: {
            glassStyle = glass.style.rawValue
            transparency = $0 / 100
          }),
        range: 0...100, step: 5, unit: "%"
      )
      .disabled(glass.style == .off)
      SettingsToggleRow(
        title: "In the Myra window", detail: "Sidebar, toolbar and page background",
        isOn: $glassInWindow)
      SettingsToggleRow(title: "In Settings and Manage Library", isOn: $glassInSettings)
      SettingsToggleRow(title: "In the player controls", isOn: $glassInPlayer)
      SettingsToggleRow(
        title: "Use simpler effects on battery and during video", detail: "Saves graphics power",
        isOn: $simpler)
    }
    SettingsGroup(
      title: "Movement",
      note: reduceMotion ? "Movement is off now because Reduce Motion is on in macOS." : nil
    ) {
      SettingsRow(
        title: "Changing tabs", detail: "The page slides left or right to match"
      ) {
        SegmentedControl(
          options: TabMotion.allCases.map { SegmentOption(value: $0, title: $0.title) },
          selection: $motion
        )
        .accessibilityLabel("Changing tabs")
      }
    }
    SettingsGroup(title: "Posters and lists") {
      SettingsSliderRow(
        title: "Poster size", detail: "Used on every page", value: $posterSize,
        range: TitleGridLayout.cellRange, step: 10, unit: " pt")
      SettingsRow(title: "Sidebar spacing") {
        SegmentedControl(
          options: [
            SegmentOption(value: true, title: "Compact"),
            SegmentOption(value: false, title: "Comfortable"),
          ], selection: $compactSidebar
        )
        .accessibilityLabel("Sidebar spacing")
      }
      SettingsRow(
        title: "When you hide the sidebar",
        detail: "Use the button in the header, or Control-Command-S"
      ) {
        SegmentedControl(
          options: SidebarHideStyle.allCases.map { SegmentOption(value: $0, title: $0.title) },
          selection: $hideStyle
        )
        .accessibilityLabel("When you hide the sidebar")
      }
      SettingsToggleRow(title: "Show quality on posters", isOn: $qualityBadge)
      SettingsToggleRow(title: "Show rating on posters", isOn: $ratingBadge)
      SettingsToggleRow(title: "Show a tick on watched titles", isOn: $watchedBadge)
    }
    SettingsGroup(title: "Home page") {
      SettingsRow(title: "Home rows", detail: "Choose what Home shows, and in what order") {
        Button("Customise…") { customisingHome = true }.buttonStyle(MyraButtonStyle())
      }
    }
    .sheet(isPresented: $customisingHome) {
      CustomiseHomeSheet(store: store).environment(\.myraAccent, accent).tint(accent.color)
    }
    SettingsGroup(title: "App icon") {
      SettingsRow(title: "Icon", detail: "Shown in the Dock. Finder always shows Aperture.") {
        MyraIconPicker()
      }
      SettingsRow(title: "Icon style") {
        SettingsSelect(
          title: "Icon style", selection: $iconAppearance,
          options: MyraIconAppearance.allCases.map {
            SettingsOption(value: $0.rawValue, title: $0.title)
          })
      }
    }
  }
}

// MARK: - Library

struct LibrarySettingsSection: View {
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var library: LibraryController
  @AppStorage(MyraOptions.newFolderScheduleKey) private var newFolders = IndexSchedule.daily
  @AppStorage(MyraOptions.pauseIndexingKey) private var pauseForVideo = false
  @Environment(\.openWindow) private var openWindow
  @State private var addingProvider = false
  @State private var confirmClear = false
  @State private var isClearing = false
  @State private var clearMessage: String?

  private var lastRefresh: String {
    if library.isRefreshing { return library.statusTitle + ". " + library.statusDetail }
    let videos = "\(library.libraryTotal.formatted()) videos"
    guard let date = library.lastRefresh else { return "Not yet refreshed · " + videos }
    return date.formatted(date: .abbreviated, time: .shortened) + " · " + videos
  }

  var body: some View {
    SettingsGroup(title: "Sources") {
      SettingsRow(
        title: "Add folders from a server", detail: "h5ai, Apache or nginx folder pages"
      ) {
        Button("Add a Provider…") { addingProvider = true }
          .buttonStyle(MyraButtonStyle(prominent: true))
      }
      SettingsRow(
        title: "Folders and schedules",
        detail: "Choose what is indexed, how often, and what to remove"
      ) {
        Button("Manage…") { openWindow(id: MyraWindowRestoration.manageLibraryWindowID) }
          .buttonStyle(MyraButtonStyle())
      }
    }
    .sheet(isPresented: $addingProvider) { ProviderPicker(coordinator: coordinator) }
    SettingsGroup(
      title: "Indexing",
      note:
        "Your library stays available during a refresh. If a server is offline, its titles are kept."
    ) {
      SettingsRow(title: "Last refresh", detail: lastRefresh) {
        HStack(spacing: 6) {
          if library.isRefreshing {
            Button(library.isPaused ? "Continue" : "Pause") { library.isPaused.toggle() }
              .buttonStyle(MyraButtonStyle())
            Button("Cancel") { library.cancel() }.buttonStyle(MyraButtonStyle())
          } else {
            Button("Refresh Now") { coordinator.refreshLibraryIndex() }
              .buttonStyle(MyraButtonStyle()).disabled(isClearing)
          }
        }
      }
      SettingsRow(
        title: "Speed", detail: "Balanced scans two folders at a time. Low Impact scans one."
      ) {
        SegmentedControl(
          options: LibraryController.IndexingMode.allCases.map {
            SegmentOption(value: $0, title: $0.rawValue)
          }, selection: $library.indexingMode
        )
        .accessibilityLabel("Indexing speed")
      }
      SettingsRow(
        title: "Check newly added folders", detail: "Folders you already have keep their schedule"
      ) {
        SettingsSelect(
          title: "Check newly added folders", selection: $newFolders,
          options: IndexSchedule.allCases.map { SettingsOption(value: $0, title: $0.rawValue) })
      }
      SettingsToggleRow(title: "Pause during video", isOn: $pauseForVideo)
    }
    SendToTVSection(sender: coordinator.tvSender)
    SettingsGroup(
      title: "Clean up",
      note:
        "To find folders that can no longer be read, open Manage Library and choose Problems."
    ) {
      SettingsRow(
        title: "Clear the index",
        detail:
          "Removes the saved list of videos. Sources, watched titles, ratings, downloads and backups are kept."
      ) {
        Button("Clear…", role: .destructive) { confirmClear = true }
          .buttonStyle(MyraButtonStyle()).disabled(isClearing)
      }
      if let clearMessage { SettingsInlineMessage(text: clearMessage) }
    }
    .confirmationDialog("Clear the index?", isPresented: $confirmClear) {
      Button("Clear Index", role: .destructive) { clear() }
    } message: {
      Text(
        "Movies and series disappear until you press Refresh. A full scan can take hours for a large library."
      )
    }
  }

  private func clear() {
    isClearing = true
    clearMessage = "Clearing…"
    Task {
      do {
        try await library.clearIndex()
        clearMessage = "The index is empty. Press Refresh Now to scan your sources again."
      } catch { clearMessage = "Nothing was removed. \(error.localizedDescription)" }
      isClearing = false
    }
  }
}

// MARK: - Playback

struct PlaybackSettingsSection: View {
  @ObservedObject var player: EmbeddedPlayerModel
  @ObservedObject var store: EntertainmentStore
  @ObservedObject var accounts: AccountsModel
  @AppStorage(MyraOptions.skipSecondsKey) private var skip = 10
  @AppStorage(MyraOptions.resumeKey) private var resume = ResumeBehaviour.ask
  @AppStorage(MyraOptions.watchedPointKey) private var watchedPoint = 0
  @AppStorage(MyraOptions.countdownKey) private var countdown = 0
  @AppStorage(MyraOptions.subtitleSizeKey) private var subtitleSize = 100
  @AppStorage(MyraOptions.subtitleColourKey) private var subtitleColour = "white"
  @AppStorage(MyraOptions.subtitleShadedKey) private var subtitleShaded = false

  private static let languages: [(String, String)] = [
    ("default", "Source default"), ("en", "English"), ("bn", "Bengali"), ("hi", "Hindi"),
    ("fr", "French"), ("es", "Spanish"), ("ja", "Japanese"), ("ko", "Korean"),
  ]

  var body: some View {
    SettingsGroup(title: "Player") {
      SettingsToggleRow(
        title: "Play the next episode automatically", isOn: $player.personalState.autoplay)
      SettingsToggleRow(
        title: "Skip intros and credits", detail: "Uses the markers you set in the player",
        isOn: $player.personalState.automaticSkipping)
      SettingsRow(title: "Default speed") {
        SettingsSelect(
          title: "Default speed",
          selection: Binding(get: { player.speed }, set: { player.setSpeed($0) }),
          options: [Float(0.5), 0.75, 1, 1.25, 1.5, 2].map {
            SettingsOption(value: $0, title: String(format: "%.2g×", $0))
          })
      }
      SettingsRow(
        title: "Preferred quality",
        detail:
          "The closest is used if a title does not have it. A choice you save for one title wins."
      ) {
        SettingsSelect(
          title: "Preferred quality",
          selection: Binding(
            get: { store.personal.preferences.preferredQuality ?? "highest" },
            set: { store.setPreferredQuality($0 == "highest" ? nil : $0) }),
          options: BestVersionPicker.qualityChoices.map {
            SettingsOption(value: $0, title: $0 == "highest" ? "Highest available" : $0)
          })
      }
    }
    .onChange(of: player.personalState) { _, _ in player.savePersonalState() }
    SettingsGroup(title: "Controls") {
      SettingsRow(title: "Arrow keys skip", detail: "Shift skips 60 seconds, Option skips 3") {
        SettingsSelect(
          title: "Arrow keys skip", selection: $skip,
          options: [5, 10, 15, 30].map { SettingsOption(value: $0, title: "\($0) seconds") })
      }
      SettingsRow(title: "When you open a started video") {
        SettingsSelect(
          title: "When you open a started video", selection: $resume,
          options: ResumeBehaviour.allCases.map { SettingsOption(value: $0, title: $0.title) })
      }
      SettingsRow(title: "Mark as watched at") {
        SettingsSelect(
          title: "Mark as watched at", selection: $watchedPoint,
          options: WatchedPoint.choices.map {
            SettingsOption(value: $0, title: WatchedPoint.title($0))
          })
      }
      SettingsRow(title: "Countdown to the next episode") {
        SettingsSelect(
          title: "Countdown to the next episode", selection: $countdown,
          options: [0, 5, 10, 15].map {
            SettingsOption(value: $0, title: $0 == 0 ? "None" : "\($0) seconds")
          })
      }
      .disabled(!player.personalState.autoplay)
    }
    SettingsGroup(
      title: "Subtitle style",
      note:
        "Used from the next video. Does not change subtitles that are part of the picture or that bring their own style."
    ) {
      SubtitleSample(
        look: SubtitleLook(
          size: subtitleSize, yellow: subtitleColour == "yellow", shaded: subtitleShaded))
      SettingsSliderRow(
        title: "Size",
        value: Binding(get: { Double(subtitleSize) }, set: { subtitleSize = Int($0) }),
        range: 60...200, step: 10, unit: "%")
      SettingsRow(title: "Colour") {
        SegmentedControl(
          options: [
            SegmentOption(value: "white", title: "White"),
            SegmentOption(value: "yellow", title: "Yellow"),
          ], selection: $subtitleColour
        )
        .accessibilityLabel("Subtitle colour")
      }
      SettingsRow(title: "Background") {
        SegmentedControl(
          options: [
            SegmentOption(value: false, title: "None"), SegmentOption(value: true, title: "Shaded"),
          ], selection: $subtitleShaded
        )
        .accessibilityLabel("Subtitle background")
      }
    }
    SettingsGroup(
      title: "Languages", note: "Tracks you choose in the player apply to that video only."
    ) {
      SettingsRow(title: "Audio") {
        SettingsSelect(
          title: "Audio language", selection: $player.personalState.audioLanguage,
          options: SettingsChoices.strings(
            Self.languages, current: player.personalState.audioLanguage))
      }
      SettingsRow(title: "Subtitles") {
        SettingsSelect(
          title: "Subtitle language", selection: $player.personalState.subtitleLanguage,
          options: SettingsChoices.strings(
            [("off", "Off")] + Self.languages, current: player.personalState.subtitleLanguage))
      }
    }
    SubtitleSettingsSection(accounts: accounts)
  }
}

/// The chosen subtitle look over a dark picture.
private struct SubtitleSample: View {
  let look: SubtitleLook

  var body: some View {
    Text("This is how subtitles look")
      .font(.system(size: 18 * Double(look.size) / 100, weight: .medium))
      .foregroundStyle(look.yellow ? Color(red: 1, green: 0.88, blue: 0.26) : .white)
      .shadow(color: .black, radius: look.shaded ? 0 : 1.5)
      .padding(.horizontal, 8).padding(.vertical, 2)
      .background(.black.opacity(look.shaded ? 0.65 : 0))
      .lineLimit(1).minimumScaleFactor(0.5)
      .frame(maxWidth: .infinity).frame(height: 84)
      .background(
        LinearGradient(
          colors: [Color(white: 0.34), Color(white: 0.12)], startPoint: .top, endPoint: .bottom)
      )
      .accessibilityLabel("Subtitle sample")
  }
}

// MARK: - Downloads

struct DownloadsSettingsSection: View {
  @ObservedObject var coordinator: AppCoordinator
  @Bindable var settings: AppSettings
  @AppStorage(MyraOptions.lowDiskKey) private var lowDisk = 10
  @AppStorage(MyraOptions.whenFinishedKey) private var whenFinished = WhenDownloadsFinish.nothing

  /// aria2 speed values: 0 is unlimited.
  static let speedLimits: [(String, String)] = [
    ("0", "Unlimited"), ("500K", "500 KB/s"), ("1M", "1 MB/s"), ("2M", "2 MB/s"),
    ("5M", "5 MB/s"), ("10M", "10 MB/s"), ("20M", "20 MB/s"),
  ]

  private var aria2Executable: URL? {
    try? Aria2Controller.discoverExecutable(override: settings.aria2PathOverride)
  }

  private var aria2Detail: String {
    guard let aria2Executable else {
      return "Not found. Install it with Homebrew: brew install aria2"
    }
    let detected = settings.aria2PathOverride.trimmingCharacters(in: .whitespaces).isEmpty
    return detected ? "Found automatically" : aria2Executable.path
  }

  var body: some View {
    SettingsGroup(title: "Location") {
      SettingsRow(
        title: "Save downloads to",
        detail: (settings.downloadDirectory as NSString).abbreviatingWithTildeInPath
      ) {
        Button("Choose…") { coordinator.chooseDownloadDirectory() }.buttonStyle(MyraButtonStyle())
      }
      SettingsRow(title: "aria2", detail: aria2Detail) {
        StatusPill(
          text: aria2Executable == nil ? "Missing" : "Ready",
          style: aria2Executable == nil ? .err : .ok)
      }
    }
    AutomationSettingsGroup()
    SettingsGroup(title: "Safety", note: "Files are never deleted to make room.") {
      SettingsRow(title: "Pause when free space is below") {
        SettingsSelect(
          title: "Pause when free space is below", selection: $lowDisk,
          options: SettingsChoices.numbers([0, 5, 10, 20, 50], current: lowDisk) {
            $0 == 0 ? "Never" : "\($0) GB"
          })
      }
      SettingsRow(
        title: "When all downloads finish",
        detail: whenFinished == .sleep
          ? "Myra shows a one-minute warning that you can cancel, and waits while a video plays."
          : nil
      ) {
        SettingsSelect(
          title: "When all downloads finish", selection: $whenFinished,
          options: WhenDownloadsFinish.allCases.map { SettingsOption(value: $0, title: $0.title) })
      }
    }
    SettingsGroup(title: "Speed") {
      SettingsRow(title: "Files at the same time") {
        SettingsSelect(
          title: "Files at the same time", selection: $settings.concurrentDownloads,
          options: SettingsChoices.numbers(Array(1...20), current: settings.concurrentDownloads))
      }
      SettingsRow(title: "Speed limit for each file") {
        SettingsSelect(
          title: "Speed limit for each file", selection: $settings.speedLimit,
          options: SettingsChoices.strings(Self.speedLimits, current: settings.speedLimit))
      }
      SettingsDisclosure(title: "Advanced", detail: "Connections, parts, retries, aria2 path") {
        SettingsRow(title: "Connections per file") {
          SettingsSelect(
            title: "Connections per file", selection: $settings.connectionsPerFile,
            options: SettingsChoices.numbers(Array(1...16), current: settings.connectionsPerFile))
        }
        SettingsRow(title: "Parts per file") {
          SettingsSelect(
            title: "Parts per file", selection: $settings.splitCount,
            options: SettingsChoices.numbers(Array(1...16), current: settings.splitCount))
        }
        SettingsRow(title: "Retries") {
          SettingsSelect(
            title: "Retries", selection: $settings.retryCount,
            options: SettingsChoices.numbers(Array(1...20), current: settings.retryCount))
        }
        SettingsRow(title: "aria2 path", detail: "Leave empty to find it automatically") {
          TextField("Find automatically", text: $settings.aria2PathOverride)
            .textFieldStyle(.roundedBorder).labelsHidden().frame(width: 220)
            .accessibilityLabel("aria2 path")
        }
      }
    }
  }
}

/// The Updates panel: the automatic-check switch, the installed version with Check Now, and the status note.
struct SettingsUpdatesGroup: View {
  @ObservedObject var updater: AppUpdater

  private var installedVersion: String {
    let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String
    let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String
    return "Myra \(version ?? "Development") (\(build ?? "—"))"
  }

  private var statusNote: String {
    var lines: [String] = []
    if let date = updater.lastCheck {
      lines.append("Last checked \(date.formatted()).")
    }
    lines.append(updater.configurationProblem ?? updater.status)
    return lines.joined(separator: "\n")
  }

  var body: some View {
    SettingsGroup(title: "Updates", note: statusNote) {
      SettingsToggleRow(
        title: "Check for updates automatically",
        detail: "Once a day while Myra is open. Myra asks before it installs.",
        isOn: Binding(get: { updater.automaticallyChecks }, set: updater.setAutomaticChecks)
      )
      .disabled(updater.configurationProblem != nil)
      SettingsRow(title: installedVersion) {
        Button("Check Now") { updater.checkForUpdates() }
          .buttonStyle(MyraButtonStyle())
          .disabled(!updater.canCheckForUpdates)
      }
    }
  }
}
