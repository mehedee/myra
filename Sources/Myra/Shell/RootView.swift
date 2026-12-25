import AppKit
import SwiftData
import SwiftUI

/// Sidebar destinations. Settings lives in the Settings window (⌘,), not the sidebar.
enum AppSection: String, CaseIterable, Identifiable {
  case home
  case movies
  case series
  case watchlist
  case insights
  case sources
  case downloads
  case collections
  case attention

  var id: String { rawValue }

  var title: String {
    switch self {
    case .home: "Home"
    case .movies: "Movies"
    case .series: "TV Series"
    case .watchlist: "Watchlist"
    case .insights: "Insights"
    case .sources: "Sources"
    case .downloads: "Downloads"
    case .collections: "Collections"
    case .attention: "Needs Attention"
    }
  }

  var icon: String {
    switch self {
    case .home: "house"
    case .movies: "film"
    case .series: "tv"
    case .watchlist: "bookmark"
    case .insights: "chart.bar"
    case .sources: "server.rack"
    case .downloads: "arrow.down.circle"
    case .collections: "square.stack"
    case .attention: "exclamationmark.triangle"
    }
  }

  /// The placeholder for the toolbar search field on this page.
  var searchPrompt: String {
    switch self {
    case .home: "Search your library"
    case .movies: "Search movies"
    case .series: "Search series"
    case .watchlist: "Search watchlist"
    case .insights: "Search titles"
    case .sources: "Search sources"
    case .downloads: "Search downloads"
    case .collections: "Search collections"
    case .attention: "Search unmatched files"
    }
  }
}

/// Counts shown beside sidebar items. The sidebar hides a badge whose count is zero.
enum ShellBadges {
  /// Downloads that are waiting or running. Paused and finished batches are not counted.
  static func downloads(_ batches: [DownloadBatch]) -> Int {
    batches.filter { $0.status == .active || $0.status == .queued }.count
  }
}

/// Text for the sidebar footer's last-scan line.
enum ShellFooterText {
  static func scanned(_ date: Date?, now: Date = .now) -> String {
    guard let date else { return "Not yet scanned" }
    return "Scanned " + RelativeDateTimeFormatter().localizedString(for: date, relativeTo: now)
  }
}

/// What Hide Sidebar leaves behind: nothing, or the icons.
enum SidebarHideStyle: String, CaseIterable, Identifiable, Sendable {
  case hidden, icons

  static let key = "myraSidebarHideStyle"
  var id: String { rawValue }
  var title: String { self == .hidden ? "Hide completely" : "Keep icons" }

  /// Written once, at the first launch of 5.3.1: a sidebar already collapsed to icons keeps them.
  static func settle(_ defaults: UserDefaults = .standard) {
    guard defaults.string(forKey: key) == nil else { return }
    let style: SidebarHideStyle =
      defaults.bool(forKey: SidebarState.collapsedKey) ? .icons : .hidden
    defaults.set(style.rawValue, forKey: key)
  }
}

/// The sidebar's measurements and stored state. Shown it is 232 pt wide; hidden it is gone, or a
/// 78 pt rail of icons. The choice is remembered between launches.
enum SidebarState {
  static let collapsedKey = "myraSidebarCollapsed"
  static let expandedWidth: CGFloat = 232
  static let railWidth: CGFloat = 78

  static func width(collapsed: Bool, style: SidebarHideStyle) -> CGFloat {
    guard collapsed else { return expandedWidth }
    return style == .icons ? railWidth : 0
  }

  /// The header starts after the window buttons when no sidebar holds them.
  static func headerInset(collapsed: Bool, style: SidebarHideStyle) -> CGFloat {
    width(collapsed: collapsed, style: style) == 0 ? railWidth + 4 : 12
  }
}

struct RootView: View {
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject private var player: EmbeddedPlayerModel
  @Environment(\.modelContext) private var modelContext
  @AppStorage(MyraAccent.defaultsKey) private var accentRaw = MyraAccent.default.rawValue
  @AppStorage(SidebarState.collapsedKey) private var sidebarCollapsed = false
  @AppStorage(SidebarHideStyle.key) private var hideStyle = SidebarHideStyle.hidden
  /// Part of the pages' identity: a new size rebuilds them with the new fonts.
  @AppStorage(MyraTextSize.defaultsKey) private var textSize = MyraTextSize.standard.rawValue
  @AppStorage(MyraOptions.badgeQualityKey) private var qualityBadge = false
  @AppStorage(MyraOptions.badgeRatingKey) private var ratingBadge = true
  @AppStorage(MyraOptions.badgeWatchedKey) private var watchedBadge = true
  @ObservedObject private var navigator: ShellNavigator
  @ObservedObject private var trailers: TrailerController
  @Environment(\.openSettings) private var openSettings
  @Environment(\.openWindow) private var openWindow
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var posterOrigin: PosterTap?
  @State private var showingPalette = false
  @State private var ask: AskRequest?
  /// A header action waiting for the page that owns it (new collection, accept confident matches).
  @State private var pageAction: ShellPageAction?
  /// First-run setup, shown only while no library exists.
  @State private var showingSetup = false
  /// Home and its See All pages share one filter; Movies and TV Series keep their own.
  @StateObject private var filters = LibraryFilterModel()
  @StateObject private var movieFilters = LibraryFilterModel()
  @StateObject private var seriesFilters = LibraryFilterModel()
  @FocusState private var searchFocused: Bool

  init(coordinator: AppCoordinator) {
    self.coordinator = coordinator
    _player = ObservedObject(wrappedValue: coordinator.player)
    _navigator = ObservedObject(wrappedValue: coordinator.navigator)
    _trailers = ObservedObject(wrappedValue: coordinator.trailers)
  }

  private var fullscreenPlayback: Bool { player.media != nil && player.isFullscreen }

  private var accent: MyraAccent { MyraAccent(rawValue: accentRaw) ?? .default }

  private func toggleSidebar() {
    withAnimation(MyraMotion.animation(MyraMotion.standard, reduceMotion: reduceMotion)) {
      sidebarCollapsed.toggle()
    }
  }

  private var section: AppSection { navigator.section }
  private var request: SeeAllRequest? {
    if case .seeAll(let request) = navigator.base { request } else { nil }
  }
  private var openTitleID: String? {
    if case .title(let id) = navigator.current { id } else { nil }
  }

  /// Lists open with their own large heading, so the header does not repeat it.
  private var pageShowsItsName: Bool {
    openTitleID == nil
      && (request != nil || [.movies, .series, .watchlist].contains(section))
  }

  private func openAccounts() {
    MyraSettingsTab.accounts.remember()
    openSettings()
  }

  private func show(_ target: AppSection) { navigator.open(.section(target)) }

  private func openAsk(
    _ feature: MyraAIFeature = .smartPick, _ title: EntertainmentTitle? = nil, _ prompt: String = ""
  ) {
    ask = AskRequest(feature: feature, title: title, prompt: prompt)
  }

  private var commandContext: MyraCommandContext {
    MyraCommandContext(coordinator: coordinator, player: player)
  }

  /// Overall progress for the toolbar ring and its popover. Built from controller state only.
  private var downloads: DownloadOverview {
    DownloadOverview.make(batches: coordinator.batches)
  }

  var body: some View {
    ZStack {
      shell
        .opacity(player.showsPlayerInWindow ? 0 : 1)
        .allowsHitTesting(!player.showsPlayerInWindow)
        // Behind the player or a trailer the pages take no keys, focus or VoiceOver.
        .disabled(player.showsPlayerInWindow || trailers.isOpen)
        .accessibilityHidden(player.showsPlayerInWindow || trailers.isOpen)
      if showingPalette, !player.showsPlayerInWindow {
        CommandPalette(
          coordinator: coordinator, store: coordinator.entertainment,
          askMyra: { openAsk(.assistant, nil, $0) }, close: { showingPalette = false })
      }
      if player.showsPlayerInWindow {
        EmbeddedPlayerView(coordinator: coordinator, player: player)
      }
      TrailerOverlay(controller: trailers, openSettings: { openAccounts() })
    }
    // The header sits in the top row with the window buttons, so the shell runs under the hidden
    // title bar.
    .ignoresSafeArea(edges: fullscreenPlayback ? .all : .top)
    .sheet(item: $coordinator.playbackChoices) { choices in
      PlaybackChoicesView(
        choices: choices, play: coordinator.playChosenVersion,
        rememberQuality: { coordinator.entertainment.setTitleQuality(titleID: $0, quality: $1) })
    }
    .sheet(isPresented: $showingSetup) {
      FirstRunSetupView(coordinator: coordinator, isPresented: $showingSetup)
    }
    .sheet(
      isPresented: Binding(
        get: { coordinator.pick != nil }, set: { if !$0 { coordinator.pick = nil } })
    ) {
      PickView(coordinator: coordinator, store: coordinator.entertainment) {
        navigator.open(.title($0.id))
      }
    }
    .sheet(item: $ask) { request in
      MyraAIWorkspaceView(
        store: coordinator.entertainment, initialFeature: request.feature,
        initialTitle: request.title, initialPrompt: request.prompt
      ) { title in
        ask = nil
        coordinator.start(title)
      }
    }
    .overlay(alignment: .bottomTrailing) {
      if let prompt = coordinator.postPlayPrompt, !player.showsPlayerInWindow {
        PostPlayPromptView(prompt: prompt, store: coordinator.entertainment) {
          coordinator.postPlayPrompt = nil
        }
        .padding(20)
        .transition(reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity))
        .task(id: prompt.id) {
          // The question goes away on its own; it is never asked again for this viewing.
          try? await Task.sleep(for: .seconds(45))
          if coordinator.postPlayPrompt?.id == prompt.id { coordinator.postPlayPrompt = nil }
        }
      }
    }
    .overlay(alignment: .topTrailing) {
      if let message = coordinator.toastMessage, !fullscreenPlayback {
        ToastView(message: message)
          .padding(.top, 12)
          .padding(.trailing, 16)
          .transition(reduceMotion ? .opacity : .move(edge: .top).combined(with: .opacity))
      }
    }
    .background(PlayerWindowAttachment(player: player))
    .font(.ui(size: 13, weight: .regular, design: .default))
    .foregroundStyle(MyraColor.text)
    .environment(\.defaultMinListRowHeight, 42)
    .environment(\.myraAccent, accent)
    // One sheet of glass behind the whole window. Nothing shows through a video, so it stops there.
    .environment(
      \.posterBadges,
      PosterBadges(quality: qualityBadge, rating: ratingBadge, watched: watchedBadge)
    )
    .glassWindow(MyraGlass.windowKey, isCovered: player.showsPlayerInWindow)
    .onChange(of: player.media != nil, initial: true) { _, playing in
      GlassConditions.shared.hasVideo = playing
    }
    .onReceive(coordinator.library.$showIndexManagement) { show in
      guard show else { return }
      openWindow(id: MyraWindowRestoration.manageLibraryWindowID)
      DispatchQueue.main.async { coordinator.library.showIndexManagement = false }
    }
    .background(IndexCompletionAlert(library: coordinator.library))
    .tint(accent.color)
    .preferredColorScheme(preferredColorScheme)
    .environment(\.openTitle) { navigator.open(.title($0.id)) }
    .environment(\.playTrailer) { coordinator.playTrailer(for: $0) }
    .onChange(of: navigator.current, initial: true) { _, _ in
      trailers.close()
      showingPalette = false
      coordinator.currentSection = navigator.section
      UserDefaults.standard.set(navigator.section.rawValue, forKey: MyraOptions.lastPageKey)
      coordinator.canGoBack = navigator.canGoBack
      coordinator.canGoForward = navigator.canGoForward
    }
    .onChange(of: coordinator.searchText) { _, text in
      // Typing in the header searches the page under a title, so that page comes forward.
      if !text.isEmpty, navigator.current.isTitle { navigator.open(navigator.base) }
    }
    .onReceive(NotificationCenter.default.publisher(for: MyraCommand.notification)) { note in
      guard let command = MyraCommand(notification: note) else { return }
      handle(command)
    }
    .navigationTitle("Myra")
    // `.windowStyle(.hiddenTitleBar)` already leaves no toolbar and no title. Do not also hide
    // `.windowToolbar`: that hides the title bar with the close, minimise and zoom buttons in it.
  }

  /// Sidebar, header and the active page, laid out as the approved preview window.
  private var shell: some View {
    HStack(spacing: 0) {
      if SidebarState.width(collapsed: sidebarCollapsed, style: hideStyle) > 0 {
        ShellSidebar(
          section: Binding(get: { section }, set: { show($0) }),
          collapsed: sidebarCollapsed,
          coordinator: coordinator,
          library: coordinator.library,
          entertainment: coordinator.entertainment
        )
        .id(textSize)
        .transition(reduceMotion ? .opacity : .move(edge: .leading))
      }
      VStack(spacing: 0) {
        header.id(textSize)
        GeometryReader { page in
          pageContent(size: page.size)
            .id(textSize)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .coordinateSpace(name: "MyraPage")
            .environment(\.posterTap, $posterOrigin)
        }
      }
      .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
    .frame(maxWidth: .infinity, maxHeight: .infinity)
    .task {
      // Each page has its own search, so the words are cleared when the page changes.
      navigator.onBaseChange = { [weak coordinator] in coordinator?.searchText = "" }
      coordinator.configure(modelContext: modelContext)
      if SetupCheck.needsFirstRun(
        sourceCount: coordinator.categories.count,
        libraryFileExists: SetupCheck.libraryFileExists())
      {
        showingSetup = true
      }
    }
    .alert(
      "Myra",
      isPresented: Binding(
        get: { coordinator.errorMessage != nil },
        set: { if !$0 { coordinator.errorMessage = nil } }
      )
    ) {
      Button("OK") { coordinator.errorMessage = nil }
    } message: {
      Text(coordinator.errorMessage ?? "Unknown error")
    }
    .alert(
      "Your Mac goes to sleep in a minute",
      isPresented: Binding(
        get: { coordinator.isAboutToSleep }, set: { if !$0 { coordinator.cancelSleep() } })
    ) {
      Button("Stay Awake", role: .cancel) { coordinator.cancelSleep() }
      Button("Sleep Now") { coordinator.sleepNow() }
    } message: {
      Text("All downloads are finished. You can change this in Settings, Downloads.")
    }
  }

  /// Home stays alive behind other pages, and the page under a title stays as it was, so going
  /// back returns to the same scroll position without preparing anything again.
  private func pageContent(size: CGSize) -> some View {
    let covered = openTitleID != nil || player.showsPlayerInWindow
    let homeShown = navigator.base == .section(.home)
    return ZStack(alignment: .top) {
      HomeView(
        coordinator: coordinator, store: coordinator.entertainment, filters: filters,
        isAway: !homeShown || player.showsPlayerInWindow,
        openSeeAll: { navigator.open(.seeAll($0)) }, openWatchlist: { show(.watchlist) },
        openAI: { openAsk($0, $1, $2) }
      )
      .modifier(
        PageVisibility(isShown: homeShown && openTitleID == nil, isActive: homeShown && !covered))
      if !homeShown {
        basePage
          .id(navigator.base)
          .transition(.opacity)
          .modifier(PageVisibility(isShown: openTitleID == nil, isActive: !covered))
      }
      if let openTitleID {
        TitlePage(
          coordinator: coordinator, store: coordinator.entertainment, titleID: openTitleID
        ) { feature, title in openAsk(feature, title) }
        .id(openTitleID)
        .environment(\.pageIsActive, !player.showsPlayerInWindow)
        .transition(
          MyraMotion.titleTransition(
            from: posterOrigin?.id == openTitleID
              ? posterOrigin?.anchor(in: size) ?? .center : .center,
            reduceMotion: reduceMotion)
        )
        .zIndex(1)
      }
    }
    .animation(
      MyraMotion.animation(.easeOut(duration: 0.14), reduceMotion: reduceMotion),
      value: navigator.base
    )
    .animation(
      MyraMotion.animation(MyraMotion.page, reduceMotion: reduceMotion), value: openTitleID)
  }

  @ViewBuilder private var basePage: some View {
    if let request {
      SeeAllPage(
        coordinator: coordinator, store: coordinator.entertainment, filters: filters,
        request: request
      )
      .id(request)
    } else {
      switch section {
      case .home: EmptyView()
      case .movies:
        SeeAllPage(
          coordinator: coordinator, store: coordinator.entertainment, filters: movieFilters,
          request: .init(name: "Movies", source: .movies)
        )
        .id(AppSection.movies)
      case .series:
        SeeAllPage(
          coordinator: coordinator, store: coordinator.entertainment, filters: seriesFilters,
          request: .init(name: "TV Series", source: .allSeries)
        )
        .id(AppSection.series)
      case .watchlist:
        WatchlistPage(coordinator: coordinator, store: coordinator.entertainment)
      case .insights:
        InsightsPage(store: coordinator.entertainment)
      case .sources:
        LibraryPlayerContainer(coordinator: coordinator)
      case .downloads:
        OfflineLibraryView(coordinator: coordinator)
      case .collections:
        CollectionsPage(
          coordinator: coordinator, store: coordinator.entertainment, pageAction: $pageAction)
      case .attention:
        NeedsAttentionPage(store: coordinator.entertainment, pageAction: $pageAction)
      }
    }
  }

  /// Sidebar, Back and Forward, the page's name and actions, search, Open Quickly, Ask Myra and
  /// downloads: one header on every page.
  private var header: some View {
    HStack(spacing: 8) {
      IconButton(
        systemName: "sidebar.left",
        help: sidebarCollapsed ? "Show sidebar (⌃⌘S)" : "Hide sidebar (⌃⌘S)",
        action: toggleSidebar
      )
      .accessibilityIdentifier("sidebar.toggle")
      IconButton(systemName: "chevron.left", help: "Back (⌘[)") { navigator.back() }
        .disabled(!navigator.canGoBack).opacity(navigator.canGoBack ? 1 : 0.35)
        .accessibilityIdentifier("header.back")
      IconButton(systemName: "chevron.right", help: "Forward (⌘])") { navigator.forward() }
        .disabled(!navigator.canGoForward).opacity(navigator.canGoForward ? 1 : 0.35)
      if !pageShowsItsName {
        Text(request?.name ?? section.title)
          .font(.ui(size: 15, weight: .semibold))
          .lineLimit(1)
          .allowsHitTesting(false)
      }
      Spacer(minLength: 12)
      if openTitleID == nil { pageActions }
      SearchField(
        text: $coordinator.searchText,
        prompt: request == nil ? section.searchPrompt : "Search this list",
        isFocused: $searchFocused)
      Button {
        MyraCommand.commandPalette.post()
      } label: {
        Text("⌘K").font(.ui(size: 12)).foregroundStyle(MyraColor.text2)
          .padding(.horizontal, 6).frame(height: 28).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .help("Open Quickly: titles, categories, pages and actions")
      .accessibilityLabel("Open Quickly")
      IconButton(systemName: "sparkles", help: "Ask Myra") { openAsk() }
      if downloads.hasDownloads {
        DownloadsRingButton(overview: downloads) {
          MyraCommand.showDownloads.post()
        }
      }
    }
    .padding(.leading, SidebarState.headerInset(collapsed: sidebarCollapsed, style: hideStyle))
    .padding(.trailing, 14)
    .frame(height: 52)
    .background(WindowDragArea())
  }

  /// The action pill for the current page. Each button posts the same command as its menu item.
  @ViewBuilder private var pageActions: some View {
    switch section {
    case _ where request != nil, .movies, .series:
      ToolbarPill { commandButton("Pick for Me", systemImage: "dice", .pickSomething) }
    case .home, .watchlist, .insights:
      EmptyView()
    case .sources:
      ToolbarPill {
        commandButton("Refresh", systemImage: "arrow.clockwise", .refreshLibrary)
        commandButton("Add Source", systemImage: "plus", .addSource, primary: true)
      }
    case .downloads:
      ToolbarPill {
        commandButton("Pause All", systemImage: "pause.fill", .pauseAllDownloads)
        commandButton("Clear Completed", .clearCompletedDownloads)
      }
    case .collections:
      ToolbarPill {
        ToolbarButton(title: "New Collection", systemImage: "plus", primary: true) {
          pageAction = .newCollection
        }
      }
    case .attention:
      ToolbarPill {
        ToolbarButton(title: "Accept All Confident", systemImage: "checkmark", primary: true) {
          pageAction = .acceptConfident
        }
      }
    }
  }

  private func commandButton(
    _ title: String, systemImage: String? = nil, _ command: MyraCommand, primary: Bool = false
  ) -> some View {
    ToolbarButton(title: title, systemImage: systemImage, primary: primary) {
      command.post()
    }
    .disabled(!command.availability(in: commandContext).isEnabled)
  }

  /// Handles menu commands. Page-owned commands are disabled in the menu until a page handles them.
  private func handle(_ command: MyraCommand) {
    switch command {
    case .showHome: show(.home)
    case .showWatchlist: show(.watchlist)
    case .showInsights: show(.insights)
    case .showSources: show(.sources)
    case .showDownloads: show(.downloads)
    case .showMovies: show(.movies)
    case .showSeries: show(.series)
    case .showCollections: show(.collections)
    case .showAttention: show(.attention)
    case .goBack: navigator.back()
    case .goForward: navigator.forward()
    case .commandPalette: showingPalette.toggle()
    case .toggleSidebar: toggleSidebar()
    case .refreshLibrary:
      coordinator.refreshLibraryIndex()
    case .pauseAllDownloads:
      for batch in coordinator.batches where batch.status == .active {
        Task { await coordinator.pause(batch) }
      }
    case .resumeAllDownloads:
      for batch in coordinator.batches where batch.status == .paused {
        Task { await coordinator.resume(batch) }
      }
    case .clearCompletedDownloads:
      coordinator.clearCompleted()
    case .setAppearance(let mode):
      guard let settings = coordinator.settings else { return }
      coordinator.objectWillChange.send()
      settings.theme = mode
      try? modelContext.save()
    case .togglePlayback:
      guard player.media != nil else { return }
      player.togglePlayback()
    case .skipBack:
      guard player.media != nil else { return }
      player.jump(seconds: -Double(MyraOptions.skipSeconds()))
    case .skipForward:
      guard player.media != nil else { return }
      player.jump(seconds: Double(MyraOptions.skipSeconds()))
    case .previousEpisode:
      guard player.media != nil else { return }
      player.navigate(offset: -1)
    case .nextEpisode:
      guard player.media != nil else { return }
      player.navigate(offset: 1)
    case .toggleFullScreen:
      NSApp.keyWindow?.toggleFullScreen(nil)
    case .find:
      searchFocused = true
    case .askMyra:
      openAsk()
    case .pickSomething:
      // Pages that list titles pick from what they show. Elsewhere the whole library is used.
      let listsTitles =
        openTitleID == nil
        && (request != nil || [.home, .movies, .series, .watchlist].contains(section))
      if !listsTitles || player.showsPlayerInWindow {
        coordinator.beginPick(from: coordinator.entertainment.catalogue, scope: "your library")
      }
    case .addSource:
      // Handled by the visible page, which observes the notification. Menu gating keeps these
      // enabled only where such a page is showing.
      break
    }
  }

  private var themeMode: AppThemeMode { coordinator.settings?.theme ?? .system }

  private var preferredColorScheme: ColorScheme? {
    switch themeMode {
    case .system: nil
    case .light: .light
    case .dark: .dark
    }
  }
}

/// Keeps a page alive but out of sight, focus and VoiceOver while another one covers it.
private struct PageVisibility: ViewModifier {
  let isShown: Bool
  let isActive: Bool

  func body(content: Content) -> some View {
    content
      .opacity(isShown ? 1 : 0)
      .allowsHitTesting(isShown)
      .disabled(!isShown)
      .accessibilityHidden(!isShown)
      .environment(\.pageIsActive, isActive)
  }
}

/// What the Ask Myra sheet opens with. Nothing is sent until the user asks.
private struct AskRequest: Identifiable {
  let id = UUID()
  var feature: MyraAIFeature
  var title: EntertainmentTitle?
  var prompt: String
}

/// Lets the header's empty space move and zoom the window, as the hidden title bar would.
struct WindowDragArea: NSViewRepresentable {
  func makeNSView(context: Context) -> NSView { DragView() }
  func updateNSView(_ nsView: NSView, context: Context) {}

  // All three headers share the same restore frame, even when playback replaces the shell.
  private static let restoreFrames = NSMapTable<NSWindow, NSValue>.weakToStrongObjects()

  static func doubleClick(
    in window: NSWindow,
    action: String? = UserDefaults.standard.string(forKey: "AppleActionOnDoubleClick")
  ) {
    guard !window.styleMask.contains(.fullScreen) else { return }
    let animate = !NSWorkspace.shared.accessibilityDisplayShouldReduceMotion
    switch action?.lowercased() {
    case "none": return
    case "minimize": window.performMiniaturize(nil)
    default:
      guard window.styleMask.contains(.resizable), let target = window.screen?.visibleFrame else {
        return
      }
      // SwiftUI's standard zoom frame can be the same size as the current window.
      if window.frame == target, let original = restoreFrames.object(forKey: window) {
        restoreFrames.removeObject(forKey: window)
        window.setFrame(original.rectValue, display: true, animate: animate)
      } else if window.frame != target {
        restoreFrames.setObject(NSValue(rect: window.frame), forKey: window)
        window.setFrame(target, display: true, animate: animate)
      } else {
        window.performZoom(nil)
      }
    }
  }

  final class DragView: NSView {
    private var mouseDownEvent: NSEvent?
    override var mouseDownCanMoveWindow: Bool { false }
    override func acceptsFirstMouse(for event: NSEvent?) -> Bool { true }

    override func mouseDown(with event: NSEvent) {
      mouseDownEvent = event
      if event.clickCount == 2, let window {
        mouseDownEvent = nil
        WindowDragArea.doubleClick(in: window)
      }
    }

    override func mouseDragged(with event: NSEvent) {
      // Hand only a real drag to the window server. It can consume the first mouse-up.
      guard let mouseDownEvent else { return }
      self.mouseDownEvent = nil
      window?.performDrag(with: mouseDownEvent)
    }

    override func mouseUp(with event: NSEvent) { mouseDownEvent = nil }
  }
}
