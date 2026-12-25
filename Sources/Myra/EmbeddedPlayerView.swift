import AppKit
import SwiftUI
import VLCKit

struct LibraryPlayerContainer: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject private var player: EmbeddedPlayerModel
  @ObservedObject private var inspector: MediaInspectorModel

  init(coordinator: AppCoordinator) {
    self.coordinator = coordinator
    _player = ObservedObject(wrappedValue: coordinator.player)
    _inspector = ObservedObject(wrappedValue: coordinator.inspector)
  }

  var body: some View {
    ZStack {
      LibraryView(coordinator: coordinator)
        .opacity(player.showsPlayerInWindow ? 0 : 1)
        .allowsHitTesting(!player.showsPlayerInWindow)
        .accessibilityHidden(player.showsPlayerInWindow)
    }
    .overlay(alignment: .trailing) {
      GeometryReader { geometry in
        if inspector.selected != nil && !player.showsPlayerInWindow {
          MediaInspectorView(model: inspector, library: coordinator.library, play: coordinator.play)
            .frame(width: min(460, max(0, geometry.size.width)))
            .frame(maxHeight: .infinity)
            .background(.regularMaterial)
            .overlay(alignment: .leading) {
              Rectangle().fill(Color(nsColor: .separatorColor)).frame(width: 1)
            }
            .shadow(color: .black.opacity(0.22), radius: 14, x: -5, y: 0)
            .transition(reduceMotion ? .opacity : .move(edge: .trailing).combined(with: .opacity))
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .trailing)
        }
      }
    }
    .animation(
      MyraMotion.animation(.snappy(duration: 0.22), reduceMotion: reduceMotion),
      value: inspector.selected?.id)
  }
}

/// Redraws its content as playback time moves, and nothing around it.
private struct PlayerClockReader<Content: View>: View {
  @ObservedObject var clock: PlayerClock
  @ViewBuilder var content: () -> Content

  var body: some View { content() }
}

struct EmbeddedPlayerView: View {
  var coordinator: AppCoordinator? = nil
  @ObservedObject var player: EmbeddedPlayerModel
  /// The open tab of the player's panel; nil while it is closed.
  @State private var tab: PlayerTab?
  @State private var picture = PlayerPictureChoice()
  @Environment(\.colorScheme) private var colorScheme
  @Environment(\.accessibilityReduceMotion) private var reduceMotion

  private var chromeVisible: Bool { player.controlsVisible }

  var body: some View {
    ZStack {
      videoLayer
      chrome
    }
    .background(.black)
    .environment(\.colorScheme, player.isFullscreen ? .dark : colorScheme)
    .ignoresSafeArea(edges: player.isFullscreen ? .all : [])
    .onAppear {
      // Escape undoes one thing at a time: the panel, then full screen, then the player.
      player.escapeHandler = {
        guard tab != nil else { return false }
        tab = nil
        return true
      }
    }
    .onChange(of: tab != nil, initial: true) { _, open in player.setPanelOpen(open) }
    .onDisappear {
      player.escapeHandler = nil
      player.setPanelOpen(false)
    }
    .onChange(of: player.media?.id) { _, _ in picture = PlayerPictureChoice() }
    .sheet(
      isPresented: Binding(
        get: { !player.versionChoices.isEmpty }, set: { if !$0 { player.cancelVersionChoice() } })
    ) {
      PlayerVersionChooser(player: player)
    }
    .sheet(item: $player.subtitleSearch) { model in
      OnlineSubtitleSearchView(model: model)
    }
  }

  private var panel: some View {
    PlayerPanel(
      coordinator: coordinator, player: player, tab: $tab, picture: $picture)
  }

  /// Overlay the gap between the bars so the panel never takes space from either bar or the video.
  private var chrome: some View {
    VStack(spacing: 0) {
      topBar
      Spacer(minLength: 0)
        .frame(maxWidth: .infinity)
        .overlay {
          if tab != nil {
            Button {
              tab = nil
            } label: {
              Color.clear.contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityHidden(true)
          }
        }
        .overlay(alignment: .trailing) {
          if tab != nil {
            panel
              .clipShape(RoundedRectangle(cornerRadius: 14))
              .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(.white.opacity(0.16)) }
              .padding(PlayerPanelLayout.margin)
              .transition(reduceMotion ? .opacity : .move(edge: .trailing).combined(with: .opacity))
          }
        }
        .animation(reduceMotion ? nil : MyraMotion.standard, value: tab == nil)
      controlsBar
    }
    .environment(\.colorScheme, .dark)
    .opacity(chromeVisible ? 1 : 0)
    .allowsHitTesting(chromeVisible)
    .accessibilityHidden(!chromeVisible)
    .animation(reduceMotion ? nil : .easeInOut(duration: 0.18), value: chromeVisible)
  }

  private var entryName: String { player.media?.entry.name ?? "" }
  private var heading: String {
    player.episode?.series
      ?? player.media.map { MediaIdentity.parse(filename: $0.entry.name).title } ?? "Player"
  }
  /// "S14 E9 · The Relay · 1080p", from what is known.
  private var subheading: String {
    var parts: [String] = []
    if let label = player.episode?.label { parts.append(label) }
    if let resolution = LibraryFilter.resolutionOrder.first(where: {
      entryName.localizedCaseInsensitiveContains($0)
    }) {
      parts.append(resolution)
    }
    return parts.joined(separator: " · ")
  }

  private var topBar: some View {
    HStack(spacing: 8) {
      Button {
        player.close()
      } label: {
        Image(systemName: "chevron.left")
      }
      .buttonStyle(PlayerGlyphStyle())
      .playbackHelp("Back to Library", fullscreen: player.isFullscreen)
      .accessibilityIdentifier("player.back")
      VStack(alignment: .leading, spacing: 2) {
        Text(heading).font(.ui(size: 15, weight: .bold)).lineLimit(1)
        if !subheading.isEmpty {
          Text(subheading).font(.ui(size: 12)).foregroundStyle(.white.opacity(0.75))
            .monospacedDigit().lineLimit(1)
        }
      }
      .foregroundStyle(.white)
      .allowsHitTesting(false)
      .help(entryName)
      .accessibilityElement(children: .combine)
      Spacer(minLength: 8)
      if player.status != "Playing", player.status != "Paused" {
        Text(player.status).allowsHitTesting(false)
          .font(.ui(size: 12)).foregroundStyle(.white.opacity(0.75)).lineLimit(1)
      }
      // Picture in Picture floats the VLC video in its own panel. AirPlay is intentionally
      // absent: VLCKit has no AVPlayer output to route (see PlayerPictureInPictureSupport).
      Button {
        player.togglePictureInPicture()
      } label: {
        Image(systemName: "pip")
      }
      .buttonStyle(PlayerGlyphStyle())
      .disabled(player.isFullscreen || player.media == nil)
      .help(
        player.isFullscreen
          ? "Picture in Picture is unavailable in full screen" : "Picture in Picture"
      )
      .accessibilityLabel("Picture in Picture")
      .accessibilityIdentifier("player.pictureInPicture")
      Button {
        if player.isFullscreen { player.exitFullscreen() } else { player.toggleFullscreen() }
      } label: {
        Image(
          systemName: player.isFullscreen
            ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right")
      }
      .buttonStyle(PlayerGlyphStyle())
      .playbackHelp(
        player.isFullscreen ? "Exit full screen" : "Enter full screen",
        fullscreen: player.isFullscreen
      )
      .accessibilityIdentifier("player.fullscreen")
    }
    // In a window the traffic lights sit at the top left, so the bar starts after them.
    .padding(.leading, player.isFullscreen ? 14 : 84)
    .padding(.trailing, 8)
    .padding(.top, 12).padding(.bottom, 30)
    .background(
      LinearGradient(colors: [.black.opacity(0.7), .clear], startPoint: .top, endPoint: .bottom)
        .allowsHitTesting(false)
    )
    .background(WindowDragArea())
    .onHover { player.hoverControls($0) }
  }

  private var videoLayer: some View {
    ZStack {
      Color.black
      VLCVideoSurface(model: player)
      if let error = player.errorMessage {
        VStack(spacing: 12) {
          Image(systemName: "exclamationmark.triangle").font(.largeTitle)
          Text(error).multilineTextAlignment(.center).frame(maxWidth: 440)
          if player.currentVersions.count > 1 {
            Button("Try another version") { player.requestPlayback(player.currentVersions) }
          }
        }
        .padding(24).foregroundStyle(.white).background(
          .black.opacity(0.75), in: RoundedRectangle(cornerRadius: 12))
      } else if player.isBuffering {
        ProgressView("Buffering…")
          .foregroundStyle(.white)
          .padding(.horizontal, 18)
          .padding(.vertical, 12)
          .playerGlass(radius: 12)
      }
      PlayerClockReader(clock: player.clock) {
        if let skip = player.activeSkip, player.isSeekable {
          VStack {
            Spacer()
            HStack {
              Spacer()
              Button(skip.0) { player.seek(to: skip.1.end / player.duration) }.padding(16)
            }
          }
          .padding(.bottom, 130)
        }
      }
      if let left = player.nextCountdown {
        HStack(spacing: 10) {
          Text(left == 1 ? "Next video in 1 second" : "Next video in \(left) seconds")
            .monospacedDigit()
          Button("Play Now") { player.playNextNow() }
          Button("Close") { player.close() }
        }
        .foregroundStyle(.white)
        .padding(14)
        .playerGlass(radius: 12)
        .accessibilityIdentifier("player.countdown")
      }
      if let resume = player.resumePosition, player.isSeekable,
        player.controlsVisible
      {
        VStack {
          HStack {
            Text("Resume from \(PlayerTime.string(resume))?")
            Button("Resume") { player.resumeSavedPosition() }
            Button("Start Over") { player.resumePosition = nil }
          }
          .padding(12).background(.regularMaterial, in: RoundedRectangle(cornerRadius: 10))
          .padding(.horizontal, 16)
          .padding(.top, 72)
          Spacer()
        }
      }
    }
    .frame(maxWidth: .infinity, maxHeight: .infinity)
  }

  /// Scrub bar, elapsed and end time, then volume, transport and options in three groups.
  private var controlsBar: some View {
    VStack(alignment: .leading, spacing: 4) {
      VLCSeekBar(model: player, clock: player.clock)
        .frame(height: 24)
        .disabled(!player.isSeekable)
      HStack {
        PlayerClockReader(clock: player.clock) {
          Text(
            PlayerTime.string(
              player.isScrubbing ? player.scrubPosition * player.duration : player.elapsed))
        }
        if !player.isSeekable && player.isPlaying {
          Text("This source does not support seeking.").foregroundStyle(.white.opacity(0.7))
        }
        Spacer()
        PlayerClockReader(clock: player.clock) {
          // The clock stands still while paused, but the finish time keeps moving.
          TimelineView(.everyMinute) { _ in
            Text(
              PlayerScrubLayout.ending(
                elapsed: player.elapsed, duration: player.duration, speed: Double(player.speed)))
          }
        }
      }
      .font(.ui(size: 12.5)).monospacedDigit().lineLimit(1)
      .foregroundStyle(.white)
      .padding(.horizontal, 9)
      HStack(spacing: 4) {
        sound.frame(maxWidth: .infinity, alignment: .leading)
        transport
        options.frame(maxWidth: .infinity, alignment: .trailing)
      }
    }
    .padding(.horizontal, 22)
    .padding(.top, 44)
    .padding(.bottom, 16)
    .background(
      LinearGradient(colors: [.clear, .black.opacity(0.78)], startPoint: .top, endPoint: .bottom)
    )
    .onHover { player.hoverControls($0) }
  }

  private var sound: some View {
    HStack(spacing: 4) {
      Button {
        player.toggleMute()
      } label: {
        Image(systemName: player.isMuted ? "speaker.slash.fill" : "speaker.wave.2.fill")
      }
      .buttonStyle(PlayerGlyphStyle()).help(player.isMuted ? "Unmute" : "Mute")
      .accessibilityLabel(player.isMuted ? "Unmute" : "Mute")
      Slider(
        value: Binding(get: { player.volume }, set: { player.setVolume($0) }), in: 0...100
      )
      .controlSize(.small).frame(width: 78).tint(.white).accessibilityLabel("Volume")
      .help("Volume \(Int(player.volume))%")
    }
  }

  private var skip: Int { MyraOptions.skipSeconds() }

  private var transport: some View {
    HStack(spacing: 6) {
      if player.isPlayingEpisode {
        Button {
          player.navigate(offset: -1)
        } label: {
          Image(systemName: "backward.end.fill")
        }
        .buttonStyle(PlayerGlyphStyle(size: 36))
        .disabled(!player.canGoPrevious).accessibilityIdentifier("player.previous")
        .help("Previous episode (⌘[)")
        .accessibilityLabel("Previous episode")
      }
      Button {
        player.jump(seconds: -Double(skip))
      } label: {
        Image(systemName: "gobackward.\(skip)")
      }
      .buttonStyle(PlayerGlyphStyle(size: 36)).disabled(!player.isSeekable)
      .help("Back \(skip) seconds (←)").accessibilityLabel("Back \(skip) seconds")
      Button {
        player.togglePlayback()
      } label: {
        Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
          .font(.ui(size: 22)).foregroundStyle(.black)
          .frame(width: 54, height: 54).background(.white, in: Circle())
          .contentShape(Circle())
      }
      .buttonStyle(.plain).help("Play or pause (Space)")
      .accessibilityLabel(player.isPlaying ? "Pause" : "Play")
      .accessibilityIdentifier("player.play")
      .padding(.horizontal, 6)
      Button {
        player.jump(seconds: Double(skip))
      } label: {
        Image(systemName: "goforward.\(skip)")
      }
      .buttonStyle(PlayerGlyphStyle(size: 36)).disabled(!player.isSeekable)
      .help("Forward \(skip) seconds (→)").accessibilityLabel("Forward \(skip) seconds")
      if player.isPlayingEpisode {
        Button {
          player.navigate(offset: 1)
        } label: {
          Image(systemName: "forward.end.fill")
        }
        .buttonStyle(PlayerGlyphStyle(size: 36))
        .disabled(!player.canGoNext).accessibilityIdentifier("player.next")
        .help("Next episode (⌘])")
        .accessibilityLabel("Next episode")
      }
    }
    .fixedSize()
  }

  private var options: some View {
    HStack(spacing: 4) {
      if player.isPlayingEpisode {
        option(.episodes, "Episodes") { Image(systemName: "list.bullet") }
          .accessibilityIdentifier("player.episodes")
      }
      option(.subtitles, "Subtitles") { Image(systemName: "captions.bubble") }
      option(.audio, "Audio") { Image(systemName: "waveform") }
      option(.playback, "Speed and playback") {
        Text(String(format: "%.3g×", player.speed)).font(.ui(size: 13, weight: .bold))
          .monospacedDigit().fixedSize()
      }
      option(.picture, "Picture, chapters and markers") { Image(systemName: "gearshape") }
    }
  }

  private func option<Label: View>(
    _ target: PlayerTab, _ name: String, @ViewBuilder label: () -> Label
  ) -> some View {
    Button {
      tab = tab == target ? nil : target
    } label: {
      label()
    }
    .buttonStyle(PlayerGlyphStyle(isOn: tab == target))
    .help(name).accessibilityLabel(name)
    .accessibilityAddTraits(tab == target ? .isSelected : [])
  }
}

extension View {
  @ViewBuilder fileprivate func playbackHelp(_ text: String, fullscreen: Bool) -> some View {
    if fullscreen {
      accessibilityLabel(text)
    } else {
      help(text).accessibilityLabel(text)
    }
  }
}

private final class PlayerVideoView: VLCVideoView {
  var onKey: ((NSEvent) -> Bool)?
  var onFullscreen: (() -> Void)?
  var onWindow: ((NSWindow?) -> Void)?
  override var acceptsFirstResponder: Bool { true }
  override func keyDown(with event: NSEvent) {
    if onKey?(event) != true { super.keyDown(with: event) }
  }
  override func mouseDown(with event: NSEvent) {
    window?.makeFirstResponder(self)
    if event.clickCount == 2 { onFullscreen?() } else { super.mouseDown(with: event) }
  }
  override func viewDidMoveToWindow() {
    super.viewDidMoveToWindow()
    onWindow?(window)
    window?.makeFirstResponder(self)
  }
}

private struct VLCVideoSurface: NSViewRepresentable {
  @ObservedObject var model: EmbeddedPlayerModel
  func makeCoordinator() -> Coordinator { Coordinator(model: model) }
  func makeNSView(context: Context) -> PlayerVideoView {
    let view = PlayerVideoView(frame: .zero)
    view.onFullscreen = { [weak model] in model?.toggleFullscreen() }
    view.onWindow = { [weak model] in
      if let window = $0, model?.playbackWindow == nil { model?.setWindow(window) }
    }
    view.onKey = { [weak model] event in
      model?.handleKeyEvent(event) == true
    }
    model.attach(view: view)
    return view
  }
  func updateNSView(_ view: PlayerVideoView, context: Context) { model.attach(view: view) }
  static func dismantleNSView(_ view: PlayerVideoView, coordinator: Coordinator) {
    coordinator.model.detach(view: view)
  }
  final class Coordinator {
    let model: EmbeddedPlayerModel
    init(model: EmbeddedPlayerModel) { self.model = model }
  }
}

final class SeekSlider: NSSlider {
  var begin: (() -> Void)?
  var change: ((Double) -> Void)?
  var commit: ((Double) -> Void)?
  var duration: Double = 0
  var allowsTooltips = true {
    didSet { if !allowsTooltips { toolTip = nil } }
  }
  private var hoverArea: NSTrackingArea?

  override func mouseDown(with event: NSEvent) {
    guard isEnabled else { return }
    window?.makeFirstResponder(self)
    begin?()
    updateValue(event)
    while let next = window?.nextEvent(matching: [.leftMouseDragged, .leftMouseUp]) {
      updateValue(next)
      if next.type == .leftMouseUp { break }
    }
    commit?(doubleValue)
  }
  private func updateValue(_ event: NSEvent) {
    let point = convert(event.locationInWindow, from: nil)
    doubleValue = SeekBarGeometry.fraction(x: point.x, bounds: bounds)
    change?(doubleValue)
  }
  override func updateTrackingAreas() {
    super.updateTrackingAreas()
    if let hoverArea { removeTrackingArea(hoverArea) }
    let area = NSTrackingArea(
      rect: bounds, options: [.mouseMoved, .activeInKeyWindow, .inVisibleRect], owner: self)
    addTrackingArea(area)
    hoverArea = area
  }
  override func mouseMoved(with event: NSEvent) {
    guard allowsTooltips else {
      toolTip = nil
      return
    }
    let point = convert(event.locationInWindow, from: nil)
    let fraction = SeekBarGeometry.fraction(x: point.x, bounds: bounds)
    toolTip =
      isEnabled
      ? "Seek to \(PlayerTime.string(fraction * duration))" : "This source is not seekable"
  }
  override func keyDown(with event: NSEvent) {
    guard isEnabled, event.keyCode == 123 || event.keyCode == 124 else {
      super.keyDown(with: event)
      return
    }
    begin?()
    doubleValue = min(
      1, max(0, doubleValue + (event.keyCode == 123 ? -1 : 1) * 10 / max(1, duration)))
    change?(doubleValue)
    commit?(doubleValue)
  }
}

private struct VLCSeekBar: NSViewRepresentable {
  @ObservedObject var model: EmbeddedPlayerModel
  @ObservedObject var clock: PlayerClock
  func makeNSView(context: Context) -> SeekSlider {
    let slider = SeekSlider(value: 0, minValue: 0, maxValue: 1, target: nil, action: nil)
    let cell = PlayerSeekSliderCell()
    cell.minValue = 0
    cell.maxValue = 1
    cell.sliderType = .linear
    slider.cell = cell
    slider.setAccessibilityLabel("Video playback position")
    slider.setAccessibilityIdentifier("player.seekbar")
    slider.isContinuous = true
    // The bar is drawn over video, so it always uses the dark appearance.
    slider.appearance = NSAppearance(named: .darkAqua)
    slider.begin = { [weak model] in model?.isScrubbing = true }
    slider.change = { [weak model] in model?.scrubPosition = $0 }
    slider.commit = { [weak model] value in
      model?.seek(to: value)
      model?.isScrubbing = false
    }
    return slider
  }
  func updateNSView(_ slider: SeekSlider, context: Context) {
    slider.isEnabled = model.isSeekable
    slider.duration = model.duration
    slider.allowsTooltips = !model.isFullscreen
    let breaks = PlayerScrubLayout.breaks(model.chapters, duration: model.duration)
    if let cell = slider.cell as? PlayerSeekSliderCell, cell.breaks != breaks {
      cell.breaks = breaks
      slider.needsDisplay = true
    }
    if !model.isScrubbing { slider.doubleValue = clock.position }
  }
}

enum SeekBarGeometry {
  static func track(in bounds: NSRect) -> NSRect {
    NSRect(x: bounds.minX + 9, y: bounds.midY - 3, width: max(1, bounds.width - 18), height: 6)
  }
  static func fraction(x: CGFloat, bounds: NSRect) -> Double {
    let track = track(in: bounds)
    return min(1, max(0, Double((x - track.minX) / track.width)))
  }
}

final class PlayerSeekSliderCell: NSSliderCell {
  /// Where chapters start, as fractions. The bar is cut there, so chapters can be seen and hit.
  var breaks: [Double] = []

  /// The bar as one rounded piece per chapter with a small gap between them.
  static func pieces(of bar: NSRect, breaks: [Double], gap: CGFloat = 3) -> [NSRect] {
    let edges = [0] + breaks.filter { $0 > 0 && $0 < 1 }.sorted() + [1]
    return zip(edges, edges.dropFirst()).enumerated().compactMap { index, pair in
      let left = bar.minX + bar.width * pair.0 + (index == 0 ? 0 : gap / 2)
      let right = bar.minX + bar.width * pair.1 - (index == edges.count - 2 ? 0 : gap / 2)
      return right - left >= 1
        ? NSRect(x: left, y: bar.minY, width: right - left, height: bar.height) : nil
    }
  }

  override func barRect(flipped: Bool) -> NSRect {
    SeekBarGeometry.track(in: controlView?.bounds ?? NSRect(x: 0, y: 0, width: 100, height: 22))
  }
  override func knobRect(flipped: Bool) -> NSRect {
    let track = barRect(flipped: flipped)
    let fraction =
      maxValue > minValue ? min(1, max(0, (doubleValue - minValue) / (maxValue - minValue))) : 0
    return NSRect(
      x: track.minX + track.width * fraction - 8, y: track.midY - 8, width: 16, height: 16)
  }
  /// The preview's scrub bar: a 5pt track and a solid played part.
  /// The player sits over video and is pinned to the dark appearance; light drawing keeps contrast.
  override func drawBar(inside rect: NSRect, flipped: Bool) {
    let bar = barRect(flipped: flipped).insetBy(dx: 0, dy: 0.5)
    let radius = bar.height / 2
    let dark = controlView?.effectiveAppearance.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua
    let trackColor =
      dark ? NSColor.white.withAlphaComponent(0.20) : NSColor.black.withAlphaComponent(0.24)
    let playedColor = dark ? NSColor.white : NSColor.black.withAlphaComponent(0.70)
    let fraction =
      maxValue > minValue ? min(1, max(0, (doubleValue - minValue) / (maxValue - minValue))) : 0
    let shape = NSBezierPath()
    for piece in Self.pieces(of: bar, breaks: breaks) {
      shape.append(NSBezierPath(roundedRect: piece, xRadius: radius, yRadius: radius))
    }
    NSGraphicsContext.saveGraphicsState()
    shape.addClip()
    trackColor.setFill()
    bar.fill(using: .sourceOver)
    playedColor.setFill()
    NSRect(x: bar.minX, y: bar.minY, width: bar.width * fraction, height: bar.height)
      .fill(using: .sourceOver)
    NSGraphicsContext.restoreGraphicsState()
  }
  /// A round handle, so the bar reads as something to drag. A source that cannot seek has none.
  override func drawKnob(_ knobRect: NSRect) {
    guard isEnabled else { return }
    let dark = controlView?.effectiveAppearance.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua
    (dark ? NSColor.white : NSColor.black).setFill()
    NSBezierPath(ovalIn: knobRect.insetBy(dx: 1, dy: 1)).fill()
  }
}
