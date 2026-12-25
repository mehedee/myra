import SwiftUI

/// The Settings tabs, in display order.
enum MyraSettingsTab: String, CaseIterable, Identifiable, Sendable {
  case general, appearance, library, playback, downloads, accounts, ai, data

  static let defaultTab: MyraSettingsTab = .general
  static let key = "myraSettingsTab"

  var id: String { rawValue }

  var title: String {
    switch self {
    case .general: "General"
    case .appearance: "Appearance"
    case .library: "Library"
    case .playback: "Playback"
    case .downloads: "Downloads"
    case .accounts: "Accounts"
    case .ai: "AI"
    case .data: "Data"
    }
  }

  var symbol: String {
    switch self {
    case .general: "gearshape"
    case .appearance: "circle.lefthalf.filled"
    case .library: "books.vertical"
    case .playback: "play.rectangle"
    case .downloads: "arrow.down.circle"
    case .accounts: "key"
    case .ai: "sparkles"
    case .data: "externaldrive"
    }
  }

  private var position: Int { Self.allCases.firstIndex(of: self)! }

  /// A tab further right comes in from the right.
  func isAfter(_ other: MyraSettingsTab) -> Bool { position > other.position }

  /// The tab Settings opens on. A name this version does not know opens General.
  static func remembered(_ defaults: UserDefaults = .standard) -> MyraSettingsTab {
    MyraSettingsTab(rawValue: defaults.string(forKey: key) ?? "") ?? defaultTab
  }

  /// Settings opens here next, or moves here if it is already open.
  func remember(_ defaults: UserDefaults = .standard) { defaults.set(rawValue, forKey: Self.key) }
}

/// How the highlight and the page move between Settings tabs.
enum TabMotion: String, CaseIterable, Identifiable, Sendable {
  case droplets, slide, none

  static let key = "myraTabMotion"
  var id: String { rawValue }
  var title: String {
    switch self {
    case .droplets: "Droplets"
    case .slide: "Slide"
    case .none: "None"
    }
  }

  func resolved(reduceMotion: Bool, simpler: Bool, liquidAvailable: Bool) -> TabMotion {
    if reduceMotion { return .none }
    return self == .droplets && (simpler || !liquidAvailable) ? .slide : self
  }
}

/// Icon-over-label tabs. The highlight behind the selected one moves like a drop of glass on
/// macOS 26, and slides on older systems.
struct SettingsTabBar: View {
  @Binding var selection: MyraSettingsTab
  let accent: Color
  let motion: TabMotion
  @Namespace private var highlight

  var body: some View {
    Group {
      if #available(macOS 26, *), motion == .droplets {
        // Glass always draws above its container's other content, so the names sit outside it.
        tabs { tab in
          Color.clear.matchedGeometryEffect(id: tab.rawValue, in: highlight)
        }
        .background { GlassEffectContainer(spacing: 36) { droplets } }
      } else {
        tabs { tab in if tab == selection { slidingHighlight } }
      }
    }
    .animation(
      motion == .none ? nil : .spring(duration: motion == .droplets ? 0.5 : 0.3, bounce: 0.18),
      value: selection
    )
    .padding(.horizontal, SettingsMetrics.tabBarPadding)
    .padding(.vertical, 6)
    .frame(maxWidth: .infinity)
    .accessibilityElement(children: .contain)
    .accessibilityLabel("Settings sections")
  }

  private func tabs<Highlight: View>(
    @ViewBuilder highlight: @escaping (MyraSettingsTab) -> Highlight
  ) -> some View {
    HStack(spacing: 2) {
      ForEach(MyraSettingsTab.allCases) { tab in
        let isSelected = selection == tab
        Button {
          selection = tab
        } label: {
          label(tab)
            .background { highlight(tab) }
            .foregroundStyle(isSelected ? accent : MyraColor.text2)
            .contentShape(RoundedRectangle(cornerRadius: SettingsMetrics.tabRadius))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(tab.title)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
        .accessibilityIdentifier("settings.tab.\(tab.rawValue)")
      }
    }
  }

  private func label(_ tab: MyraSettingsTab) -> some View {
    VStack(spacing: 3) {
      Image(systemName: tab.symbol)
        .font(.ui(size: SettingsMetrics.tabIconSize - 2))
        .frame(width: SettingsMetrics.tabIconSize, height: SettingsMetrics.tabIconSize)
      Text(tab.title).font(.ui(size: SettingsMetrics.tabLabelSize)).fixedSize()
    }
    .frame(minWidth: SettingsMetrics.tabMinWidth)
    .padding(.horizontal, 6)
    .padding(.vertical, 6)
  }

  private var shape: RoundedRectangle {
    RoundedRectangle(cornerRadius: SettingsMetrics.tabRadius, style: .continuous)
  }

  private var slidingHighlight: some View {
    shape.fill(MyraColor.fill2).matchedGeometryEffect(id: "highlight", in: highlight)
  }

  /// Two drops leave together and arrive one after the other. The container joins them whenever
  /// they are close, so the highlight stretches, parts and closes up again.
  @available(macOS 26, *) private var droplets: some View {
    ZStack {
      ForEach([0.32, 0.55], id: \.self) { duration in
        Color.clear
          .glassEffect(.regular, in: shape)
          .matchedGeometryEffect(id: selection.rawValue, in: highlight, isSource: false)
          .animation(.spring(duration: duration, bounce: 0.18), value: selection)
      }
    }
    .accessibilityHidden(true)
    .allowsHitTesting(false)
  }
}
