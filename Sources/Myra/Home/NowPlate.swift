import SwiftUI

/// The top of Home: the title to resume, or one suggestion when nothing is unfinished.
/// A flat colour from the title's picture on the left, cut on a diagonal into the picture itself.
struct NowPlate: View {
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var store: EntertainmentStore
  let title: EntertainmentTitle
  /// Why a suggestion is shown. Nil while resuming.
  let reason: String?
  let now: Date
  let open: () -> Void

  static let height: CGFloat = 318
  @State private var start: TitleStart?
  @State private var episodeName: String?

  private var progress: Double? {
    guard let version = title.resumeVersion, version.duration > 0 else { return nil }
    return min(1, version.progressSeconds / version.duration)
  }
  private var subtitle: String {
    if let version = title.resumeVersion, let season = version.season, let episode = version.episode
    {
      return ["S\(season) E\(episode)", episodeName].compactMap { $0 }.joined(separator: " · ")
    }
    return TitleFacts.line(title)
  }
  private var timing: String? {
    let minutes = TonightPlanner.minutes(title)
    guard let minutes else { return nil }
    let ends = now.addingTimeInterval(Double(minutes) * 60).formatted(
      date: .omitted, time: .shortened)
    return
      "\(MyraRecommender.duration(minutes))\(title.resumeVersion == nil ? "" : " left") · ends \(ends)"
  }

  var body: some View {
    PlaneReader(title: title.displayName, candidates: HomeLayout.wideArt(title)) { plane in
      GeometryReader { geometry in
        let narrow = geometry.size.width < 760
        ZStack(alignment: .leading) {
          plane
          FallbackArtworkView(
            title: title.displayName, candidates: HomeLayout.wideArt(title), pixels: 1600,
            showsName: false
          )
          .frame(width: geometry.size.width * (narrow ? 0.5 : 0.61), height: Self.height)
          .clipShape(DiagonalShape(slant: 78))
          .frame(maxWidth: .infinity, alignment: .trailing)
          .accessibilityHidden(true)
          VStack(alignment: .leading, spacing: 0) {
            Text(reason == nil ? "Pick up where you left off" : "A good one for now")
              .font(.system(size: 15))
            Button(action: open) {
              Text(title.displayName)
                .font(.display(narrow ? 28 : 40)).tracking(-0.5)
                .lineLimit(2).minimumScaleFactor(0.6).multilineTextAlignment(.leading)
            }
            .buttonStyle(.plain)
            .padding(.top, 6)
            .accessibilityAddTraits(.isHeader)
            Text(subtitle).font(.system(size: 15)).lineLimit(1).padding(.top, 4)
            if let reason {
              Text(reason).font(.system(size: 13)).foregroundStyle(.white.opacity(0.82))
                .lineLimit(1).padding(.top, 4)
            }
            if let progress {
              ProgressBarView(fraction: progress, track: .white.opacity(0.28), tint: .white)
                .frame(maxWidth: 250).padding(.top, 14)
            }
            HStack(spacing: 8) {
              if let start {
                Button {
                  coordinator.play(start)
                } label: {
                  Label(start.isResume ? "Resume" : "Play", systemImage: "play.fill")
                }
                .buttonStyle(PlaneButtonStyle(prominent: true, ink: plane, large: true))
                .help(start.version.media.entry.name)
              }
              Button(title.kind == .series ? "Episodes" : "Details", action: open)
                .buttonStyle(PlaneButtonStyle(large: true))
              Menu {
                TrailerMenuItem(title: title)
                Button(
                  store.personal.watchlist.contains(title.id)
                    ? "Remove from Watchlist" : "Add to Watchlist"
                ) { store.toggleWatchlist(title.id) }
                Button("Mark Watched") { store.toggleWatched(title.id) }
                Divider()
                RecommendationFeedbackItems(titleID: title.id, store: store)
              } label: {
                Image(systemName: "ellipsis").font(.system(size: 16, weight: .semibold))
                  .frame(width: 36, height: 42).contentShape(Rectangle())
              }
              .menuStyle(.button).buttonStyle(.plain).menuIndicator(.hidden).fixedSize()
              .accessibilityLabel("More for \(title.displayName)")
            }
            .padding(.top, 18)
            if let timing {
              Text(timing).font(.system(size: 13)).foregroundStyle(.white.opacity(0.82))
                .monospacedDigit().padding(.top, 10)
            }
          }
          .frame(
            maxWidth: max(240, geometry.size.width * (narrow ? 0.56 : 0.39)), alignment: .leading
          )
          .padding(.leading, HomeLayout.pageInset)
        }
      }
      .frame(height: Self.height)
      .clipped()
      .foregroundStyle(.white)
      .environment(\.colorScheme, .dark)
    }
    .onChange(of: store.projectionRevision, initial: true) { _, _ in
      start = TitlePlayback.start(title, personal: store.personal)
      if let version = title.resumeVersion, let season = version.season,
        let episode = version.episode
      {
        episodeName = title.metadata?.episodes?["\(season)|\(episode)"]?.name
      } else {
        episodeName = nil
      }
    }
    .id(title.id)
  }
}
