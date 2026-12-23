import SwiftUI

/// Which part of a series is on screen. Shared by the series page and the player's panel.
struct EpisodeBrowsing: Equatable {
  enum Part: Hashable {
    case season(Int)
    case other
  }
  var part: Part = .season(1)
  var range = 0
  /// The episode to scroll to and outline after Go to Episode.
  var target: String?

  var season: Int { if case .season(let number) = part { number } else { -1 } }

  mutating func show(_ entry: SeriesOutline.Entry, in outline: SeriesOutline) {
    part = .season(entry.season)
    range =
      outline.season(entry.season).map {
        SeriesOutline.rangeIndex(of: entry.number, in: $0)
      } ?? 0
    target = entry.id
  }

  /// Starts at the episode to watch next, else at the first part that holds anything.
  static func start(_ outline: SeriesOutline) -> EpisodeBrowsing {
    var result = EpisodeBrowsing()
    if let next = outline.nextUp {
      result.show(next, in: outline)
    } else if !outline.otherFiles.isEmpty {
      result.part = .other
    }
    return result
  }
}

/// Moves between seasons: a segmented control up to six entries, and above that a stepper whose
/// popover holds Go to Episode and a grid of every season.
struct SeasonControl: View {
  let outline: SeriesOutline
  let watched: Bool
  @Binding var browsing: EpisodeBrowsing
  var compact = false
  @State private var showsPicker = false
  @Environment(\.myraAccent) private var accent

  static let segmentedLimit = 6

  private var parts: [EpisodeBrowsing.Part] {
    outline.seasons.map { .season($0.number) } + (outline.specials == nil ? [] : [.season(0)])
      + (outline.otherFiles.isEmpty ? [] : [.other])
  }

  var body: some View {
    if parts.count <= 1 {
      EmptyView()
    } else if parts.count <= Self.segmentedLimit, !compact {
      SegmentedControl(
        options: parts.map { SegmentOption(value: $0, title: short($0)) },
        selection: Binding(get: { browsing.part }, set: { select($0) }))
    } else {
      HStack(spacing: 4) {
        step(-1, "chevron.left", "Previous season")
        Button {
          showsPicker = true
        } label: {
          HStack(spacing: 6) {
            Text(name(browsing.part)).fontWeight(.semibold)
            if case .season(let number) = browsing.part, number > 0 {
              Text("of \(outline.seasons.last?.number ?? number)").foregroundStyle(.secondary)
            }
            Image(systemName: "chevron.down").font(.system(size: 10, weight: .semibold))
          }
          .font(.system(size: 13)).monospacedDigit()
          .padding(.horizontal, 12).frame(height: 32)
          .background(MyraColor.fill2, in: RoundedRectangle(cornerRadius: 8))
          .contentShape(RoundedRectangle(cornerRadius: 8))
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(name(browsing.part)), choose a season")
        .accessibilityIdentifier("series.seasons")
        .popover(isPresented: $showsPicker, arrowEdge: .bottom) {
          SeasonPicker(outline: outline, watched: watched, browsing: $browsing) {
            showsPicker = false
          }
        }
        step(1, "chevron.right", "Next season")
      }
    }
  }

  private func step(_ offset: Int, _ symbol: String, _ label: String) -> some View {
    let index = parts.firstIndex(of: browsing.part) ?? 0
    return IconButton(systemName: symbol, help: label) { select(parts[index + offset]) }
      .disabled(!parts.indices.contains(index + offset))
      .opacity(parts.indices.contains(index + offset) ? 1 : 0.35)
  }

  private func select(_ part: EpisodeBrowsing.Part) {
    browsing = EpisodeBrowsing(part: part)
  }
  private func name(_ part: EpisodeBrowsing.Part) -> String {
    switch part {
    case .season(0): "Specials"
    case .season(let number): "Season \(number)"
    case .other: "Other Files"
    }
  }
  private func short(_ part: EpisodeBrowsing.Part) -> String {
    if case .season(let number) = part, number > 0 {
      return parts.count > 4 ? "\(number)" : "Season \(number)"
    }
    return name(part)
  }
}

/// Go to Episode, then a six-column grid with progress, then Specials and Other Files.
struct SeasonPicker: View {
  let outline: SeriesOutline
  let watched: Bool
  @Binding var browsing: EpisodeBrowsing
  let close: () -> Void
  @State private var query = ""
  @FocusState private var searching: Bool
  @Environment(\.myraAccent) private var accent

  private var match: SeriesOutline.Entry? { outline.find(query, currentSeason: browsing.season) }

  var body: some View {
    VStack(alignment: .leading, spacing: 10) {
      HStack(spacing: 8) {
        Image(systemName: "magnifyingglass").foregroundStyle(MyraColor.text2)
        TextField("Go to episode: 312 or S14E3", text: $query)
          .textFieldStyle(.plain).focused($searching)
          .onSubmit { if let match { go(match) } }
          .accessibilityIdentifier("series.goto")
      }
      .padding(.horizontal, 10).frame(height: 34)
      .background(MyraColor.fill, in: RoundedRectangle(cornerRadius: 8))
      if !query.trimmingCharacters(in: .whitespaces).isEmpty {
        if let match {
          Button {
            go(match)
          } label: {
            HStack {
              Text(match.code).fontWeight(.semibold)
              Text(match.isMissing ? "Not in your library" : match.name).lineLimit(1)
              Spacer()
              if let overall = match.overall {
                Text("episode \(overall) overall").foregroundStyle(MyraColor.text2)
              }
            }
            .padding(.horizontal, 10).frame(height: 34)
            .background(MyraColor.fill2, in: RoundedRectangle(cornerRadius: 8))
          }
          .buttonStyle(.plain)
        } else {
          Text("No episode matches “\(query)”.").foregroundStyle(MyraColor.text2).padding(
            .horizontal, 4)
        }
      }
      ScrollView {
        VStack(spacing: 4) {
          LazyVGrid(
            columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 6), spacing: 6
          ) {
            ForEach(outline.seasons) { cell($0) }
          }
          if let specials = outline.specials {
            extra(
              "Specials", "\(specials.available) episode\(specials.available == 1 ? "" : "s")",
              .season(0))
          }
          if !outline.otherFiles.isEmpty {
            extra(
              "Other Files",
              "\(outline.otherFiles.count) file\(outline.otherFiles.count == 1 ? "" : "s")", .other)
          }
        }
        .padding(2)
      }
      .frame(maxHeight: 330).fixedSize(horizontal: false, vertical: true)
    }
    .font(.system(size: 13)).monospacedDigit()
    .padding(14)
    .frame(width: 380)
    .onAppear { searching = true }
  }

  private func go(_ entry: SeriesOutline.Entry) {
    browsing.show(entry, in: outline)
    close()
  }

  private func cell(_ season: SeriesOutline.Season) -> some View {
    let current = browsing.part == .season(season.number)
    let done = season.watched(all: watched)
    let finished = season.available > 0 && done == season.available
    return Button {
      browsing = EpisodeBrowsing(part: .season(season.number))
      close()
    } label: {
      VStack(spacing: 6) {
        Text("\(season.number)").font(.system(size: 14, weight: .semibold))
          .foregroundStyle(season.isMissing ? MyraColor.text2 : MyraColor.text)
        if !season.isMissing {
          ProgressBarView(fraction: Double(done) / Double(max(1, season.available)))
            .frame(height: 3).padding(.horizontal, 7)
        }
      }
      .frame(maxWidth: .infinity, minHeight: 44)
      .background(season.isMissing ? .clear : MyraColor.fill, in: RoundedRectangle(cornerRadius: 8))
      .overlay(alignment: .topTrailing) {
        if finished {
          Image(systemName: "checkmark").font(.system(size: 8, weight: .bold))
            .foregroundStyle(MyraColor.text2).padding(5)
        }
      }
      .overlay {
        if current {
          RoundedRectangle(cornerRadius: 8).strokeBorder(accent.color, lineWidth: 2)
        } else if season.isMissing {
          RoundedRectangle(cornerRadius: 8)
            .strokeBorder(MyraColor.lineStrong, style: StrokeStyle(lineWidth: 1, dash: [4, 3]))
        }
      }
      .contentShape(RoundedRectangle(cornerRadius: 8))
    }
    .buttonStyle(.plain)
    .help(
      season.isMissing
        ? "Season \(season.number) is not in your library" : "Season \(season.number)"
    )
    .accessibilityLabel(
      season.isMissing
        ? "Season \(season.number), not in your library"
        : "Season \(season.number), \(done) of \(season.available) watched"
    )
    .accessibilityAddTraits(current ? .isSelected : [])
  }

  private func extra(_ title: String, _ detail: String, _ part: EpisodeBrowsing.Part) -> some View {
    Button {
      browsing = EpisodeBrowsing(part: part)
      close()
    } label: {
      HStack {
        Text(title)
        Spacer()
        Text(detail).foregroundStyle(MyraColor.text2)
      }
      .padding(.horizontal, 10).frame(height: 32).contentShape(Rectangle())
      .background(
        browsing.part == part ? MyraColor.fill2 : .clear, in: RoundedRectangle(cornerRadius: 8))
    }
    .buttonStyle(.plain)
  }
}

/// The "1–25" menu for long seasons.
struct EpisodeRangeMenu: View {
  let season: SeriesOutline.Season
  @Binding var browsing: EpisodeBrowsing

  var body: some View {
    let ranges = SeriesOutline.ranges(season)
    if !ranges.isEmpty {
      Menu {
        ForEach(ranges) { range in
          Button {
            browsing.range = range.index
            browsing.target = nil
          } label: {
            Label(range.title, systemImage: range.index == browsing.range ? "checkmark" : "")
          }
        }
      } label: {
        Text(ranges[min(browsing.range, ranges.count - 1)].title).monospacedDigit()
      }
      .menuStyle(.button).fixedSize()
      .accessibilityLabel("Episode range")
    }
  }
}

/// A series: a fixed summary on the left and only the episodes scrolling on the right.
struct SeriesPage: View {
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var store: EntertainmentStore
  let title: EntertainmentTitle
  let showDetails: () -> Void

  @State private var outline = SeriesOutline(versions: [], metadata: nil)
  @State private var browsing = EpisodeBrowsing()
  @State private var loadedID: String?
  @State private var expanded: String?
  @State private var readsMore = false
  @Environment(\.myraAccent) private var accent

  private var watched: Bool { store.personal.watched.contains(title.id) }

  var body: some View {
    GeometryReader { geometry in
      if geometry.size.width <= 820 {
        VStack(spacing: 0) {
          topSummary
          episodes
        }
      } else {
        HStack(spacing: 0) {
          sideSummary(width: min(420, max(300, geometry.size.width * 0.34)))
          episodes
        }
      }
    }
    .onChange(of: store.projectionRevision, initial: true) { _, _ in
      outline = SeriesOutline(title: title)
      if loadedID != title.id {
        loadedID = title.id
        browsing = .start(outline)
      }
    }
  }

  // MARK: Summary

  private func sideSummary(width: CGFloat) -> some View {
    PlaneReader(title: title.displayName, candidates: HomeLayout.posterArt(title)) { plane in
      VStack(alignment: .leading, spacing: 0) {
        Color.clear
          .frame(maxWidth: .infinity, minHeight: 120, maxHeight: .infinity)
          .overlay {
            FallbackArtworkView(
              title: title.displayName, candidates: HomeLayout.posterArt(title), pixels: 1200,
              showsName: false)
          }
          .clipShape(DiagonalShape(edge: .bottom, slant: 46))
          .overlay(alignment: .bottomLeading) {
            trailerPill.padding(.leading, 22).padding(.bottom, 52)
          }
        ViewThatFits(in: .vertical) {
          summaryText(ink: plane, lines: 3)
          summaryText(ink: plane, lines: 0)
        }
        .padding(22)
        .layoutPriority(1)
      }
      .frame(width: width)
      .background(plane)
      .foregroundStyle(.white)
      .environment(\.colorScheme, .dark)
    }
  }

  private var topSummary: some View {
    PlaneReader(title: title.displayName, candidates: HomeLayout.posterArt(title)) { plane in
      HStack(spacing: 18) {
        VStack(alignment: .leading, spacing: 8) {
          Text(title.displayName).font(.display(20)).lineLimit(2)
          Text(TitleFacts.line(title, outline: outline)).font(.system(size: 12))
            .foregroundStyle(.white.opacity(0.85)).lineLimit(1)
          FlowLayout(spacing: 8) {
            playButton(ink: plane, large: false)
            secondaryButtons
            Button("Trailer") { coordinator.playTrailer(for: title) }.buttonStyle(
              PlaneButtonStyle())
          }
        }
        Spacer(minLength: 0)
      }
      .padding(16)
      .background(alignment: .trailing) {
        Color.clear.frame(width: 190)
          .overlay {
            FallbackArtworkView(
              title: title.displayName, candidates: HomeLayout.wideArt(title), showsName: false)
          }
          .clipShape(DiagonalShape(slant: 40))
          .opacity(0.55)
      }
      .background(plane)
      .foregroundStyle(.white)
      .environment(\.colorScheme, .dark)
    }
  }

  private var trailerPill: some View {
    Button {
      coordinator.playTrailer(for: title)
    } label: {
      Label("Trailer", systemImage: "play.fill")
        .font(.system(size: 13, weight: .semibold)).foregroundStyle(.white)
        .padding(.horizontal, 16).frame(height: 34)
        .background(.black.opacity(0.62), in: Capsule())
        .contentShape(Capsule())
    }
    .buttonStyle(.plain)
    .accessibilityIdentifier("title.trailer")
  }

  private func summaryText(ink: Color, lines: Int) -> some View {
    VStack(alignment: .leading, spacing: 10) {
      Text(title.displayName).font(.display(26)).lineLimit(3).minimumScaleFactor(0.75)
        .textSelection(.enabled).accessibilityAddTraits(.isHeader)
      Text(TitleFacts.line(title, outline: outline)).font(.system(size: 13))
        .foregroundStyle(.white.opacity(0.85)).lineLimit(2)
      if lines > 0, let overview = title.metadata?.overview.nonEmpty {
        Text(overview).font(.system(size: 13)).lineSpacing(3).lineLimit(lines)
        Button("Read more") { readsMore = true }
          .buttonStyle(.plain).font(.system(size: 12, weight: .semibold)).underline()
          .popover(isPresented: $readsMore, arrowEdge: .trailing) {
            ScrollView {
              Text(overview).font(.system(size: 13)).lineSpacing(4).textSelection(.enabled).padding(
                18)
            }
            .frame(width: 360).frame(maxHeight: 320)
          }
      }
      playButton(ink: ink, large: true)
      FlowLayout(spacing: 8) { secondaryButtons }
    }
    .frame(maxWidth: .infinity, alignment: .leading)
  }

  @ViewBuilder private func playButton(ink: Color, large: Bool) -> some View {
    if let start = TitlePlayback.start(title, personal: store.personal) {
      Button {
        coordinator.play(start)
      } label: {
        Label(start.label, systemImage: "play.fill")
      }
      .buttonStyle(PlaneButtonStyle(prominent: true, ink: ink, large: large))
      .keyboardShortcut(.defaultAction)
      .help(start.version.media.entry.name)
    }
  }

  @ViewBuilder private var secondaryButtons: some View {
    let followed = store.personal.followed.contains(title.id)
    Button {
      store.toggleFollow(title.id)
    } label: {
      Label(followed ? "Following" : "Follow", systemImage: followed ? "checkmark" : "plus")
    }
    .buttonStyle(PlaneButtonStyle())
    .help(followed ? "Stop watching for new episodes" : "Show new episodes on Home")
    WatchlistToggle(titleID: title.id, store: store).buttonStyle(PlaneButtonStyle())
    Button("Details", action: showDetails).buttonStyle(PlaneButtonStyle())
    ThumbsControl(titleID: title.id, store: store, compact: true)
  }

  // MARK: Episodes

  private var episodes: some View {
    // nextUp scans the entire series. Capture it once, outside the lazy row builder.
    let nextID = outline.nextUp?.id
    return VStack(spacing: 0) {
      VStack(alignment: .leading, spacing: 10) {
        HStack(spacing: 10) {
          Text(browsing.part == .other ? "Files" : "Episodes").font(
            .system(size: 17, weight: .bold))
          AlwaysUseMenu(title: title, store: store).controlSize(.small)
          Spacer()
          SeasonControl(outline: outline, watched: watched, browsing: $browsing)
        }
        if let season = outline.season(browsing.season) {
          HStack(spacing: 10) {
            EpisodeRangeMenu(season: season, browsing: $browsing)
            SeasonMap(
              entries: SeriesOutline.entries(season, range: browsing.range), watched: watched,
              current: nextID
            ) { browsing.target = $0.id }
          }
        }
      }
      .padding(.horizontal, 22).padding(.vertical, 14)
      .overlay(alignment: .bottom) { Rectangle().fill(MyraColor.line).frame(height: 1) }
      ScrollViewReader { proxy in
        ScrollView {
          LazyVStack(spacing: 4) {
            if case .other = browsing.part {
              ForEach(outline.otherFiles) { file in otherFile(file) }
            } else if let season = outline.season(browsing.season) {
              if season.entries.isEmpty {
                ContentUnavailableView(
                  "\(season.title) is not in your library", systemImage: "square.dashed",
                  description: Text("No files for this season were found in your sources."))
              }
              ForEach(SeriesOutline.entries(season, range: browsing.range)) { entry in
                EpisodeRow(
                  title: title, entry: entry, store: store, watched: watched,
                  isNext: entry.id == nextID, isTarget: entry.id == browsing.target,
                  isExpanded: expanded == entry.id,
                  toggle: { expanded = expanded == entry.id ? nil : entry.id },
                  play: { coordinator.play($0) },
                  download: {
                    coordinator.download($0, title: "\(title.displayName) · \(entry.code)")
                  }
                )
                .id(entry.id)
              }
            }
          }
          .padding(.horizontal, 12).padding(.vertical, 12)
          VStack(alignment: .leading, spacing: 12) {
            DiscoveryInfoSection(title: title, store: store)
            MoreLikeThisShelf(titleID: title.id, coordinator: coordinator, store: store)
          }
          .padding(.horizontal, 22).padding(.bottom, 24)
        }
        .onChange(of: browsing, initial: true) { _, value in
          guard let target = value.target else { return }
          DispatchQueue.main.async { proxy.scrollTo(target, anchor: .center) }
        }
      }
    }
    .frame(maxWidth: .infinity, maxHeight: .infinity)
  }

  private func otherFile(_ file: EntertainmentVersion) -> some View {
    HStack(spacing: 12) {
      Image(systemName: "film").foregroundStyle(MyraColor.text2).frame(width: 24)
      VStack(alignment: .leading, spacing: 3) {
        Text(file.media.entry.name).font(.system(size: 13, weight: .medium)).lineLimit(2)
        Text(TitlePlayback.facts(file).nonEmpty ?? "No episode number in the file name")
          .font(.system(size: 12)).foregroundStyle(MyraColor.text2)
      }
      Spacer()
      IconButton(systemName: "play.fill", help: "Play \(file.media.entry.name)") {
        coordinator.play(
          TitleStart(version: file, isResume: TitlePlayback.resumable(file), label: ""))
      }
    }
    .padding(10)
  }
}

/// Every episode of the range as a small numbered cell: watched, in progress, available, missing.
struct SeasonMap: View {
  let entries: [SeriesOutline.Entry]
  let watched: Bool
  let current: String?
  let select: (SeriesOutline.Entry) -> Void
  @Environment(\.myraAccent) private var accent

  var body: some View {
    ScrollView(.horizontal) {
      HStack(spacing: 3) {
        ForEach(entries) { entry in
          let done = !entry.isMissing && (watched || entry.isFinished)
          Button {
            select(entry)
          } label: {
            Text("\(entry.number)")
              .font(.system(size: 11, weight: .medium)).monospacedDigit()
              .foregroundStyle(entry.isMissing ? MyraColor.text3 : MyraColor.text)
              .frame(minWidth: 24, minHeight: 24)
              .padding(.horizontal, entry.number > 99 ? 4 : 0)
              .background {
                RoundedRectangle(cornerRadius: 5)
                  .fill(
                    done ? accent.color.opacity(0.38) : (entry.isMissing ? .clear : MyraColor.fill))
              }
              .overlay {
                if entry.id == current {
                  RoundedRectangle(cornerRadius: 5).strokeBorder(accent.color, lineWidth: 2)
                } else if entry.isMissing {
                  RoundedRectangle(cornerRadius: 5)
                    .strokeBorder(
                      MyraColor.lineStrong, style: StrokeStyle(lineWidth: 1, dash: [3, 2]))
                }
              }
              .contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .help(
            entry.isMissing ? "Episode \(entry.number) is not in your library" : entry.numberedName
          )
          .accessibilityLabel(
            "Episode \(entry.number)\(entry.isMissing ? ", not in your library" : done ? ", watched" : "")"
          )
        }
      }
      .padding(.vertical, 1)
    }
    .scrollIndicators(.never)
  }
}

/// One episode: its still, name, state, default release, and the other releases on request.
struct EpisodeRow: View {
  let title: EntertainmentTitle
  let entry: SeriesOutline.Entry
  @ObservedObject var store: EntertainmentStore
  let watched: Bool
  let isNext: Bool
  let isTarget: Bool
  let isExpanded: Bool
  let toggle: () -> Void
  let play: (TitleStart) -> Void
  let download: (EntertainmentVersion) -> Void
  @State private var selection = ""
  @State private var hovering = false

  private var chosen: EntertainmentVersion? {
    entry.versions.first { $0.id == selection }
      ?? TitlePlayback.best(entry.versions, titleID: title.id, personal: store.personal)
  }

  private var detail: String {
    var parts: [String] = []
    if let overall = entry.overall, overall != entry.number { parts.append("\(overall) overall") }
    if entry.isMissing {
      parts.append("Not in your library")
      return parts.joined(separator: " · ")
    }
    if let left = entry.minutesLeft {
      parts += ["Continue", "\(MyraRecommender.duration(left)) left"]
    } else {
      if watched || entry.isFinished { parts.append("Watched") }
      if let minutes = entry.info?.minutes, minutes > 0 {
        parts.append(MyraRecommender.duration(minutes))
      }
    }
    if entry.versions.contains(where: { store.hasNewEpisode($0) }) { parts.append("New") }
    return parts.joined(separator: " · ")
  }

  private var stillArt: [ArtworkCandidate] {
    (entry.info?.stillURL).map { [.image(.tmdbBackdrop, $0)] + HomeLayout.wideArt(title) }
      ?? HomeLayout.wideArt(title)
  }

  var body: some View {
    VStack(spacing: 8) {
      HStack(spacing: 14) {
        still
        VStack(alignment: .leading, spacing: 4) {
          Text(entry.numberedName)
            .font(.system(size: 14, weight: .semibold)).lineLimit(2)
            .foregroundStyle(entry.isMissing ? MyraColor.text2 : MyraColor.text)
          Text(detail).font(.system(size: 12)).foregroundStyle(MyraColor.text2).lineLimit(1)
        }
        Spacer(minLength: 8)
        if !entry.isMissing { controls }
      }
      if isExpanded {
        ReleaseList(
          versions: entry.versions,
          recommendedID: TitlePlayback.best(
            entry.versions, titleID: title.id, personal: store.personal)?.id,
          selection: Binding(get: { chosen?.id ?? "" }, set: { selection = $0 }),
          play: { start($0) }, download: download
        )
        .padding(.leading, 8)
        if let chosen {
          HStack(spacing: 8) {
            Button("Play This Release") { start(chosen) }.buttonStyle(PageButtonStyle())
            if !chosen.media.entry.url.isFileURL {
              Button("Download") { download(chosen) }.buttonStyle(PageButtonStyle())
            }
            if let resolution = TitlePlayback.resolution(chosen),
              store.personal.titleQualities?[title.id] != resolution
            {
              Button("Always Use \(resolution)") {
                store.setTitleQuality(titleID: title.id, quality: resolution)
              }
              .buttonStyle(PageButtonStyle())
            }
            Spacer()
          }
          .padding(.leading, 8)
        }
      }
    }
    .padding(10)
    .background(
      isNext || isTarget
        ? MyraColor.fill : (hovering && !entry.isMissing ? MyraColor.fill.opacity(0.6) : .clear),
      in: RoundedRectangle(cornerRadius: 12)
    )
    .overlay {
      if isNext || isTarget {
        RoundedRectangle(cornerRadius: 12).strokeBorder(MyraColor.lineStrong)
      }
    }
    .contentShape(Rectangle())
    .onHover { hovering = $0 }
    .onTapGesture(count: 2) { playDefault() }
    .accessibilityElement(children: .contain)
  }

  private var still: some View {
    Button(action: playDefault) {
      Color.clear.frame(width: isNext ? 158 : 124, height: isNext ? 89 : 70)
        .overlay {
          if entry.isMissing {
            RoundedRectangle(cornerRadius: 8)
              .strokeBorder(MyraColor.lineStrong, style: StrokeStyle(lineWidth: 1, dash: [5, 4]))
          } else {
            FallbackArtworkView(
              title: title.displayName, candidates: stillArt, pixels: 320, showsName: false)
          }
        }
        .overlay(alignment: .bottom) {
          if let progress = entry.progress {
            ProgressBarView(fraction: progress, track: .black.opacity(0.5), tint: .white).padding(8)
          }
        }
        .clipShape(RoundedRectangle(cornerRadius: 8))
    }
    .buttonStyle(.plain)
    .disabled(entry.isMissing)
    .accessibilityHidden(true)
  }

  private var controls: some View {
    HStack(spacing: 6) {
      let facts = chosen.flatMap(TitlePlayback.resolution) ?? "Quality unknown"
      Button(action: toggle) {
        HStack(spacing: 5) {
          Text(
            entry.versions.count > 1
              ? "\(facts) · \(entry.versions.count) releases"
              : [facts, chosen.flatMap(TitlePlayback.size)].compactMap { $0 }.joined(
                separator: " · "))
          Image(systemName: isExpanded ? "chevron.up" : "chevron.down").font(
            .system(size: 9, weight: .bold))
        }
        .font(.system(size: 12)).foregroundStyle(MyraColor.text2).monospacedDigit()
        .padding(.horizontal, 8).frame(height: 28).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel(isExpanded ? "Hide releases" : "Show releases")
      IconButton(systemName: "play.fill", help: "Play episode \(entry.number)", action: playDefault)
    }
    .fixedSize()
  }

  private func playDefault() {
    if selection.isEmpty,
      let start = TitlePlayback.start(entry, titleID: title.id, personal: store.personal)
    {
      play(start)
    } else if let chosen {
      start(chosen)
    }
  }
  private func start(_ version: EntertainmentVersion) {
    play(TitleStart(version: version, isResume: TitlePlayback.resumable(version), label: ""))
  }
}
