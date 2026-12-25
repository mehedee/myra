import AppKit
import SwiftUI

/// Measurements taken from the approved Home section of the redesign preview.
enum HomeLayout {
  /// `.content` side padding.
  static let pageInset: CGFloat = 26
  /// `.hero` height and corner radius.
  static let heroHeight: CGFloat = 290
  static let heroRadius: CGFloat = 18
  /// `.shelf` column width for posters, and `.shelf.wide` for Up Next stills.
  static let posterWidth: CGFloat = 148
  /// The poster size from Settings, or the standard width while none was chosen (0).
  static func posterWidth(chosen: Double) -> CGFloat {
    chosen > 0
      ? min(TitleGridLayout.cellRange.upperBound, max(TitleGridLayout.cellRange.lowerBound, chosen))
      : posterWidth
  }
  static let stillWidth: CGFloat = 260
  /// Gap between shelf columns.
  static let shelfSpacing: CGFloat = 16
  /// Left inset so the first Up Next card is not clipped by the scroll edge.
  static let upNextLeadingInset: CGFloat = 16
  /// A shelf previews this many cards; "See All" opens the whole category as a grid.
  static let shelfPreviewLimit = 60

  static func visibleCount(total: Int) -> Int {
    min(total, shelfPreviewLimit)
  }

  static let seeAllTitle = "See All"

  static func backdropCandidates(_ title: EntertainmentTitle) -> [ArtworkCandidate] {
    var candidates: [ArtworkCandidate] = []
    if let backdrop = title.metadata?.backdropURL {
      candidates.append(.image(.tmdbBackdrop, backdrop))
    }
    if let poster = title.posterURL {
      candidates.append(.image(.tmdbPoster, poster))
    }
    return candidates.isEmpty ? [.titleCard] : candidates
  }

  static func posterCandidates(_ title: EntertainmentTitle) -> [ArtworkCandidate] {
    guard let poster = title.posterURL else { return [.titleCard] }
    return [.image(.tmdbPoster, poster)]
  }
}

/// The sections of Home that can be hidden or moved. The Now plate is always first and the Tonight
/// line always follows it, so the top of the page never changes place.
enum HomeSection: String, CaseIterable, Identifiable, Sendable {
  case tonight, continueWatching, browse
  case pinned, newEpisodes, recommended, recent, watchlist, topRated, latest, collections,
    categories

  var id: String { rawValue }
  var title: String {
    switch self {
    case .tonight: "Tonight"
    case .continueWatching: "Continue Watching"
    case .browse: "Browse"
    case .pinned: "Pinned Categories"
    case .newEpisodes: "New Episodes"
    case .recommended: "Recommendations"
    case .recent: "Recently Added"
    case .watchlist: "Watchlist"
    case .topRated: "Top Rated Movies"
    case .latest: "Latest Releases"
    case .collections: "Your Collections"
    case .categories: "Other Categories"
    }
  }
  var detail: String {
    switch self {
    case .tonight: "What fits into the evening, laid out by running time."
    case .continueWatching: "Everything you have started and not finished."
    case .browse: "One tile for each category in your library."
    case .pinned: "The categories you pin below, as their own shelves."
    case .newEpisodes: "New files for series you follow."
    case .recommended:
      "Top Picks, Because you watched, your genres and Short on Time. Ranked on this Mac."
    case .recent: "Found most recently by the library index."
    case .watchlist: "Titles you saved to watch later."
    case .topRated: "TMDB ratings weighted by the number of votes."
    case .latest: "Newest release dates among matched titles."
    case .collections: "Your own collections and pinned smart collections."
    case .categories: "Categories with 8 titles or more that are not pinned."
    }
  }
}

/// SwiftUI retains copies of Home's view value in tasks and row callbacks. Give them all
/// the same owner so replacing the projection releases the previous lists.
@MainActor
private final class HomeProjectionState: ObservableObject {
  @Published var value: HomeCatalogueProjection
  init(_ value: HomeCatalogueProjection) { self.value = value }
}

/// Home: what to resume, what fits tonight, then the library by category.
struct HomeView: View {
  @AppStorage(TitleGridLayout.cellKey) private var posterSize = 0.0
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var store: EntertainmentStore
  /// The filter bar's state, shared with the See All pages.
  @ObservedObject var filters: LibraryFilterModel
  var openSeeAll: (SeeAllRequest) -> Void = { _ in }
  var openWatchlist: () -> Void = {}
  var openAI: ((MyraAIFeature, EntertainmentTitle?, String) -> Void)?

  /// Another section or the player has replaced Home. A title page opened from Home does not count,
  /// so Back finds each row where it was.
  let isAway: Bool
  @State private var details: EntertainmentTitle?
  @State private var showsFilters = false
  @State private var showingCollections = false
  @State private var showingTransfer = false
  @State private var showingCustomise = false
  @State private var confirmingClear = false
  @State private var mood: MyraMood?
  @State private var finishBy: Date?
  @State private var showsList = false
  @State private var shuffle: UInt64 = 0
  @State private var now = Date.now
  @State private var tonight: [MyraRecommendation] = []
  /// Discovery v2 rows for the whole library, and the ranking they came from.
  @State private var discoveryRows: [DiscoveryRow] = []
  @State private var ranking: DiscoveryRanking?
  @State private var unknownRuntime = 0
  /// Away long enough that the rows are let go. An empty space of `pageHeight` holds the place.
  @State private var parked = false
  @State private var pageHeight: CGFloat = 0
  @StateObject private var projectionState: HomeProjectionState
  private var prepared: HomeCatalogueProjection { projectionState.value }
  @State private var preparedFilter: HomeCatalogueFilter?
  @Environment(\.myraAccent) private var accent
  @Environment(\.openTitle) private var openTitle
  @Environment(\.pageIsActive) private var isActive

  private static let projectionWorker = HomeProjectionWorker.shared
  private static let searchLimit = 240

  private var query: String {
    coordinator.searchText.trimmingCharacters(in: .whitespacesAndNewlines)
  }
  private var filter: HomeCatalogueFilter {
    .init(
      query: coordinator.searchText, selection: filters.selection,
      revision: store.projectionRevision)
  }
  private var preferences: HomeCategoryPreferences {
    store.personal.homeCategories ?? HomeCategoryPreferences()
  }

  init(
    coordinator: AppCoordinator, store: EntertainmentStore, initialMood: MyraMood? = nil,
    filters: LibraryFilterModel = LibraryFilterModel(), isAway: Bool = false,
    openSeeAll: @escaping (SeeAllRequest) -> Void = { _ in },
    openWatchlist: @escaping () -> Void = {},
    openAI: ((MyraAIFeature, EntertainmentTitle?, String) -> Void)? = nil
  ) {
    self.coordinator = coordinator
    self.store = store
    self.filters = filters
    self.isAway = isAway
    self.openSeeAll = openSeeAll
    self.openWatchlist = openWatchlist
    self.openAI = openAI
    _mood = State(initialValue: initialMood)
    // Returning to Home draws the kept projection at once instead of an empty page.
    _projectionState = StateObject(wrappedValue: HomeProjectionState(store.preparedProjection))
  }

  /// Unfinished titles, the most recent first.
  private var unfinished: [EntertainmentTitle] { prepared.continueWatching }

  private var plan: TonightPlan {
    var plan = TonightPlanner.plan(
      resume: unfinished.first, ranked: tonight, now: now, finishBy: finishBy)
    plan.unknownRuntime = unknownRuntime
    return plan
  }

  var body: some View {
    VStack(spacing: 0) {
      if showsFilters || filters.selection.isActive {
        LibraryFilterBar(
          model: filters, options: prepared.options, shown: prepared.filtered.count,
          total: store.catalogue.count, leading: { EmptyView() }, more: { EmptyView() }
        ) {
          IconButton(systemName: "xmark", help: "Hide filters") {
            filters.clear()
            showsFilters = false
          }
        }
      }
      ScrollView {
        if store.catalogue.isEmpty {
          emptyLibrary
        } else if query.isEmpty {
          if parked && isAway {
            Color.clear.frame(height: pageHeight)
          } else {
            page.onGeometryChange(for: CGFloat.self, of: \.size.height) { pageHeight = $0 }
          }
        } else {
          searchResults
        }
      }
    }
    .onReceive(NotificationCenter.default.publisher(for: MyraCommand.notification)) { note in
      guard isActive, MyraCommand(notification: note) == .pickSomething else { return }
      pick()
    }
    .task(id: ActiveFilter(filter: filter, isActive: isActive)) {
      guard isActive, preparedFilter != filter else { return }
      let request = filter
      let catalogue = store.catalogue
      let personal = store.personal
      do {
        try await Task.sleep(for: .milliseconds(preparedFilter == nil ? 0 : 100))
        let projection = try await Self.projectionWorker.prepare(
          catalogue, personal: personal, filter: request)
        try Task.checkCancellation()
        projectionState.value = projection
        preparedFilter = request
      } catch {}
    }
    .task(id: DiscoveryRequest(revision: store.projectionRevision, isActive: isActive)) {
      guard isActive else { return }
      try? await Task.sleep(for: .milliseconds(ranking == nil ? 0 : 250))
      guard !Task.isCancelled, let computed = await store.discoveryRanking() else { return }
      let rows = await Task.detached(priority: .userInitiated) { computed.rows() }.value
      guard !Task.isCancelled else { return }
      ranking = computed
      discoveryRows = rows
    }
    .task(
      id: TonightRequest(
        mood: mood, filter: preparedFilter, shuffle: shuffle,
        limit: finishBy.map { Int($0.timeIntervalSince(now) / 900) })
    ) { await rank() }
    .task(id: isAway) {
      parked = false
      guard isAway else { return }
      // Wait until the page above has faded in, and skip short visits elsewhere.
      try? await Task.sleep(for: .milliseconds(500))
      if !Task.isCancelled { parked = true }
    }
    .task(id: isActive) {
      // The line starts at the present, so it moves on while Home stays open.
      while !Task.isCancelled, isActive {
        now = .now
        if let finishBy, finishBy <= now { self.finishBy = nil }
        try? await Task.sleep(for: .seconds(30))
      }
    }
    .sheet(item: $details) { title in
      EntertainmentDetailView(
        title: title, store: store,
        play: {
          coordinator.start($0)
          details = nil
        },
        trailer: {
          coordinator.playTrailer(for: $0)
          details = nil
        })
    }
    .sheet(isPresented: $showingCollections) { EntertainmentCollectionsView(store: store) }
    .sheet(isPresented: $showingCustomise) { CustomiseHomeSheet(store: store) }
    .sheet(isPresented: $showingTransfer) {
      EntertainmentTransferView(coordinator: coordinator, store: store)
    }
    .confirmationDialog(
      "Clear Continue Watching?", isPresented: $confirmingClear, titleVisibility: .visible
    ) {
      Button("Clear Continue Watching", role: .destructive) {
        Task { await store.clearContinueWatching() }
      }
      Button("Cancel", role: .cancel) {}
    } message: {
      Text(
        "Remove unfinished resume entries from all sources? Your files, watched status, watchlist and collections will not be deleted. Current playback will continue."
      )
    }
  }

  // MARK: Page

  private var page: some View {
    LazyVStack(alignment: .leading, spacing: 0) {
      if let message = store.errorMessage {
        Label(message, systemImage: "exclamationmark.triangle")
          .font(.ui(size: 12)).foregroundStyle(.orange)
          .padding(.horizontal, HomeLayout.pageInset).padding(.vertical, 12)
      }
      if let title = unfinished.first {
        NowPlate(coordinator: coordinator, store: store, title: title, reason: nil, now: now) {
          open(title)
        }
      } else if let pick = topPick {
        NowPlate(
          coordinator: coordinator, store: store, title: pick.title,
          reason: "\(pick.item.match)% match · \(pick.item.reason)", now: now
        ) { open(pick.title) }
      }
      VStack(alignment: .leading, spacing: 0) {
        if isShown(.tonight) {
          TonightLine(
            plan: plan, mood: $mood, finishBy: $finishBy, showsList: $showsList,
            filtersActive: showsFilters || filters.selection.isActive,
            hasDismissed: !(store.personal.recommendationFeedback?.dismissed.isEmpty ?? true),
            actions: .init(
              filters: { showsFilters.toggle() }, pick: pick,
              shuffle: { shuffle = .random(in: 1 ... .max) }, open: open,
              play: { coordinator.start($0) },
              notTonight: { store.react(.notTonight, to: $0.id) },
              restoreDismissed: { store.clearNotTonight() },
              updateMetadata: store.isEnriching ? nil : { Task { await store.enrich() } },
              customise: { showingCustomise = true },
              hide: { store.setHomeSectionHidden(.tonight, true) })
          )
          .padding(.top, 30)
        }
        ForEach(preferences.arrangedSections()) { section in
          if isShown(section) { sectionView(section) }
        }
        footer
      }
      .padding(.horizontal, HomeLayout.pageInset)
      .padding(.bottom, 30)
    }
  }

  /// Titles Home shows with the current filters, by id.
  private var shownTitles: [String: EntertainmentTitle] {
    Dictionary(prepared.filtered.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
  }

  /// Rows cut to the filtered titles. The hero's title is left out of Top Picks.
  private var visibleRows: [DiscoveryRow] {
    let shown = Set(prepared.filtered.map(\.id))
    let hero = unfinished.isEmpty ? topPick?.title.id : nil
    return discoveryRows.compactMap { row in
      var row = row
      row.items = row.items.filter { shown.contains($0.id) && $0.id != hero }
      return row.items.count >= min(DiscoveryConstants.minRowItems, 2) ? row : nil
    }
  }

  /// The first Top Pick that Home shows, for the hero when nothing is unfinished.
  private var topPick: (title: EntertainmentTitle, item: DiscoveryRow.Item)? {
    guard let row = discoveryRows.first(where: { $0.id == "topPicks" }) else { return nil }
    let shown = shownTitles
    for item in row.items { if let title = shown[item.id] { return (title, item) } }
    return nil
  }

  private func isShown(_ section: HomeSection) -> Bool {
    !(preferences.hiddenSections ?? []).contains(section.rawValue)
  }

  @ViewBuilder private func sectionView(_ section: HomeSection) -> some View {
    switch section {
    case .tonight: EmptyView()
    case .continueWatching:
      // The plate already shows the first one.
      let rest = Array(unfinished.dropFirst())
      if !rest.isEmpty {
        stills(
          "Continue Watching", titles: rest,
          seeAll: { openSeeAll(.init(name: "Continue Watching", source: .unfinished)) },
          options: {
            Menu {
              Button("Clear Continue Watching…", role: .destructive) { confirmingClear = true }
                .disabled(store.isClearingContinueWatching)
            } label: {
              Image(systemName: "ellipsis")
            }
            .menuStyle(.borderlessButton).menuIndicator(.hidden).fixedSize()
            .accessibilityLabel("Continue Watching options")
          })
      }
    case .browse:
      if !prepared.browse.isEmpty {
        BrowseRow(
          tiles: prepared.browse, customise: { showingCustomise = true },
          open: { openSeeAll(.init(name: $0.name, source: .automatic($0.id))) })
      }
    case .pinned:
      ForEach(prepared.shelves.filter(\.arranged.isPinned)) { categoryShelf($0) }
    case .categories:
      ForEach(prepared.shelves.filter { !$0.arranged.isPinned }) { categoryShelf($0) }
    case .newEpisodes:
      let titles =
        store.newEpisodeIDs.isEmpty
        ? []
        : prepared.filtered.filter {
          store.personal.followed.contains($0.id)
            && $0.versions.contains { store.hasNewEpisode($0) }
        }
      if !titles.isEmpty {
        stills(
          "New Episodes", titles: titles,
          seeAll: { openSeeAll(.init(name: "New Episodes", source: .newEpisodes)) },
          options: { EmptyView() })
      }
    case .recommended:
      DiscoveryRowsSection(
        rows: visibleRows, titles: shownTitles, coordinator: coordinator, store: store,
        open: open,
        seeAll: { row in
          openSeeAll(.init(name: row.title, source: .titles(row.items.map(\.id))))
        })
    case .recent:
      if !prepared.recent.isEmpty {
        RecentRows(titles: Array(prepared.recent.prefix(12)), store: store, open: open) {
          openSeeAll(.init(name: "Recently Added", source: .recent))
        }
      }
    case .watchlist:
      shelf("Watchlist", titles: prepared.watchlist, seeAll: openWatchlist)
    case .topRated:
      shelf("Top Rated Movies", titles: prepared.movies) {
        openSeeAll(.init(name: "Top Rated Movies", source: .topRated))
      }
    case .latest:
      shelf("Latest Releases", titles: prepared.latest) {
        openSeeAll(.init(name: "Latest Releases", source: .latest))
      }
    case .collections:
      ForEach(store.personal.collections) { collection in
        shelf(
          collection.name,
          titles: collection.titleIDs.isEmpty
            ? [] : prepared.filtered.filter { collection.titleIDs.contains($0.id) }
        ) { openSeeAll(.init(name: collection.name, source: .collection(collection.id))) }
      }
      // Smart collections pinned in Collections. They update with the library.
      ForEach(prepared.smartShelves) { smart in
        shelf(smart.collection.name, titles: smart.titles) {
          openSeeAll(.init(name: smart.collection.name, source: .titles(smart.titles.map(\.id))))
        }
      }
    }
  }

  private func categoryShelf(_ item: HomeAutomaticShelf) -> some View {
    let name = item.name
    let id = item.id
    return shelf(name, titles: item.titles) {
      openSeeAll(.init(name: name, source: .automatic(id)))
    }
  }

  /// A titled shelf of posters. Empty shelves are not shown.
  @ViewBuilder
  private func shelf(
    _ name: String, titles: [EntertainmentTitle], seeAll: @escaping () -> Void
  ) -> some View {
    if !titles.isEmpty {
      VStack(alignment: .leading, spacing: 0) {
        SectionHeader(
          title: name, count: titles.count, actionTitle: HomeLayout.seeAllTitle, action: seeAll)
        // The hover ring sits outside the poster, so the strip is padded by the ring's room and
        // pulled back by the same amount; the ring is never cut at the shelf's edges.
        ScrollView(.horizontal) {
          LazyHStack(alignment: .top, spacing: HomeLayout.shelfSpacing) {
            ForEach(Array(titles.prefix(HomeLayout.visibleCount(total: titles.count)))) { title in
              HomePosterCard(
                title: title, store: store, play: { coordinator.start(title) },
                details: { open(title) }
              )
              .frame(width: HomeLayout.posterWidth(chosen: posterSize), alignment: .topLeading)
            }
          }
          .padding(TitleGridLayout.ringInset)
        }
        .scrollIndicators(.hidden)
        .padding(-TitleGridLayout.ringInset)
        .frame(height: HomeLayout.posterWidth(chosen: posterSize) * 1.5 + MyraTextSize.scaled(52))
      }
      .padding(.top, 6)
    }
  }

  private func stills<Options: View>(
    _ name: String, titles: [EntertainmentTitle], seeAll: @escaping () -> Void,
    @ViewBuilder options: () -> Options
  ) -> some View {
    VStack(alignment: .leading, spacing: 10) {
      HStack(spacing: 10) {
        Text(name).font(.ui(size: 17, weight: .bold))
        options()
        Spacer()
        Button(HomeLayout.seeAllTitle, action: seeAll)
          .buttonStyle(.plain).foregroundStyle(accent.color)
      }
      .padding(.top, 32)
      ScrollView(.horizontal) {
        LazyHStack(alignment: .top, spacing: HomeLayout.shelfSpacing) {
          ForEach(Array(titles.prefix(20))) { title in
            HomeStillCard(
              title: title, store: store, isNew: name == "New Episodes",
              play: { coordinator.start(title) }, details: { open(title) }
            )
            .frame(width: HomeLayout.stillWidth)
          }
        }
        .padding(.bottom, 4)
      }
      .scrollIndicators(.hidden)
      .frame(height: HomeLayout.stillWidth * 9 / 16 + MyraTextSize.scaled(48))
    }
  }

  private var footer: some View {
    VStack(alignment: .leading, spacing: 10) {
      HStack(spacing: 8) {
        Button("Customise Home…") { showingCustomise = true }
        Button("Manage Collections…") { showingCollections = true }
        Button(store.isEnriching ? "Updating Metadata…" : "Update Metadata") {
          Task { await store.enrich() }
        }
        .disabled(store.isEnriching)
        Button("Export / Import…") { showingTransfer = true }
      }
      .buttonStyle(MyraButtonStyle())
      Text(
        "Availability reflects the latest index, and a source may be offline. Metadata provided by TMDB. Myra uses the TMDB API but is not endorsed or certified by TMDB."
      )
      .font(.ui(size: 10)).foregroundStyle(MyraColor.text2)
      Link(
        "TMDB attribution and information", destination: URL(string: "https://www.themoviedb.org")!
      )
      .font(.ui(size: 10))
    }
    .padding(.top, 40)
  }

  private var emptyLibrary: some View {
    Group {
      if store.isPreparingCatalogue && !coordinator.categories.isEmpty {
        ProgressView("Opening your library…")
      } else {
        ContentUnavailableView {
          Label("Your library starts with a source", systemImage: "film.stack")
        } description: {
          Text("Add the address of a folder or server. Myra lists its videos here.")
        } actions: {
          Button("Add a Source") { MyraCommand.showSources.post() }
            .buttonStyle(PageButtonStyle(prominent: true))
        }
      }
    }
    .frame(maxWidth: .infinity, minHeight: 420)
  }

  private var searchResults: some View {
    VStack(alignment: .leading, spacing: 8) {
      HStack(alignment: .firstTextBaseline, spacing: 10) {
        Text("“\(query)”").font(.display(22)).lineLimit(1)
        Text(
          "\(prepared.filtered.count.formatted()) title\(prepared.filtered.count == 1 ? "" : "s")"
        )
        .foregroundStyle(MyraColor.text2)
        Spacer()
      }
      .padding(.horizontal, TitleGridLayout.ringInset)
      if HomeAskMyra.isQuestion(query), let openAI {
        Button {
          openAI(.assistant, nil, query)
        } label: {
          HStack(spacing: 10) {
            Image(systemName: "sparkles").foregroundStyle(accent.color)
            Text("Ask Myra: “\(query)”").lineLimit(1)
            Spacer()
            Text("Opens Ask Myra · nothing is sent until you ask").font(.ui(size: 10))
              .foregroundStyle(MyraColor.text2)
          }
          .padding(12)
          .background(MyraColor.fill, in: RoundedRectangle(cornerRadius: 10))
          .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .padding(.horizontal, TitleGridLayout.ringInset)
      }
      if prepared.filtered.isEmpty && preparedFilter == filter {
        ContentUnavailableView.search(text: query).frame(minHeight: 300)
      } else {
        TitleGrid(
          titles: Array(prepared.filtered.prefix(Self.searchLimit)), store: store,
          cell: TitleGridLayout.defaultCell,
          actions: .init(open: open, play: { coordinator.start($0) }))
        if prepared.filtered.count > Self.searchLimit {
          Text("Showing the first \(Self.searchLimit). Type more of the name, or add a filter.")
            .font(.ui(size: 12)).foregroundStyle(MyraColor.text2)
            .padding(.horizontal, TitleGridLayout.ringInset)
        }
      }
    }
    .padding(.horizontal, HomeLayout.pageInset - TitleGridLayout.ringInset)
    .padding(.vertical, 22)
  }

  // MARK: Actions

  private func open(_ title: EntertainmentTitle) {
    if let openTitle { openTitle(title) } else { details = title }
  }

  private func pick() {
    guard !store.catalogue.isEmpty else { return }
    var scope = mood.map { "\($0.title.lowercased()) titles in your library" } ?? "your library"
    if filters.selection.isActive { scope += ", with your filters" }
    coordinator.beginPick(from: prepared.filtered, mood: mood, scope: scope)
  }

  /// Ranks off the main thread: once for what fits the line, once for the Recommended row.
  private func rank() async {
    guard preparedFilter != nil || !prepared.filtered.isEmpty else { return }
    let titles = prepared.filtered
    let personal = store.personal
    let feedback = personal.recommendationFeedback ?? .init()
    // The seed rolls at 05:00, so picks stay stable through an evening but are fresh tomorrow.
    let day = DiscoveryContext.eveningSeed(now: now)
    let discovery = await store.discoveryRanking()?.context
    let context = MyraViewingContext(
      date: now, mood: mood, liked: feedback.liked, disliked: feedback.disliked,
      dismissed: feedback.activeDismissals(at: now), seed: day &+ shuffle)
    let limit =
      finishBy.map { max(1, Int($0.timeIntervalSince(now) / 60)) } ?? TonightPlanner.lineMinutes
    let moodLimit = mood?.maximumMinutes ?? TonightPlanner.lineMinutes
    let result = await Task.detached(priority: .userInitiated) { [context] in
      var timed = context
      timed.availableMinutes = min(limit, moodLimit)
      var fitting = MyraRecommender.recommend(
        titles: titles, personal: personal, context: timed, discovery: discovery, limit: 24)
      if fitting.isEmpty {
        // Nothing fits: rank for the whole line, so the line can name what would.
        timed.availableMinutes = moodLimit
        fitting = MyraRecommender.recommend(
          titles: titles, personal: personal, context: timed, discovery: discovery, limit: 24)
      }
      let unknown = titles.count {
        !personal.watched.contains($0.id) && TonightPlanner.minutes($0) == nil
      }
      return (fitting, unknown)
    }.value
    guard !Task.isCancelled else { return }
    tonight = result.0
    unknownRuntime = result.1
  }
}

private struct DiscoveryRequest: Hashable {
  var revision: Int
  var isActive: Bool
}

private struct ActiveFilter: Hashable {
  var filter: HomeCatalogueFilter
  var isActive: Bool
}

/// A poster card (`.card`): a click opens details, and the context menu holds the title actions.
struct HomePosterCard: View {
  @Environment(\.posterBadges) private var badges
  @Environment(\.posterTap) private var posterTap
  let title: EntertainmentTitle
  @ObservedObject var store: EntertainmentStore
  let play: () -> Void
  let details: () -> Void
  /// Replaces the year and genre line, for example with "95% match".
  var subtitleOverride: String? = nil
  var pixels = 450

  private var watchlistLabel: String {
    store.personal.watchlist.contains(title.id) ? "Remove from Watchlist" : "Add to Watchlist"
  }

  private var subtitle: String {
    if let subtitleOverride { return subtitleOverride }
    return [title.year ?? title.kind.rawValue.capitalized, title.metadata?.genres.first]
      .compactMap { $0 }
      .joined(separator: " · ")
  }

  var body: some View {
    // The card opens details on a click; the bookmark inside it is its own button.
    MediaCard(
      title: title.displayName, subtitle: subtitle,
      posterURL: title.posterURL,
      rating: (title.metadata?.rating ?? 0) > 0 ? title.metadata?.rating : nil,
      quality: badges.quality ? title.versions.first?.resolution : nil,
      watched: store.personal.watched.contains(title.id),
      isSaved: store.personal.watchlist.contains(title.id),
      toggleSaved: { store.toggleWatchlist(title.id) }, pixels: pixels, activate: details
    )
    .contentShape(Rectangle())
    .onTapGesture(coordinateSpace: .named("MyraPage")) { point in
      posterTap?.wrappedValue = PosterTap(id: title.id, point: point)
      details()
    }
    .accessibilityElement(children: .contain)
    .accessibilityLabel("\(title.displayName) details")
    .accessibilityAddTraits(.isButton)
    .accessibilityAction(named: "Open details", details)
    // The bookmark button exists only on hover or focus, so VoiceOver gets the same action here.
    .accessibilityAction(named: watchlistLabel) { store.toggleWatchlist(title.id) }
    .contextMenu { menuItems }
  }

  @ViewBuilder private var menuItems: some View {
    Button(title.resumeVersion == nil ? "Play" : "Resume", action: play)
    Button(title.kind == .series ? "Episodes" : "Details and Releases", action: details)
    TrailerMenuItem(title: title)
    Button(watchlistLabel) { store.toggleWatchlist(title.id) }
    Button(store.personal.watched.contains(title.id) ? "Mark Unwatched" : "Mark Watched") {
      store.toggleWatched(title.id)
    }
    if title.kind == .series {
      Button(store.personal.followed.contains(title.id) ? "Unfollow Series" : "Follow Series") {
        store.toggleFollow(title.id)
      }
    }
    if !store.personal.collections.isEmpty {
      Menu("Collections") {
        ForEach(store.personal.collections) { collection in
          Button("\(collection.titleIDs.contains(title.id) ? "✓ " : "")\(collection.name)") {
            store.toggleCollection(titleID: title.id, collectionID: collection.id)
          }
        }
      }
    }
    Divider()
    RecommendationFeedbackItems(titleID: title.id, store: store)
  }
}

/// A 16:9 still (`.still`) for Up Next: artwork, a play button on hover, a progress bar at the bottom.
struct HomeStillCard: View {
  let title: EntertainmentTitle
  @ObservedObject var store: EntertainmentStore
  var isNew = false
  let play: () -> Void
  let details: () -> Void
  @State private var hovering = false

  private var resume: EntertainmentVersion? { title.resumeVersion }
  private var progress: Double? {
    guard let resume, resume.duration > 0 else { return nil }
    return min(1, resume.progressSeconds / resume.duration)
  }
  private var subtitle: String {
    if isNew {
      let newest = title.versions.filter { store.hasNewEpisode($0) }.max {
        ($0.season ?? 0, $0.episode ?? 0) < ($1.season ?? 0, $1.episode ?? 0)
      }
      if let newest, let season = newest.season, let episode = newest.episode {
        return "S\(season) E\(episode) · New"
      }
      return "New episode"
    }
    var parts: [String] = []
    if let season = resume?.season, let episode = resume?.episode {
      parts.append("S\(season) E\(episode)")
    }
    if let resume, resume.duration > 0 {
      let left = max(0, Int((resume.duration - resume.progressSeconds) / 60))
      parts.append("\(MyraRecommender.duration(left)) left")
    }
    return parts.isEmpty ? (title.year ?? "") : parts.joined(separator: " · ")
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 6) {
      Button(action: play) {
        Color.clear
          .aspectRatio(16.0 / 9.0, contentMode: .fit)
          .overlay {
            FallbackArtworkView(title: title.displayName, candidates: HomeLayout.wideArt(title))
          }
          .overlay(alignment: .bottom) {
            if let progress {
              ProgressBarView(fraction: progress, track: .black.opacity(0.5), tint: .white)
                .padding(10)
            }
          }
          .overlay {
            Image(systemName: "play.fill")
              .font(.ui(size: 18))
              .foregroundStyle(.white)
              .frame(width: 44, height: 44)
              .background(.ultraThinMaterial, in: Circle())
              .background(Color.white.opacity(0.25), in: Circle())
              .opacity(hovering ? 1 : 0)
          }
          .clipShape(RoundedRectangle(cornerRadius: 10))
          .contentShape(RoundedRectangle(cornerRadius: 10))
      }
      .buttonStyle(.plain)
      .onHover { hovering = $0 }
      .accessibilityLabel("\(progress == nil ? "Play" : "Resume") \(title.displayName)")
      .contextMenu {
        Button(progress == nil ? "Play" : "Resume", action: play)
        Button(title.kind == .series ? "Episodes" : "Details and Releases", action: details)
        TrailerMenuItem(title: title)
        Button("Mark Watched") { store.toggleWatched(title.id) }
      }
      Button(action: details) {
        VStack(alignment: .leading, spacing: 2) {
          Text(title.displayName).font(.ui(size: 13, weight: .semibold)).lineLimit(1)
          Text(subtitle)
            .font(.ui(size: 12)).foregroundStyle(MyraColor.text2)
            .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel("\(title.displayName) details, \(subtitle)")
    }
  }
}

/// "Trailer" in a card's menu. Shown where the shell can play it.
struct TrailerMenuItem: View {
  let title: EntertainmentTitle
  @Environment(\.playTrailer) private var playTrailer

  var body: some View {
    if let playTrailer { Button("Trailer") { playTrailer(title) } }
  }
}

enum HomeAskMyra {
  /// A multi-word sentence reads as a request rather than a title search.
  static func isQuestion(_ query: String) -> Bool {
    let words = query.split(whereSeparator: \.isWhitespace)
    return words.count >= 3
  }
}

private struct TonightRequest: Hashable {
  var mood: MyraMood?
  var filter: HomeCatalogueFilter?
  var shuffle: UInt64
  /// The finish time in quarter hours from now, so the minute tick alone never ranks again.
  var limit: Int?
}

/// Thumbs and "Not Tonight", shared by the Tonight line and card menus; saved in personal data.
/// A second click on the chosen thumb clears it.
struct RecommendationFeedbackItems: View {
  let titleID: String
  @ObservedObject var store: EntertainmentStore

  var body: some View {
    let chosen = MyraThumbs.chosen(store.personal, titleID)
    ForEach([MyraThumb.down, .up, .love], id: \.self) { thumb in
      Button {
        store.setThumb(titleID, chosen == thumb ? nil : thumb)
      } label: {
        Label(
          thumb.title, systemImage: chosen == thumb ? thumb.filledSystemImage : thumb.systemImage)
      }
    }
    Button {
      store.react(.notTonight, to: titleID)
    } label: {
      Label("Not Tonight", systemImage: "moon.zzz")
    }
  }
}

enum HomeShelfPresentation {
  static func isVisible(count: Int, query: String) -> Bool {
    count > 0 || query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
  }
}

struct HomeCatalogueFilter: Hashable, Sendable {
  var query: String
  var selection: LibraryFilterSelection
  var revision: Int
}

struct HomeCatalogueProjection: Sendable {
  var filtered: [EntertainmentTitle] = []
  var movies: [EntertainmentTitle] = []
  var series: [EntertainmentTitle] = []
  var latest: [EntertainmentTitle] = []
  var recent: [EntertainmentTitle] = []
  var watchlist: [EntertainmentTitle] = []
  /// Facet options with counts for the filter bar, from the whole catalogue (folder and file-name
  /// fallbacks included), computed once per catalogue.
  var options = LibraryFilterOptions()
  /// Automatic shelves built from the filtered titles, in the user's arrangement, hidden shelves removed.
  var shelves: [HomeAutomaticShelf] = []
  /// Pinned smart collections, matched against the filtered titles when the projection is built.
  var smartShelves: [HomeSmartShelf] = []
  /// One tile per category that has at least one title, hidden categories removed.
  var browse: [HomeBrowseTile] = []
  /// Started and unfinished titles, the most recent first.
  var continueWatching: [EntertainmentTitle] = []
}

/// A category tile on Home: its name, how many titles it holds and the title whose picture it uses.
struct HomeBrowseTile: Identifiable, Sendable {
  let kind: HomeCategoryKind
  let count: Int
  let lead: EntertainmentTitle?
  var id: String { kind.id }
  var name: String { kind.displayName }
}

actor HomeProjectionWorker {
  /// Shared so the store can prepare the default view before Home is on screen.
  static let shared = HomeProjectionWorker()

  private var cached: HomeCatalogueIndex?

  func discardIndex() { cached = nil }

  /// The prepared index for this catalogue; rebuilt only when titles or their metadata changed.
  func index(for catalogue: [EntertainmentTitle]) -> HomeCatalogueIndex {
    let signature = HomeCatalogueIndex.Signature(catalogue)
    if let cached, cached.signature == signature { return cached }
    let built = HomeCatalogueIndex(titles: catalogue)
    cached = built
    return built
  }

  func prepare(
    _ catalogue: [EntertainmentTitle], personal: EntertainmentPersonalData,
    filter: HomeCatalogueFilter
  ) throws -> HomeCatalogueProjection {
    let mark = MyraPerformance.begin(PerfMark.homeRender)
    defer { mark.end("projection of \(catalogue.count) titles") }
    let prepared = index(for: catalogue)
    try Task.checkCancellation()
    return HomeFilterEngine.project(
      catalogue: catalogue, index: prepared, personal: personal, filter: filter)
  }
}
