import SwiftUI

/// Computes the Discovery v2 ranking away from the main actor and keeps the last one, so Home, See
/// All and the title pages share it until the library or personal data change.
actor DiscoveryWorker {
  static let shared = DiscoveryWorker()

  struct Key: Hashable, Sendable {
    var revision: Int
    var seed: UInt64
    var count: Int
  }

  private var cached: (key: Key, ranking: DiscoveryRanking)?

  func ranking(
    catalogue: [EntertainmentTitle], personal: EntertainmentPersonalData, key: Key,
    now: Date = .now
  ) throws -> DiscoveryRanking {
    if let cached, cached.key == key { return cached.ranking }
    let mark = MyraPerformance.begin("discovery.ranking")
    defer { mark.end("\(catalogue.count) titles") }
    try Task.checkCancellation()
    let context = DiscoveryContext(
      titles: catalogue, personal: personal, now: now, jitter: true, seed: key.seed)
    try Task.checkCancellation()
    let ranking = DiscoveryRanking(context)
    cached = (key, ranking)
    return ranking
  }
}

extension EntertainmentStore {
  /// The key of the ranking for the library and personal data as they are now.
  var discoveryKey: DiscoveryWorker.Key {
    .init(
      revision: projectionRevision, seed: DiscoveryContext.eveningSeed(now: .now),
      count: catalogue.count)
  }

  func discoveryRanking() async -> DiscoveryRanking? {
    guard !catalogue.isEmpty else { return nil }
    return try? await DiscoveryWorker.shared.ranking(
      catalogue: catalogue, personal: personal, key: discoveryKey)
  }
}

/// Not for Me, I Like This and Love This!. A second click on the chosen thumb clears it.
struct ThumbsControl: View {
  let titleID: String
  @ObservedObject var store: EntertainmentStore
  var compact = false
  @Environment(\.myraAccent) private var accent

  var body: some View {
    let chosen = MyraThumbs.chosen(store.personal, titleID)
    let effective = MyraThumbs.effective(store.personal, titleID)
    HStack(spacing: 6) {
      ForEach([MyraThumb.down, .up, .love], id: \.self) { thumb in
        let on = chosen == thumb
        let fromStars = chosen == nil && effective == thumb
        Button {
          store.setThumb(titleID, on ? nil : thumb)
        } label: {
          Image(systemName: on || fromStars ? thumb.filledSystemImage : thumb.systemImage)
            .font(.ui(size: compact ? 13 : 15, weight: .semibold))
            .frame(width: compact ? 30 : 36, height: compact ? 30 : 36)
            .foregroundStyle(on ? accent.ink : MyraColor.text)
            .background(
              Circle().fill(on ? accent.color : MyraColor.fill2.opacity(fromStars ? 1 : 0.75))
            )
            .opacity(fromStars ? 0.7 : 1)
            .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .help(fromStars ? "\(thumb.title) (from your stars)" : thumb.title)
        .accessibilityLabel(thumb.title)
        .accessibilityAddTraits(on ? .isSelected : [])
        .accessibilityIdentifier("thumb.\(thumb.rawValue)")
      }
    }
  }
}

/// A poster with its match and the one-line reason under it.
struct DiscoveryPosterCard: View {
  let title: EntertainmentTitle
  let item: DiscoveryRow.Item
  @ObservedObject var store: EntertainmentStore
  let play: () -> Void
  let details: () -> Void
  @Environment(\.myraAccent) private var accent

  var body: some View {
    VStack(alignment: .leading, spacing: 2) {
      HomePosterCard(
        title: title, store: store, play: play, details: details,
        subtitleOverride: "\(item.match)% match")
      Text(item.reason)
        .font(.ui(size: 11.5)).foregroundStyle(MyraColor.text2)
        .lineLimit(2).fixedSize(horizontal: false, vertical: true)
    }
    .accessibilityElement(children: .combine)
    .accessibilityHint("\(item.match)% match. \(item.reason)")
  }
}

/// Top Picks, Because you watched, genre rows and Short on Time.
struct DiscoveryRowsSection: View {
  @AppStorage(TitleGridLayout.cellKey) private var posterSize = 0.0
  let rows: [DiscoveryRow]
  /// Titles by id, from the projection Home shows.
  let titles: [String: EntertainmentTitle]
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var store: EntertainmentStore
  let open: (EntertainmentTitle) -> Void
  let seeAll: (DiscoveryRow) -> Void

  var body: some View {
    ForEach(rows) { row in
      let items = row.items.filter { titles[$0.id] != nil }
      if !items.isEmpty {
        VStack(alignment: .leading, spacing: 0) {
          SectionHeader(
            title: row.title, count: nil, actionTitle: HomeLayout.seeAllTitle,
            action: { seeAll(row) })
          ScrollView(.horizontal) {
            LazyHStack(alignment: .top, spacing: HomeLayout.shelfSpacing) {
              ForEach(items, id: \.id) { item in
                if let title = titles[item.id] {
                  DiscoveryPosterCard(
                    title: title, item: item, store: store, play: { coordinator.start(title) },
                    details: { open(title) }
                  )
                  .frame(width: HomeLayout.posterWidth(chosen: posterSize), alignment: .topLeading)
                }
              }
            }
            .padding(TitleGridLayout.ringInset)
          }
          .scrollIndicators(.hidden)
          .padding(-TitleGridLayout.ringInset)
          .frame(height: HomeLayout.posterWidth(chosen: posterSize) * 1.5 + MyraTextSize.scaled(84))
        }
        .padding(.top, 6)
        .accessibilityIdentifier("discovery.row.\(row.id)")
      }
    }
  }
}

/// Match, certification, tagline, ratings, people and thumbs for a title page.
struct DiscoveryInfoSection: View {
  let title: EntertainmentTitle
  @ObservedObject var store: EntertainmentStore
  /// Off where the page already shows the TMDB rating and thumbs beside this section.
  var showsRatingAndThumbs = true
  @State private var match: Int?
  @State private var omdb: OMDbRatings?
  @State private var loadingOMDb = false
  @State private var omdbMessage: String?
  @State private var hasOMDbKey = false

  private var metadata: EntertainmentMetadata? { title.metadata }

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      HStack(spacing: 10) {
        if let match {
          Text("\(match)% match").font(.ui(size: 14, weight: .bold))
            .foregroundStyle(.green)
            .accessibilityIdentifier("discovery.match")
        }
        if let certification = metadata?.certification {
          Text(certification).font(.ui(size: 11, weight: .semibold))
            .padding(.horizontal, 6).padding(.vertical, 2)
            .overlay(RoundedRectangle(cornerRadius: 4).strokeBorder(MyraColor.text2))
            .accessibilityLabel("Rated \(certification)")
        }
        Spacer(minLength: 0)
      }
      if let tagline = metadata?.tagline {
        Text(tagline).font(.ui(size: 14).italic()).foregroundStyle(MyraColor.text2)
          .textSelection(.enabled)
      }
      ratings
      if showsRatingAndThumbs {
        VStack(alignment: .leading, spacing: 6) {
          Text("Your Thumbs").font(.ui(size: 13, weight: .semibold))
          ThumbsControl(titleID: title.id, store: store)
        }
      }
      if let directors = metadata?.directors, !directors.isEmpty {
        people(title.kind == .movie ? "Director" : "Created by", directors.map(\.name))
      }
      if let cast = metadata?.cast, !cast.isEmpty {
        people(
          "Cast", cast.map { [$0.name, $0.character].compactMap { $0 }.joined(separator: " as ") })
      }
    }
    .task(id: title.id) { await readCachedOMDb() }
    .task(id: store.projectionRevision) {
      match = await store.discoveryRanking()?.match(for: title.id)
    }
  }

  private func people(_ heading: String, _ names: [String]) -> some View {
    VStack(alignment: .leading, spacing: 4) {
      Text(heading).font(.ui(size: 13, weight: .semibold))
      Text(names.joined(separator: " · ")).font(.ui(size: 13)).lineSpacing(3)
        .textSelection(.enabled)
    }
  }

  @ViewBuilder private var ratings: some View {
    FlowLayout(spacing: 14) {
      if showsRatingAndThumbs, let metadata, metadata.rating > 0 {
        rating(
          "TMDB", String(format: "%.1f", metadata.rating),
          detail: "\(metadata.voteCount.formatted()) votes")
      }
      if let imdb = omdb?.imdb { rating("IMDb", String(format: "%.1f", imdb), detail: nil) }
      if let tomatoes = omdb?.rottenTomatoes {
        rating("Rotten Tomatoes", "\(tomatoes)%", detail: nil)
      }
      if omdb == nil, hasOMDbKey, metadata?.imdbID != nil {
        Button(loadingOMDb ? "Loading…" : "Show IMDb and Rotten Tomatoes") {
          Task { await loadOMDb() }
        }
        .buttonStyle(.link).font(.ui(size: 12)).disabled(loadingOMDb)
        .help("Asks OMDb with your key. Nothing is sent until you click.")
      }
    }
    if let omdbMessage {
      Text(omdbMessage).font(.ui(size: 10)).foregroundStyle(MyraColor.text2)
    }
  }

  private func rating(_ source: String, _ value: String, detail: String?) -> some View {
    VStack(alignment: .leading, spacing: 1) {
      Text(value).font(.ui(size: 15, weight: .bold)).monospacedDigit()
      Text([source, detail].compactMap { $0 }.joined(separator: " · "))
        .font(.ui(size: 11)).foregroundStyle(MyraColor.text2)
    }
    .accessibilityElement(children: .combine)
  }

  /// Ratings from an OMDb answer that is already cached. No request is made.
  private func readCachedOMDb() async {
    omdb = nil
    guard let index = try? await store.libraryDatabase() else { return }
    for key in omdbKeys() {
      if let cached = try? await index.cachedMetadata(key: key, allowStale: true),
        let ratings = OMDbRatings.parse(cached)
      {
        omdb = ratings
        break
      }
    }
    hasOMDbKey =
      AppPersistence.isUsingProfileOverride
      ? false
      : ((try? await Task.detached(priority: .utility) { try OMDbKeyStore.read() }.value)?
        .isEmpty == false)
  }

  private func omdbKeys() -> [String] {
    var keys: [String] = []
    if let imdb = metadata?.imdbID {
      keys.append(MediaIdentity(title: title.name, imdbID: imdb).cacheKey)
    }
    if let file = title.versions.first?.media.entry.name {
      keys.append(MediaIdentity.parse(filename: file).cacheKey)
    }
    return keys
  }

  /// The existing OMDb request, by IMDb id, only after a click.
  private func loadOMDb() async {
    guard let imdb = metadata?.imdbID else { return }
    loadingOMDb = true
    defer { loadingOMDb = false }
    do {
      let key = try await Task.detached(priority: .userInitiated) { try OMDbKeyStore.read() }.value
      let index = try? await store.libraryDatabase()
      _ = try await MetadataService().lookup(
        MediaIdentity(title: title.name, imdbID: imdb), key: key, index: index)
      await readCachedOMDb()
      if omdb == nil { omdbMessage = "OMDb has no IMDb or Rotten Tomatoes rating for this title." }
    } catch {
      omdbMessage = error.localizedDescription
    }
  }
}

/// Library titles like this one (spec 7.3).
struct MoreLikeThisShelf: View {
  @AppStorage(TitleGridLayout.cellKey) private var posterSize = 0.0
  let titleID: String
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var store: EntertainmentStore
  @State private var similar: [EntertainmentTitle] = []
  @Environment(\.openTitle) private var openTitle

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      if !similar.isEmpty {
        SectionHeader(title: "More Like This", count: similar.count)
        ScrollView(.horizontal) {
          LazyHStack(alignment: .top, spacing: HomeLayout.shelfSpacing) {
            ForEach(similar) { title in
              HomePosterCard(
                title: title, store: store, play: { coordinator.start(title) },
                details: { openTitle?(title) }
              )
              .frame(width: HomeLayout.posterWidth(chosen: posterSize), alignment: .topLeading)
            }
          }
          .padding(TitleGridLayout.ringInset)
        }
        .scrollIndicators(.hidden)
        .padding(-TitleGridLayout.ringInset)
        .frame(height: HomeLayout.posterWidth(chosen: posterSize) * 1.5 + MyraTextSize.scaled(52))
        .accessibilityIdentifier("discovery.moreLikeThis")
      }
    }
    .task(id: store.projectionRevision) {
      guard let ranking = await store.discoveryRanking() else { return }
      let ids = await Task.detached(priority: .utility) {
        ranking.moreLikeThis(titleID).map { ranking.context.titles[$0] }
      }.value
      guard !Task.isCancelled else { return }
      similar = ids
    }
  }
}

/// "Did you like it?" after a title is mostly watched. Never shown when a thumb is already chosen.
struct PostPlayPrompt: Identifiable, Equatable, Sendable {
  let titleID: String
  let name: String
  var id: String { titleID }

  /// At least 70% of the runtime played, or the end was reached.
  static let threshold = 0.7

  static func qualifies(seconds: Double, duration: Double, ended: Bool) -> Bool {
    if ended { return true }
    guard duration > 0, seconds.isFinite, duration.isFinite else { return false }
    return seconds / duration >= threshold
  }
}

struct PostPlayPromptView: View {
  let prompt: PostPlayPrompt
  @ObservedObject var store: EntertainmentStore
  let close: () -> Void
  @Environment(\.myraAccent) private var accent

  var body: some View {
    VStack(alignment: .leading, spacing: 10) {
      HStack(alignment: .firstTextBaseline) {
        Text("Did you like it?").font(.ui(size: 15, weight: .bold))
        Spacer(minLength: 12)
        IconButton(systemName: "xmark", help: "Not now", action: close)
      }
      Text(prompt.name).font(.ui(size: 13)).foregroundStyle(MyraColor.text2).lineLimit(1)
      HStack(spacing: 8) {
        ForEach([MyraThumb.down, .up, .love], id: \.self) { thumb in
          Button {
            store.setThumb(prompt.titleID, thumb)
            close()
          } label: {
            Label(thumb.title, systemImage: thumb.systemImage)
          }
          .buttonStyle(PageButtonStyle(prominent: thumb == .up))
          .accessibilityIdentifier("postplay.\(thumb.rawValue)")
        }
      }
      Text("Your answer improves your recommendations on this Mac.")
        .font(.ui(size: 10)).foregroundStyle(MyraColor.text3)
    }
    .padding(16)
    .frame(width: 420, alignment: .leading)
    .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14))
    .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(.white.opacity(0.08)))
    .shadow(radius: 18, y: 6)
    .accessibilityElement(children: .contain)
    .accessibilityIdentifier("postplay.prompt")
  }
}
