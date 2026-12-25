import AppKit
import IOKit.ps
import SwiftUI

/// The glass chosen in Settings > Appearance: what is behind the window, and how much of it shows.
struct MyraGlass: Equatable, Sendable {
  enum Style: String, CaseIterable, Identifiable, Sendable {
    case off, frosted, liquid

    var id: String { rawValue }
    var title: String {
      switch self {
      case .off: "Off"
      case .frosted: "Frosted"
      case .liquid: "Liquid Glass"
      }
    }
  }

  static let styleKey = "myraGlassStyle"
  static let transparencyKey = "myraGlassTransparency"
  static let windowKey = "myraGlassWindow"
  static let settingsKey = "myraGlassSettings"
  static let playerKey = "myraGlassPlayer"
  static let simplerKey = "myraGlassSimpler"
  /// The choice made before 5.3.1. Read once a new choice is missing, never written.
  static let oldKey = "myraTranslucency"

  static let off = MyraGlass(style: .off, transparency: 0)

  var style: Style
  /// 0 is solid. 1 shows as much as readable text allows.
  var transparency: Double

  static var liquidAvailable: Bool {
    if #available(macOS 26, *) { true } else { false }
  }

  static func load(_ defaults: UserDefaults = .standard) -> MyraGlass {
    let old: MyraGlass
    switch defaults.string(forKey: oldKey) {
    case "off": old = MyraGlass(style: .off, transparency: 0.40)
    case "subtle": old = MyraGlass(style: .frosted, transparency: 0.15)
    case "standard": old = MyraGlass(style: .frosted, transparency: 0.40)
    case "strong": old = MyraGlass(style: .frosted, transparency: 0.80)
    default: old = MyraGlass(style: .liquid, transparency: 0.55)
    }
    let style = defaults.string(forKey: styleKey).flatMap(Style.init(rawValue:))
    let transparency = defaults.object(forKey: transparencyKey) as? Double
    return MyraGlass(
      style: style ?? old.style,
      transparency: min(1, max(0, transparency ?? old.transparency)))
  }

  func resolved(
    reduceTransparency: Bool, increaseContrast: Bool, simpler: Bool,
    liquidAvailable: Bool = MyraGlass.liquidAvailable
  ) -> MyraGlass {
    if reduceTransparency || increaseContrast { return .off }
    var result = self
    if style == .liquid, simpler || !liquidAvailable { result.style = .frosted }
    return result
  }

  /// How much of the window colour covers the glass. The floor keeps secondary text at 4.5:1 over
  /// white, black and strongly coloured wallpapers; `GlassTests` holds the measurements.
  var tint: Double {
    let floor: Double
    switch style {
    case .off: return 1
    case .frosted: floor = 0.45
    case .liquid: floor = 0.70
    }
    return 1 - transparency * (1 - floor)
  }

  /// The same for the player's bar, over a moving picture. The standard setting gives the 0.55 that
  /// Myra always used there.
  var playerTint: Double { max(0.5, 1 - transparency * 0.82) }
}

private struct MyraGlassKey: EnvironmentKey {
  static let defaultValue = MyraGlass.off
}

extension EnvironmentValues {
  /// The glass in effect, already adjusted for accessibility, power and playback.
  var myraGlass: MyraGlass {
    get { self[MyraGlassKey.self] }
    set { self[MyraGlassKey.self] = newValue }
  }
}

/// Whether Myra is on battery or has a video open, when simpler effects are used.
@MainActor
final class GlassConditions: ObservableObject {
  static let shared = GlassConditions()

  @Published private(set) var onBattery = GlassConditions.readBattery()
  @Published var hasVideo = false
  var isDemanding: Bool { onBattery || hasVideo }

  private init() {
    let source = IOPSNotificationCreateRunLoopSource(
      { _ in
        MainActor.assumeIsolated {
          let value = GlassConditions.readBattery()
          if GlassConditions.shared.onBattery != value { GlassConditions.shared.onBattery = value }
        }
      }, nil)
    if let source {
      CFRunLoopAddSource(CFRunLoopGetMain(), source.takeRetainedValue(), .defaultMode)
    }
  }

  private static func readBattery() -> Bool {
    guard let info = IOPSCopyPowerSourcesInfo()?.takeRetainedValue(),
      let type = IOPSGetProvidingPowerSourceType(info)?.takeUnretainedValue()
    else { return false }
    return type as String == kIOPSBatteryPowerValue
  }
}

/// Puts the chosen glass behind a whole window, and hands the result to the views in it.
struct GlassWindow: ViewModifier {
  let isCovered: Bool

  @AppStorage private var enabled: Bool
  // Watched so a change redraws; `MyraGlass.load` reads the values with their old-version rules.
  @AppStorage(MyraGlass.styleKey) private var style = ""
  @AppStorage(MyraGlass.transparencyKey) private var transparency = -1.0
  @AppStorage(MyraGlass.simplerKey) private var simpler = true
  @ObservedObject private var conditions = GlassConditions.shared
  @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
  @Environment(\.colorSchemeContrast) private var contrast

  init(enabledKey: String, isCovered: Bool) {
    self.isCovered = isCovered
    _enabled = AppStorage(wrappedValue: true, enabledKey)
  }

  private var glass: MyraGlass {
    guard enabled else { return .off }
    _ = (style, transparency)
    return MyraGlass.load().resolved(
      reduceTransparency: reduceTransparency, increaseContrast: contrast == .increased,
      simpler: simpler && conditions.isDemanding)
  }

  func body(content: Content) -> some View {
    let glass = glass
    content
      .environment(\.myraGlass, glass)
      .background {
        ZStack {
          GlassBackdrop(style: isCovered ? .off : glass.style)
          MyraColor.windowBase.opacity(glass.tint)
        }
        .ignoresSafeArea()
        .accessibilityHidden(true)
      }
  }
}

extension View {
  func glassWindow(_ enabledKey: String, isCovered: Bool = false) -> some View {
    modifier(GlassWindow(enabledKey: enabledKey, isCovered: isCovered))
  }
}

/// The system's own glass or blur of what is behind the window. It also makes the window clear so
/// that can show, and opaque again when glass is off so it costs nothing.
struct GlassBackdrop: NSViewRepresentable {
  let style: MyraGlass.Style

  func makeNSView(context: Context) -> BackdropView { BackdropView() }
  func updateNSView(_ view: BackdropView, context: Context) { view.style = style }

  final class BackdropView: NSView {
    var style: MyraGlass.Style? {
      didSet { if style != oldValue { rebuild() } }
    }

    override func viewDidMoveToWindow() {
      super.viewDidMoveToWindow()
      updateWindow()
    }

    private func rebuild() {
      subviews.forEach { $0.removeFromSuperview() }
      let effect: NSView?
      switch style {
      case .liquid:
        if #available(macOS 26, *) {
          let glass = NSGlassEffectView()
          glass.style = .regular
          glass.cornerRadius = 0
          effect = glass
        } else {
          effect = Self.frosted()
        }
      case .frosted: effect = Self.frosted()
      case .off, nil: effect = nil
      }
      if let effect {
        effect.frame = bounds
        effect.autoresizingMask = [.width, .height]
        addSubview(effect)
      }
      updateWindow()
    }

    private static func frosted() -> NSView {
      let view = NSVisualEffectView()
      view.material = .underWindowBackground
      view.blendingMode = .behindWindow
      view.state = .active
      return view
    }

    private func updateWindow() {
      guard let window, let style else { return }
      window.titlebarAppearsTransparent = true
      // Full-screen playback owns the background colour while it runs.
      guard window.backgroundColor != .black else { return }
      window.isOpaque = style == .off
      window.backgroundColor = style == .off ? .windowBackgroundColor : .clear
    }
  }
}
