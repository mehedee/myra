import Foundation
import SwiftData
import SwiftSoup

extension URL {
  var providerOrigin: String {
    var c = URLComponents(url: self, resolvingAgainstBaseURL: true)
    c?.path = ""
    c?.user = nil
    c?.password = nil
    c?.query = nil
    c?.fragment = nil
    return c?.string ?? ""
  }

  func covers(_ url: URL) -> Bool {
    guard providerOrigin.lowercased() == url.providerOrigin.lowercased() else { return false }
    let path = self.path
    return url.path == path || url.path.hasPrefix(path.hasSuffix("/") ? path : path + "/")
  }
}

/// The closest explicit choice wins. A new parent choice replaces its descendants.
struct ProviderSelection {
  private var rules: [URL: Bool] = [:]
  var roots: [URL] { rules.filter(\.value).keys.sorted { $0.absoluteString < $1.absoluteString } }
  func includes(_ url: URL) -> Bool {
    rules.filter { $0.key.covers(url) }.max { $0.key.path.count < $1.key.path.count }?.value
      ?? false
  }
  func partial(_ url: URL) -> Bool {
    rules.keys.contains { url != $0 && url.covers($0) }
  }
  func excluded(from root: URL) -> [URL] {
    rules.filter { !$0.value && root.covers($0.key) }.keys.sorted { $0.path < $1.path }
  }
  mutating func set(_ url: URL, _ selected: Bool) {
    rules = rules.filter { !url.covers($0.key) }
    if includes(url) != selected { rules[url] = selected }
  }
}

private final class ProviderRedirect: NSObject, URLSessionTaskDelegate {
  let root: URL
  init(_ root: URL) { self.root = root }
  func urlSession(
    _ session: URLSession, task: URLSessionTask,
    willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
    completionHandler: @escaping @Sendable (URLRequest?) -> Void
  ) {
    guard let url = request.url, url.user == nil, url.password == nil, root.covers(url),
      (try? URLBoundary(root: root).contains(url)) == true
    else {
      completionHandler(nil)
      return
    }
    completionHandler(request)
  }
}

actor ProviderDiscovery {
  private let session: URLSession
  init(session: URLSession? = nil) {
    if let session {
      self.session = session
      return
    }
    let config = URLSessionConfiguration.ephemeral
    config.urlCredentialStorage = nil
    config.httpCookieStorage = nil
    config.timeoutIntervalForRequest = 15
    self.session = URLSession(configuration: config)
  }

  static func address(_ text: String) throws -> URL {
    guard var parts = URLComponents(string: text.trimmingCharacters(in: .whitespacesAndNewlines)),
      let host = parts.host, !host.isEmpty, parts.user == nil, parts.password == nil,
      parts.query == nil, parts.fragment == nil
    else { throw DirectoryError.invalidURL }
    parts.host = host.lowercased()
    parts.scheme = parts.scheme?.lowercased()
    if !parts.percentEncodedPath.hasSuffix("/") { parts.percentEncodedPath += "/" }
    guard let url = parts.url, try URLBoundary(root: url).contains(url) else {
      throw DirectoryError.invalidURL
    }
    return url.standardizedDirectoryURL
  }

  /// Only the supplied page advertises additional servers. Browsing below it stays scoped.
  static func links(_ html: String, base: URL) throws -> [DirectoryEntry] {
    let document = try SwiftSoup.parse(html, base.absoluteString)
    var seen = Set<URL>()
    var result = [DirectoryEntry]()
    for a in try document.select("a[href]").array() {
      let href = try a.attr("href").trimmingCharacters(in: .whitespacesAndNewlines)
      guard href.hasSuffix("/"), !href.split(separator: "/").contains(".."),
        let absolute = URL(string: href, relativeTo: base)?.absoluteURL,
        let url = try? address(absolute.absoluteString), !url.covers(base),
        url.providerOrigin != base.providerOrigin || base.covers(url),
        seen.insert(url).inserted
      else { continue }
      let label = try a.text()
      result.append(
        DirectoryEntry(name: label.isEmpty ? url.lastPathComponent : label, url: url, kind: .folder)
      )
    }
    return result
  }

  func load(_ url: URL, portal: Bool = false) async throws -> [DirectoryEntry] {
    let (bytes, response) = try await session.bytes(from: url, delegate: ProviderRedirect(url))
    guard let http = response as? HTTPURLResponse else { throw DirectoryError.unsupportedListing }
    guard (200..<300).contains(http.statusCode) else {
      throw DirectoryError.badResponse(http.statusCode)
    }
    let limit = 12 * 1024 * 1024
    guard response.expectedContentLength <= limit else { throw DirectoryError.unsupportedListing }
    var data = Data()
    for try await byte in bytes {
      guard data.count < limit else { throw DirectoryError.unsupportedListing }
      data.append(byte)
    }
    try Task.checkCancellation()
    let html = String(decoding: data, as: UTF8.self)
    if portal {
      var folders = try Self.links(html, base: url)
      if html.localizedCaseInsensitiveContains("Index of ")
        || html.localizedCaseInsensitiveContains("Parent Directory")
        || html.localizedCaseInsensitiveContains("h5ai") || folders.isEmpty
      {
        let entries = try DirectoryService.parse(
          html: html, baseURL: url, boundary: URLBoundary(root: url))
        if entries.contains(where: MediaFileType.isVideo)
          || entries.contains(where: { $0.kind == .folder })
        {
          folders.insert(
            DirectoryEntry(
              name: url.lastPathComponent == "/" ? "All folders" : url.lastPathComponent, url: url,
              kind: .folder), at: 0)
        }
      }
      guard !folders.isEmpty else { throw DirectoryError.unsupportedListing }
      return folders
    }
    let entries = try DirectoryService.parse(
      html: html, baseURL: url, boundary: URLBoundary(root: url))
    guard
      entries.contains(where: { $0.kind == .folder || MediaFileType.isVideo($0) })
        || html.localizedCaseInsensitiveContains("Parent Directory")
    else { throw DirectoryError.unsupportedListing }
    return entries.filter {
      $0.kind == .folder && $0.url.user == nil && $0.url.password == nil && url.covers($0.url)
        && !$0.url.covers(url)
    }
  }
}

struct ProviderIssue: LocalizedError {
  let message: String
  init(_ message: String) { self.message = message }
  var errorDescription: String? { message }
}

extension ProviderSelection {
  @MainActor func persist(in context: ModelContext, existingRoots: [GlobalSearchRoot]) throws
    -> [Category]
  {
    var additions = [Category]()
    for url in roots {
      if let existing = existingRoots.first(where: {
        ($0.url.covers(url) && !$0.excludes(url)) || url.covers($0.url)
      }) {
        throw ProviderIssue(
          "\(url.path) overlaps the saved source “\(existing.name)”. Go back to adjust your selection or manage it in Sources."
        )
      }
      let name = url.lastPathComponent == "/" ? url.providerOrigin : url.lastPathComponent
      let category = Category(name: name, rootURLString: url.absoluteString)
      let excluded = excluded(from: url)
      if !excluded.isEmpty {
        category.excludedDirectories = excluded.map(\.absoluteString).joined(separator: "\n")
      }
      additions.append(category)
    }
    for category in additions { context.insert(category) }
    do { try context.save() } catch {
      for category in additions { context.delete(category) }
      throw error
    }
    return additions
  }
}
