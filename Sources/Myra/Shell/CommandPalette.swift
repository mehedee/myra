import SwiftUI

/// ⌘K: goes to a title, category or page, or runs an action, from one field. Return only ever
/// opens what is listed; Ask Myra is a separate button, so no request starts by accident.
struct CommandPalette: View {
  struct Item: Identifiable {
    let id: String
    let name: String
    let detail: String
    let symbol: String
    var title: EntertainmentTitle?
    let run: () -> Void
  }

  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var store: EntertainmentStore
  let askMyra: (String) -> Void
  let close: () -> Void

  @State private var query = ""
  @State private var titles: [EntertainmentTitle] = []
  @State private var selection = 0
  @FocusState private var focused: Bool
  @Environment(\.myraAccent) private var accent

  private var trimmed: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }

  private var groups: [(name: String, items: [Item])] {
    func matches(_ name: String) -> Bool {
      trimmed.isEmpty || name.localizedCaseInsensitiveContains(trimmed)
    }
    var result: [(String, [Item])] = []
    if !titles.isEmpty {
      result.append(
        (
          "Titles",
          titles.map { title in
            Item(
              id: "title." + title.id, name: title.displayName, detail: TitleFacts.line(title),
              symbol: title.kind == .series ? "tv" : "film", title: title
            ) { coordinator.navigator.open(.title(title.id)) }
          }
        ))
    }
    let categories = store.homeShelves.filter { matches($0.displayName) }.map { category in
      Item(
        id: "category." + category.id, name: category.displayName,
        detail: "\(category.count.formatted()) title\(category.count == 1 ? "" : "s")",
        symbol: "square.grid.2x2"
      ) {
        coordinator.navigator.open(
          .seeAll(.init(name: category.displayName, source: .automatic(category.id))))
      }
    }
    if !categories.isEmpty { result.append(("Categories", categories)) }
    let pages = AppSection.allCases.filter { matches($0.title) }.map { section in
      Item(id: "page." + section.id, name: section.title, detail: "Page", symbol: section.icon) {
        coordinator.navigator.open(.section(section))
      }
    }
    if !pages.isEmpty { result.append(("Pages", pages)) }
    let commands: [(String, String, MyraCommand)] = [
      ("Pick for Me", "dice", .pickSomething),
      ("Refresh Library", "arrow.clockwise", .refreshLibrary),
      ("Open Torrent Link", "link", .openTorrentLink),
      ("Import Torrent File", "doc", .importTorrentFile),
      ("Pause All Downloads", "pause", .pauseAllDownloads),
      ("Resume All Downloads", "play", .resumeAllDownloads),
      ("Show or Hide Sidebar", "sidebar.left", .toggleSidebar),
    ]
    let context = MyraCommandContext(coordinator: coordinator, player: coordinator.player)
    let actions = commands.filter { matches($0.0) && $0.2.availability(in: context).isEnabled }
      .map { command in
        Item(id: "action." + command.0, name: command.0, detail: "Action", symbol: command.1) {
          command.2.post()
        }
      }
    if !actions.isEmpty { result.append(("Actions", actions)) }
    return result.map { (name: $0.0, items: $0.1) }
  }

  var body: some View {
    let groups = groups
    let items = groups.flatMap(\.items)
    let selected = items.indices.contains(selection) ? items[selection].id : items.first?.id
    ZStack(alignment: .top) {
      Color.black.opacity(0.35).contentShape(Rectangle()).onTapGesture(perform: close)
        .accessibilityHidden(true)
      VStack(spacing: 0) {
        TextField("Find a title, category, page or action", text: $query)
          .textFieldStyle(.plain).font(.system(size: 19))
          .padding(.horizontal, 20).frame(height: 56)
          .focused($focused)
          .onSubmit { if let item = items.first(where: { $0.id == selected }) { run(item) } }
          .onKeyPress(.downArrow) {
            selection = min(selection + 1, max(items.count - 1, 0))
            return .handled
          }
          .onKeyPress(.upArrow) {
            selection = max(selection - 1, 0)
            return .handled
          }
          .accessibilityIdentifier("palette.field")
        Rectangle().fill(MyraColor.line).frame(height: 1)
        ScrollViewReader { proxy in
          ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
              ForEach(groups, id: \.name) { group in
                Text(group.name).font(.system(size: 12, weight: .medium))
                  .foregroundStyle(MyraColor.text2)
                  .padding(.horizontal, 10).padding(.top, 10).padding(.bottom, 4)
                ForEach(group.items) { item in
                  row(item, selected: item.id == selected).id(item.id)
                }
              }
              if items.isEmpty {
                Text("Nothing in Myra matches “\(trimmed)”.").foregroundStyle(MyraColor.text2)
                  .padding(16)
              }
              if !trimmed.isEmpty { askRow }
            }
            .padding(8)
          }
          .onChange(of: selected) { _, id in if let id { proxy.scrollTo(id) } }
        }
        .frame(maxHeight: 430)
        .fixedSize(horizontal: false, vertical: true)
      }
      .frame(width: 640)
      .background(MyraColor.window, in: RoundedRectangle(cornerRadius: 14))
      .clipShape(RoundedRectangle(cornerRadius: 14))
      .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(MyraColor.lineStrong) }
      .shadow(color: .black.opacity(0.35), radius: 30, y: 14)
      .padding(.top, 76)
      .accessibilityElement(children: .contain)
      .accessibilityAddTraits(.isModal)
      .accessibilityLabel("Open Quickly")
    }
    .onExitCommand(perform: close)
    .onAppear { focused = true }
    .onChange(of: query) { _, _ in selection = 0 }
    .task(id: query) {
      let words = trimmed
      guard !words.isEmpty else {
        titles = []
        return
      }
      do {
        try await Task.sleep(for: .milliseconds(70))
        let found = try await HomeProjectionWorker.shared.find(
          words, in: store.catalogue, limit: 8)
        try Task.checkCancellation()
        titles = found
      } catch {}
    }
  }

  private func run(_ item: Item) {
    close()
    item.run()
  }

  private func row(_ item: Item, selected: Bool) -> some View {
    Button {
      run(item)
    } label: {
      HStack(spacing: 12) {
        if let title = item.title {
          FallbackArtworkView(
            title: title.displayName, candidates: HomeLayout.wideArt(title), pixels: 160,
            showsName: false
          )
          .frame(width: 54, height: 31).clipShape(RoundedRectangle(cornerRadius: 5))
        } else {
          Image(systemName: item.symbol).frame(width: 54)
        }
        Text(item.name).lineLimit(1)
        Spacer(minLength: 8)
        Text(item.detail).font(.system(size: 12)).opacity(0.75).lineLimit(1).monospacedDigit()
      }
      .font(.system(size: 13))
      .padding(.horizontal, 10).frame(minHeight: 40)
      .foregroundStyle(selected ? accent.ink : MyraColor.text)
      .background(selected ? accent.color : .clear, in: RoundedRectangle(cornerRadius: 9))
      .contentShape(RoundedRectangle(cornerRadius: 9))
    }
    .buttonStyle(.plain)
    .accessibilityAddTraits(selected ? .isSelected : [])
  }

  private var askRow: some View {
    Button {
      close()
      askMyra(trimmed)
    } label: {
      HStack(spacing: 12) {
        Image(systemName: "sparkles").foregroundStyle(accent.color).frame(width: 54)
        Text("Ask Myra about “\(trimmed)”").lineLimit(1)
        Spacer(minLength: 8)
        Text("Opens unsent").font(.system(size: 12)).foregroundStyle(MyraColor.text2)
      }
      .font(.system(size: 13))
      .padding(.horizontal, 10).frame(minHeight: 40)
      .overlay {
        RoundedRectangle(cornerRadius: 9)
          .strokeBorder(MyraColor.lineStrong, style: StrokeStyle(lineWidth: 1, dash: [4, 3]))
      }
      .contentShape(RoundedRectangle(cornerRadius: 9))
    }
    .buttonStyle(.plain)
    .padding(.top, 8)
  }
}
