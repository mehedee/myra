import AppKit
import XCTest

@testable import Myra

/// The glass rules: what an existing choice becomes, when glass gives way, and readable text.
final class GlassTests: XCTestCase {
  private func defaults(_ old: String? = nil) throws -> UserDefaults {
    let name = "GlassTests-\(UUID())"
    let defaults = try XCTUnwrap(UserDefaults(suiteName: name))
    addTeardownBlock { UserDefaults.standard.removePersistentDomain(forName: name) }
    if let old { defaults.set(old, forKey: MyraGlass.oldKey) }
    return defaults
  }

  func testOldLevelsBecomeFrostedAndKeepTheirKey() throws {
    for (old, transparency) in [("subtle", 0.15), ("standard", 0.40), ("strong", 0.80)] {
      let defaults = try defaults(old)
      let glass = MyraGlass.load(defaults)
      XCTAssertEqual(glass.style, .frosted, old)
      XCTAssertEqual(glass.transparency, transparency, old)
      XCTAssertEqual(defaults.string(forKey: MyraGlass.oldKey), old)
    }
    XCTAssertEqual(MyraGlass.load(try defaults("off")).style, .off)
  }

  func testSomeoneWhoNeverChoseGetsLiquidGlass() throws {
    let glass = MyraGlass.load(try defaults())
    XCTAssertEqual(glass, MyraGlass(style: .liquid, transparency: 0.55))
  }

  func testANewChoiceWinsOverTheOldOne() throws {
    let defaults = try defaults("off")
    defaults.set("liquid", forKey: MyraGlass.styleKey)
    defaults.set(3.0, forKey: MyraGlass.transparencyKey)
    XCTAssertEqual(MyraGlass.load(defaults), MyraGlass(style: .liquid, transparency: 1))
  }

  func testGlassGivesWayToAccessibilityAndSimplerEffects() {
    let glass = MyraGlass(style: .liquid, transparency: 0.5)
    func style(_ reduce: Bool, _ contrast: Bool, _ simpler: Bool, _ available: Bool)
      -> MyraGlass.Style
    {
      glass.resolved(
        reduceTransparency: reduce, increaseContrast: contrast, simpler: simpler,
        liquidAvailable: available
      ).style
    }
    XCTAssertEqual(style(false, false, false, true), .liquid)
    XCTAssertEqual(style(true, false, false, true), .off)
    XCTAssertEqual(style(false, true, false, true), .off)
    XCTAssertEqual(style(false, false, true, true), .frosted)
    XCTAssertEqual(style(false, false, false, false), .frosted)
  }

  func testTintMatchesTheOldLevelsAndStopsAtTheFloor() {
    func tint(_ style: MyraGlass.Style, _ value: Double) -> Double {
      MyraGlass(style: style, transparency: value).tint
    }
    XCTAssertEqual(tint(.off, 1), 1)
    XCTAssertEqual(tint(.frosted, 0.15), 0.92, accuracy: 0.01)
    XCTAssertEqual(tint(.frosted, 0.40), 0.78, accuracy: 0.01)
    XCTAssertEqual(tint(.frosted, 0.80), 0.55, accuracy: 0.02)
    XCTAssertEqual(tint(.liquid, 1), 0.70, accuracy: 0.001)
  }

  /// What macOS 27 drew for each material over a plain wallpaper, measured on 2026-12-25 (sRGB).
  func testSecondaryTextStaysReadableOverEveryMeasuredWallpaper() {
    let measured: [(NSAppearance.Name, MyraGlass.Style, [(Double, Double, Double)])] = [
      (.darkAqua, .frosted, [(101, 101, 102), (50, 50, 53), (101, 100, 52), (50, 53, 103)]),
      (.darkAqua, .liquid, [(138, 138, 138), (25, 25, 25), (149, 147, 31), (22, 55, 255)]),
      (.aqua, .frosted, [(231, 231, 233), (211, 211, 212), (231, 231, 212), (211, 211, 233)]),
      (.aqua, .liquid, [(243, 243, 243), (151, 151, 151), (248, 245, 107), (142, 148, 255)]),
    ]
    for (appearance, style, wallpapers) in measured {
      let tint = MyraGlass(style: style, transparency: 1).tint
      NSAppearance(named: appearance)!.performAsCurrentDrawingAppearance {
        let base = Self.channels(NSColor(MyraColor.windowBase))
        for text in [MyraColor.text, MyraColor.text2, MyraColor.text3] {
          let foreground = Self.luminance(Self.channels(NSColor(text)))
          for paper in wallpapers {
            let behind = [paper.0, paper.1, paper.2].map { $0 / 255 }
            let mixed = zip(base, behind).map { $0 * tint + $1 * (1 - tint) }
            let background = Self.luminance(mixed)
            let ratio =
              (max(foreground, background) + 0.05) / (min(foreground, background) + 0.05)
            XCTAssertGreaterThanOrEqual(ratio, 4.5, "\(appearance.rawValue) \(style) \(paper)")
          }
        }
      }
    }
  }

  private static func channels(_ color: NSColor) -> [Double] {
    let color = color.usingColorSpace(.sRGB)!
    return [color.redComponent, color.greenComponent, color.blueComponent].map(Double.init)
  }
  private static func luminance(_ channels: [Double]) -> Double {
    let linear = channels.map { $0 <= 0.04045 ? $0 / 12.92 : pow(($0 + 0.055) / 1.055, 2.4) }
    return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]
  }
}
