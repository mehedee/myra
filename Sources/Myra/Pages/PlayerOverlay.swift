import SwiftUI

/// Measurements of the player's bottom glass bar, from the preview's `.pcontrols`.
enum PlayerBarLayout {
  static let maxWidth: CGFloat = 960
  static let innerPadding: CGFloat = 36
  static let outerMargin: CGFloat = 28

  /// Whether the player offers Previous, Next and the episode list for a file. Only a file named
  /// as an episode of a series does; a movie hides all three.
  static func showsEpisodeControls(filename: String) -> Bool {
    MediaIdentity.parse(filename: filename).episode != nil
  }
}

extension EmbeddedPlayerModel {
  /// True while the playing item is a series episode.
  var isPlayingEpisode: Bool {
    episode != nil
      || media.map { PlayerBarLayout.showsEpisodeControls(filename: $0.entry.name) } ?? false
  }
}

enum PlayerScrubLayout {
  /// Chapter starts as fractions. A film with a great many short chapters keeps a plain bar.
  static func breaks(_ chapters: [PlayerChapter], duration: Double) -> [Double] {
    guard duration > 0, duration.isFinite, (2...60).contains(chapters.count) else { return [] }
    return chapters.compactMap(\.startSeconds).map { $0 / duration }.filter {
      $0 > 0.002 && $0 < 0.998
    }
  }

  /// "−11:00 · ends 20:21". The end time follows the playback speed.
  static func ending(elapsed: Double, duration: Double, speed: Double, now: Date = .now) -> String {
    guard duration > 0, duration.isFinite else { return "" }
    let left = max(0, duration - elapsed)
    let ends = now.addingTimeInterval(left / max(speed, 0.1))
    return "−\(PlayerTime.string(left)) · ends \(ends.formatted(date: .omitted, time: .shortened))"
  }
}

/// The glass used by the bottom bar and the buffering label. It follows Settings > Appearance, and
/// stays dark enough for white text over a bright picture.
private struct PlayerGlass: ViewModifier {
  let radius: CGFloat
  @AppStorage(MyraGlass.playerKey) private var enabled = true
  @AppStorage(MyraGlass.styleKey) private var style = ""
  @AppStorage(MyraGlass.transparencyKey) private var transparency = -1.0
  @AppStorage(MyraGlass.simplerKey) private var simpler = true
  @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
  @Environment(\.colorSchemeContrast) private var contrast

  func body(content: Content) -> some View {
    _ = (style, transparency)
    let glass =
      enabled
      ? MyraGlass.load().resolved(
        reduceTransparency: reduceTransparency, increaseContrast: contrast == .increased,
        simpler: simpler) : .off
    let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
    let dark = Color(red: 30 / 255, green: 30 / 255, blue: 36 / 255)
    return
      content
      .background {
        switch glass.style {
        case .off: shape.fill(dark)
        case .frosted:
          shape.fill(.ultraThinMaterial).overlay { shape.fill(dark.opacity(glass.playerTint)) }
        case .liquid:
          if #available(macOS 26, *) {
            Color.clear.glassEffect(.regular, in: shape)
              .overlay { shape.fill(dark.opacity(glass.playerTint)) }
          }
        }
      }
      .overlay { shape.stroke(.white.opacity(0.12), lineWidth: 1) }
  }
}

extension View {
  func playerGlass(radius: CGFloat) -> some View { modifier(PlayerGlass(radius: radius)) }
}

/// A 32pt white glyph button with a 15% white fill on hover, on press and while its tab is open.
struct PlayerGlyphStyle: ButtonStyle {
  var size: CGFloat = 32
  var isOn = false

  func makeBody(configuration: Configuration) -> some View {
    PlayerGlyphBody(
      label: configuration.label, isPressed: configuration.isPressed || isOn, size: size)
  }
}

private struct PlayerGlyphBody<Label: View>: View {
  let label: Label
  let isPressed: Bool
  let size: CGFloat
  @State private var isHovering = false
  @Environment(\.isEnabled) private var isEnabled

  var body: some View {
    label
      .font(.ui(size: 17, weight: .medium))
      .foregroundStyle(.white)
      .frame(width: size, height: size)
      .background(
        (isPressed || isHovering) ? Color.white.opacity(0.15) : Color.clear,
        in: RoundedRectangle(cornerRadius: 8)
      )
      .contentShape(RoundedRectangle(cornerRadius: 8))
      .opacity(isEnabled ? 1 : 0.4)
      .onHover { isHovering = $0 }
  }
}
