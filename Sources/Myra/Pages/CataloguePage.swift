import SwiftUI

/// A chip above a catalogue page: one category within Movies or TV Series, or the titles whose
/// language is not known.
struct CatalogueChip: Identifiable, Hashable, Sendable {
  static let unknownLanguage = "language-unknown"
  let id: String
  let name: String
  let count: Int
}

/// What a catalogue page shows, worked out away from the main thread.
struct CatalogueListing: Sendable {
  var titles: [EntertainmentTitle] = []
  /// Titles on this page before its filters and chip.
  var total = 0
  var chips: [CatalogueChip] = []
  var options = LibraryFilterOptions()
  /// The page's own list is empty, as opposed to filtered to nothing.
  var category: HomeCategoryKind?
}

extension SeeAllRequest.Source {
  /// The list has a meaningful order of its own, offered as the first sort.
  var naturalOrder: String? {
    switch self {
    case .recent: "Recently added"
    case .latest: "Latest release"
    case .newEpisodes, .unfinished: "Most recent"
    case .titles: "Suggested order"
    case .topRated: "Best rated"
    case .automatic, .series, .collection, .movies, .allSeries: nil
    }
  }
  var showsChips: Bool { self == .movies || self == .allSeries }
}

extension HomeProjectionWorker {
  /// Lists one page. Membership and order come from the prepared index, so a page opens without
  /// classifying or sorting the whole catalogue again.
  func listing(
    _ source: SeeAllRequest.Source, chip: String?, sort: SeeAllSort?,
    catalogue: [EntertainmentTitle], personal: EntertainmentPersonalData,
    filter: HomeCatalogueFilter, newEpisodes: Set<String>, reverse: Bool = false,
    extra: DiscoveryFilter = DiscoveryFilter(), ranking: DiscoveryRanking? = nil
  ) throws -> CatalogueListing {
    let index = index(for: catalogue)
    guard index.count == catalogue.count else { return CatalogueListing() }
    var result = CatalogueListing()
    let members: [Int]
    switch source {
    case .automatic(let id):
      let category = index.browseCategories.first { $0.id == id }
      result.category = HomeCategoryKind(rawValue: id)
      members = category?.titleIDs.compactMap { index.indexByID[$0] } ?? []
    case .movies: members = catalogue.indices.filter { catalogue[$0].kind == .movie }
    case .allSeries: members = catalogue.indices.filter { catalogue[$0].kind == .series }
    case .topRated: members = index.movieOrder
    case .recent: members = index.recentOrder
    case .latest: members = index.latestOrder
    case .series:
      members = index.seriesOrder.filter { !personal.watched.contains(catalogue[$0].id) }
    case .newEpisodes:
      members =
        newEpisodes.isEmpty
        ? []
        : catalogue.indices.filter { offset in
          // New episodes are only looked for in followed series.
          personal.followed.contains(catalogue[offset].id)
            && catalogue[offset].versions.contains {
              newEpisodes.contains(EntertainmentStore.episodeID($0))
            }
        }
    case .unfinished:
      members = catalogue.indices.filter {
        catalogue[$0].resumeVersion != nil && !personal.watched.contains(catalogue[$0].id)
      }.sorted {
        (catalogue[$0].resumeVersion?.lastPlayed ?? .distantPast)
          > (catalogue[$1].resumeVersion?.lastPlayed ?? .distantPast)
      }
    case .collection(let id):
      let ids = personal.collections.first { $0.id == id }?.titleIDs ?? []
      members = ids.compactMap { index.indexByID[$0] }.sorted()
    case .titles(let ids): members = ids.compactMap { index.indexByID[$0] }
    }
    try Task.checkCancellation()
    result.total = members.count
    var onPage = [Bool](repeating: false, count: catalogue.count)
    for offset in members { onPage[offset] = true }
    let passes = HomeFilterEngine.passes(
      index: index, catalogue: catalogue, personal: personal, filter: filter)
    result.options = HomeCatalogueIndex.options(traits: index.traits, include: onPage)

    var chosen: Set<Int>?
    if source.showsChips {
      for category in index.browseCategories {
        let offsets = category.titleIDs.compactMap { index.indexByID[$0] }
          .filter { onPage[$0] && passes[$0] }
        if category.id == chip { chosen = Set(offsets) }
        if !offsets.isEmpty || category.id == chip {
          result.chips.append(
            .init(id: category.id, name: category.displayName, count: offsets.count))
        }
      }
      let unknown = members.filter { passes[$0] && index.traits[$0].language == nil }
      if chip == CatalogueChip.unknownLanguage { chosen = Set(unknown) }
      if !unknown.isEmpty {
        result.chips.append(
          .init(id: CatalogueChip.unknownLanguage, name: "Language unknown", count: unknown.count))
      }
    }
    try Task.checkCancellation()
    let shown = members.filter { passes[$0] && (chosen?.contains($0) ?? true) }
    if let ranking {
      // Discovery v2 sorts and filters (spec 8) work on the ranking's own title order.
      let byID = ranking.context.indexByID
      let ranked = shown.compactMap { byID[catalogue[$0].id] }
      let kept = DiscoveryBrowse.filter(ranked, extra, context: ranking.context)
      let ordered =
        sort.map {
          DiscoveryBrowse.sort(kept, by: $0.discoveryKey, reverse: reverse, ranking: ranking)
        } ?? kept
      result.titles = ordered.map { ranking.context.titles[$0] }
      if sort == nil, reverse { result.titles.reverse() }
      return result
    }
    result.titles = sorted(shown, by: sort, catalogue: catalogue, index: index).map {
      catalogue[$0]
    }
    if reverse { result.titles.reverse() }
    return result
  }

  private func sorted(
    _ offsets: [Int], by sort: SeeAllSort?, catalogue: [EntertainmentTitle],
    index: HomeCatalogueIndex
  ) -> [Int] {
    switch sort {
    case nil: return offsets
    case .recommended, .match, .yourRating, .runtime:
      return (sort ?? .rating).sorted(offsets.map { catalogue[$0] }).compactMap {
        index.indexByID[$0.id]
      }
    case .rating:
      return offsets.sorted {
        let left = catalogue[$0].metadata?.rating ?? 0
        let right = catalogue[$1].metadata?.rating ?? 0
        return left != right ? left > right : $0 < $1
      }
    case .added:
      let wanted = Set(offsets)
      return index.recentOrder.filter { wanted.contains($0) }
    case .name:
      return offsets.map { ($0, catalogue[$0].displayName) }.sorted {
        $0.1.localizedStandardCompare($1.1) == .orderedAscending
      }.map(\.0)
    case .year:
      return offsets.map {
        ($0, catalogue[$0].latestReleaseDate ?? catalogue[$0].year ?? "")
      }.sorted { $0.1 != $1.1 ? $0.1 > $1.1 : $0.0 < $1.0 }.map(\.0)
    }
  }

  /// Titles for the command palette: names that start with the words, then names that contain them.
  func find(_ query: String, in catalogue: [EntertainmentTitle], limit: Int) throws
    -> [EntertainmentTitle]
  {
    let index = index(for: catalogue)
    let needle = TitleFacetDerivation.fold(query.trimmingCharacters(in: .whitespacesAndNewlines))
    guard !needle.isEmpty, index.count == catalogue.count else { return [] }
    var starts: [Int] = []
    var contains: [Int] = []
    for offset in index.traits.indices where index.traits[offset].searchText.contains(needle) {
      let name = TitleFacetDerivation.fold(catalogue[offset].displayName)
      if name.hasPrefix(needle) { starts.append(offset) } else { contains.append(offset) }
      if offset % 4096 == 0 { try Task.checkCancellation() }
    }
    func rank(_ offset: Int) -> (Int, Double) {
      let title = catalogue[offset]
      return (title.displayName.count == needle.count ? 1 : 0, title.metadata?.rating ?? 0)
    }
    return (starts.sorted { rank($0) > rank($1) } + contains).prefix(limit).map { catalogue[$0] }
  }
}

/// Every title of one list as a grid: a category, Movies, TV Series or a Home shelf.
struct SeeAllPage: View {
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var store: EntertainmentStore
  @ObservedObject var filters: LibraryFilterModel
  let request: SeeAllRequest

  @AppStorage(TitleGridLayout.cellKey) private var cell = TitleGridLayout.defaultCell
  @AppStorage("myraSeeAllSort") private var sortRaw = SeeAllSort.recommended.rawValue
  @AppStorage("myraSeeAllReverse") private var reverse = false
  /// Runtime, rating, year range and unwatched filters (spec 8.3), for this page while it is open.
  @State private var extra = DiscoveryFilter()
  /// A list with its own order opens in it; choosing another sort lasts while the page is open.
  @State private var override: SeeAllSort?
  @State private var listing = CatalogueListing()
  @State private var loaded: Key?
  @State private var chip: String?
  @Environment(\.pageIsActive) private var isActive
  @Environment(\.myraAccent) private var accent

  private struct Key: Hashable {
    var filter: HomeCatalogueFilter
    var chip: String?
    var sort: SeeAllSort?
    var reverse: Bool
    var extra: DiscoveryFilter
    var isActive: Bool
  }

  private var sort: SeeAllSort? {
    request.source.naturalOrder == nil
      ? SeeAllSort(rawValue: sortRaw) ?? .recommended : override
  }
  private var key: Key {
    Key(
      filter: HomeCatalogueFilter(
        query: coordinator.searchText, selection: filters.selection,
        revision: store.projectionRevision), chip: chip, sort: sort, reverse: reverse,
      extra: extra, isActive: isActive)
  }

  var body: some View {
    TitleBrowserHost(coordinator: coordinator, store: store) { actions in
      VStack(spacing: 0) {
        LibraryFilterBar(
          model: filters, options: listing.options, shown: listing.titles.count,
          total: listing.total, showsKind: !request.source.showsChips
        ) { EmptyView() }
        ScrollView {
          VStack(alignment: .leading, spacing: 0) {
            header
            if request.source.showsChips, listing.chips.count > 1 { chips }
            if listing.titles.isEmpty {
              if loaded == nil {
                ProgressView().frame(maxWidth: .infinity, minHeight: 280)
              } else {
                ContentUnavailableView(
                  listing.total == 0 ? "Nothing here yet" : "No matches",
                  systemImage: listing.total == 0
                    ? "film.stack" : "line.3.horizontal.decrease.circle",
                  description: Text(
                    listing.total == 0
                      ? "Titles appear here when your sources have them."
                      : "Try removing a filter.")
                )
                .frame(maxWidth: .infinity, minHeight: 280)
              }
            } else {
              TitleGrid(titles: listing.titles, store: store, cell: CGFloat(cell), actions: actions)
            }
          }
          .padding(.horizontal, HomeLayout.pageInset - TitleGridLayout.ringInset)
          .padding(.bottom, 30)
        }
      }
    }
    .onReceive(NotificationCenter.default.publisher(for: MyraCommand.notification)) { note in
      guard isActive, MyraCommand(notification: note) == .pickSomething, !listing.titles.isEmpty
      else { return }
      coordinator.beginPick(from: listing.titles, scope: request.name)
    }
    .task(id: key) {
      let wanted = key
      guard isActive, loaded != wanted else { return }
      do {
        if loaded != nil { try await Task.sleep(for: .milliseconds(60)) }
        let ranking = await store.discoveryRanking()
        let result = try await HomeProjectionWorker.shared.listing(
          request.source, chip: wanted.chip, sort: wanted.sort, catalogue: store.catalogue,
          personal: store.personal, filter: wanted.filter, newEpisodes: store.newEpisodeIDs,
          reverse: wanted.reverse, extra: wanted.extra, ranking: ranking)
        try Task.checkCancellation()
        listing = result
        loaded = wanted
      } catch {}
    }
  }

  private var header: some View {
    VStack(alignment: .leading, spacing: 10) {
      HStack(alignment: .firstTextBaseline, spacing: 12) {
        Text(request.name).font(.display(28)).lineLimit(1).minimumScaleFactor(0.6)
          .accessibilityAddTraits(.isHeader)
        Text(listing.titles.count.formatted()).font(.system(size: 15))
          .foregroundStyle(MyraColor.text2).monospacedDigit()
        Spacer(minLength: 12)
        if listing.category == nil { tools }
        if let category = listing.category {
          let pinned = store.personal.homeCategories?.pinned.contains(category.id) ?? false
          Button {
            store.setHomeCategoryPinned(category.id, !pinned)
          } label: {
            Label(
              pinned ? "Pinned on Home" : "Pin on Home", systemImage: pinned ? "pin.fill" : "pin")
          }
          .buttonStyle(PageButtonStyle())
          .help("Show this category near the top of Home")
        }
      }
      if let rule = listing.category?.rule {
        HStack(spacing: 12) {
          Text(rule).font(.system(size: 12.5)).foregroundStyle(MyraColor.text2)
            .frame(maxWidth: 620, alignment: .leading)
          Spacer(minLength: 12)
          tools
        }
      }
    }
    .font(.system(size: 13))
    .padding(.top, 24).padding(.bottom, 12)
    .padding(.horizontal, TitleGridLayout.ringInset)
  }

  private var tools: some View {
    HStack(spacing: 12) {
      DiscoveryFilterMenu(filter: $extra)
      sortPicker
      Button {
        reverse.toggle()
      } label: {
        Image(systemName: reverse ? "arrow.up" : "arrow.down")
      }
      .buttonStyle(.borderless)
      .help(reverse ? "Reversed: \((sort ?? .rating).reversedTitle)" : "Reverse the order")
      .accessibilityLabel(reverse ? "Order reversed" : "Reverse the order")
      .accessibilityIdentifier("seeAll.reverse")
      Slider(value: $cell, in: TitleGridLayout.cellRange).controlSize(.small).frame(width: 110)
        .help("Poster size")
        .accessibilityLabel("Poster size")
    }
  }

  @ViewBuilder private var sortPicker: some View {
    if let natural = request.source.naturalOrder {
      Picker("Sort", selection: $override) {
        Text(natural).tag(SeeAllSort?.none)
        Divider()
        ForEach(SeeAllSort.allCases.filter { $0.title != natural }) {
          Text($0.title).tag(SeeAllSort?.some($0))
        }
      }
      .fixedSize()
    } else {
      Picker("Sort", selection: $sortRaw) {
        ForEach(SeeAllSort.allCases) { Text($0.title).tag($0.rawValue) }
      }
      .fixedSize()
    }
  }

  private var chips: some View {
    FlowLayout(spacing: 6) {
      chipButton(nil, "All", nil)
      ForEach(listing.chips) { chipButton($0.id, $0.name, $0.count) }
    }
    .padding(.horizontal, TitleGridLayout.ringInset)
    .padding(.bottom, 12)
  }

  private func chipButton(_ id: String?, _ name: String, _ count: Int?) -> some View {
    let on = chip == id
    return Button {
      chip = on ? nil : id
    } label: {
      HStack(spacing: 6) {
        Text(name)
        if let count { Text(count.formatted()).opacity(0.65).monospacedDigit() }
      }
      .font(.system(size: 13, weight: on ? .semibold : .regular))
      .padding(.horizontal, 12).padding(.vertical, 6)
      .foregroundStyle(on ? accent.ink : MyraColor.text)
      .background(Capsule().fill(on ? accent.color : MyraColor.fill2))
      .contentShape(Capsule())
    }
    .buttonStyle(.plain)
    .accessibilityAddTraits(on ? .isSelected : [])
  }
}

/// "More Filters" on See All: unwatched only, minimum TMDB rating, runtime and release years.
struct DiscoveryFilterMenu: View {
  @Binding var filter: DiscoveryFilter

  private static let ratings: [Double] = [6, 7, 7.5, 8]
  private static let runtimes: [(String, Int?, Int?)] = [
    ("Up to 30 min", nil, 30), ("Up to 60 min", nil, 60), ("Up to 100 min", nil, 100),
    ("Up to 150 min", nil, 150), ("Over 150 min", 151, nil),
  ]
  private static let decades: [(String, Int?, Int?)] = [
    ("2020s", 2020, 2029), ("2010s", 2010, 2019), ("2000s", 2000, 2009), ("1990s", 1990, 1999),
    ("Before 1990", nil, 1989),
  ]

  var body: some View {
    Menu {
      Toggle("Unwatched Only", isOn: $filter.unwatchedOnly)
      Picker("TMDB Rating", selection: $filter.minRating) {
        Text("Any Rating").tag(Double?.none)
        ForEach(Self.ratings, id: \.self) { value in
          Text("\(value.formatted()) or Higher").tag(Double?.some(value))
        }
      }
      Picker("Runtime", selection: runtime) {
        Text("Any Length").tag(-1)
        ForEach(Self.runtimes.indices, id: \.self) { Text(Self.runtimes[$0].0).tag($0) }
      }
      Picker("Released", selection: decade) {
        Text("Any Year").tag(-1)
        ForEach(Self.decades.indices, id: \.self) { Text(Self.decades[$0].0).tag($0) }
      }
      if filter.extraCount > 0 {
        Divider()
        Button("Clear These Filters") {
          filter.unwatchedOnly = false
          filter.minRating = nil
          filter.runtimeMin = nil
          filter.runtimeMax = nil
          filter.yearFrom = nil
          filter.yearTo = nil
        }
      }
    } label: {
      Label(
        filter.extraCount > 0 ? "More Filters (\(filter.extraCount))" : "More Filters",
        systemImage: "slider.horizontal.3")
    }
    .fixedSize()
    .accessibilityIdentifier("seeAll.moreFilters")
  }

  private var runtime: Binding<Int> {
    Binding(
      get: {
        Self.runtimes.firstIndex { $0.1 == filter.runtimeMin && $0.2 == filter.runtimeMax } ?? -1
      },
      set: { offset in
        let choice = Self.runtimes.indices.contains(offset) ? Self.runtimes[offset] : ("", nil, nil)
        filter.runtimeMin = choice.1
        filter.runtimeMax = choice.2
      })
  }

  private var decade: Binding<Int> {
    Binding(
      get: { Self.decades.firstIndex { $0.1 == filter.yearFrom && $0.2 == filter.yearTo } ?? -1 },
      set: { offset in
        let choice = Self.decades.indices.contains(offset) ? Self.decades[offset] : ("", nil, nil)
        filter.yearFrom = choice.1
        filter.yearTo = choice.2
      })
  }
}
