import SwiftUI
import WidgetKit

/// The compact families use the widget URL. A large widget exposes each row as a separate link.
struct WidgetContent: View {
  let snapshot: WidgetSnapshot?
  let posters: [String: Data]
  let family: WidgetFamily
  let fullColour: Bool

  static let surface = Color(red: 0.071, green: 0.075, blue: 0.079)
  private var accent: Color { fullColour ? Color(red: 0.61, green: 0.56, blue: 1) : .primary }
  private var heading: String {
    snapshot?.continuing == true ? "Continue Watching" : "Recently Added"
  }

  var body: some View {
    Group {
      if let snapshot, let first = snapshot.items.first {
        if family == .systemSmall {
          compact(first)
        } else {
          VStack(alignment: .leading, spacing: 9) {
            Label(heading, systemImage: "play.fill")
              .font(.subheadline.bold()).foregroundStyle(accent).widgetAccentable()
              .lineLimit(1).accessibilityAddTraits(.isHeader)
            if family == .systemLarge {
              ForEach(snapshot.items) { item in
                if item.id != first.id { Divider().overlay(Color.primary.opacity(0.12)) }
                if let url = item.link {
                  Link(destination: url) { row(item, height: snapshot.items.count == 1 ? 150 : 74) }
                    .buttonStyle(.plain)
                    .frame(maxHeight: .infinity)
                    .accessibilityLabel(description(item))
                }
              }
            } else {
              row(first, height: 92)
            }
          }
        }
      } else {
        VStack(alignment: .leading, spacing: 7) {
          Label("Myra", systemImage: "play.rectangle.fill")
            .font(.headline).foregroundStyle(accent).widgetAccentable()
          Text(
            snapshot == nil
              ? "Open Myra and enable widgets in Advanced settings."
              : "Add a film or series to your library to get started."
          )
          .font(.callout).lineLimit(5).minimumScaleFactor(0.85)
        }
      }
    }
    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    .foregroundStyle(fullColour ? Color.white : .primary)
    .dynamicTypeSize(...DynamicTypeSize.xLarge)
  }

  private func compact(_ item: WidgetSnapshot.Item) -> some View {
    VStack(alignment: .leading, spacing: 5) {
      HStack(spacing: 8) {
        poster(item, height: 58)
        VStack(alignment: .leading, spacing: 3) {
          Image(systemName: "play.circle.fill").font(.title2).foregroundStyle(accent)
            .widgetAccentable()
          Text(snapshot?.continuing == true ? "Resume" : "Recent").font(.caption.bold())
        }
      }
      Text(item.title).font(.headline).lineLimit(2).minimumScaleFactor(0.8)
      details(item)
    }
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(description(item))
  }

  private func row(_ item: WidgetSnapshot.Item, height: CGFloat) -> some View {
    HStack(spacing: 12) {
      poster(item, height: height)
      VStack(alignment: .leading, spacing: 6) {
        Text(item.title).font(.title3.bold()).lineLimit(2).minimumScaleFactor(0.8)
        details(item)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      Image(systemName: "play.circle.fill").font(.title2).foregroundStyle(accent).widgetAccentable()
    }
    .contentShape(Rectangle())
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(description(item))
  }

  private func poster(_ item: WidgetSnapshot.Item, height: CGFloat) -> some View {
    Color.clear.frame(width: height * 2 / 3, height: height)
      .overlay {
        if let key = item.poster, let data = posters[key], let image = NSImage(data: data) {
          Image(nsImage: image).resizable().scaledToFill().saturation(fullColour ? 1 : 0)
        } else {
          ZStack {
            accent.opacity(0.22)
            Image(systemName: item.episode == nil ? "film" : "tv").foregroundStyle(accent)
          }
        }
      }
      .clipShape(RoundedRectangle(cornerRadius: 6))
      .accessibilityHidden(true)
  }

  private func details(_ item: WidgetSnapshot.Item) -> some View {
    let text = [item.episode, item.minutesLeft.map { "\($0)m left" }].compactMap { $0 }.joined(
      separator: " · ")
    return VStack(alignment: .leading, spacing: 5) {
      if !text.isEmpty {
        Text(text).font(.caption).monospacedDigit().lineLimit(1).minimumScaleFactor(0.75).opacity(
          0.85)
      }
      if let percent = item.progress {
        GeometryReader { bounds in
          Capsule().fill(Color.primary.opacity(0.22))
            .overlay(alignment: .leading) {
              Capsule().fill(accent).frame(width: bounds.size.width * CGFloat(percent) / 100)
                .widgetAccentable()
            }
        }
        .frame(height: 4)
      }
    }
  }

  private func description(_ item: WidgetSnapshot.Item) -> String {
    [
      snapshot?.continuing == true ? "Resume" : "Play", item.title, item.episode,
      item.progress.map { "\($0) percent watched" }, item.minutesLeft.map { "\($0) minutes left" },
    ]
    .compactMap { $0 }.joined(separator: ", ")
  }
}
