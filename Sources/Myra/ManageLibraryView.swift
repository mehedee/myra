import SwiftUI

/// Manage Library: sources on the left, the folders of the chosen one on the right.
struct ManageLibraryView: View {
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var library: LibraryController
  @AppStorage(MyraAccent.defaultsKey) private var accent = MyraAccent.default
  @AppStorage(MyraTextSize.defaultsKey) private var textSize = MyraTextSize.standard.rawValue

  @State private var source: UUID?
  @State private var expanded: Set<String> = []
  @State private var selected: Set<String> = []
  @State private var search = ""
  @State private var filter = FolderFilter.all
  @State private var folders: [ManagedFolder] = []
  @State private var isLoading = true
  @State private var message: String?
  @State private var isTesting = false
  @State private var addingProvider = false
  @State private var editing: Category?
  @State private var confirmRescan = false
  @State private var removingSource = false
  /// Folders waiting for the user to confirm that they leave the library.
  @State private var removing: [ManagedFolder] = []

  private var root: GlobalSearchRoot? {
    coordinator.searchRoots.first { $0.id == source }
  }
  private var chosen: [ManagedFolder] { folders.filter { selected.contains($0.id) } }

  /// The list is worked out again when any of these change.
  private struct ListKey: Equatable {
    var source: UUID?
    var exclusions: [URL]?
    var rows: Int
    var checked: Date?
    var revision: Int
    var overrides: [String: IndexSchedule]
    var expanded: Set<String>
    var search: String
    var filter: FolderFilter
  }
  @State private var revision = 0

  private var key: ListKey {
    ListKey(
      source: source, exclusions: root?.exclusions, rows: library.folderRows.count,
      checked: library.lastRefresh, revision: revision, overrides: library.policies.overrides,
      expanded: expanded, search: search, filter: filter)
  }

  var body: some View {
    HStack(spacing: 0) {
      sourceList.frame(width: 232)
      Group {
        if let root { pane(root) } else { noSource }
      }
      .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
    .id(textSize)
    .foregroundStyle(MyraColor.text)
    .background {
      Button("Close") { NSApp.keyWindow?.performClose(nil) }
        .keyboardShortcut(.cancelAction).opacity(0).accessibilityHidden(true)
    }
    .glassWindow(MyraGlass.settingsKey)
    .environment(\.myraAccent, accent)
    .tint(accent.color)
    .onAppear { if source == nil { source = coordinator.searchRoots.first?.id } }
    .onChange(of: coordinator.categories.map(\.id)) { _, ids in
      if source.map(ids.contains) != true { source = ids.first }
    }
    .task(id: source) {
      selected = []
      expanded = []
      folders = []
      message = nil
      isLoading = true
      await library.manage(source)
      guard !Task.isCancelled else { return }
      if let root { expanded = [IndexScope(root: root, folder: root.url).id] }
      isLoading = false
    }
    .onReceive(library.$folderRows) { _ in revision += 1 }
    .task(id: key) { await list() }
    .onDisappear {
      source = nil
      Task { await library.manage(nil) }
    }
    .sheet(isPresented: $addingProvider) { ProviderPicker(coordinator: coordinator) }
    .sheet(item: $editing) { category in
      CategoryEditorSheet(
        title: "Edit Source", initialName: category.name, initialURL: category.rootURLString,
        note: "Changing the address also clears the list of folders that are not indexed."
      ) { name, url in
        try await coordinator.changeCategory(category, name: name, urlText: url)
        return true
      }
    }
  }

  private func list() async {
    guard let root else {
      folders = []
      return
    }
    let listing = FolderListing(
      root: root, rows: library.folderRows, children: library.folderChildren,
      failed: library.failedFolders, policies: library.policies)
    let (expanded, search, filter) = (expanded, search, filter)
    if !search.isEmpty {
      try? await Task.sleep(for: .milliseconds(150))
      if Task.isCancelled { return }
    }
    let result = await Task.detached(priority: .userInitiated) {
      listing.visible(expanded: expanded, search: search, filter: filter)
    }.value
    guard !Task.isCancelled else { return }
    folders = result
    selected.formIntersection(result.map(\.id))
  }

  // MARK: - Sources

  private var sourceList: some View {
    VStack(alignment: .leading, spacing: 4) {
      Text("Sources").font(.ui(size: 12, weight: .semibold)).foregroundStyle(MyraColor.text2)
        .padding(.leading, 10).padding(.bottom, 2).accessibilityAddTraits(.isHeader)
      ScrollView {
        VStack(spacing: 2) {
          ForEach(coordinator.searchRoots) { root in sourceRow(root) }
        }
      }
      Button("Add a Provider…") { addingProvider = true }
        .buttonStyle(MyraButtonStyle()).padding(.leading, 8)
    }
    .padding(12)
  }

  private func sourceRow(_ root: GlobalSearchRoot) -> some View {
    let status = library.sources.first { $0.id == root.id }
    let failed = status?.state == .failed
    let isSelected = source == root.id
    return Button {
      source = root.id
    } label: {
      HStack(spacing: 8) {
        VStack(alignment: .leading, spacing: 2) {
          Text(root.name).font(.ui(size: 13)).lineLimit(1)
          Text(Self.describe(status)).font(.ui(size: 11)).foregroundStyle(MyraColor.text2)
            .lineLimit(2)
        }
        Spacer(minLength: 4)
        if failed {
          Image(systemName: "exclamationmark.triangle").foregroundStyle(MyraColor.text)
            .accessibilityLabel("Problem")
        }
      }
      .padding(.horizontal, 10).padding(.vertical, 6)
      .background(isSelected ? MyraColor.fill2 : .clear, in: RoundedRectangle(cornerRadius: 8))
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .help(root.url.absoluteString)
    .accessibilityAddTraits(isSelected ? .isSelected : [])
  }

  static func describe(_ status: SourceIndexStatus?) -> String {
    guard let status else { return "Not yet checked" }
    let videos = "\(status.videosFound.formatted()) videos"
    switch status.state {
    case .notScanned: return "Not yet checked"
    case .queued: return "Waiting"
    case .indexing: return "Checking, " + videos
    case .ok: return videos
    case .failed:
      guard let since = status.lastProblem else { return videos + ", not reachable" }
      return "Problem on " + since.formatted(date: .abbreviated, time: .omitted) + ", " + videos
    }
  }

  private var noSource: some View {
    ContentUnavailableView {
      Label("No sources", systemImage: "server.rack")
    } description: {
      Text("Add a provider to build your library.")
    } actions: {
      Button("Add a Provider…") { addingProvider = true }
        .buttonStyle(MyraButtonStyle(prominent: true))
    }
  }

  // MARK: - Folders

  private func pane(_ root: GlobalSearchRoot) -> some View {
    VStack(alignment: .leading, spacing: 12) {
      HStack(spacing: 8) {
        VStack(alignment: .leading, spacing: 2) {
          Text(root.name).font(.display(18)).lineLimit(1).accessibilityAddTraits(.isHeader)
          Text(root.url.absoluteString).font(.ui(size: 11)).foregroundStyle(MyraColor.text2)
            .lineLimit(1).truncationMode(.middle).textSelection(.enabled)
        }
        Spacer()
        if isTesting { ProgressView().controlSize(.small) }
        Button("Test") { test(root) }.disabled(isTesting)
        Button("Edit…") { editing = coordinator.categories.first { $0.id == root.id } }
        Button("Remove Source…", role: .destructive) { removingSource = true }
      }
      .buttonStyle(MyraButtonStyle())
      if let error = library.sources.first(where: { $0.id == root.id && $0.state == .failed })?
        .lastError
      {
        Text("\(error) Its titles are kept.").font(.ui(size: 12))
          .fixedSize(horizontal: false, vertical: true)
      }
      HStack(spacing: 10) {
        TextField("Find a folder", text: $search).textFieldStyle(.roundedBorder)
          .frame(maxWidth: 260).accessibilityIdentifier("manage.search")
        SegmentedControl(
          options: FolderFilter.allCases.map { SegmentOption(value: $0, title: $0.title) },
          selection: $filter
        )
        .accessibilityLabel("Show folders")
        Spacer()
      }
      table
      if let message {
        Text(message).font(.ui(size: 12)).fixedSize(horizontal: false, vertical: true)
          .accessibilityIdentifier("manage.message")
      }
      footer
    }
    .padding(18)
    .confirmationDialog("Fully rescan the selected folders?", isPresented: $confirmRescan) {
      Button("Full Rescan") { check(full: true) }
    } message: {
      Text(
        "This reads every folder again, also those set to Manual only, and can take a long time. Your library stays available."
      )
    }
    .confirmationDialog(
      removing.count == 1
        ? "Remove “\(removing[0].name)” from the library?"
        : "Remove \(removing.count) folders from the library?",
      isPresented: Binding(get: { !removing.isEmpty }, set: { if !$0 { removing = [] } })
    ) {
      Button("Remove", role: .destructive) { [removing] in exclude(removing, in: root) }
    } message: {
      Text(
        "Their titles disappear from Myra and the folders are no longer indexed. A running check stops first. Nothing is deleted on the server."
      )
    }
    .confirmationDialog("Remove “\(root.name)”?", isPresented: $removingSource) {
      Button("Remove Source", role: .destructive) {
        if let category = coordinator.categories.first(where: { $0.id == root.id }) {
          coordinator.deleteCategory(category)
        }
      }
    } message: {
      Text(
        "Its titles disappear from Myra. Watched titles and downloads are kept. Nothing is deleted on the server."
      )
    }
  }

  private var table: some View {
    let shape = RoundedRectangle(cornerRadius: SettingsMetrics.groupRadius, style: .continuous)
    return VStack(spacing: 0) {
      HStack(spacing: 10) {
        Toggle(
          "Select all",
          isOn: Binding(
            get: { !folders.isEmpty && folders.allSatisfy { selected.contains($0.id) } },
            set: { selected = $0 ? Set(folders.map(\.id)) : [] })
        )
        .toggleStyle(.checkbox).labelsHidden().disabled(folders.isEmpty)
        Text("Folder").frame(maxWidth: .infinity, alignment: .leading)
        Text("Videos").frame(width: 70, alignment: .trailing)
        Text("Last checked").frame(width: 105, alignment: .leading)
        Text("Schedule").frame(width: 205, alignment: .leading)
      }
      .font(.ui(size: 11, weight: .semibold)).foregroundStyle(MyraColor.text2)
      .padding(.horizontal, 12).padding(.vertical, 7)
      Rectangle().fill(MyraColor.line).frame(height: 1)
      if folders.isEmpty {
        Group {
          if isLoading { ProgressView() } else { Text("No folders match") }
        }
        .font(.ui(size: 13)).foregroundStyle(MyraColor.text2)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
      } else {
        ScrollView {
          LazyVStack(spacing: 0) { ForEach(folders) { row($0) } }
        }
      }
    }
    .background(MyraColor.content.opacity(0.5), in: shape)
    .clipShape(shape)
    .overlay(shape.stroke(MyraColor.line, lineWidth: 1))
  }

  private func row(_ folder: ManagedFolder) -> some View {
    HStack(spacing: 10) {
      Toggle(
        "Select \(folder.name)",
        isOn: Binding(
          get: { selected.contains(folder.id) },
          set: { if $0 { selected.insert(folder.id) } else { selected.remove(folder.id) } })
      )
      .toggleStyle(.checkbox).labelsHidden()
      HStack(spacing: 6) {
        Button {
          if expanded.remove(folder.id) == nil { expanded.insert(folder.id) }
        } label: {
          Image(systemName: "chevron.right").font(.ui(size: 10, weight: .semibold))
            .rotationEffect(.degrees(expanded.contains(folder.id) ? 90 : 0))
            .frame(width: 16, height: 20).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .opacity(folder.hasChildren ? 1 : 0).disabled(!folder.hasChildren)
        .accessibilityHidden(!folder.hasChildren)
        .accessibilityLabel("Folders in \(folder.name)")
        .accessibilityValue(expanded.contains(folder.id) ? "Open" : "Closed")
        VStack(alignment: .leading, spacing: 1) {
          Text(folder.name).lineLimit(1).truncationMode(.middle)
          if !folder.path.isEmpty, filter != .all || !search.isEmpty {
            Text(folder.path).font(.ui(size: 11)).foregroundStyle(MyraColor.text2).lineLimit(1)
              .truncationMode(.middle)
          }
        }
        if folder.hasProblem {
          StatusPill(text: "Could not read", style: .warn)
        } else if folder.isDue {
          StatusPill(text: "Due", style: .neutral)
        }
      }
      .padding(.leading, CGFloat(folder.depth) * 18)
      .frame(maxWidth: .infinity, alignment: .leading)
      .help(folder.scope.folder.absoluteString)
      Text(folder.indexing == .indexed ? folder.files.formatted() : "")
        .monospacedDigit().foregroundStyle(MyraColor.text2).frame(width: 70, alignment: .trailing)
      Text(
        folder.indexing == .indexed
          ? folder.checked?.formatted(date: .abbreviated, time: .omitted) ?? "Never" : ""
      )
      .help(folder.checked?.formatted(date: .complete, time: .shortened) ?? "")
      .font(.ui(size: 11)).foregroundStyle(MyraColor.text2).frame(width: 105, alignment: .leading)
      schedule(folder).frame(width: 205, alignment: .leading)
    }
    .font(.ui(size: 13))
    .padding(.horizontal, 12).padding(.vertical, 4)
    .background(selected.contains(folder.id) ? MyraColor.fill2 : .clear)
  }

  private enum Choice: Hashable {
    case parent, notIndexed
    case schedule(IndexSchedule)
  }

  @ViewBuilder private func schedule(_ folder: ManagedFolder) -> some View {
    if folder.indexing == .excludedByParent {
      Text("Not indexed (parent)").font(.ui(size: 12)).foregroundStyle(MyraColor.text2)
        .help("Change this from the folder above it")
    } else {
      Picker(
        "Schedule for \(folder.name)",
        selection: Binding<Choice>(
          get: {
            if folder.indexing == .excluded { return .notIndexed }
            return folder.schedule.map(Choice.schedule) ?? .parent
          },
          set: { choose($0, for: [folder]) })
      ) {
        Text(
          folder.isRoot
            ? "Standard (\(folder.parentSchedule.rawValue))"
            : "Same as parent (\(folder.parentSchedule.rawValue))"
        ).tag(Choice.parent)
        ForEach(IndexSchedule.allCases, id: \.self) { Text($0.rawValue).tag(Choice.schedule($0)) }
        if !folder.isRoot { Text("Do not index").tag(Choice.notIndexed) }
      }
      .labelsHidden()
    }
  }

  // MARK: - Actions

  private var footer: some View {
    HStack(spacing: 8) {
      if library.isRefreshing {
        ProgressView().controlSize(.small).opacity(library.isPaused ? 0 : 1)
        Text("\(library.statusTitle). \(library.statusDetail)").lineLimit(1)
        Spacer()
        Button(library.isPaused ? "Resume" : "Pause") { library.isPaused.toggle() }
          .help("Pause takes effect after the folders being read now")
        Button("Cancel") { library.cancel() }
      } else if chosen.isEmpty {
        Text(library.errorMessage ?? lastChecked).lineLimit(2)
        Spacer()
        Button("Check Due Folders") { library.refreshDue() }
          .buttonStyle(MyraButtonStyle(prominent: true))
          .help("Checks the folders of every source whose schedule is due")
      } else {
        Text("\(chosen.count) selected").fontWeight(.semibold)
        Spacer()
        Menu("Set Schedule") {
          Button("Same as parent") { choose(.parent, for: chosen) }
          ForEach(IndexSchedule.allCases, id: \.self) { value in
            Button(value.rawValue) { choose(.schedule(value), for: chosen) }
          }
        }
        .fixedSize()
        Button("Remove from Library…", role: .destructive) { removing = removable }
          .disabled(removable.isEmpty || chosen.contains(where: \.isRoot))
          .help(
            chosen.contains(where: \.isRoot)
              ? "Use Remove Source to remove a whole source"
              : "Takes the folders out of Myra. Nothing is deleted on the server.")
        Button("Full Rescan…") { confirmRescan = true }.disabled(checkable.isEmpty)
        Button("Check Now") { check(full: false) }
          .buttonStyle(MyraButtonStyle(prominent: true)).disabled(checkable.isEmpty)
      }
    }
    .buttonStyle(MyraButtonStyle())
    .font(.ui(size: 12))
    .frame(minHeight: 30)
  }

  private var lastChecked: String {
    library.lastRefresh.map {
      "Last checked " + $0.formatted(date: .abbreviated, time: .shortened)
    } ?? "Not yet checked"
  }
  private var checkable: [ManagedFolder] { chosen.filter { $0.indexing == .indexed } }
  private var removable: [ManagedFolder] { checkable.filter { !$0.isRoot } }

  private func check(full: Bool) {
    message = nil
    library.refreshSelected(IndexScope.compact(checkable.map(\.scope)), full: full)
    selected = []
  }

  private func choose(_ choice: Choice, for folders: [ManagedFolder]) {
    guard choice != .notIndexed else {
      removing = folders.filter { $0.indexing == .indexed && !$0.isRoot }
      return
    }
    let schedule: IndexSchedule? = if case .schedule(let value) = choice { value } else { nil }
    let returning = folders.filter { $0.indexing == .excluded }
    let changed = folders.filter { $0.indexing != .excludedByParent }
    Task {
      do {
        if let source, !returning.isEmpty {
          try await coordinator.setExcluded(
            false, folders: returning.map(\.scope.folder), source: source)
        }
        for folder in changed { library.setSchedule(schedule, scope: folder.scope) }
        if !returning.isEmpty {
          selected = Set(returning.map(\.id))
          message =
            "Indexed again from the next check of the folder above. Choose Check Now to add the titles now."
        }
      } catch { message = "Nothing was changed. \(error.localizedDescription)" }
    }
  }

  private func exclude(_ folders: [ManagedFolder], in root: GlobalSearchRoot) {
    message = "Removing…"
    selected = []
    Task {
      do {
        try await coordinator.setExcluded(
          true, folders: folders.map(\.scope.folder), source: root.id)
        message =
          "Removed \(folders.count == 1 ? "“\(folders[0].name)”" : "\(folders.count) folders"). Choose Not indexed to bring one back."
      } catch { message = "Nothing was removed. \(error.localizedDescription)" }
    }
  }

  private func test(_ root: GlobalSearchRoot) {
    isTesting = true
    message = nil
    Task {
      do {
        try await coordinator.testSource(root)
        message = "“\(root.name)” answers."
      } catch { message = "“\(root.name)” did not answer. \(error.localizedDescription)" }
      isTesting = false
    }
  }
}
