import SwiftUI

/// Settings > Data: backups with keep and delete, what Myra stores, and moving or resetting.
struct DataSettingsSection: View {
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var backups: LibraryBackupService

  /// Every action here that cannot simply be switched back asks first.
  private enum Question: Identifiable {
    case restore(BackupRecord)
    case delete(BackupRecord)
    case deleteOld([BackupRecord])
    case deleteAll([BackupRecord])
    case temporary, artwork, history, reset

    var id: String { title }
    var title: String {
      switch self {
      case .restore: "Restore watched titles and preferences?"
      case .delete: "Delete this backup?"
      case .deleteOld: "Delete backups older than 7 days?"
      case .deleteAll: "Delete all backups?"
      case .temporary: "Clear temporary files?"
      case .artwork: "Clear artwork?"
      case .history: "Clear watch history?"
      case .reset: "Reset settings?"
      }
    }
    var button: String {
      switch self {
      case .restore: "Restore"
      case .delete, .deleteOld: "Delete"
      case .deleteAll: "Delete All"
      case .temporary, .artwork: "Clear"
      case .history: "Clear History"
      case .reset: "Reset"
      }
    }
    var isDestructive: Bool { if case .restore = self { false } else { true } }
    var message: String {
      switch self {
      case .restore(let record):
        "This uses the backup from \(Self.date(record)). Your current state is kept, so you can undo it. Playback positions and the library index do not change."
      case .delete(let record):
        "The backup from \(Self.date(record)) is deleted. This cannot be undone."
      case .deleteOld(let records):
        "\(records.count) backup\(records.count == 1 ? " is" : "s are") deleted. This cannot be undone. Backups you marked Keep stay."
      case .deleteAll(let records):
        "\(records.count) backup\(records.count == 1 ? " is" : "s are") deleted. This cannot be undone. It includes backups you marked Keep."
      case .temporary: "Your library, settings, backups and keys are kept."
      case .artwork: "Posters download again when you see them."
      case .history:
        "Removes watched marks and playback positions. Ratings, notes, the watchlist and collections are kept. Myra saves a backup first. Restoring it brings back watched marks, but not playback positions."
      case .reset:
        "Settings return to how Myra starts out. This cannot be undone. Your library, history, sources, schedules, download folder, backups and keys are kept. Myra saves a library backup first."
      }
    }
    private static func date(_ record: BackupRecord) -> String {
      record.createdAt.formatted(date: .abbreviated, time: .shortened)
    }
  }

  @State private var question: Question?
  @State private var transferring = false
  @State private var actionMessage: String?

  private var old: [BackupRecord] { BackupRetention.olderThan(days: 7, backups.records) }

  var body: some View {
    SettingsGroup(title: "Backups") {
      SettingsToggleRow(
        title: "Back up every day",
        detail: "While Myra is open. Your video files are never touched.",
        isOn: Binding(get: { backups.dailyEnabled }, set: { backups.dailyEnabled = $0 }))
      SettingsRow(title: "Keep", detail: "The oldest are removed first") {
        SettingsSelect(
          title: "Backups to keep",
          selection: Binding(get: { backups.keep }, set: { backups.keep = $0 }),
          options: BackupRetention.keepChoices.map {
            SettingsOption(value: $0, title: "\($0) backups")
          })
      }
      SettingsRow(
        title: "Last backup",
        detail: backups.records.first?.createdAt.formatted(date: .abbreviated, time: .shortened)
          ?? "None yet"
      ) {
        Button("Back Up Now") { Task { await backups.backUpNow() } }
          .buttonStyle(MyraButtonStyle(prominent: true))
          .disabled(backups.isWorking)
      }
      if let message = backups.message { SettingsInlineMessage(text: message) }
    }
    .task {
      backups.refresh()
      await backups.refreshStorage()
    }
    .confirmationDialog(
      question?.title ?? "",
      isPresented: Binding(get: { question != nil }, set: { if !$0 { question = nil } }),
      presenting: question
    ) { question in
      Button(question.button, role: question.isDestructive ? .destructive : nil) {
        perform(question)
      }
    } message: {
      Text($0.message)
    }
    .sheet(isPresented: $transferring) {
      EntertainmentTransferView(coordinator: coordinator, store: coordinator.entertainment)
    }
    savedBackups
    storage
    SettingsGroup(title: "Move or reset") {
      SettingsRow(
        title: "Export or import", detail: "Sources, watched titles, ratings, notes and preferences"
      ) {
        Button("Export or Import…") { transferring = true }.buttonStyle(MyraButtonStyle())
      }
      SettingsRow(title: "Clear watch history") {
        Button("Clear…", role: .destructive) { question = .history }
          .buttonStyle(MyraButtonStyle()).disabled(backups.isWorking)
          .accessibilityLabel("Clear watch history")
      }
      SettingsRow(
        title: "Reset settings", detail: "Library, history, sources, backups and keys are kept"
      ) {
        Button("Reset…", role: .destructive) { question = .reset }
          .buttonStyle(MyraButtonStyle()).disabled(backups.isWorking)
          .accessibilityLabel("Reset settings")
      }
      if let actionMessage { SettingsInlineMessage(text: actionMessage) }
    }
  }

  private var savedBackups: some View {
    SettingsGroup(
      title: "Saved backups",
      note:
        "Restore brings back watched titles and preferences, and you can undo it. A kept backup is never removed automatically."
    ) {
      if backups.records.isEmpty {
        SettingsRow(title: "No backups yet", detail: "Myra makes one each day") { EmptyView() }
      }
      ForEach(backups.records.prefix(3)) { row($0) }
      if backups.records.count > 3 {
        SettingsDisclosure(
          title: "Older backups", detail: "\(backups.records.count - 3) more"
        ) {
          ForEach(backups.records.dropFirst(3)) { row($0) }
        }
      }
      if !backups.records.isEmpty {
        SettingsRow(
          title: "Delete several",
          detail:
            "\(backups.records.count) backup\(backups.records.count == 1 ? "" : "s"), \(old.count) older than 7 days"
        ) {
          HStack(spacing: 6) {
            Button("Delete Older…", role: .destructive) { question = .deleteOld(old) }
              .buttonStyle(MyraButtonStyle()).disabled(old.isEmpty || backups.isWorking)
              .accessibilityLabel("Delete backups older than 7 days")
            Button("Delete All…", role: .destructive) { question = .deleteAll(backups.records) }
              .buttonStyle(MyraButtonStyle()).disabled(backups.isWorking)
              .accessibilityLabel("Delete all backups")
          }
        }
      }
      if backups.rollbackAvailable {
        SettingsRow(title: "Undo last restore", detail: "Returns to the state before it") {
          Button("Undo") { Task { await backups.undoLastRestore() } }
            .buttonStyle(MyraButtonStyle()).disabled(backups.isWorking)
        }
      }
    }
  }

  private func row(_ record: BackupRecord) -> some View {
    let date = record.createdAt.formatted(date: .abbreviated, time: .shortened)
    return SettingsRow(
      title: date,
      detail: "\(record.manifest.kind.title) · \(StorageSummary.formatted(record.bytes))"
    ) {
      HStack(spacing: 6) {
        Button("Restore…") { question = .restore(record) }
          .buttonStyle(MyraButtonStyle()).disabled(!record.manifest.hasPersonal)
          .accessibilityLabel("Restore the backup from \(date)")
        Button {
          backups.setKept(!record.isKept, record)
        } label: {
          Label(record.isKept ? "Kept" : "Keep", systemImage: record.isKept ? "pin.fill" : "pin")
        }
        .buttonStyle(MyraButtonStyle())
        .help(record.isKept ? "Let Myra remove it automatically" : "Never remove it automatically")
        .accessibilityLabel("Keep the backup from \(date)")
        .accessibilityValue(record.isKept ? "On" : "Off")
        Button("Delete…", role: .destructive) { question = .delete(record) }
          .buttonStyle(MyraButtonStyle())
          .accessibilityLabel("Delete the backup from \(date)")
      }
      .disabled(backups.isWorking)
    }
  }

  private var storage: some View {
    SettingsGroup(title: "Storage") {
      if let storage = backups.storage {
        StorageBar(storage: storage)
        SettingsRow(
          title: "Temporary files", detail: "Your library, settings, backups and keys are kept"
        ) {
          Button("Clear \(StorageSummary.formatted(storage.reclaimableBytes))…") {
            question = .temporary
          }
          .buttonStyle(MyraButtonStyle())
          .disabled(storage.reclaimableBytes == 0 || backups.isWorking)
        }
        SettingsRow(title: "Artwork", detail: "Posters download again when you see them") {
          Button("Clear \(StorageSummary.formatted(storage.artworkBytes))…") { question = .artwork }
            .buttonStyle(MyraButtonStyle())
            .disabled(storage.artworkBytes == 0 || backups.isWorking)
        }
      } else {
        SettingsRow(title: "Measuring storage…") { ProgressView().controlSize(.small) }
      }
    }
  }

  private func perform(_ question: Question) {
    Task {
      switch question {
      case .restore(let record): await backups.restore(record)
      case .delete(let record): await backups.delete([record])
      case .deleteOld(let records), .deleteAll(let records): await backups.delete(records)
      case .temporary: await backups.cleanUp()
      case .artwork: await backups.clearArtwork()
      case .history: actionMessage = await coordinator.clearWatchHistory()
      case .reset: actionMessage = await coordinator.resetSettings()
      }
    }
  }
}

/// One total with a bar and a key for what it is made of.
private struct StorageBar: View {
  let storage: StorageSummary

  private var parts: [(name: String, bytes: Int64, color: Color)] {
    [
      ("Library index", storage.libraryIndexBytes, .purple),
      ("Backups", storage.backupBytes, .blue), ("Artwork", storage.artworkBytes, .green),
      ("Temporary", storage.reclaimableBytes, .orange),
    ]
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 8) {
      Text("\(StorageSummary.formatted(storage.totalBytes)) used by Myra").font(.ui(size: 13))
      GeometryReader { space in
        HStack(spacing: 0) {
          ForEach(parts, id: \.name) { part in
            Rectangle().fill(part.color)
              .frame(
                width: space.size.width * StorageSummary.share(part.bytes, of: storage.totalBytes))
          }
        }
      }
      .frame(height: 8).background(MyraColor.fill2).clipShape(Capsule())
      .accessibilityHidden(true)
      HStack(spacing: 14) {
        ForEach(parts, id: \.name) { part in
          HStack(spacing: 5) {
            Circle().fill(part.color).frame(width: 7, height: 7)
            Text("\(part.name) \(StorageSummary.formatted(part.bytes))")
          }
        }
      }
      .font(.ui(size: 11)).foregroundStyle(MyraColor.text2)
    }
    .padding(12)
    .frame(maxWidth: .infinity, alignment: .leading)
    .accessibilityElement(children: .combine)
  }
}
