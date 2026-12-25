import SwiftUI

/// The popover: one row per source, Pause and Cancel while indexing, Refresh now when idle.
struct IndexingPopover: View {
  let snapshot: IndexingSnapshot
  let actions: IndexingActions
  let manage: () -> Void
  let dismiss: () -> Void

  @Environment(\.myraAccent) private var accent

  var body: some View {
    VStack(alignment: .leading, spacing: 10) {
      Text(snapshot.isRunning ? (snapshot.isPaused ? "Indexing paused" : "Indexing library") : "Library up to date")
        .font(.ui(size: 13, weight: .bold))
      Text(summary)
        .font(.ui(size: 12)).foregroundStyle(MyraColor.text2).monospacedDigit()
      if snapshot.sources.isEmpty {
        Text("No sources yet. Add one in Sources.")
          .font(.ui(size: 12)).foregroundStyle(MyraColor.text2)
      } else {
        VStack(spacing: 0) {
          ForEach(Array(snapshot.sources.enumerated()), id: \.element.id) { index, source in
            if index > 0 { Rectangle().fill(MyraColor.line).frame(height: 1) }
            sourceRow(source)
          }
        }
        .background(MyraColor.fill, in: RoundedRectangle(cornerRadius: 10))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(MyraColor.line, lineWidth: 1))
      }
      HStack(spacing: 8) {
        if snapshot.isRunning {
          Button(snapshot.isPaused ? "Resume" : "Pause") {
            snapshot.isPaused ? actions.resume() : actions.pause()
          }
          .buttonStyle(MyraButtonStyle())
          Button("Cancel") {
            actions.cancel()
            dismiss()
          }
          .buttonStyle(MyraButtonStyle())
        } else {
          Button {
            actions.refreshNow()
            dismiss()
          } label: {
            Label("Refresh now", systemImage: "arrow.clockwise")
          }
          .buttonStyle(MyraButtonStyle(prominent: true))
        }
        Spacer(minLength: 8)
        Button("Folders…") {
          dismiss()
          manage()
        }
        .buttonStyle(.plain).foregroundStyle(accent.color)
      }
    }
    .padding(14)
    .frame(width: 330)
  }

  private var summary: String {
    if snapshot.isRunning {
      return
        "Source \(snapshot.currentSource) of \(max(snapshot.sourceCount, 1)) · \(snapshot.videosFound.formatted()) videos found"
    }
    return "\(snapshot.libraryTotal.formatted()) titles · " + ShellFooterText.scanned(snapshot.lastScan)
  }

  private func sourceRow(_ source: IndexingSourceRow) -> some View {
    HStack(spacing: 10) {
      VStack(alignment: .leading, spacing: 1) {
        Text(source.name).font(.ui(size: 13, weight: .semibold)).lineLimit(1)
        Text(detail(source)).font(.ui(size: 11)).foregroundStyle(MyraColor.text2).lineLimit(1)
      }
      Spacer(minLength: 6)
      switch source.state {
      case .indexed: StatusPill(text: "Indexed", style: .ok)
      case .indexing(let fraction):
        StatusPill(
          text: fraction.map { "Indexing \(Int($0 * 100))%" } ?? "Indexing", style: .live)
      case .queued: StatusPill(text: "Queued")
      case .unreachable: StatusPill(text: "Unreachable", style: .warn)
      }
    }
    .padding(.horizontal, 10).padding(.vertical, 8)
  }

  private func detail(_ source: IndexingSourceRow) -> String {
    var parts: [String] = []
    if !source.host.isEmpty { parts.append(source.host) }
    if let titles = source.titles { parts.append("\(titles.formatted()) titles") }
    if let last = source.lastScan { parts.append(ShellFooterText.scanned(last)) }
    return parts.joined(separator: " · ")
  }
}
