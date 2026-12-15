import SwiftUI
import VLCKit

/// The player's one panel. Every option that used to open its own menu, sheet or popover is a tab.
enum PlayerTab: String, CaseIterable, Identifiable, Sendable {
  case episodes, subtitles, audio, picture, chapters, markers, playback

  var id: String { rawValue }
  var title: String {
    switch self {
    case .episodes: "Episodes"
    case .subtitles: "Subtitles"
    case .audio: "Audio"
    case .picture: "Picture"
    case .chapters: "Chapters"
    case .markers: "Markers"
    case .playback: "Playback"
    }
  }
}

/// Picture choices for the open file. VLC starts each file at its defaults, so these do too.
struct PlayerPictureChoice: Equatable {
  enum Deinterlace: String, CaseIterable {
    case auto = "Automatic"
    case on = "On"
    case off = "Off"
  }
  var aspect: String?
  var crop: String?
  var deinterlace = Deinterlace.auto
  static let ratios = ["16:9", "4:3", "16:10", "1:1", "2.35:1"]
}

enum PlayerPanelLayout {
  static let width: CGFloat = 340
  static let margin: CGFloat = 12
  static let dockedKey = "myraPlayerPanelDocked"
}

struct PlayerPanel: View {
  let coordinator: AppCoordinator?
  @ObservedObject var player: EmbeddedPlayerModel
  @Binding var tab: PlayerTab?
  @Binding var docked: Bool
  @Binding var picture: PlayerPictureChoice
  @AccessibilityFocusState private var focused: Bool

  private var selected: PlayerTab { tab ?? .episodes }

  var body: some View {
    VStack(spacing: 0) {
      HStack(spacing: 4) {
        Text(selected.title).font(.system(size: 17, weight: .bold))
          .accessibilityAddTraits(.isHeader)
          .accessibilityFocused($focused)
        Spacer()
        Button {
          docked.toggle()
        } label: {
          Image(systemName: docked ? "rectangle.on.rectangle" : "sidebar.right")
        }
        .buttonStyle(PlayerGlyphStyle())
        .help(docked ? "Float over the video" : "Dock beside the video")
        .accessibilityLabel(docked ? "Float over the video" : "Dock beside the video")
        .accessibilityIdentifier("player.panel.dock")
        Button {
          tab = nil
        } label: {
          Image(systemName: "xmark")
        }
        .buttonStyle(PlayerGlyphStyle()).help("Close (Esc)").accessibilityLabel("Close panel")
      }
      .padding(.leading, 18).padding(.trailing, 8).frame(height: 52)
      line
      FlowLayout(spacing: 4) {
        ForEach(PlayerTab.allCases) { item in
          Button {
            tab = item
          } label: {
            Text(item.title).font(
              .system(size: 13, weight: selected == item ? .semibold : .regular)
            )
            .foregroundStyle(selected == item ? .black : .white)
            .padding(.horizontal, 9).padding(.vertical, 6)
            .background(selected == item ? .white : .clear, in: RoundedRectangle(cornerRadius: 7))
            .contentShape(RoundedRectangle(cornerRadius: 7))
          }
          .buttonStyle(.plain)
          .accessibilityAddTraits(selected == item ? .isSelected : [])
          .accessibilityIdentifier("player.tab.\(item.rawValue)")
        }
      }
      .padding(.horizontal, 10).padding(.vertical, 8)
      line
      content
    }
    .font(.system(size: 13))
    .foregroundStyle(.white)
    .frame(width: PlayerPanelLayout.width)
    .background(Color(red: 0.09, green: 0.095, blue: 0.105).opacity(docked ? 1 : 0.96))
    .environment(\.colorScheme, .dark)
    .onAppear { focused = true }
    .accessibilityElement(children: .contain)
    .accessibilityLabel("Player options")
  }

  private var line: some View {
    Rectangle().fill(.white.opacity(0.14)).frame(height: 1)
  }

  @ViewBuilder private var content: some View {
    switch selected {
    case .episodes:
      PlayerEpisodesTab(coordinator: coordinator, player: player, mediaID: player.media?.id)
    case .subtitles: scroll { subtitles }
    case .audio: scroll { audio }
    case .picture: scroll { pictureTab }
    case .chapters: scroll { chapters }
    case .markers: scroll { PlayerMarkersTab(player: player).id(player.media?.id) }
    case .playback: scroll { playback }
    }
  }

  private func scroll<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
    ScrollView {
      VStack(alignment: .leading, spacing: 4) { content() }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
    }
  }

  // MARK: Tabs

  @ViewBuilder private var subtitles: some View {
    option("Off", on: player.selectedSubtitle == -1) { player.chooseSubtitle(-1) }
    ForEach(player.subtitleTracks.filter { $0.id >= 0 }) { track in
      option(track.name, on: track.id == player.selectedSubtitle) {
        player.chooseSubtitle(track.id)
      }
    }
    heading("Add")
    option("Find Online Subtitles…", symbol: "magnifyingglass") { player.findOnlineSubtitles() }
    option("Load Subtitle File…", symbol: "doc") { player.loadSubtitle() }
    heading("Timing")
    stepper(
      value: PlayerSubtitleSync.label(player.subtitleSyncMilliseconds),
      name: "Subtitle timing", canReset: player.subtitleSyncMilliseconds != 0,
      earlier: { player.nudgeSubtitleSync(by: -PlayerSubtitleSync.stepMilliseconds) },
      later: { player.nudgeSubtitleSync(by: PlayerSubtitleSync.stepMilliseconds) },
      reset: { player.setSubtitleSync(0) })
    note("Remembered for this title.")
  }

  @ViewBuilder private var audio: some View {
    if player.audioTracks.isEmpty { note("This video has no other audio tracks.") }
    ForEach(player.audioTracks) { track in
      option(track.name, on: track.id == player.selectedAudio) { player.chooseAudio(track.id) }
    }
    heading("Timing")
    stepper(
      value: PlayerSubtitleSync.label(Int((player.audioDelay * 1000).rounded())),
      name: "Audio timing", canReset: abs(player.audioDelay) > 0.0001,
      earlier: { setAudioDelay(player.audioDelay - 0.1) },
      later: { setAudioDelay(player.audioDelay + 0.1) }, reset: { setAudioDelay(0) })
    note("Applies to this video only.")
  }

  private func setAudioDelay(_ seconds: Double) {
    player.audioDelay = seconds
    player.setDelays()
  }

  @ViewBuilder private var pictureTab: some View {
    heading("Aspect ratio", first: true)
    ratios(picture.aspect) {
      picture.aspect = $0
      player.setAspect($0)
    }
    heading("Crop")
    ratios(picture.crop) {
      picture.crop = $0
      player.setCrop($0)
    }
    heading("Deinterlace")
    ForEach(PlayerPictureChoice.Deinterlace.allCases, id: \.self) { choice in
      option(choice.rawValue, on: picture.deinterlace == choice) {
        picture.deinterlace = choice
        player.setDeinterlace(choice == .auto ? .auto : choice == .on ? .on : .off)
      }
    }
  }

  private func ratios(_ current: String?, _ choose: @escaping (String?) -> Void) -> some View {
    FlowLayout(spacing: 6) {
      chip("Default", on: current == nil) { choose(nil) }
      ForEach(PlayerPictureChoice.ratios, id: \.self) { ratio in
        chip(ratio, on: current == ratio) { choose(ratio) }
      }
    }
    .padding(.horizontal, 8)
  }

  @ViewBuilder private var chapters: some View {
    if player.chapters.isEmpty { note("This video has no chapters.") }
    ForEach(player.chapters) { chapter in
      option(
        chapter.name, on: chapter.id == player.selectedChapter,
        detail: chapter.startSeconds.map(PlayerTime.string)
      ) { player.chooseChapter(chapter.id) }
    }
  }

  private static let languages = [
    ("default", "Source default"), ("en", "English"), ("bn", "Bengali"), ("hi", "Hindi"),
    ("fr", "French"), ("es", "Spanish"), ("ja", "Japanese"), ("ko", "Korean"),
  ]

  @ViewBuilder private var playback: some View {
    heading("Speed", first: true)
    FlowLayout(spacing: 6) {
      ForEach([Float(0.25), 0.5, 0.75, 1, 1.25, 1.5, 2, 3, 4], id: \.self) { rate in
        chip(String(format: "%.3g×", rate), on: player.speed == rate) { player.setSpeed(rate) }
      }
    }
    .padding(.horizontal, 8)
    heading("This video")
    toggle("Repeat", $player.repeatEnabled)
    heading("Every video")
    toggle("Play the next video automatically", saved($player.personalState.autoplay))
    toggle("Skip marked intros and outros", saved($player.personalState.automaticSkipping))
    Picker("Audio language", selection: saved($player.personalState.audioLanguage)) {
      ForEach(Self.languages, id: \.0) { Text($0.1).tag($0.0) }
    }
    .padding(.horizontal, 10).padding(.vertical, 4)
    Picker("Subtitle language", selection: saved($player.personalState.subtitleLanguage)) {
      Text("Off").tag("off")
      ForEach(Self.languages, id: \.0) { Text($0.1).tag($0.0) }
    }
    .padding(.horizontal, 10).padding(.vertical, 4)
    note("Languages apply from the next video. Tracks you choose by hand stay for this one.")
  }

  /// Saves as each choice is made, so closing the panel never loses one.
  private func saved<Value>(_ binding: Binding<Value>) -> Binding<Value> {
    Binding(
      get: { binding.wrappedValue },
      set: {
        binding.wrappedValue = $0
        player.savePersonalState()
      })
  }

  // MARK: Pieces

  private func toggle(_ name: String, _ value: Binding<Bool>) -> some View {
    Toggle(isOn: value) { Text(name).frame(maxWidth: .infinity, alignment: .leading) }
      .toggleStyle(.switch).controlSize(.small)
      .padding(.horizontal, 10).padding(.vertical, 6)
  }

  private func heading(_ text: String, first: Bool = false) -> some View {
    Text(text).font(.system(size: 12, weight: .semibold)).foregroundStyle(.white.opacity(0.65))
      .padding(.horizontal, 10).padding(.top, first ? 2 : 14).padding(.bottom, 2)
      .accessibilityAddTraits(.isHeader)
  }

  private func note(_ text: String) -> some View {
    Text(text).font(.system(size: 12)).foregroundStyle(.white.opacity(0.65))
      .padding(.horizontal, 10).padding(.top, 4)
  }

  private func option(
    _ name: String, on: Bool = false, detail: String? = nil, symbol: String? = nil,
    action: @escaping () -> Void
  ) -> some View {
    PlayerOptionRow(name: name, on: on, detail: detail, symbol: symbol, action: action)
  }

  private func chip(_ name: String, on: Bool, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      Text(name).monospacedDigit()
        .foregroundStyle(on ? .black : .white)
        .padding(.horizontal, 10).padding(.vertical, 6)
        .background(on ? .white : .white.opacity(0.12), in: Capsule())
        .contentShape(Capsule())
    }
    .buttonStyle(.plain)
    .accessibilityAddTraits(on ? .isSelected : [])
  }

  private func stepper(
    value: String, name: String, canReset: Bool, earlier: @escaping () -> Void,
    later: @escaping () -> Void, reset: @escaping () -> Void
  ) -> some View {
    HStack(spacing: 6) {
      Button("−100 ms", action: earlier).accessibilityLabel("\(name) 100 milliseconds earlier")
      Text(value).monospacedDigit().frame(maxWidth: .infinity)
        .accessibilityLabel(name).accessibilityValue(value)
      Button("+100 ms", action: later).accessibilityLabel("\(name) 100 milliseconds later")
      Button("Reset", action: reset).disabled(!canReset)
    }
    .buttonStyle(.bordered).controlSize(.small)
    .padding(.horizontal, 10)
  }
}

private struct PlayerOptionRow: View {
  let name: String
  let on: Bool
  let detail: String?
  let symbol: String?
  let action: () -> Void
  @State private var hovering = false

  var body: some View {
    Button(action: action) {
      HStack(spacing: 10) {
        if let symbol { Image(systemName: symbol).frame(width: 16) }
        Text(name).fontWeight(on ? .semibold : .regular).multilineTextAlignment(.leading)
        Spacer(minLength: 6)
        if let detail { Text(detail).foregroundStyle(.white.opacity(0.65)).monospacedDigit() }
        if on { Image(systemName: "checkmark").font(.system(size: 11, weight: .bold)) }
      }
      .padding(.horizontal, 10).frame(minHeight: 34)
      .background(
        .white.opacity(on ? 0.15 : hovering ? 0.10 : 0), in: RoundedRectangle(cornerRadius: 8)
      )
      .contentShape(RoundedRectangle(cornerRadius: 8))
    }
    .buttonStyle(.plain)
    .onHover { hovering = $0 }
    .accessibilityAddTraits(on ? .isSelected : [])
  }
}

/// Every episode of the series that is playing, or the files beside it when it is not in the
/// catalogue. Built once per file: the player's clock never rebuilds the list.
struct PlayerEpisodesTab: View {
  let coordinator: AppCoordinator?
  let player: EmbeddedPlayerModel
  let mediaID: GlobalSearchResultID?

  @State private var title: EntertainmentTitle?
  @State private var outline = SeriesOutline(versions: [], metadata: nil)
  @State private var browsing = EpisodeBrowsing()
  @State private var files: [GlobalSearchResult] = []

  private var currentURL: URL? { player.media?.entry.url }
  private var watched: Bool {
    title.map { coordinator?.entertainment.personal.watched.contains($0.id) ?? false } ?? false
  }
  private var entries: [SeriesOutline.Entry] {
    outline.season(browsing.season).map { SeriesOutline.entries($0, range: browsing.range) } ?? []
  }

  var body: some View {
    VStack(spacing: 0) {
      if title != nil {
        HStack {
          SeasonControl(outline: outline, watched: watched, browsing: $browsing, compact: true)
          Spacer(minLength: 4)
          if let season = outline.season(browsing.season) {
            EpisodeRangeMenu(season: season, browsing: $browsing)
          }
        }
        .padding(.horizontal, 12).padding(.vertical, 10)
      }
      ScrollViewReader { proxy in
        ScrollView {
          LazyVStack(alignment: .leading, spacing: 2) {
            if title == nil {
              ForEach(files, id: \.entry.url) { file in
                PlayerFileRow(
                  name: file.entry.name, detail: file.categoryName, on: file.entry.url == currentURL
                ) { player.requestPlayback([file]) }
              }
              if files.isEmpty {
                Text("No other files beside this video.").foregroundStyle(.white.opacity(0.65))
                  .padding(10)
              }
            } else if browsing.part == .other {
              ForEach(outline.otherFiles) { file in
                PlayerFileRow(
                  name: file.media.entry.name, detail: TitlePlayback.facts(file),
                  on: file.media.entry.url == currentURL
                ) {
                  coordinator?.play(
                    TitleStart(version: file, isResume: TitlePlayback.resumable(file), label: ""))
                }
              }
            } else {
              ForEach(entries) { entry in episode(entry).id(entry.id) }
            }
          }
          .padding(12)
        }
        .onChange(of: browsing.target, initial: true) { _, target in
          if let target { proxy.scrollTo(target, anchor: .center) }
        }
      }
    }
    .onChange(of: mediaID, initial: true) { _, _ in load() }
    .onReceive(player.$sequence) { sequence in
      if title == nil { files = sequence?.groups.compactMap(\.first) ?? [] }
    }
  }

  private func load() {
    guard let id = currentURL?.absoluteString else { return }
    title = coordinator?.entertainment.catalogue.first {
      $0.kind == .series && $0.versions.contains { $0.id == id }
    }
    guard let title else {
      files = player.sequence?.groups.compactMap(\.first) ?? []
      return
    }
    outline = SeriesOutline(title: title)
    if let entry = outline.entry(containing: id) {
      browsing.show(entry, in: outline)
    } else {
      browsing =
        outline.otherFiles.contains { $0.id == id }
        ? EpisodeBrowsing(part: .other) : EpisodeBrowsing.start(outline)
    }
  }

  private func episode(_ entry: SeriesOutline.Entry) -> some View {
    let playing = entry.versions.contains { $0.media.entry.url == currentURL }
    var detail: [String] = []
    if playing {
      detail.append("Playing")
    } else if entry.isMissing {
      detail.append("Not in your library")
    } else if let left = entry.minutesLeft {
      detail.append("\(MyraRecommender.duration(left)) left")
    } else if watched || entry.isFinished {
      detail.append("Watched")
    }
    if let minutes = entry.info?.minutes, minutes > 0 {
      detail.insert(MyraRecommender.duration(minutes), at: 0)
    }
    return PlayerFileRow(
      name: entry.numberedName, detail: detail.joined(separator: " · "), on: playing,
      art: title.map { title in
        (
          title.displayName,
          (entry.info?.stillURL).map { [.image(.tmdbBackdrop, $0)] + HomeLayout.wideArt(title) }
            ?? HomeLayout.wideArt(title)
        )
      }
    ) {
      guard !playing, let title, let coordinator,
        let start = TitlePlayback.start(
          entry, titleID: title.id, personal: coordinator.entertainment.personal)
      else { return }
      coordinator.play(start)
    }
    .disabled(entry.isMissing)
    .opacity(entry.isMissing ? 0.55 : 1)
  }
}

private struct PlayerFileRow: View {
  let name: String
  let detail: String
  let on: Bool
  var art: (String, [ArtworkCandidate])?
  let action: () -> Void
  @State private var hovering = false

  var body: some View {
    Button(action: action) {
      HStack(spacing: 12) {
        if let art {
          FallbackArtworkView(title: art.0, candidates: art.1, pixels: 160, showsName: false)
            .frame(width: 74, height: 42).clipShape(RoundedRectangle(cornerRadius: 5))
        }
        VStack(alignment: .leading, spacing: 3) {
          Text(name).fontWeight(on ? .semibold : .regular).lineLimit(2)
            .multilineTextAlignment(.leading)
          if !detail.isEmpty {
            Text(detail).font(.system(size: 12)).foregroundStyle(.white.opacity(0.65)).lineLimit(1)
          }
        }
        Spacer(minLength: 0)
      }
      .padding(.horizontal, 10).padding(.vertical, 8)
      .background(
        .white.opacity(on ? 0.15 : hovering ? 0.10 : 0), in: RoundedRectangle(cornerRadius: 8)
      )
      .contentShape(RoundedRectangle(cornerRadius: 8))
    }
    .buttonStyle(.plain)
    .onHover { hovering = $0 }
    .accessibilityAddTraits(on ? .isSelected : [])
  }
}

/// Intro and outro ranges, typed in seconds or taken from the playhead.
struct PlayerMarkersTab: View {
  @ObservedObject var player: EmbeddedPlayerModel
  @State private var intro = false
  @State private var outro = false
  @State private var introStart = 0.0
  @State private var introEnd = 60.0
  @State private var outroStart = 0.0
  @State private var outroEnd = 0.0
  @State private var series = false
  @State private var message: String?

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      range("Intro", isOn: $intro, start: $introStart, end: $introEnd)
      range("Outro", isOn: $outro, start: $outroStart, end: $outroEnd)
      if player.isPlayingEpisode {
        Toggle("Use for every episode of this series", isOn: $series)
          .toggleStyle(.switch).controlSize(.small)
      }
      if let message { Text(message).font(.system(size: 12)).foregroundStyle(.white.opacity(0.8)) }
      HStack {
        Button("Save Markers") {
          let saved = player.setMarkers(
            PlayerSkipMarkers(
              intro: intro ? .init(start: introStart, end: introEnd) : nil,
              outro: outro ? .init(start: outroStart, end: outroEnd) : nil), series: series)
          message =
            saved
            ? "Saved. Playback can skip these on its own when that is on in Playback."
            : "A range must start at zero or later and end after its start, inside the video."
        }
        .buttonStyle(PlaneButtonStyle(prominent: true))
        Button("Clear") {
          player.clearMarkers(series: series)
          intro = false
          outro = false
          message = "Cleared."
        }
        .buttonStyle(PlaneButtonStyle())
      }
      Text("Markers on one episode are used before the markers of its series.")
        .font(.system(size: 12)).foregroundStyle(.white.opacity(0.65))
    }
    .disabled(!player.isSeekable)
    .padding(.horizontal, 10)
    .onAppear {
      let markers = player.currentMarkers
      intro = markers.intro != nil
      outro = markers.outro != nil
      introStart = markers.intro?.start ?? 0
      introEnd = markers.intro?.end ?? min(60, player.duration)
      outroStart = markers.outro?.start ?? max(0, player.duration - 60).rounded()
      outroEnd = markers.outro?.end ?? player.duration.rounded(.down)
    }
  }

  private func range(
    _ name: String, isOn: Binding<Bool>, start: Binding<Double>, end: Binding<Double>
  ) -> some View {
    VStack(alignment: .leading, spacing: 8) {
      Toggle(isOn: isOn) {
        Text(name).fontWeight(.semibold).frame(maxWidth: .infinity, alignment: .leading)
      }
      .toggleStyle(.switch).controlSize(.small)
      if isOn.wrappedValue {
        field("Starts", "\(name) start", start)
        field("Ends", "\(name) end", end)
      }
    }
  }

  private func field(_ label: String, _ name: String, _ value: Binding<Double>) -> some View {
    HStack(spacing: 8) {
      Text(label).frame(width: 44, alignment: .leading).foregroundStyle(.white.opacity(0.75))
      TextField("Seconds", value: value, format: .number.precision(.fractionLength(0...1)))
        .textFieldStyle(.roundedBorder).frame(width: 72).accessibilityLabel("\(name), seconds")
      Text(PlayerTime.string(value.wrappedValue)).monospacedDigit()
        .foregroundStyle(.white.opacity(0.65))
      Spacer(minLength: 0)
      Button("Use Now") { value.wrappedValue = player.elapsed.rounded() }
        .controlSize(.small).help("Use the current position")
    }
  }
}
