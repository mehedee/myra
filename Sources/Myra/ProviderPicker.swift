import SwiftUI

struct ProviderPicker: View {
  @ObservedObject var coordinator: AppCoordinator
  @Environment(\.dismiss) private var dismiss
  @State private var address = ""
  @State private var base: URL?
  @State private var service = ProviderDiscovery()
  @State private var advertised = [DirectoryEntry]()
  @State private var children = [URL: [DirectoryEntry]]()
  @State private var expanded = Set<URL>()
  @State private var openServers = Set<String>()
  @State private var other = false
  @State private var query = ""
  @State private var selection = ProviderSelection()
  @State private var reviewing = false
  @State private var indexNow = true
  @State private var job: Task<Void, Never>?
  @State private var status = ""
  @State private var problem: String?

  private var groups: [String: [DirectoryEntry]] {
    Dictionary(grouping: advertised, by: { $0.url.providerOrigin })
  }
  private var servers: [String] {
    groups.keys.filter { ($0 != base?.providerOrigin) == other }.sorted {
      $0.localizedStandardCompare($1) == .orderedAscending
    }
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 16) {
      HStack {
        Image(systemName: "externaldrive.connected.to.line.below").font(.title).foregroundStyle(
          Color.accentColor)
        VStack(alignment: .leading, spacing: 3) {
          Text(
            reviewing ? "Review provider" : base == nil ? "Add a Provider" : "Choose directories"
          ).font(.display(18))
          Text(
            base?.absoluteString
              ?? "Connect an Apache or h5ai directory, or a page linking to directories."
          ).foregroundStyle(.secondary).lineLimit(1).truncationMode(.middle)
        }
        Spacer()
      }
      Divider()
      Group {
        if let base {
          if reviewing { review } else { picker(base) }
        } else {
          TextField("Base URL", text: $address, prompt: Text("https://media.example.org/"))
            .textFieldStyle(.roundedBorder).controlSize(.large)
          Text(
            "Discovery reads this page. Other servers are contacted only when you open a folder or verify your choices."
          ).foregroundStyle(.secondary)
        }
      }.disabled(job != nil)
      if let problem {
        Label(problem, systemImage: "exclamationmark.triangle").foregroundStyle(.orange).fixedSize(
          horizontal: false, vertical: true
        ).textSelection(.enabled)
      }
      Divider()
      HStack {
        Button("Cancel") {
          job?.cancel()
          dismiss()
        }.keyboardShortcut(.cancelAction)
        if job != nil {
          ProgressView().controlSize(.small)
          Text(status).lineLimit(1).truncationMode(.middle)
          Spacer()
        } else {
          if base != nil {
            Button("Back") {
              problem = nil
              if reviewing { reviewing = false } else { base = nil }
            }
          }
          Spacer()
          if base != nil {
            Text(
              "\(selection.roots.count) directories · \(Set(selection.roots.map(\.providerOrigin)).count) servers"
            ).foregroundStyle(.secondary)
          }
          Button(reviewing ? "Verify and save" : base == nil ? "Discover" : "Review selection") {
            if reviewing {
              save()
            } else if base == nil {
              discover()
            } else {
              reviewing = true
              problem = nil
            }
          }.buttonStyle(.borderedProminent).keyboardShortcut(.defaultAction)
            .disabled(base == nil ? address.isEmpty : selection.roots.isEmpty)
        }
      }
    }.padding(24).frame(width: 680, height: base == nil ? nil : 560)
      .onDisappear { job?.cancel() }
  }

  @ViewBuilder private func picker(_ base: URL) -> some View {
    Picker("Location", selection: $other) {
      Text("This server · \(groups[base.providerOrigin]?.count ?? 0)").tag(false)
      Text("Other servers · \(groups.count - (groups[base.providerOrigin] == nil ? 0 : 1))").tag(
        true)
    }.labelsHidden().pickerStyle(.segmented).onChange(of: other) { query = "" }
    HStack {
      TextField("Search loaded folders or servers", text: $query).textFieldStyle(.roundedBorder)
      Button("Select all here") { for host in servers { setServer(host, true) } }.disabled(
        !query.isEmpty || servers.isEmpty)
      Button("Clear all") { selection = ProviderSelection() }
    }
    Text("Select a server for all listed folders. Expand a folder to load its subdirectories.")
      .foregroundStyle(.secondary)
    ScrollView {
      LazyVStack(alignment: .leading, spacing: 0) {
        if servers.isEmpty { Text("No links on this tab.").padding() }
        ForEach(servers, id: \.self) { host in
          let links = groups[host] ?? []
          let rows = visible(links, host: host)
          if query.isEmpty || !rows.isEmpty {
            serverHeader(host, links)
            if openServers.contains(host) || !query.isEmpty {
              ForEach(rows, id: \.entry.url) { row in
                folder(row.entry, depth: row.depth)
              }
            }
          }
        }
      }
    }.background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 12))
      .overlay { RoundedRectangle(cornerRadius: 12).stroke(.quaternary) }
  }

  private func serverHeader(_ host: String, _ links: [DirectoryEntry]) -> some View {
    let count = links.filter { selection.includes($0.url) && !selection.partial($0.url) }.count
    let full = count == links.count
    let mixed = !full && links.contains { selection.includes($0.url) || selection.partial($0.url) }
    return HStack(spacing: 12) {
      Button {
        if !openServers.insert(host).inserted { openServers.remove(host) }
      } label: {
        Image(systemName: openServers.contains(host) ? "chevron.down" : "chevron.right").frame(
          width: 16)
      }.buttonStyle(.plain).accessibilityLabel("Toggle \(host)").disabled(!query.isEmpty)
      check(host, full, mixed) { setServer(host, !full) }
      Image(systemName: "server.rack").foregroundStyle(Color.accentColor)
      Text(host).font(.ui(size: 13, weight: .bold))
      Spacer()
      Text(mixed ? "Partial · \(links.count) links" : "\(count) / \(links.count) selected")
        .foregroundStyle(.secondary)
    }.padding(12).background(Color.accentColor.opacity(0.09))
  }

  private func check(_ name: String, _ checked: Bool, _ mixed: Bool, action: @escaping () -> Void)
    -> some View
  {
    Button(action: action) {
      Image(systemName: mixed ? "minus.square.fill" : checked ? "checkmark.square.fill" : "square")
        .font(.ui(size: 17)).foregroundStyle(mixed || checked ? Color.accentColor : .secondary)
    }.buttonStyle(.plain).accessibilityLabel(name).accessibilityValue(
      mixed ? "Partially selected" : checked ? "Selected" : "Unselected")
  }

  private func folder(_ entry: DirectoryEntry, depth: Int) -> some View {
    let url = entry.url
    let isOpen = expanded.contains(url)
    let mixed = selection.partial(url)
    let checked = selection.includes(url)
    return HStack(spacing: 12) {
      Button {
        expand(url)
      } label: {
        Image(systemName: isOpen ? "chevron.down" : "chevron.right").frame(width: 16)
      }.buttonStyle(.plain).accessibilityLabel("Browse \(entry.name)").disabled(
        children[url]?.isEmpty == true)
      check(entry.name, checked, mixed) { selection.set(url, !checked || mixed) }
      Image(systemName: "folder.fill").foregroundStyle(Color.accentColor)
      VStack(alignment: .leading, spacing: 2) {
        Text(entry.name).fontWeight(.medium)
        Text(url.path).font(.ui(size: 10)).foregroundStyle(.secondary).truncationMode(.middle)
      }.lineLimit(1).help(url.absoluteString)
      Spacer()
      if let list = children[url] {
        Text("\(list.count) folders").foregroundStyle(.secondary).font(.ui(size: 10))
      }
    }.padding(.vertical, 9).padding(.leading, CGFloat(min(depth, 6)) * 18 + 30).padding(
      .trailing, 12)
  }

  private struct Row {
    let entry: DirectoryEntry
    let depth: Int
  }
  private func visible(_ links: [DirectoryEntry], host: String) -> [Row] {
    var result = [Row]()
    var seen = Set<URL>()
    func append(_ item: DirectoryEntry, _ depth: Int) {
      guard seen.insert(item.url).inserted else { return }
      if query.isEmpty || host.localizedCaseInsensitiveContains(query)
        || item.name.localizedCaseInsensitiveContains(query)
        || item.url.path.localizedCaseInsensitiveContains(query)
      {
        result.append(Row(entry: item, depth: depth))
      }
      if expanded.contains(item.url) || !query.isEmpty {
        for child in children[item.url] ?? [] { append(child, depth + 1) }
      }
    }
    for link in links { append(link, 0) }
    return result
  }

  private var review: some View {
    VStack(alignment: .leading, spacing: 12) {
      Text("Each directory becomes a source. Myra checks every selection before saving.")
        .foregroundStyle(.secondary)
      List {
        ForEach(Set(selection.roots.map(\.providerOrigin)).sorted(), id: \.self) { host in
          Section(host) {
            ForEach(selection.roots.filter { $0.providerOrigin == host }, id: \.self) { url in
              Label(url.path, systemImage: "folder.fill").textSelection(.enabled)
              ForEach(selection.excluded(from: url), id: \.self) { skip in
                Text("Exclude \(skip.path)").foregroundStyle(.secondary).padding(.leading, 24)
              }
            }
          }
        }
      }.listStyle(.inset)
      Toggle("Start indexing after saving", isOn: $indexNow)
    }
  }

  private func setServer(_ host: String, _ selected: Bool) {
    for link in groups[host] ?? [] { selection.set(link.url, selected) }
  }

  private func perform(_ message: String, _ action: @escaping @MainActor () async throws -> Void) {
    problem = nil
    status = message
    job = Task {
      defer { job = nil }
      do { try await action() } catch {
        if !Task.isCancelled { problem = "\(status) — \(error.localizedDescription)" }
      }
    }
  }

  private func discover() {
    perform("Discovering directories") {
      let url = try ProviderDiscovery.address(address)
      advertised = try await service.load(url, portal: true)
      base = url
      other = groups[url.providerOrigin] == nil
      openServers = [url.providerOrigin]
      if let first = groups.keys.sorted().first(where: { $0 != url.providerOrigin }) {
        openServers.insert(first)
      }
      children = [:]
      expanded = []
      query = ""
      selection = ProviderSelection()
    }
  }

  private func expand(_ url: URL) {
    if expanded.remove(url) != nil { return }
    if children[url] != nil {
      expanded.insert(url)
      return
    }
    perform("Loading \(url.absoluteString)") {
      children[url] = try await service.load(url)
      expanded.insert(url)
    }
  }

  private func save() {
    perform("Checking sources") {
      let roots = selection.roots
      for (i, url) in roots.enumerated() {
        status = "Checking \(i+1) of \(roots.count) · \(url.absoluteString)"
        _ = try await service.load(url)
      }
      try Task.checkCancellation()
      status = "Saving sources"
      try coordinator.addProvider(selection, indexNow: indexNow)
      dismiss()
    }
  }
}
