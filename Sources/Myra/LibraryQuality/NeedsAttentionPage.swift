import SwiftUI

/// Actions the shell's header pill can request from the page that is showing.
enum ShellPageAction: Equatable {
  case newCollection, acceptConfident
}

/// Needs Attention: unmatched files, wrong matches, missing posters and duplicates, each with the
/// action that resolves it. Accepting saves a correction; no file is renamed, moved or deleted.
struct NeedsAttentionPage: View {
  @ObservedObject var store: EntertainmentStore
  @Binding var pageAction: ShellPageAction?

  @State private var items: [AttentionItem] = []
  @State private var tab: AttentionKind = .unmatched
  @State private var fixing: AttentionItem?
  @State private var analysed = false
  @State private var notice: String?

  private var visible: [AttentionItem] { items.filter { $0.kind == tab } }
  private var confident: [AttentionItem] { AttentionAnalysis.confidentItems(items) }

  var body: some View {
    // Read once: every row below compared itself with `visible.last`, which filtered all items.
    let rows = visible
    ScrollView {
      VStack(alignment: .leading, spacing: 12) {
        HStack {
          Picker("Kind", selection: $tab) {
            ForEach(AttentionKind.allCases) { kind in
              Text("\(kind.title) · \(items.filter { $0.kind == kind }.count)").tag(kind)
            }
          }
          .pickerStyle(.segmented)
          .labelsHidden()
          .frame(maxWidth: 560)
          Spacer()
          Text("\(items.count) items across all tabs")
            .font(.ui(size: 12)).foregroundStyle(MyraColor.text2)
        }
        .padding(.top, 14)

        if let notice {
          Text(notice).font(.ui(size: 12)).foregroundStyle(MyraColor.text2)
        }
        if !analysed || store.isPreparingCatalogue {
          ProgressView().frame(maxWidth: .infinity, minHeight: 220)
        } else if rows.isEmpty {
          ContentUnavailableView(
            "All clear", systemImage: "checkmark.circle",
            description: Text(
              tab == .unmatched
                ? "Titles appear here when a TMDB lookup finds no match."
                : "Nothing to fix in this tab.")
          )
          .frame(minHeight: 260)
        } else {
          // Lazy: a library without metadata can have tens of thousands of rows, and a row that
          // is off screen must not hold a view, layers and closures.
          LazyVStack(spacing: 0) {
            ForEach(rows) { item in
              AttentionRow(
                item: item,
                accept: { accept(item) },
                fix: { fixing = item },
                fetchPoster: { fetchPoster(item) },
                keepQuality: { quality in
                  store.setTitleQuality(titleID: item.titleID, quality: quality)
                })
              if item.id != rows.last?.id { Divider() }
            }
          }
          .background(MyraColor.content, in: RoundedRectangle(cornerRadius: 10))
          .overlay(RoundedRectangle(cornerRadius: 10).stroke(MyraColor.line, lineWidth: 1))
        }

        Text(
          "Accepting a match saves a correction for that title. Original files are never renamed or moved."
        )
        .font(.ui(size: 12)).foregroundStyle(MyraColor.text2)
        .padding(.bottom, 24)
      }
      .padding(.horizontal, HomeLayout.pageInset)
    }
    // A lookup without a match changes no title, so it does not raise the revision.
    .task(id: [store.projectionRevision, store.unmatchedIDs.count]) { await reanalyse() }
    .onChange(of: pageAction) { _, action in
      guard let action else { return }
      pageAction = nil
      if action == .acceptConfident { acceptAllConfident() }
    }
    .sheet(item: $fixing) { item in
      FixMatchSheet(item: item, store: store) { versionID, name in
        fixing = nil
        if let versionID { lookUp(versionID: versionID, name: name) }
      }
    }
  }

  private func reanalyse() async {
    let snapshot = store.catalogue
    let corrections = store.personal.matchCorrections
    let qualities = store.personal.titleQualities ?? [:]
    let unmatchedIDs = store.unmatchedIDs
    let result = await Task.detached(priority: .utility) {
      AttentionAnalysis.items(
        for: snapshot, unmatchedIDs: unmatchedIDs, corrections: corrections, qualities: qualities)
    }.value
    // A newer change has its own pass; an older answer must not replace it.
    guard !Task.isCancelled else { return }
    items = result
    analysed = true
  }

  private func accept(_ item: AttentionItem) {
    let batch = AttentionAnalysis.bulkCorrections(
      for: [item], in: store.catalogue, fileLimit: Self.bulkFileLimit)
    guard let versionID = batch.corrections.first?.versionID,
      store.correctMatches(batch.corrections) > 0
    else {
      notice = "\(item.displayName) was not saved. \(store.errorMessage ?? "")"
      return
    }
    lookUp(versionID: versionID, name: item.displayName)
  }

  /// Looks up the title that now holds this file, once the correction has regrouped the library.
  private func lookUp(versionID: String, name: String) {
    notice = "Accepted \(name). Looking up details…"
    Task {
      await store.reloadCatalogue()
      guard
        let title = store.catalogue.first(where: { $0.versions.contains { $0.id == versionID } })
      else { return }
      do {
        if title.metadata == nil { _ = try await store.fetchDetails(titleID: title.id) }
        notice = "Accepted \(name)."
      } catch {
        notice = "Accepted \(name), but no details were added. \(error.localizedDescription)"
      }
    }
  }

  private func fetchPoster(_ item: AttentionItem) {
    notice = "Looking for a poster for \(item.displayName)…"
    Task {
      do {
        let metadata = try await store.fetchDetails(titleID: item.titleID)
        notice =
          metadata?.posterURL == nil
          ? "TMDB has no poster for \(item.displayName)." : "Added a poster for \(item.displayName)."
      } catch {
        notice = "No poster for \(item.displayName). \(error.localizedDescription)"
      }
    }
  }

  /// shortcut: 5,000 files per press, as every correction is kept in one JSON file that is
  /// rewritten on each personal change. Store corrections per title to lift it.
  private static let bulkFileLimit = 5_000

  private func acceptAllConfident() {
    let confident = confident
    guard !confident.isEmpty else {
      notice = "No confident matches to accept."
      return
    }
    let batch = AttentionAnalysis.bulkCorrections(
      for: confident, in: store.catalogue, fileLimit: Self.bulkFileLimit)
    guard store.correctMatches(batch.corrections) > 0 else {
      notice = "The matches were not saved. \(store.errorMessage ?? "")"
      return
    }
    let left = confident.count - batch.accepted
    notice =
      "Accepted \(batch.accepted) confident match\(batch.accepted == 1 ? "" : "es")."
      + (left > 0 ? " \(left) left: choose Accept All Confident again to continue." : "")
  }
}

private struct AttentionRow: View {
  let item: AttentionItem
  let accept: () -> Void
  let fix: () -> Void
  let fetchPoster: () -> Void
  let keepQuality: (String) -> Void

  private var symbol: String {
    item.kind == .duplicate ? "square.on.square" : "film"
  }

  var body: some View {
    HStack(alignment: .top, spacing: 12) {
      Image(systemName: symbol)
        .font(.ui(size: 16))
        .foregroundStyle(MyraColor.text2)
        .frame(width: 36, height: 36)
        .background(MyraColor.fill2, in: RoundedRectangle(cornerRadius: 6))
      VStack(alignment: .leading, spacing: 4) {
        Text(item.displayName).font(.ui(size: 13, weight: .semibold))
        Text(item.fileNames.joined(separator: " · "))
          .font(.ui(size: 11)).foregroundStyle(MyraColor.text2)
          .lineLimit(2).truncationMode(.middle)
        HStack(spacing: 8) {
          Text(item.sourceNames.joined(separator: ", "))
          if let guess = item.guess {
            Text("Best guess: \(guess.title)\(guess.year.map { " (\($0))" } ?? "")")
            Text("\(guess.confidence)% sure").foregroundStyle(
              item.isConfident ? MyraColor.text : .orange)
          }
        }
        .font(.ui(size: 11)).foregroundStyle(MyraColor.text2)
        Text(item.note).font(.ui(size: 11)).foregroundStyle(MyraColor.text2)
      }
      Spacer(minLength: 8)
      actions
    }
    .padding(12)
    .accessibilityElement(children: .combine)
  }

  @ViewBuilder private var actions: some View {
    switch item.kind {
    case .unmatched:
      HStack(spacing: 6) {
        if item.guess?.year != nil {
          Button("Accept", action: accept).buttonStyle(MyraButtonStyle(prominent: true))
        }
        Button("Choose…", action: fix).buttonStyle(MyraButtonStyle())
      }
    case .wrongMatch:
      Button("Choose…", action: fix).buttonStyle(MyraButtonStyle())
    case .missingPoster:
      Button("Fetch Poster", action: fetchPoster).buttonStyle(MyraButtonStyle())
    case .duplicate:
      Menu("Keep Best…") {
        ForEach(qualities, id: \.self) { quality in
          Button("Always use \(quality)") { keepQuality(quality) }
        }
        // Files without a quality in their name had an empty menu and could not be resolved.
        if qualities.isEmpty { Button("Keep the highest quality") { keepQuality("highest") } }
      }
      .fixedSize()
    }
  }

  private var qualities: [String] {
    Array(
      Set(
        item.fileNames.compactMap { name -> String? in
          let tokens = EntertainmentVersion.qualityTokens(in: name)
            .compactMap { SmartCollectionRules.resolution(of: $0) }
          return tokens.max { (Int($0.dropLast()) ?? 0) < (Int($1.dropLast()) ?? 0) }
        })
    ).sorted { (Int($0.dropLast()) ?? 0) > (Int($1.dropLast()) ?? 0) }
  }
}

/// Sets the title, year and type for every file of one title.
private struct FixMatchSheet: View {
  let item: AttentionItem
  @ObservedObject var store: EntertainmentStore
  /// Called with a corrected file and its new title, or nil when nothing was changed.
  let done: (String?, String) -> Void

  @State private var title: String
  @State private var year: String
  @State private var kind: EntertainmentKind
  @State private var message: String?

  init(item: AttentionItem, store: EntertainmentStore, done: @escaping (String?, String) -> Void) {
    self.item = item
    self.store = store
    self.done = done
    let guess = item.guess
    _title = State(initialValue: guess?.title ?? item.displayName)
    _year = State(initialValue: guess?.year ?? "")
    _kind = State(initialValue: guess?.kind ?? .movie)
  }

  private var versionIDs: [String] {
    store.catalogue.first { $0.id == item.titleID }?.versions.map(\.id) ?? []
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 14) {
      Text("Fix the match").font(.display(18))
      Text(item.fileNames.joined(separator: "\n"))
        .font(.ui(size: 10)).foregroundStyle(.secondary).lineLimit(4)
      Form {
        TextField("Title", text: $title)
        TextField("Year (optional)", text: $year)
        Picker("Type", selection: $kind) {
          Text("Movie").tag(EntertainmentKind.movie)
          Text("Series").tag(EntertainmentKind.series)
        }
      }
      if let message {
        Text(message).font(.ui(size: 10)).foregroundStyle(.orange)
      }
      HStack {
        Spacer()
        Button("Cancel") { done(nil, "") }.keyboardShortcut(.cancelAction)
        Button("Save") {
          let trimmedYear = year.trimmingCharacters(in: .whitespaces)
          let entries = versionIDs.map {
            (versionID: $0, title: title, year: trimmedYear.isEmpty ? nil : trimmedYear, kind: kind)
          }
          let applied = store.correctMatches(entries)
          if applied == 0 {
            message = "Not saved. Enter a title, and a four-digit year if you give one."
          } else {
            done(entries.first?.versionID, title)
          }
        }
        .keyboardShortcut(.defaultAction)
        .disabled(title.trimmingCharacters(in: .whitespaces).isEmpty)
      }
    }
    .padding(24)
    .frame(width: 480)
  }
}
