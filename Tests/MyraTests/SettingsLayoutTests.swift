import Foundation
import XCTest

@testable import Myra

/// Settings layout values taken from the approved redesign preview (`.settings`, `.tabs`, `.group`, `.toggle`, `.select`).
@MainActor
final class SettingsLayoutTests: XCTestCase {
  func testTabIconsMatchThePreview() {
    XCTAssertEqual(
      MyraSettingsTab.allCases.map(\.symbol),
      [
        "gearshape", "circle.lefthalf.filled", "books.vertical", "play.rectangle",
        "arrow.down.circle", "key", "sparkles", "externaldrive",
      ])
  }

  func testTabBarMeasurementsMatchThePreview() {
    XCTAssertEqual(SettingsMetrics.windowWidth, 720)
    XCTAssertEqual(SettingsMetrics.tabMinWidth, 62)
    XCTAssertEqual(SettingsMetrics.tabRadius, 8)
    XCTAssertEqual(SettingsMetrics.tabIconSize, 20)
    XCTAssertEqual(SettingsMetrics.tabLabelSize, 11)
    XCTAssertEqual(SettingsMetrics.tabBarPadding, 10)
  }

  func testRowAndGroupMeasurementsMatchThePreview() {
    XCTAssertEqual(SettingsMetrics.groupRadius, 10)
    XCTAssertEqual(SettingsMetrics.rowHorizontalPadding, 12)
    XCTAssertEqual(SettingsMetrics.rowVerticalPadding, 9)
    XCTAssertEqual(SettingsMetrics.rowSpacing, 16)
  }

  func testSwitchMeasurementsMatchThePreview() {
    XCTAssertEqual(SettingsMetrics.switchWidth, 34)
    XCTAssertEqual(SettingsMetrics.switchHeight, 20)
    XCTAssertEqual(SettingsMetrics.knobDiameter, 16)
  }

  /// The off track must be visible on the settings background: 3:1 is the rule for controls.
  func testASwitchThatIsOffStandsOutFromTheBackground() {
    func luminance(_ hex: UInt32) -> Double {
      let channels = [16, 8, 0].map { Double((hex >> $0) & 0xFF) / 255 }
        .map { $0 <= 0.04045 ? $0 / 12.92 : pow(($0 + 0.055) / 1.055, 2.4) }
      return 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2]
    }
    for (track, background) in [
      (SettingsStyle.switchOffLight, UInt32(0xF9F9FA)), (SettingsStyle.switchOffDark, 0x121314),
    ] {
      let pair = [luminance(track), luminance(background)].sorted()
      XCTAssertGreaterThanOrEqual((pair[1] + 0.05) / (pair[0] + 0.05), 3)
    }
  }

  func testThemeChoicesAreOfferedInOrder() {
    let options = AppThemeMode.allCases.map { SettingsOption(value: $0, title: $0.displayName) }
    XCTAssertEqual(options.count, AppThemeMode.allCases.count)
    XCTAssertEqual(options.map(\.value), AppThemeMode.allCases)
    XCTAssertTrue(options.allSatisfy { !$0.title.isEmpty })
  }

  func testSpeedLimitValidationStillFlagsInvalidDrafts() {
    XCTAssertNil(MyraSettingsValidation.speedLimitMessage("500K"))
    XCTAssertNotNil(MyraSettingsValidation.speedLimitMessage("10G"))
  }
}
