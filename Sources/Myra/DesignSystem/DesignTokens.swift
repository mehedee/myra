import AppKit
import CoreGraphics
import SwiftUI

/// Shared layout constants for the macOS shell and new components.
enum MyraSpacing {
  static let xxs: CGFloat = 4
  static let xs: CGFloat = 8
  static let s: CGFloat = 12
  static let m: CGFloat = 16
  static let l: CGFloat = 24
}

enum MyraRadius {
  static let control: CGFloat = 8
  static let card: CGFloat = 14
  /// Panels and rows containers (`--radius` in the preview).
  static let panel: CGFloat = 12
}

/// Surface and text colours from the approved redesign preview, resolved per appearance.
/// The accent is deliberately absent: read it from `\.myraAccent` so the Settings choice applies.
/// Status colours are system colours and are used directly by `StatusPill`.
enum MyraColor {
  static let window = dynamic((0xF5F5F6, 1), (0x121314, 1))
  static let content = dynamic((0xF9F9FA, 1), (0x121314, 1))
  /// The window and sidebar colours without alpha; `TranslucentSurface` applies the Settings level.
  static let windowBase = dynamic((0xF5F5F6, 1), (0x121314, 1))
  static let sidebarBase = dynamic((0xEBEBEE, 1), (0x191A1C, 1))
  static let sidebar = dynamic((0xEBEBEE, 0.95), (0x191A1C, 0.95))
  static let glass = dynamic((0xFFFFFF, 0.72), (0x27282B, 0.66))
  static let glassStrong = dynamic((0xFFFFFF, 0.9), (0x1C1D1F, 0.94))

  static let text = dynamic((0x17181A, 1), (0xF4F4F3, 1))
  static let text2 = dynamic((0x5A5C62, 1), (0xACADB0, 1))
  static let text3 = dynamic((0x74767C, 1), (0x8B8C91, 1))

  static let fill = dynamic((0x000000, 0.045), (0xFFFFFF, 0.06))
  static let fill2 = dynamic((0x000000, 0.08), (0xFFFFFF, 0.11))
  static let line = dynamic((0x000000, 0.08), (0xFFFFFF, 0.08))
  static let lineStrong = dynamic((0x000000, 0.14), (0xFFFFFF, 0.16))

  /// A dynamic colour from a 0xRRGGBB value and an alpha, for light and dark appearance.
  static func dynamic(_ light: (UInt32, CGFloat), _ dark: (UInt32, CGFloat)) -> Color {
    Color(
      nsColor: NSColor(name: nil) { appearance in
        let isDark = appearance.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua
        let value = isDark ? dark : light
        return MyraAccent.srgb(value.0).withAlphaComponent(value.1)
      })
  }
}
