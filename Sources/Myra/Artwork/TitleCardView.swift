import SwiftUI

/// Colours for generated title cards. The same title always gets the same colour.
enum TitleCardPalette {
  /// FNV-1a over the trimmed, lowercased title. `Hasher` is not used because it is seeded per process.
  static func hash(for title: String) -> UInt64 {
    let normalized = title.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    var value: UInt64 = 0xcbf2_9ce4_8422_2325
    for byte in normalized.utf8 {
      value ^= UInt64(byte)
      value = value &* 0x0000_0100_0000_01b3
    }
    return value
  }

  /// Hue in 0..<1, derived from the title.
  static func hue(for title: String) -> Double {
    Double(hash(for: title) % 3600) / 3600
  }
}

/// A generated poster for a title that has no artwork.
struct TitleCardView: View {
  let title: String
  /// Off where the name is already written beside the picture.
  var showsName = true

  var body: some View {
    let hue = TitleCardPalette.hue(for: title)
    GeometryReader { geometry in
      let wide = geometry.size.width > geometry.size.height
      let side = min(geometry.size.width, geometry.size.height)
      ZStack(alignment: .bottomLeading) {
        PlaneColour.fallback(title)
        DiagonalShape(slant: geometry.size.width * 0.28)
          .fill(
            Color(
              hue: (hue + 0.06).truncatingRemainder(dividingBy: 1), saturation: 0.5,
              brightness: 0.52)
          )
          .padding(.leading, geometry.size.width * (wide ? 0.62 : 0.5))
        if showsName {
          Text(title)
            // Sized by the card, so the text size setting does not apply.
            .font(
              .system(size: max(9, min(30, side * (wide ? 0.15 : 0.135))), weight: .bold)
                .width(.expanded))
            .foregroundStyle(.white)
            .shadow(color: .black.opacity(0.35), radius: 4)
            .multilineTextAlignment(.leading)
            .lineLimit(wide ? 2 : 5)
            .minimumScaleFactor(0.6)
            .padding(max(6, side * 0.08))
        }
      }
    }
    .accessibilityElement(children: .combine)
    .accessibilityLabel(title)
  }
}
