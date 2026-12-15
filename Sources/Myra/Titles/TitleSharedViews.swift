import SwiftUI

extension HomeLayout {
  /// Portrait artwork: the matched poster, then the picture beside the file.
  static func posterArt(_ title: EntertainmentTitle) -> [ArtworkCandidate] {
    art([(.tmdbPoster, title.metadata?.posterURL), (.source, sourceArt(title))])
  }
  /// Wide artwork: the backdrop, then the poster, then the picture beside the file.
  static func wideArt(_ title: EntertainmentTitle) -> [ArtworkCandidate] {
    art([
      (.tmdbBackdrop, title.metadata?.backdropURL), (.tmdbPoster, title.metadata?.posterURL),
      (.source, sourceArt(title)),
    ])
  }
  private static func sourceArt(_ title: EntertainmentTitle) -> URL? {
    title.versions.lazy.compactMap { $0.media.artworkURL }.first
  }
  private static func art(_ list: [(ArtworkOrigin, URL?)]) -> [ArtworkCandidate] {
    list.compactMap { origin, url in url.map { .image(origin, $0) } } + [.titleCard]
  }
}

enum TitleFacts {
  /// "★ 8.1 · 2024 · Sci-fi · English · 2h 10m", leaving out what is not known.
  static func line(_ title: EntertainmentTitle, outline: SeriesOutline? = nil) -> String {
    var parts: [String] = []
    if let rating = title.metadata?.rating, rating > 0 {
      parts.append(String(format: "★ %.1f", rating))
    }
    if let year = title.year ?? title.metadata?.releaseDate.map({ String($0.prefix(4)) }),
      !year.isEmpty
    {
      parts.append(year)
    }
    if title.kind == .movie, let genre = title.metadata?.genres.first { parts.append(genre) }
    if let language = title.metadata?.language, !language.isEmpty {
      parts.append(LibraryFilter.displayName(language: language))
    }
    if let outline {
      let seasons = outline.seasons.count { !$0.isMissing }
      if seasons > 0 { parts.append("\(seasons) season\(seasons == 1 ? "" : "s")") }
      let episodes = outline.playable.count
      if episodes > 0 { parts.append("\(episodes) episode\(episodes == 1 ? "" : "s")") }
    } else if let minutes = title.metadata?.runtimeMinutes, minutes > 0 {
      parts.append(MyraRecommender.duration(minutes))
    }
    return parts.joined(separator: " · ")
  }
}

/// The list of releases for a movie or one episode. Choosing a row changes what Play and Download
/// use; the first row is the recommended one.
struct ReleaseList: View {
  let versions: [EntertainmentVersion]
  let recommendedID: String?
  @Binding var selection: String
  let play: (EntertainmentVersion) -> Void
  let download: (EntertainmentVersion) -> Void
  @Environment(\.myraAccent) private var accent

  var body: some View {
    VStack(spacing: 2) {
      ForEach(versions) { version in row(version) }
    }
  }

  private func row(_ version: EntertainmentVersion) -> some View {
    let on = version.id == selection
    return Button {
      selection = version.id
    } label: {
      HStack(spacing: 14) {
        Image(systemName: on ? "largecircle.fill.circle" : "circle")
          .foregroundStyle(on ? accent.color : MyraColor.text2)
        Text(TitlePlayback.resolution(version) ?? "Unknown")
          .font(.system(size: 13, weight: .semibold)).frame(width: 62, alignment: .leading)
        Text(TitlePlayback.size(version) ?? "Size unknown")
          .frame(width: 84, alignment: .leading)
        Text(Self.detail(version)).foregroundStyle(MyraColor.text2).lineLimit(1)
        Spacer(minLength: 4)
        if TitlePlayback.resumable(version), let left = TitlePlayback.left(version) {
          Text(left).foregroundStyle(MyraColor.text2)
        }
        if version.id == recommendedID, versions.count > 1 {
          Text("Recommended")
            .font(.system(size: 11, weight: .semibold)).foregroundStyle(accent.color)
            .padding(.horizontal, 8).padding(.vertical, 3)
            .background(MyraColor.fill2, in: Capsule())
        }
      }
      .font(.system(size: 13)).monospacedDigit()
      .padding(.horizontal, 12).padding(.vertical, 11)
      .background(on ? MyraColor.fill : .clear, in: RoundedRectangle(cornerRadius: 10))
      .overlay {
        if on { RoundedRectangle(cornerRadius: 10).strokeBorder(accent.color, lineWidth: 1.5) }
      }
      .contentShape(RoundedRectangle(cornerRadius: 10))
    }
    .buttonStyle(.plain)
    .simultaneousGesture(TapGesture(count: 2).onEnded { play(version) })
    .contextMenu {
      Button("Play") { play(version) }
      Button("Download") { download(version) }
      Button("Copy Link") {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(version.media.entry.url.absoluteString, forType: .string)
      }
    }
    .help(version.media.entry.name)
    .accessibilityLabel(
      "\(TitlePlayback.resolution(version) ?? "Unknown quality"), \(TitlePlayback.size(version) ?? "size unknown"), \(Self.detail(version))"
    )
    .accessibilityAddTraits(on ? .isSelected : [])
  }

  /// "Home NAS · BluRay · HDR · x265" from the source and the file name.
  static func detail(_ version: EntertainmentVersion) -> String {
    let tags = EntertainmentVersion.qualityTokens(in: version.media.entry.name)
      .filter { !LibraryFilter.resolutionOrder.contains($0) && $0 != "4K" }
    return ([version.media.categoryName] + tags).joined(separator: " · ")
  }
}

/// "Always use 1080p" for a title, shared by the movie and series pages.
struct AlwaysUseMenu: View {
  let title: EntertainmentTitle
  @ObservedObject var store: EntertainmentStore

  var body: some View {
    let heights = Set(title.versions.map(BestVersionPicker.height)).filter { $0 > 0 }.sorted(by: >)
    let chosen = store.personal.titleQualities?[title.id]
    if heights.count > 1 || chosen != nil {
      Menu {
        Button {
          store.setTitleQuality(titleID: title.id, quality: nil)
        } label: {
          Label("Highest resolution, then smallest", systemImage: chosen == nil ? "checkmark" : "")
        }
        Divider()
        ForEach(heights, id: \.self) { height in
          Button {
            store.setTitleQuality(titleID: title.id, quality: "\(height)p")
          } label: {
            Label("Always use \(height)p", systemImage: chosen == "\(height)p" ? "checkmark" : "")
          }
        }
      } label: {
        Text(chosen.map { "Always \($0)" } ?? "Highest resolution, then smallest")
      }
      .menuStyle(.button).fixedSize()
      .help("Which release plays by default for this title")
    } else {
      Text("Highest resolution, then smallest")
        .font(.system(size: 12)).foregroundStyle(MyraColor.text2)
    }
  }
}

/// A text button with no chrome, used for "See All" and similar.
struct QuietButtonStyle: ButtonStyle {
  @State private var hovering = false
  func makeBody(configuration: Configuration) -> some View {
    configuration.label
      .font(.system(size: 13))
      .foregroundStyle(hovering ? MyraColor.text : MyraColor.text2)
      .contentShape(Rectangle())
      .onHover { hovering = $0 }
  }
}
