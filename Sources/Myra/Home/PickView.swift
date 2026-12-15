import SwiftUI

/// "Pick for Me": one suggestion with its reasons. Suggest Another moves to the next best match and
/// never repeats until every match was shown.
struct PickView: View {
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var store: EntertainmentStore
  let openTitle: (EntertainmentTitle) -> Void
  @Environment(\.accessibilityReduceMotion) private var reduceMotion

  var body: some View {
    if let session = coordinator.pick {
      Group {
        if let pick = session.current { suggestion(pick, session) } else { nothing(session) }
      }
      .frame(width: 720, height: 420)
    }
  }

  private func suggestion(_ pick: MyraRecommendation, _ session: PickSession) -> some View {
    let title = pick.title
    let start = TitlePlayback.start(title, personal: store.personal)
    return PlaneReader(title: title.displayName, candidates: HomeLayout.wideArt(title)) { plane in
      HStack(spacing: 0) {
        VStack(alignment: .leading, spacing: 10) {
          Text("From \(session.scope)").font(.system(size: 12)).foregroundStyle(.white.opacity(0.8))
            .lineLimit(1)
          Text(title.displayName).font(.display(28)).lineLimit(3).minimumScaleFactor(0.6)
            .accessibilityAddTraits(.isHeader)
          Text(TitleFacts.line(title)).font(.system(size: 13)).foregroundStyle(.white.opacity(0.88))
            .lineLimit(2)
          ForEach(pick.reasons, id: \.self) { reason in
            Label(reason, systemImage: "checkmark").font(.system(size: 13))
          }
          if let overview = title.metadata?.overview.nonEmpty {
            Text(overview).font(.system(size: 12.5)).lineSpacing(2).lineLimit(3)
              .foregroundStyle(.white.opacity(0.88))
          }
          Spacer(minLength: 4)
          if session.hasWrapped {
            Text("You have seen every match. Starting again from the first.")
              .font(.system(size: 12)).foregroundStyle(.white.opacity(0.85))
          }
          HStack(spacing: 8) {
            if let start {
              Button {
                coordinator.pick = nil
                coordinator.play(start)
              } label: {
                Label(start.isResume ? "Resume" : "Play", systemImage: "play.fill")
              }
              .buttonStyle(PlaneButtonStyle(prominent: true, ink: plane, large: true))
              .keyboardShortcut(.defaultAction)
              .help(start.label)
            }
            Button {
              withAnimation(MyraMotion.animation(MyraMotion.standard, reduceMotion: reduceMotion)) {
                coordinator.pick?.suggestAnother()
              }
            } label: {
              Label("Suggest Another", systemImage: "arrow.triangle.2.circlepath")
            }
            .buttonStyle(PlaneButtonStyle(large: true))
            .keyboardShortcut("d", modifiers: .command)
            .disabled(!session.canSuggestAnother)
            .help(
              session.canSuggestAnother ? "Suggest another title (⌘D)" : "This is the only match"
            )
            .accessibilityIdentifier("pick.another")
          }
          HStack(spacing: 8) {
            Button("Details") {
              coordinator.pick = nil
              openTitle(title)
            }
            .buttonStyle(PlaneButtonStyle())
            Button("Not Tonight") {
              store.react(.notTonight, to: title.id)
              withAnimation(MyraMotion.animation(MyraMotion.standard, reduceMotion: reduceMotion)) {
                coordinator.pick?.dismissCurrent()
              }
            }
            .buttonStyle(PlaneButtonStyle())
            .help("Hide this title until tomorrow")
            Button("Close") { coordinator.pick = nil }
              .buttonStyle(PlaneButtonStyle())
              .keyboardShortcut(.cancelAction)
          }
        }
        .padding(24)
        .frame(width: 420, alignment: .leading)
        FallbackArtworkView(
          title: title.displayName, candidates: HomeLayout.posterArt(title), pixels: 1000,
          showsName: false
        )
        .frame(width: 360, height: 420)
        .clipShape(DiagonalShape(slant: 60))
        .padding(.leading, -60)
        .accessibilityHidden(true)
      }
      .background(plane)
      .foregroundStyle(.white)
      .environment(\.colorScheme, .dark)
      .id(title.id)
      .transition(.opacity)
    }
  }

  private func nothing(_ session: PickSession) -> some View {
    VStack(spacing: 14) {
      ContentUnavailableView(
        "Nothing left to suggest", systemImage: "dice",
        description: Text(
          "Every unwatched match from \(session.scope) was shown or hidden for tonight."))
      HStack {
        if !(store.personal.recommendationFeedback?.dismissed.isEmpty ?? true) {
          Button("Bring Back “Not Tonight” Titles") {
            store.clearNotTonight()
            coordinator.pick = nil
          }
          .buttonStyle(PageButtonStyle())
        }
        Button("Close") { coordinator.pick = nil }
          .buttonStyle(PageButtonStyle()).keyboardShortcut(.cancelAction)
      }
    }
    .padding(24)
  }
}
