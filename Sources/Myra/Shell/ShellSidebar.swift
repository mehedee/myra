import SwiftUI

/// The sidebar: what to watch, then the library behind it, with counts and the index status.
/// Collapsed, it is a 78 pt rail of icons with badge dots and tooltips. The window's glass shows
/// through it, so the sidebar and the page are one surface.
struct ShellSidebar: View {
  @Binding var section: AppSection
  let collapsed: Bool
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var library: LibraryController
  @ObservedObject var entertainment: EntertainmentStore

  @State private var saved = 0
  @State private var showingIndex = false
  @AppStorage(MyraOptions.compactSidebarKey) private var compact = false
  @Environment(\.myraAccent) private var accent

  private static let watch: [AppSection] = [.home, .movies, .series, .watchlist, .collections]
  private static let libraryItems: [AppSection] = [
    .downloads, .sources, .attention, .insights,
  ]

  private var snapshot: IndexingSnapshot {
    IndexingSnapshot.make(
      library: library, catalogueCount: entertainment.catalogue.count,
      categories: coordinator.categories)
  }

  private func badge(_ item: AppSection) -> Int {
    switch item {
    case .watchlist: saved
    case .downloads: ShellBadges.downloads(coordinator.batches)
    case .sources: coordinator.categories.count
    default: 0
    }
  }

  var body: some View {
    VStack(alignment: collapsed ? .center : .leading, spacing: 2) {
      ScrollView {
        VStack(alignment: collapsed ? .center : .leading, spacing: 2) {
          group("Watch", first: true)
          ForEach(Self.watch) { navItem($0) }
          group("Library", first: false)
          ForEach(Self.libraryItems) { navItem($0) }
        }
      }
      .scrollIndicators(.never)
      .scrollBounceBehavior(.basedOnSize)
      footer
    }
    .padding(.horizontal, 10)
    // The window buttons sit in the sidebar's top row.
    .padding(.top, 46)
    .padding(.bottom, 10)
    .frame(width: collapsed ? SidebarState.railWidth : SidebarState.expandedWidth)
    .frame(maxHeight: .infinity)
    .overlay(alignment: .top) { WindowDragArea().frame(height: 46) }
    // Counted once per change: the whole catalogue is searched for saved titles.
    .onChange(of: entertainment.projectionRevision, initial: true) { _, _ in
      saved = WatchlistStore.badgeCount(
        in: entertainment.catalogue, saved: entertainment.personal.watchlist)
    }
  }

  private func navItem(_ item: AppSection) -> some View {
    let selected = section == item
    let badge = badge(item)
    return Button {
      section = item
    } label: {
      Group {
        if collapsed {
          Image(systemName: item.icon)
            .font(.ui(size: 16))
            .foregroundStyle(selected ? accent.color : MyraColor.text)
            .frame(maxWidth: .infinity, minHeight: compact ? 30 : 36)
            .overlay(alignment: .topTrailing) {
              // The number of sources is a fact, not something waiting, so it gets no dot.
              if badge > 0, item != .sources {
                Circle().fill(accent.color).frame(width: 7, height: 7)
                  .padding(.top, 6).padding(.trailing, 13)
              }
            }
        } else {
          HStack(spacing: 10) {
            Image(systemName: item.icon)
              .font(.ui(size: 14))
              .frame(width: 18)
              .foregroundStyle(selected ? accent.color : MyraColor.text)
            Text(item.title).lineLimit(1)
            Spacer(minLength: 0)
            if badge > 0 {
              Text(badge.formatted()).font(.ui(size: 12)).foregroundStyle(MyraColor.text2)
                .monospacedDigit()
            }
          }
          .padding(.horizontal, 10)
          .frame(height: compact ? 27 : 33)
        }
      }
      .font(.ui(size: 13, weight: selected ? .semibold : .regular))
      .frame(maxWidth: .infinity, alignment: .leading)
      .background(selected ? MyraColor.fill2 : .clear, in: RoundedRectangle(cornerRadius: 8))
      .contentShape(RoundedRectangle(cornerRadius: 8))
    }
    .buttonStyle(.plain)
    .help(collapsed ? (badge > 0 ? "\(item.title) · \(badge)" : item.title) : "")
    .accessibilityLabel(badge > 0 ? "\(item.title), \(badge)" : item.title)
    .accessibilityAddTraits(selected ? .isSelected : [])
    .accessibilityIdentifier("sidebar.\(item.rawValue)")
  }

  @ViewBuilder private func group(_ title: String, first: Bool) -> some View {
    if collapsed {
      if !first {
        Rectangle().fill(MyraColor.line).frame(height: 1)
          .padding(.horizontal, 8).padding(.vertical, 8)
      }
    } else {
      Text(title)
        .font(.ui(size: 12, weight: .medium))
        .foregroundStyle(MyraColor.text2)
        .padding(.leading, 10).padding(.top, first ? 8 : 18).padding(.bottom, 5)
        .accessibilityAddTraits(.isHeader)
    }
  }

  // MARK: Index status

  private var hasProblem: Bool {
    !library.isRefreshing && (library.errorMessage != nil || !library.failures.isEmpty)
  }
  private var statusTitle: String {
    if snapshot.isRunning {
      return snapshot.isPaused ? "Indexing paused" : "Indexing library"
    }
    if library.errorMessage != nil { return "Index needs attention" }
    if !library.failures.isEmpty {
      return "\(library.failures.count) source\(library.failures.count == 1 ? "" : "s") unavailable"
    }
    return "Library up to date"
  }
  private var statusDetail: String {
    if snapshot.isRunning {
      return
        "\(snapshot.videosFound.formatted()) videos · source \(max(snapshot.currentSource, 1)) of \(max(snapshot.sourceCount, 1))"
    }
    let sources = coordinator.categories.count
    return
      "\(library.libraryTotal.formatted()) videos · \(sources) source\(sources == 1 ? "" : "s")"
  }

  /// One line of status. Pressing it opens the sources, Refresh, Pause and the index folders.
  private var footer: some View {
    Button {
      showingIndex = true
    } label: {
      HStack(spacing: 10) {
        if snapshot.isRunning && !snapshot.isPaused {
          ProgressView().controlSize(.mini).frame(width: 10)
        } else {
          Circle()
            .fill(hasProblem || snapshot.isPaused ? Color.orange : Color.green)
            .frame(width: 7, height: 7).frame(width: 10)
        }
        if !collapsed {
          VStack(alignment: .leading, spacing: 2) {
            Text(statusTitle).font(.ui(size: 12, weight: .semibold))
            Text(statusDetail).font(.ui(size: 12)).foregroundStyle(MyraColor.text2)
              .monospacedDigit()
          }
          .lineLimit(1)
          Spacer(minLength: 0)
        }
      }
      .padding(.horizontal, collapsed ? 0 : 9)
      .frame(maxWidth: .infinity, minHeight: 46)
      .contentShape(RoundedRectangle(cornerRadius: 8))
    }
    .buttonStyle(.plain)
    .help(library.errorMessage ?? statusTitle)
    .accessibilityLabel("\(statusTitle), \(statusDetail)")
    .accessibilityHint("Shows sources and index controls")
    .accessibilityIdentifier("sidebar.index")
    .popover(isPresented: $showingIndex, arrowEdge: .trailing) {
      VStack(alignment: .leading, spacing: 0) {
        IndexingPopover(
          snapshot: snapshot,
          actions: .make(library: library) { coordinator.refreshLibraryIndex() },
          manage: { library.showIndexManagement = true }
        ) { showingIndex = false }
        if !library.isRefreshing {
          ForEach(library.failures) { failure in
            Text("\(failure.categoryName): \(failure.summary)")
              .font(.ui(size: 12)).foregroundStyle(.orange)
              .padding(.horizontal, 14).padding(.bottom, 8)
          }
          if let error = library.errorMessage {
            Text(error).font(.ui(size: 12)).foregroundStyle(.orange)
              .padding(.horizontal, 14).padding(.bottom, 12)
          }
        }
      }
      .frame(width: 330)
    }
  }
}

/// Tells the user how a refresh ended, whether or not the sidebar is on screen.
struct IndexCompletionAlert: View {
  @ObservedObject var library: LibraryController

  var body: some View {
    Color.clear
      .alert(
        "Library Index Refresh",
        isPresented: Binding(
          get: { library.completionMessage != nil },
          set: { if !$0 { library.completionMessage = nil } })
      ) {
        Button("OK") { library.completionMessage = nil }
      } message: {
        Text(library.completionMessage ?? "")
      }
  }
}
