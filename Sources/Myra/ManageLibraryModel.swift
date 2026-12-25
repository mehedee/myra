import Foundation

/// The folders a source leaves out, stored as one address per line.
enum SourceExclusions {
  static func parse(_ text: String?) -> [URL] {
    (text ?? "").split(separator: "\n").compactMap { URL(string: String($0)) }
  }

  static func text(_ list: [URL]) -> String? {
    list.isEmpty ? nil : list.map(\.absoluteString).joined(separator: "\n")
  }

  /// One entry covers everything inside it, so entries below a new one are dropped.
  static func adding(_ folder: URL, to list: [URL]) -> [URL] {
    if list.contains(where: { $0.covers(folder) }) { return list }
    return list.filter { !folder.covers($0) } + [folder]
  }

  /// Letting a folder back in lets in everything inside it.
  static func removing(_ folder: URL, from list: [URL]) -> [URL] {
    list.filter { !folder.covers($0) }
  }
}

enum FolderFilter: String, CaseIterable, Identifiable, Sendable {
  case all, due, problems, notIndexed

  var id: String { rawValue }
  var title: String {
    switch self {
    case .all: "All"
    case .due: "Due"
    case .problems: "Problems"
    case .notIndexed: "Not indexed"
    }
  }
}

/// One line in Manage Library.
struct ManagedFolder: Identifiable, Equatable, Sendable {
  enum Indexing: Equatable, Sendable { case indexed, excluded, excludedByParent }

  let scope: IndexScope
  let name: String
  /// The folders above it, shown when the list is searched or filtered.
  let path: String
  let depth: Int
  let hasChildren: Bool
  let files: Int
  let checked: Date?
  let indexing: Indexing
  let isDue: Bool
  let hasProblem: Bool
  /// Its own choice, or nil when it follows its parent.
  let schedule: IndexSchedule?
  let parentSchedule: IndexSchedule

  var id: String { scope.id }
  var isRoot: Bool { scope.folder == scope.root.url }
}

/// Everything needed to list one source, passed as a value so it is worked out off the main actor.
struct FolderListing: Sendable {
  let root: GlobalSearchRoot
  var rows: [IndexFolderRow] = []
  var children: [String: [IndexFolderRow]] = [:]
  var failed: Set<String> = []
  var policies = IndexPolicies()

  /// The tree as far as it is open. A search or filter lists every match instead, open or not.
  func visible(expanded: Set<String>, search: String, filter: FolderFilter, now: Date = .now)
    -> [ManagedFolder]
  {
    let rootScope = IndexScope(root: root, folder: root.url)
    let rootRow =
      rows.first { $0.scope == rootScope }
      ?? IndexFolderRow(scope: rootScope, checked: nil, files: 0)
    let known = Set(rows.map(\.scope.prefix))
    let excluded = (root.exclusions ?? []).map { IndexScope(root: root, folder: $0) }
      .filter { !known.contains($0.prefix) }
      .map { IndexFolderRow(scope: $0, checked: nil, files: 0) }
    // Excluded folders have no saved entry, so each is placed under the nearest folder that does.
    var tree = children
    let parents = known.union(excluded.map(\.scope.prefix))
    for row in excluded {
      var parent = row.scope.folder.deletingLastPathComponent()
      while parent.path != root.url.path, root.url.covers(parent),
        !parents.contains(IndexScope(root: root, folder: parent).prefix)
      {
        parent.deleteLastPathComponent()
      }
      tree[LibraryController.folderKey(root: root, folder: parent), default: []].append(row)
    }
    func below(_ scope: IndexScope) -> [IndexFolderRow] {
      tree[LibraryController.folderKey(root: root, folder: scope.folder)] ?? []
    }

    let query = search.trimmingCharacters(in: .whitespacesAndNewlines)
    if query.isEmpty, filter == .all {
      var result: [ManagedFolder] = []
      func add(_ row: IndexFolderRow, depth: Int) {
        let inside = below(row.scope)
        result.append(describe(row, depth: depth, hasChildren: !inside.isEmpty, now: now))
        guard expanded.contains(row.id) else { return }
        for child in inside.sorted(by: Self.byName) { add(child, depth: depth + 1) }
      }
      add(rootRow, depth: 0)
      return result
    }
    let all = [rootRow] + rows.filter { $0.scope != rootScope } + excluded
    return all.filter {
      query.isEmpty || Self.name($0.scope).localizedCaseInsensitiveContains(query)
    }
    .map { describe($0, depth: 0, hasChildren: false, now: now) }
    .filter {
      switch filter {
      case .all: true
      case .due: $0.isDue
      case .problems: $0.hasProblem
      case .notIndexed: $0.indexing != .indexed
      }
    }
  }

  private static func byName(_ a: IndexFolderRow, _ b: IndexFolderRow) -> Bool {
    name(a.scope).localizedStandardCompare(name(b.scope)) == .orderedAscending
  }

  static func name(_ scope: IndexScope) -> String {
    scope.folder == scope.root.url ? scope.root.name : scope.folder.lastPathComponent
  }

  private func describe(_ row: IndexFolderRow, depth: Int, hasChildren: Bool, now: Date)
    -> ManagedFolder
  {
    let folder = row.scope.folder
    let covering = (root.exclusions ?? []).filter { $0.covers(folder) }
    let indexing: ManagedFolder.Indexing =
      covering.isEmpty
      ? .indexed : covering.contains { $0.path != folder.path } ? .excludedByParent : .excluded
    let own = policies.overrides[row.id]
    var inherited = policies
    if own != nil { inherited.overrides[row.id] = nil }
    let isRoot = folder == root.url
    let path =
      isRoot
      ? ""
      : folder.deletingLastPathComponent().path.dropFirst(root.url.path.count)
        .split(separator: "/").joined(separator: " / ")
    return ManagedFolder(
      scope: row.scope, name: Self.name(row.scope), path: path, depth: depth,
      hasChildren: hasChildren, files: row.files, checked: row.checked, indexing: indexing,
      isDue: indexing == .indexed && policies.schedule(for: row.scope).isDue(row.checked, now: now),
      hasProblem: indexing == .indexed && failed.contains(row.scope.prefix), schedule: own,
      parentSchedule: inherited.schedule(for: row.scope))
  }
}
