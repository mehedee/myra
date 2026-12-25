import AppKit
import ImageIO
import SwiftUI

/// Source folders the user added. A picture found beside a video there may be shown, although the
/// source is a plain-HTTP server on the local network. Nothing else is added to the allowlist.
final class ArtworkSourceRoots: @unchecked Sendable {
  static let shared = ArtworkSourceRoots()
  private let lock = NSLock()
  private var roots: [URL] = []
  private var failures: [String: Date] = [:]
  /// A source that does not answer is left alone for a while, so pages never queue up timeouts.
  static let backOff: TimeInterval = 60

  func set(_ urls: [URL]) {
    lock.withLock { roots = urls.map(\.standardizedDirectoryURL) }
  }

  func allows(_ url: URL) -> Bool {
    guard ["http", "https"].contains(url.scheme?.lowercased() ?? ""), url.user == nil else {
      return false
    }
    return lock.withLock {
      roots.contains { root in
        root.scheme == url.scheme && root.host == url.host && root.port == url.port
          && url.path.hasPrefix(root.path) && !url.path.contains("/../")
      }
    }
  }

  func noteFailure(_ url: URL, at date: Date = .now) {
    guard let host = url.host else { return }
    lock.withLock { failures[host] = date }
  }

  func isBackingOff(_ url: URL, at date: Date = .now) -> Bool {
    guard let host = url.host else { return false }
    return lock.withLock {
      failures[host].map { date.timeIntervalSince($0) < Self.backOff } ?? false
    }
  }
}

/// A decoded picture and the colour it suggests for the plane beside it.
final class LoadedArtwork: @unchecked Sendable {
  let image: NSImage
  let hue: Double
  let saturation: Double

  let decodedBytes: Int

  init(image: CGImage, hue: Double, saturation: Double) {
    decodedBytes = image.bytesPerRow * image.height
    self.image = NSImage(cgImage: image, size: NSSize(width: image.width, height: image.height))
    self.hue = hue
    self.saturation = saturation
  }

  var plane: Color { PlaneColour.color(hue: hue, saturation: saturation) }
}

/// Pictures decoded at the size they are shown, kept in memory so scrolling back is instant.
enum ArtworkImages {
  private static let pressure = DispatchSource.makeMemoryPressureSource(
    eventMask: [.warning, .critical], queue: .global(qos: .utility))

  nonisolated(unsafe) private static let cache: NSCache<NSString, LoadedArtwork> = {
    let cache = NSCache<NSString, LoadedArtwork>()
    cache.totalCostLimit = 96 * 1024 * 1024
    pressure.setEventHandler {
      ArtworkImages.cache.removeAllObjects()
      Task { await HomeProjectionWorker.shared.discardIndex() }
    }
    pressure.activate()
    return cache
  }()

  /// The library is out of sight during playback, so its pictures need not stay in memory.
  static func removeAll() { cache.removeAllObjects() }

  private static func key(_ url: URL, _ pixels: Int) -> NSString {
    "\(pixels)|\(url.absoluteString)" as NSString
  }

  static func cached(_ candidates: [ArtworkCandidate], pixels: Int) -> LoadedArtwork? {
    for candidate in candidates {
      guard case .image(_, let url) = candidate else { return nil }
      if let found = cache.object(forKey: key(url, pixels)) { return found }
    }
    return nil
  }

  /// The first candidate that loads, decoded off the main thread.
  static func load(
    _ candidates: [ArtworkCandidate], pixels: Int, loader: ArtworkLoader = .shared
  ) async -> LoadedArtwork? {
    let shared = loader === ArtworkLoader.shared
    for candidate in candidates {
      guard case .image(_, let url) = candidate else { return nil }
      if Task.isCancelled { return nil }
      if shared, let found = cache.object(forKey: key(url, pixels)) { return found }
      guard let data = try? await loader.data(for: url) else { continue }
      let decoded = await Task.detached(priority: .utility) { decode(data, pixels: pixels) }.value
      guard let decoded else { continue }
      if shared {
        cache.setObject(decoded, forKey: key(url, pixels), cost: decoded.decodedBytes)
      }
      return decoded
    }
    return nil
  }

  static func decode(_ data: Data, pixels: Int) -> LoadedArtwork? {
    let options: [CFString: Any] = [
      kCGImageSourceCreateThumbnailFromImageAlways: true,
      kCGImageSourceCreateThumbnailWithTransform: true,
      kCGImageSourceShouldCacheImmediately: true,
      kCGImageSourceThumbnailMaxPixelSize: pixels,
    ]
    guard let source = CGImageSourceCreateWithData(data as CFData, nil),
      let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    else { return nil }
    let tone = tone(of: image)
    return LoadedArtwork(
      image: image,
      hue: tone.hue, saturation: tone.saturation)
  }

  /// The colour with the most weight in a 16 by 16 copy, counting vivid pixels more than grey ones.
  private static func tone(of image: CGImage) -> (hue: Double, saturation: Double) {
    let side = 16
    var pixels = [UInt8](repeating: 0, count: side * side * 4)
    let drawn = pixels.withUnsafeMutableBytes { buffer -> Bool in
      guard
        let context = CGContext(
          data: buffer.baseAddress, width: side, height: side, bitsPerComponent: 8,
          bytesPerRow: side * 4, space: CGColorSpaceCreateDeviceRGB(),
          bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
      else { return false }
      context.draw(image, in: CGRect(x: 0, y: 0, width: side, height: side))
      return true
    }
    guard drawn else { return (0.6, 0.1) }
    var weights = [Double](repeating: 0, count: 12)
    var hues = [Double](repeating: 0, count: 12)
    var saturations = [Double](repeating: 0, count: 12)
    for offset in stride(from: 0, to: pixels.count, by: 4) {
      let color = NSColor(
        srgbRed: Double(pixels[offset]) / 255, green: Double(pixels[offset + 1]) / 255,
        blue: Double(pixels[offset + 2]) / 255, alpha: 1)
      let hue = Double(color.hueComponent)
      let saturation = Double(color.saturationComponent)
      let weight = saturation * Double(color.brightnessComponent) + 0.01
      let bin = min(11, Int(hue * 12))
      weights[bin] += weight
      hues[bin] += hue * weight
      saturations[bin] += saturation * weight
    }
    let best = weights.indices.max { weights[$0] < weights[$1] } ?? 0
    return (hues[best] / weights[best], saturations[best] / weights[best])
  }
}

/// The single flat colour each title owns. Always dark enough for white text at 4.5:1 or better.
enum PlaneColour {
  static func color(hue: Double, saturation: Double) -> Color {
    let saturation = saturation < 0.12 ? saturation : min(0.72, max(0.42, saturation))
    // Yellow and green read much brighter than blue at the same value, so they are set darker.
    let bright = (0.10...0.50).contains(hue)
    return Color(hue: hue, saturation: saturation, brightness: bright ? 0.32 : 0.40)
  }

  static func fallback(_ title: String) -> Color {
    color(hue: TitleCardPalette.hue(for: title), saturation: 0.58)
  }
}

/// Gives its content the colour of a title's picture: the generated colour first, then the
/// picture's own once it has loaded.
struct PlaneReader<Content: View>: View {
  let title: String
  let candidates: [ArtworkCandidate]
  @ViewBuilder var content: (Color) -> Content

  // Only a colour is needed. Keep neither a second poster-size decode nor the image in state.
  static var pixels: Int { 64 }
  @Environment(\.pageIsActive) private var active
  @State private var colour: Color?

  var body: some View {
    content(colour ?? PlaneColour.fallback(title))
      .task(id: active ? candidates : []) {
        guard active else { return }
        let artwork = await ArtworkImages.load(candidates, pixels: Self.pixels)
        if !Task.isCancelled { colour = artwork?.plane }
      }
  }
}

/// The diagonal that joins a colour plane and its picture. The slant is measured in points.
struct DiagonalShape: Shape {
  enum Edge { case leading, bottom }
  var edge: Edge = .leading
  var slant: CGFloat = 40

  func path(in rect: CGRect) -> Path {
    Path { path in
      switch edge {
      case .leading:
        path.move(to: CGPoint(x: rect.minX + slant, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
        path.addLine(to: CGPoint(x: rect.minX, y: rect.maxY))
      case .bottom:
        path.move(to: CGPoint(x: rect.minX, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY - slant))
        path.addLine(to: CGPoint(x: rect.minX, y: rect.maxY))
      }
      path.closeSubpath()
    }
  }
}

extension Font {
  /// The wide display face used for titles.
  @MainActor static func display(_ size: CGFloat, weight: Font.Weight = .bold) -> Font {
    .ui(size: size, weight: weight).width(.expanded)
  }
}

/// One place for the motion the design uses. Reduce Motion removes movement, not the result.
enum MyraMotion {
  static let quick = Animation.easeOut(duration: 0.09)
  static let standard = Animation.easeOut(duration: 0.18)
  static let page = Animation.easeOut(duration: 0.22)

  static func animation(_ animation: Animation, reduceMotion: Bool) -> Animation? {
    reduceMotion ? nil : animation
  }

  static func titleTransition(from anchor: UnitPoint, reduceMotion: Bool) -> AnyTransition {
    reduceMotion ? .opacity : .scale(scale: 0.95, anchor: anchor).combined(with: .opacity)
  }
}

struct PosterTap: Sendable {
  let id: String
  let point: CGPoint

  func anchor(in size: CGSize) -> UnitPoint {
    UnitPoint(x: point.x / max(1, size.width), y: point.y / max(1, size.height))
  }
}

extension EnvironmentValues {
  /// Record the tap once, without measuring every poster while the shelves scroll.
  @Entry var posterTap: Binding<PosterTap?>? = nil
}
