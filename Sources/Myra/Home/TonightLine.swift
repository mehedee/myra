import SwiftUI

struct TonightActions {
  var filters: () -> Void
  var pick: () -> Void
  var shuffle: () -> Void
  var open: (EntertainmentTitle) -> Void
  var play: (EntertainmentTitle) -> Void
  var notTonight: (EntertainmentTitle) -> Void
  var restoreDismissed: () -> Void
  /// Nil while an update runs.
  var updateMetadata: (() -> Void)?
  var customise: () -> Void
  var hide: () -> Void
}

/// The evening as a line of four hours from now. Each block is as wide as the time it needs, and a
/// handle sets when the evening should end. Nothing here starts by itself.
struct TonightLine: View {
  let plan: TonightPlan
  @Binding var mood: MyraMood?
  @Binding var finishBy: Date?
  @Binding var showsList: Bool
  let filtersActive: Bool
  let hasDismissed: Bool
  let actions: TonightActions
  @State private var dragged: Date?
  @State private var isDragging = false
  @Environment(\.myraAccent) private var accent

  private static func clock(_ date: Date) -> String {
    date.formatted(date: .omitted, time: .shortened)
  }

  private var headline: String {
    if plan.blocks.isEmpty { return "Tonight" }
    return "Tonight, done by \(Self.clock(plan.ends))"
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 18) {
      ViewThatFits(in: .horizontal) {
        HStack(spacing: 8) {
          heading
          Spacer(minLength: 12)
          chips
        }
        VStack(alignment: .leading, spacing: 10) {
          heading
          chips
        }
      }
      if plan.blocks.isEmpty {
        empty
      } else if showsList {
        list
      } else {
        line
      }
    }
  }

  private var heading: some View {
    Text(headline).font(.display(21)).monospacedDigit().lineLimit(1)
      .accessibilityAddTraits(.isHeader)
  }

  private var chips: some View {
    HStack(spacing: 6) {
      Menu {
        Button("Any mood") { mood = nil }
        Divider()
        ForEach(MyraMood.allCases) { item in
          Button {
            mood = item
          } label: {
            Label(item.title, systemImage: mood == item ? "checkmark" : "")
          }
        }
      } label: {
        HStack(spacing: 6) {
          Text(mood?.title ?? "Any mood")
          Image(systemName: "chevron.down").font(.ui(size: 9, weight: .semibold))
        }
        .modifier(TonightChip(on: mood != nil))
      }
      .menuStyle(.button).buttonStyle(.plain).menuIndicator(.hidden).fixedSize()
      .accessibilityLabel("Mood, \(mood?.title ?? "any")")
      chip("Filters", "line.3.horizontal.decrease", on: filtersActive, actions.filters)
      chip("Pick for Me", "dice", on: false, actions.pick)
        .accessibilityIdentifier("home.pick")
      chip("Shuffle", "shuffle", on: false, actions.shuffle)
      chip(showsList ? "Line" : "List", showsList ? "ruler" : "list.bullet", on: false) {
        showsList.toggle()
      }
      Menu {
        if finishBy != nil { Button("Clear Finish Time") { finishBy = nil } }
        if hasDismissed {
          Button("Bring Back “Not Tonight” Titles", action: actions.restoreDismissed)
        }
        if plan.unknownRuntime > 0 {
          Text("\(plan.unknownRuntime.formatted()) titles left out: running time unknown")
        }
        Divider()
        Button("Customise Home…", action: actions.customise)
        Button("Hide This Line", action: actions.hide)
      } label: {
        Image(systemName: "ellipsis").frame(width: 28, height: 28).contentShape(Rectangle())
      }
      .menuStyle(.button).buttonStyle(.plain).menuIndicator(.hidden).fixedSize()
      .accessibilityLabel("Tonight options")
    }
  }

  private func chip(_ title: String, _ symbol: String, on: Bool, _ action: @escaping () -> Void)
    -> some View
  {
    Button(action: action) {
      HStack(spacing: 5) {
        Image(systemName: symbol).font(.ui(size: 11, weight: .medium))
        Text(title)
      }
      .modifier(TonightChip(on: on))
    }
    .buttonStyle(.plain).fixedSize()
    .accessibilityAddTraits(on ? .isSelected : [])
  }

  // MARK: Line

  private static let blockHeight: CGFloat = 96

  private var line: some View {
    GeometryReader { geometry in
      let scale = geometry.size.width / CGFloat(TonightPlanner.lineMinutes)
      ZStack(alignment: .topLeading) {
        HatchedStrip()
          .frame(
            width: max(0, geometry.size.width - CGFloat(plan.endMinute) * scale),
            height: Self.blockHeight
          )
          .offset(x: CGFloat(plan.endMinute) * scale, y: 26)
          .accessibilityHidden(true)
        ForEach(plan.blocks) { block in
          TonightBlock(
            block: block, ends: Self.clock(plan.date(atMinute: block.end)),
            width: max(8, CGFloat(block.minutes) * scale - 3), actions: actions
          )
          .offset(x: CGFloat(block.start) * scale, y: 26)
        }
        ticks(scale: scale).offset(y: 26 + Self.blockHeight + 26)
        handle(scale: scale, width: geometry.size.width)
      }
    }
    .coordinateSpace(.named("tonight"))
    .frame(height: 26 + Self.blockHeight + 26 + 26)
  }

  private func ticks(scale: CGFloat) -> some View {
    let first = TonightPlanner.halfHour(after: plan.now)
    let times = (0..<8).map { first.addingTimeInterval(Double($0) * 1800) }
    return ZStack(alignment: .topLeading) {
      Text("Now").frame(width: 60, alignment: .leading).offset(y: 4)
      ForEach(times, id: \.self) { time in
        let minute = time.timeIntervalSince(plan.now) / 60
        if CGFloat(minute) * scale > 58, minute < Double(TonightPlanner.lineMinutes) - 8 {
          VStack(spacing: 3) {
            Rectangle().fill(MyraColor.text3).frame(width: 1, height: 5)
            Text(Self.clock(time))
          }
          .frame(width: 60)
          .offset(x: CGFloat(minute) * scale - 30, y: -4)
        }
      }
    }
    .font(.ui(size: 11)).foregroundStyle(MyraColor.text2).monospacedDigit()
    .accessibilityHidden(true)
  }

  private func handle(scale: CGFloat, width: CGFloat) -> some View {
    let date = isDragging ? dragged : finishBy
    let minute =
      date.map { max(0, $0.timeIntervalSince(plan.now) / 60) }
      ?? Double(TonightPlanner.lineMinutes)
    let x = min(width - 1, CGFloat(minute) * scale)
    let label = date.map { "Finish by \(Self.clock($0))" } ?? "Finish any time"
    return ZStack(alignment: .top) {
      Rectangle().fill(date == nil ? MyraColor.lineStrong : accent.color)
        .frame(width: 2, height: 26 + Self.blockHeight + 22)
      Text(label)
        .font(.ui(size: 12, weight: .semibold)).monospacedDigit()
        .foregroundStyle(date == nil ? MyraColor.text2 : accent.ink)
        .padding(.horizontal, 10).padding(.vertical, 4)
        .background(Capsule().fill(date == nil ? MyraColor.fill2 : accent.color))
        .fixedSize()
        // The label stays inside the page at both ends of the line.
        .offset(x: min(0, width - x - 62) + max(0, 62 - x))
    }
    .frame(width: 2)
    .contentShape(Rectangle().inset(by: -14))
    .offset(x: x - 1)
    .gesture(
      DragGesture(minimumDistance: 2, coordinateSpace: .named("tonight"))
        .onChanged { value in
          isDragging = true
          dragged = snapped(Double(value.location.x) / Double(scale))
        }
        .onEnded { _ in
          finishBy = dragged
          dragged = nil
          isDragging = false
        }
    )
    .contextMenu {
      ForEach(TonightPlanner.finishTimes(now: plan.now), id: \.self) { time in
        Button("Finish by \(Self.clock(time))") { finishBy = time }
      }
      Divider()
      Button("Finish Any Time") { finishBy = nil }
    }
    .help("Drag to set when the evening should end")
    .accessibilityElement(children: .ignore)
    .accessibilityLabel("Finish time")
    .accessibilityValue(label)
    .accessibilityAdjustableAction { direction in
      let times = TonightPlanner.finishTimes(now: plan.now)
      switch direction {
      case .increment:
        finishBy = finishBy.flatMap { current in times.first { $0 > current } }
      case .decrement:
        finishBy = finishBy.map { current in times.last { $0 < current } ?? times[0] } ?? times.last
      @unknown default: break
      }
    }
    .accessibilityIdentifier("tonight.finish")
  }

  /// The nearest quarter hour, or nil at the far end, which means no finish time.
  private func snapped(_ minute: Double) -> Date? {
    guard minute < Double(TonightPlanner.lineMinutes) - 6 else { return nil }
    let wanted = plan.now.addingTimeInterval(max(0, minute) * 60)
    return TonightPlanner.finishTimes(now: plan.now).min {
      abs($0.timeIntervalSince(wanted)) < abs($1.timeIntervalSince(wanted))
    }
  }

  // MARK: List

  private var finishPicker: some View {
    Picker(
      "Finish by",
      selection: Binding(
        get: { finishBy }, set: { finishBy = $0 })
    ) {
      Text("Any time").tag(Date?.none)
      ForEach(TonightPlanner.finishTimes(now: plan.now), id: \.self) { time in
        Text(Self.clock(time)).tag(Date?.some(time))
      }
      if let finishBy, !TonightPlanner.finishTimes(now: plan.now).contains(finishBy) {
        Text(Self.clock(finishBy)).tag(Date?.some(finishBy))
      }
    }
    .fixedSize()
  }

  private var list: some View {
    VStack(alignment: .leading, spacing: 6) {
      finishPicker
      ForEach(plan.blocks) { block in
        HStack(spacing: 12) {
          Text(Self.clock(plan.date(atMinute: block.start)))
            .foregroundStyle(MyraColor.text2).monospacedDigit().frame(
              width: 64, alignment: .leading)
          FallbackArtworkView(
            title: block.title.displayName, candidates: HomeLayout.wideArt(block.title),
            pixels: 320, showsName: false
          )
          .frame(width: 80, height: 45).clipShape(RoundedRectangle(cornerRadius: 6))
          VStack(alignment: .leading, spacing: 2) {
            Text(block.title.displayName).fontWeight(.semibold).lineLimit(1)
            Text(
              "\(MyraRecommender.duration(block.minutes))\(block.isResume ? " left" : "") · ends \(Self.clock(plan.date(atMinute: block.end)))"
            )
            .font(.ui(size: 12)).foregroundStyle(MyraColor.text2).monospacedDigit()
          }
          Spacer()
          IconButton(systemName: "play.fill", help: "Play \(block.title.displayName)") {
            actions.play(block.title)
          }
        }
        .padding(8)
        .background(MyraColor.fill, in: RoundedRectangle(cornerRadius: 10))
        .contentShape(Rectangle())
        .onTapGesture { actions.open(block.title) }
        .contextMenu { TonightBlock.menu(block, actions) }
      }
    }
  }

  // MARK: Nothing fits

  private var empty: some View {
    HStack(spacing: 14) {
      VStack(alignment: .leading, spacing: 4) {
        if let blocked = plan.blocked, let finishBy {
          let ends = plan.now.addingTimeInterval(Double(blocked.minutes) * 60)
          Text("Nothing fits before \(Self.clock(finishBy)).").fontWeight(.semibold)
          Text(
            "\(blocked.title.displayName) needs \(MyraRecommender.duration(blocked.minutes)). It would end at \(Self.clock(ends))."
          )
          .foregroundStyle(MyraColor.text2)
        } else {
          Text(mood == nil ? "No running times yet." : "Nothing matches this mood.")
            .fontWeight(.semibold)
          Text(
            plan.unknownRuntime > 0
              ? "\(plan.unknownRuntime.formatted()) titles have no running time. Myra can look them up on TMDB."
              : "Try another mood, or clear the filters."
          )
          .foregroundStyle(MyraColor.text2)
        }
      }
      .font(.ui(size: 13)).monospacedDigit()
      Spacer()
      if let finishBy {
        Button("Extend by 30 Min") { self.finishBy = finishBy.addingTimeInterval(1800) }
          .buttonStyle(PageButtonStyle())
        Button("Clear Finish Time") { self.finishBy = nil }.buttonStyle(PageButtonStyle())
      } else if mood != nil {
        Button("Any Mood") { mood = nil }.buttonStyle(PageButtonStyle())
      }
      if finishBy == nil, plan.unknownRuntime > 0 {
        Button(actions.updateMetadata == nil ? "Updating Metadata…" : "Update Metadata") {
          actions.updateMetadata?()
        }
        .buttonStyle(PageButtonStyle(prominent: mood == nil))
        .disabled(actions.updateMetadata == nil)
        .accessibilityIdentifier("tonight.updateMetadata")
      }
    }
    .padding(18)
    .background { HatchedStrip() }
    .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(MyraColor.line) }
    .clipShape(RoundedRectangle(cornerRadius: 12))
  }
}

private struct TonightChip: ViewModifier {
  let on: Bool
  @Environment(\.myraAccent) private var accent

  func body(content: Content) -> some View {
    content
      .font(.ui(size: 13))
      .padding(.horizontal, 11).frame(height: 27)
      .foregroundStyle(on ? accent.ink : MyraColor.text)
      .background(Capsule().fill(on ? accent.color : MyraColor.fill2))
      .contentShape(Capsule())
  }
}

/// One title on the line. Wide blocks show the plane and the finish time; narrow ones only the
/// picture, with the name in the tooltip and for VoiceOver.
private struct TonightBlock: View {
  let block: TonightPlan.Block
  let ends: String
  let width: CGFloat
  let actions: TonightActions
  @State private var hovering = false

  var body: some View {
    let name = block.title.displayName
    let art = HomeLayout.wideArt(block.title)
    let wide = width >= 170
    VStack(alignment: .leading, spacing: 5) {
      Button {
        actions.open(block.title)
      } label: {
        PlaneReader(title: name, candidates: art) { plane in
          ZStack {
            plane
            if wide {
              HStack(spacing: 0) {
                FallbackArtworkView(title: name, candidates: art, showsName: false)
                  .frame(width: min(width * 0.42, 180))
                  .clipShape(TrailingDiagonal(slant: 18))
                VStack(alignment: .leading, spacing: 0) {
                  Text(name).font(.ui(size: 14, weight: .semibold)).lineLimit(2)
                    .multilineTextAlignment(.leading)
                  Spacer(minLength: 2)
                  Text("Ends \(ends)").font(.ui(size: 12)).foregroundStyle(.white.opacity(0.8))
                    .monospacedDigit().lineLimit(1)
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
              }
            } else {
              VStack(spacing: 0) {
                FallbackArtworkView(title: name, candidates: art, showsName: false)
                if width >= 70 {
                  Text(name).font(.ui(size: 11, weight: .semibold)).lineLimit(2)
                    .multilineTextAlignment(.leading)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(6).frame(height: 38)
                }
              }
            }
          }
          .foregroundStyle(.white)
        }
        .frame(width: width, height: 96)
        .clipShape(RoundedRectangle(cornerRadius: 9))
        .overlay(alignment: .topTrailing) {
          if hovering, width >= 44 {
            Button {
              actions.play(block.title)
            } label: {
              Image(systemName: "play.fill").font(.ui(size: 12)).foregroundStyle(.white)
                .frame(width: 30, height: 30).background(.black.opacity(0.65), in: Circle())
            }
            .buttonStyle(.plain).padding(6)
            .help(block.isResume ? "Resume" : "Play")
          }
        }
        .contentShape(RoundedRectangle(cornerRadius: 9))
      }
      .buttonStyle(.plain)
      Text(
        "\(MyraRecommender.duration(block.minutes))\(block.isResume && width > 60 ? " left" : "")"
      )
      .font(.ui(size: 12, weight: .semibold)).monospacedDigit().lineLimit(1)
      // A very short block has no room for its time; the tooltip still says it.
      .opacity(width < 34 ? 0 : 1)
      .frame(width: width, alignment: .leading)
    }
    .onHover { hovering = $0 }
    .contextMenu { Self.menu(block, actions) }
    .help("\(name) · ends \(ends)")
    .accessibilityElement(children: .ignore)
    .accessibilityLabel("\(name), \(MyraRecommender.duration(block.minutes)), ends \(ends)")
    .accessibilityAddTraits(.isButton)
    .accessibilityAction { actions.open(block.title) }
    .accessibilityAction(named: "Play") { actions.play(block.title) }
    .accessibilityAction(named: "Not Tonight") { actions.notTonight(block.title) }
  }

  @ViewBuilder static func menu(_ block: TonightPlan.Block, _ actions: TonightActions) -> some View
  {
    Button(block.isResume ? "Resume" : "Play") { actions.play(block.title) }
    Button("Details") { actions.open(block.title) }
    TrailerMenuItem(title: block.title)
    Button("Not Tonight") { actions.notTonight(block.title) }
    if !block.reasons.isEmpty {
      Divider()
      Text(block.reasons.joined(separator: " · "))
    }
  }
}

/// A picture cut on a diagonal along its right edge.
private struct TrailingDiagonal: Shape {
  let slant: CGFloat
  func path(in rect: CGRect) -> Path {
    Path { path in
      path.move(to: CGPoint(x: rect.minX, y: rect.minY))
      path.addLine(to: CGPoint(x: rect.maxX, y: rect.minY))
      path.addLine(to: CGPoint(x: rect.maxX - slant, y: rect.maxY))
      path.addLine(to: CGPoint(x: rect.minX, y: rect.maxY))
      path.closeSubpath()
    }
  }
}

/// Diagonal hairlines for time that is still free.
struct HatchedStrip: View {
  var body: some View {
    Canvas { context, size in
      var path = Path()
      var x = -size.height
      while x < size.width {
        path.move(to: CGPoint(x: x, y: size.height))
        path.addLine(to: CGPoint(x: x + size.height * 0.5, y: 0))
        x += 11
      }
      context.stroke(path, with: .color(MyraColor.line), lineWidth: 1)
    }
  }
}
