import SwiftUI

struct PlayerVersionChooser: View {
  @ObservedObject var player: EmbeddedPlayerModel
  var body: some View {
    VStack(alignment: .leading, spacing: 16) {
      Text("Choose a version").font(.display(18))
      Text("Quality and source labels are inferred from filenames.").foregroundStyle(.secondary)
      ForEach(player.versionChoices) { choice in
        Button {
          player.chooseVersion(choice)
        } label: {
          PlayerFileLabel(player: player, choice: choice)
            .frame(maxWidth: .infinity, alignment: .leading).padding(8)
        }
      }
      Button("Cancel") { player.cancelVersionChoice() }.keyboardShortcut(.cancelAction)
    }.padding(24).frame(width: 580)
  }
}

private struct PlayerFileLabel: View {
  @ObservedObject var player: EmbeddedPlayerModel
  let choice: GlobalSearchResult
  @State private var progress: Double?
  var body: some View {
    VStack(alignment: .leading, spacing: 3) {
      Text(choice.entry.name).lineLimit(2)
      Text(
        choice.categoryName + " · "
          + (choice.entry.size.map {
            ByteCountFormatter.string(fromByteCount: $0, countStyle: .file)
          } ?? "Size unknown")
      )
      .font(.ui(size: 10)).foregroundStyle(.secondary)
      if let progress {
        Label("Resume at " + PlayerTime.string(progress), systemImage: "clock").font(.ui(size: 10))
          .foregroundStyle(.secondary)
      }
    }.task(id: choice.id) { progress = await player.savedPosition(for: choice) }
  }
}
