import SwiftUI

/// Browse: one tile per category, in the user's order.
struct BrowseRow: View {
  let tiles: [HomeBrowseTile]
  let customise: () -> Void
  let open: (HomeBrowseTile) -> Void

  var body: some View {
    VStack(alignment: .leading, spacing: 10) {
      HStack {
        Text("Browse").font(.system(size: 17, weight: .bold))
        Spacer()
        Button("Customise", action: customise).buttonStyle(QuietButtonStyle())
      }
      ScrollView(.horizontal) {
        LazyHStack(spacing: 12) {
          ForEach(tiles) { tile in
            Button {
              open(tile)
            } label: {
              CategoryTile(tile: tile)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("\(tile.name), \(tile.count) titles")
          }
        }
      }
      .scrollIndicators(.hidden)
      .frame(height: 92)
    }
    .padding(.top, 32)
  }
}

struct CategoryTile: View {
  let tile: HomeBrowseTile
  @State private var hovering = false

  var body: some View {
    let art = tile.lead.map(HomeLayout.posterArt) ?? [.titleCard]
    // The category keeps one colour whatever picture leads it, so tiles stay recognisable.
    let plane = Self.plane(tile.kind)
    HStack(spacing: 0) {
      VStack(alignment: .leading, spacing: 0) {
        Text(tile.name).font(.display(15)).lineLimit(2).minimumScaleFactor(0.8)
          .multilineTextAlignment(.leading)
        Spacer(minLength: 2)
        Text("\(tile.count.formatted()) title\(tile.count == 1 ? "" : "s")")
          .font(.system(size: 12)).foregroundStyle(.white.opacity(0.85)).monospacedDigit()
      }
      .padding(12)
      .frame(width: 128, alignment: .leading)
      FallbackArtworkView(
        title: tile.lead?.displayName ?? tile.name, candidates: art, pixels: 320, showsName: false
      )
      .frame(width: 78, height: 92)
      .clipShape(DiagonalShape(slant: 15))
      .overlay { Color.white.opacity(hovering ? 0.08 : 0).clipShape(DiagonalShape(slant: 15)) }
    }
    .frame(width: 206, height: 92)
    .background(plane)
    .foregroundStyle(.white)
    .clipShape(RoundedRectangle(cornerRadius: 10))
    .contentShape(RoundedRectangle(cornerRadius: 10))
    .onHover { hovering = $0 }
  }

  static func plane(_ kind: HomeCategoryKind) -> Color {
    let hue: Double =
      switch kind {
      case .englishMovies: 0.54
      case .hindiMovies: 0.95
      case .anime: 0.99
      case .otherLanguages: 0.49
      case .tvSeries: 0.58
      case .koreanSeries: 0.75
      case .documentaries: 0.36
      case .kidsAndFamily: 0.10
      }
    return PlaneColour.color(hue: hue, saturation: 0.64)
  }
}

/// Recommended for You: one large suggestion with its reason, then posters.
struct RecommendedRow: View {
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var store: EntertainmentStore
  let recommendations: [MyraRecommendation]
  let open: (EntertainmentTitle) -> Void
  let seeAll: () -> Void

  var body: some View {
    let lead = recommendations[0]
    VStack(alignment: .leading, spacing: 10) {
      HStack {
        Text("Recommended for You").font(.system(size: 17, weight: .bold))
        Spacer()
        Button(HomeLayout.seeAllTitle, action: seeAll).buttonStyle(QuietButtonStyle())
      }
      ScrollView(.horizontal) {
        LazyHStack(alignment: .top, spacing: HomeLayout.shelfSpacing) {
          leadCard(lead)
          ForEach(recommendations.dropFirst()) { item in
            HomePosterCard(
              title: item.title, store: store, play: { coordinator.start(item.title) },
              details: { open(item.title) }
            )
            .frame(width: HomeLayout.posterWidth)
          }
        }
        .padding(TitleGridLayout.ringInset)
      }
      .scrollIndicators(.hidden)
      .padding(-TitleGridLayout.ringInset)
      .frame(height: HomeLayout.posterWidth * 1.5 + 48)
    }
    .padding(.top, 32)
  }

  private func leadCard(_ item: MyraRecommendation) -> some View {
    PlaneReader(title: item.title.displayName, candidates: HomeLayout.wideArt(item.title)) {
      plane in
      HStack(spacing: 0) {
        VStack(alignment: .leading, spacing: 8) {
          Text(item.title.displayName).font(.display(22)).lineLimit(3).minimumScaleFactor(0.7)
          Text(TitleFacts.line(item.title)).font(.system(size: 12)).lineLimit(2)
            .foregroundStyle(.white.opacity(0.85))
          Text(item.reasons.joined(separator: " · ")).font(.system(size: 12)).lineLimit(2)
            .foregroundStyle(.white.opacity(0.85))
          Spacer(minLength: 4)
          HStack(spacing: 8) {
            Button {
              coordinator.start(item.title)
            } label: {
              Label("Play", systemImage: "play.fill")
            }
            .buttonStyle(PlaneButtonStyle(prominent: true, ink: plane))
            Button("Details") { open(item.title) }.buttonStyle(PlaneButtonStyle())
          }
        }
        .padding(16)
        .frame(width: 250, alignment: .leading)
        FallbackArtworkView(
          title: item.title.displayName, candidates: HomeLayout.wideArt(item.title), pixels: 900,
          showsName: false
        )
        .frame(width: 250, height: HomeLayout.posterWidth * 1.5)
        .clipShape(DiagonalShape(slant: 44))
      }
      .frame(height: HomeLayout.posterWidth * 1.5)
      .background(plane)
      .foregroundStyle(.white)
      .clipShape(RoundedRectangle(cornerRadius: 12))
      .contentShape(RoundedRectangle(cornerRadius: 12))
      .onTapGesture { open(item.title) }
      .contextMenu {
        TrailerMenuItem(title: item.title)
        RecommendationFeedbackItems(titleID: item.title.id, store: store)
      }
    }
  }
}

/// Recently Added: compact rows, because what matters here is the name and when it arrived.
struct RecentRows: View {
  let titles: [EntertainmentTitle]
  @ObservedObject var store: EntertainmentStore
  let open: (EntertainmentTitle) -> Void
  let seeAll: () -> Void

  var body: some View {
    VStack(alignment: .leading, spacing: 10) {
      HStack {
        Text("Recently Added").font(.system(size: 17, weight: .bold))
        Spacer()
        Button(HomeLayout.seeAllTitle, action: seeAll).buttonStyle(QuietButtonStyle())
      }
      LazyVGrid(columns: [GridItem(.adaptive(minimum: 300), spacing: 8)], spacing: 4) {
        ForEach(titles) { title in RecentRow(title: title, store: store) { open(title) } }
      }
    }
    .padding(.top, 32)
  }
}

private struct RecentRow: View {
  let title: EntertainmentTitle
  @ObservedObject var store: EntertainmentStore
  let open: () -> Void
  @State private var hovering = false

  var body: some View {
    Button(action: open) {
      HStack(spacing: 12) {
        FallbackArtworkView(
          title: title.displayName, candidates: HomeLayout.posterArt(title), pixels: 160,
          showsName: false
        )
        .frame(width: 38, height: 54).clipShape(RoundedRectangle(cornerRadius: 5))
        VStack(alignment: .leading, spacing: 3) {
          Text(title.displayName).font(.system(size: 13, weight: .semibold)).lineLimit(1)
          Text(
            [
              title.year, title.kind == .series ? "Series" : "Movie",
              title.latestDiscovered.formatted(.relative(presentation: .named)),
            ]
            .compactMap { $0 }.joined(separator: " · ")
          )
          .font(.system(size: 12)).foregroundStyle(MyraColor.text2).lineLimit(1)
        }
        Spacer(minLength: 0)
      }
      .padding(6)
      .background(hovering ? MyraColor.fill : .clear, in: RoundedRectangle(cornerRadius: 8))
      .contentShape(RoundedRectangle(cornerRadius: 8))
    }
    .buttonStyle(.plain)
    .onHover { hovering = $0 }
  }
}
