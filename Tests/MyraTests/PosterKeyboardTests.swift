import SwiftUI
import XCTest

@testable import Myra

/// Posters and their bookmark from the keyboard, whatever the macOS keyboard navigation setting is.
final class PosterKeyboardTests: XCTestCase {
  private final class KeyWindow: NSWindow {
    override var isKeyWindow: Bool { true }
    override var canBecomeKey: Bool { true }
  }

  @MainActor
  func testTabReachesThePosterReturnOpensItAndBSavesIt() async throws {
    _ = NSApplication.shared
    var opened = 0
    var toggled = 0
    let window = KeyWindow(
      contentRect: NSRect(x: 100, y: 100, width: 300, height: 400), styleMask: [.titled],
      backing: .buffered, defer: false)
    window.contentView = NSHostingView(
      rootView: MediaCard(title: "A", toggleSaved: { toggled += 1 }, activate: { opened += 1 })
        .frame(width: 150).padding(40))
    window.makeKeyAndOrderFront(nil)
    defer { window.orderOut(nil) }
    func press(_ characters: String, _ code: UInt16) async throws {
      for type in [NSEvent.EventType.keyDown, .keyUp] {
        window.sendEvent(
          try XCTUnwrap(
            NSEvent.keyEvent(
              with: type, location: .zero, modifierFlags: [], timestamp: 0,
              windowNumber: window.windowNumber, context: nil, characters: characters,
              charactersIgnoringModifiers: characters, isARepeat: false, keyCode: code)))
      }
      try await Task.sleep(for: .milliseconds(200))
    }
    try await Task.sleep(for: .milliseconds(300))
    try await press("\t", 48)
    try await press("\r", 36)
    XCTAssertEqual(opened, 1, "Return opens the focused poster")
    XCTAssertEqual(toggled, 0)
    try await press("b", 11)
    XCTAssertEqual(toggled, 1, "B saves the focused poster")
    XCTAssertEqual(opened, 1)
  }

  @MainActor
  func testTextSizeScalesFontsAndDefaultsToStandard() {
    defer { MyraTextSize.current = .standard }
    XCTAssertEqual(MyraTextSize.stored, .standard)
    XCTAssertEqual(Font.ui(size: 13), .system(size: 13, weight: .regular, design: .default))
    MyraTextSize.current = .larger
    XCTAssertEqual(Font.ui(size: 10), .system(size: 13, weight: .regular, design: .default))
  }

  func testFaintTextKeepsReadableContrastOnEverySurface() throws {
    func luminance(_ color: NSColor) -> Double {
      let parts = [color.redComponent, color.greenComponent, color.blueComponent].map {
        $0 <= 0.03928 ? $0 / 12.92 : pow(($0 + 0.055) / 1.055, 2.4)
      }
      return 0.2126 * parts[0] + 0.7152 * parts[1] + 0.0722 * parts[2]
    }
    for name in [NSAppearance.Name.aqua, .darkAqua] {
      try XCTUnwrap(NSAppearance(named: name)).performAsCurrentDrawingAppearance {
        func resolved(_ color: Color) -> Double {
          luminance(NSColor(color).usingColorSpace(.sRGB) ?? .black)
        }
        let text = resolved(MyraColor.text3)
        for surface in [MyraColor.window, MyraColor.content, MyraColor.sidebarBase] {
          let back = resolved(surface)
          let ratio = (max(text, back) + 0.05) / (min(text, back) + 0.05)
          XCTAssertGreaterThanOrEqual(ratio, 4.5, "\(name.rawValue)")
        }
      }
    }
  }
}
