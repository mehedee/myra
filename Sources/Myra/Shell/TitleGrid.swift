import SwiftUI

/// A "See All" destination: one Home shelf shown as a grid.
struct SeeAllRequest: Hashable, Identifiable, Sendable {
  enum Source: Hashable, Sendable {
    /// An automatic shelf, by its shelf ID.
    case automatic(String)
    case topRated, recent, series, latest, newEpisodes
    case collection(UUID)
    /// Started and not finished, the most recent first.
    case unfinished
    /// A list that was already worked out, in its order.
    case titles([String])
    /// The Movies and TV Series pages.
    case movies, allSeries
  }

  var name: String
  var source: Source
  var id: String { name }
}

/// Sort choices on the See All page. The first four raw values are the ones saved before
/// Discovery v2; each maps to a Discovery v2 sort key (spec 8.1).
enum SeeAllSort: String, CaseIterable, Identifiable {
  case recommended, match, rating, yourRating, added, year, runtime, name

  var id: String { rawValue }

  var title: String {
    switch self {
    case .recommended: "Recommended"
    case .match: "Best match"
    case .rating: "Top rated"
    case .yourRating: "Your rating"
    case .added: "Recently added"
    case .year: "Newest release"
    case .runtime: "Shortest first"
    case .name: "A to Z"
    }
  }

  /// The label when the order is reversed.
  var reversedTitle: String {
    switch self {
    case .recommended: "Least recommended"
    case .match: "Lowest match"
    case .rating: "Lowest rated"
    case .yourRating: "Your lowest rating"
    case .added: "Oldest added"
    case .year: "Oldest release"
    case .runtime: "Longest first"
    case .name: "Z to A"
    }
  }

  var discoveryKey: DiscoverySortKey {
    switch self {
    case .recommended: .recommended
    case .match: .match
    case .rating: .tmdbRating
    case .yourRating: .yourRating
    case .added: .recentlyAdded
    case .year: .releaseDate
    case .runtime: .runtime
    case .name: .title
    }
  }

  /// A quick sort without personal data, for lists that have no ranking yet.
  func sorted(_ titles: [EntertainmentTitle]) -> [EntertainmentTitle] {
    switch self {
    case .recommended, .match, .yourRating:
      titles.sorted { DiscoveryContext.weightedRating($0) > DiscoveryContext.weightedRating($1) }
    case .runtime:
      titles.sorted {
        DiscoveryContext.effectiveRuntime($0) < DiscoveryContext.effectiveRuntime($1)
      }
    case .rating:
      titles.sorted { ($0.metadata?.rating ?? 0) > ($1.metadata?.rating ?? 0) }
    case .added:
      titles.sorted { $0.latestDiscovered > $1.latestDiscovered }
    case .name:
      titles.sorted {
        $0.displayName.localizedStandardCompare($1.displayName) == .orderedAscending
      }
    case .year:
      titles.sorted {
        ($0.latestReleaseDate ?? $0.year ?? "") > ($1.latestReleaseDate ?? $1.year ?? "")
      }
    }
  }
}

/// Grid measurements. The poster's hover ring is drawn 3 pt outside the poster with a 3 pt stroke,
/// so a grid or shelf needs at least `ringInset` of room on every side to avoid clipping it.
enum TitleGridLayout {
  static let ringInset: CGFloat = 8
  static let columnSpacing: CGFloat = 16
  static let rowSpacing: CGFloat = 20
  static let cellRange: ClosedRange<Double> = 110...220
  static let defaultCell: Double = 150
  static let cellKey = "myraSeeAllCell"
}

/// Opens a title's page and plays a title for pages that show title cards.
struct TitleBrowserActions {
  var open: (EntertainmentTitle) -> Void
  var play: (EntertainmentTitle) -> Void
}

struct TitleBrowserHost<Content: View>: View {
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var store: EntertainmentStore
  @ViewBuilder var content: (TitleBrowserActions) -> Content

  @State private var details: EntertainmentTitle?
  @Environment(\.openTitle) private var openTitle

  var body: some View {
    content(
      TitleBrowserActions(
        open: { title in if let openTitle { openTitle(title) } else { details = title } },
        play: { coordinator.start($0) })
    )
    // Only outside the shell, where there is no title page to open.
    .sheet(item: $details) { title in
      EntertainmentDetailView(
        title: title, store: store,
        play: {
          details = nil
          coordinator.start($0)
        },
        trailer: {
          details = nil
          coordinator.playTrailer(for: $0)
        })
    }
  }
}

/// A grid of poster cards that leaves room for the hover ring on every side.
struct TitleGrid: View {
  let titles: [EntertainmentTitle]
  @ObservedObject var store: EntertainmentStore
  let cell: CGFloat
  let actions: TitleBrowserActions

  var body: some View {
    LazyVGrid(
      columns: [
        GridItem(
          .adaptive(minimum: cell, maximum: cell * 1.6), spacing: TitleGridLayout.columnSpacing,
          alignment: .top)
      ],
      alignment: .leading, spacing: TitleGridLayout.rowSpacing
    ) {
      ForEach(titles) { title in
        HomePosterCard(
          title: title, store: store, play: { actions.play(title) },
          details: { actions.open(title) },
          // The poster size slider goes well past the default card.
          pixels: cell > TitleGridLayout.defaultCell ? 640 : 450)
      }
    }
    .padding(TitleGridLayout.ringInset)
  }
}

/// The Watchlist page: a grid of saved titles.
struct WatchlistPage: View {
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var store: EntertainmentStore

  @AppStorage(TitleGridLayout.cellKey) private var cell = TitleGridLayout.defaultCell
  @Environment(\.pageIsActive) private var isActive
  /// Read once per change, not while scrolling: the whole catalogue is searched for saved titles.
  @State private var saved: [EntertainmentTitle] = []

  private var titles: [EntertainmentTitle] {
    let query = coordinator.searchText.trimmingCharacters(in: .whitespacesAndNewlines)
    return query.isEmpty
      ? saved : saved.filter { $0.displayName.localizedCaseInsensitiveContains(query) }
  }

  var body: some View {
    TitleBrowserHost(coordinator: coordinator, store: store) { actions in
      ScrollView {
        VStack(alignment: .leading, spacing: 0) {
          HStack(alignment: .firstTextBaseline, spacing: 12) {
            Text("Watchlist").font(.display(28))
              .accessibilityAddTraits(.isHeader)
            Text(titles.count.formatted()).font(.ui(size: 15))
              .foregroundStyle(MyraColor.text2).monospacedDigit()
            Spacer()
            if !saved.isEmpty {
              Button {
                MyraCommand.pickSomething.post()
              } label: {
                Label("Pick for Me", systemImage: "dice")
              }
              .buttonStyle(PageButtonStyle())
            }
          }
          .padding(.top, 24).padding(.bottom, 12)
          .padding(.horizontal, TitleGridLayout.ringInset)
          if titles.isEmpty {
            ContentUnavailableView(
              saved.isEmpty ? "Nothing saved yet" : "No matches", systemImage: "bookmark",
              description: Text(
                saved.isEmpty
                  ? "Point at a poster and press its bookmark to save it here."
                  : "No saved title has this name.")
            )
            .frame(maxWidth: .infinity, minHeight: 280)
          } else {
            TitleGrid(titles: titles, store: store, cell: CGFloat(cell), actions: actions)
          }
        }
        .padding(.horizontal, HomeLayout.pageInset - TitleGridLayout.ringInset)
        .padding(.bottom, 30)
      }
    }
    .onChange(of: store.projectionRevision, initial: true) { _, _ in
      saved = WatchlistStore.titles(in: store.catalogue, saved: store.personal.watchlist)
    }
    .onReceive(NotificationCenter.default.publisher(for: MyraCommand.notification)) { note in
      guard isActive, MyraCommand(notification: note) == .pickSomething, !saved.isEmpty else {
        return
      }
      coordinator.beginPick(from: saved, scope: "your Watchlist")
    }
  }
}
