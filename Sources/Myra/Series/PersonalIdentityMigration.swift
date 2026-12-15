import Foundation

/// Moves personal facts from the title ids used before 5.0 to the folder-based series ids.
/// Pure: the caller saves a copy of the old file first and writes the result.
enum PersonalIdentityMigration {
  static let version = 5

  static func migrate(
    _ personal: EntertainmentPersonalData, titles: [EntertainmentTitle]
  ) -> (data: EntertainmentPersonalData, changed: Bool) {
    var data = personal
    data.identityVersion = version
    let current = Set(titles.map(\.id))
    var orphans = referencedIDs(personal).subtracting(current)
    guard !orphans.isEmpty else { return (data, false) }

    // Old id -> the new title that holds its files, and which files those were.
    var destination: [String: (id: String, files: [EntertainmentVersion], total: Int)] = [:]
    for title in titles where title.kind == .series {
      for version in title.versions {
        let old = EntertainmentGrouping.filePlacement(
          fileName: version.media.entry.name, url: version.media.entry.url,
          correction: personal.matchCorrections[version.id]
        ).key
        guard orphans.contains(old) else { continue }
        if destination[old] == nil { destination[old] = (title.id, [], title.versions.count) }
        if destination[old]?.id == title.id { destination[old]?.files.append(version) }
      }
    }
    for (old, target) in destination {
      // One watched file is one watched episode. It must not mark the whole series as watched.
      if data.watched.contains(old), target.files.count < target.total {
        data.watched.remove(old)
        for file in target.files {
          var record = data.history[file.id] ?? .init(seconds: 1, duration: 1, updated: .now)
          if record.duration <= 0 { record.duration = max(1, record.seconds) }
          record.seconds = record.duration
          data.history[file.id] = record
        }
      }
      EntertainmentStore.moveTitleReferences(&data, from: old, to: target.id)
      orphans.remove(old)
    }
    return (data, !destination.isEmpty)
  }

  static func referencedIDs(_ data: EntertainmentPersonalData) -> Set<String> {
    var ids = data.watchlist.union(data.watched).union(data.followed)
    for collection in data.collections { ids.formUnion(collection.titleIDs) }
    ids.formUnion((data.ratings ?? [:]).keys)
    ids.formUnion((data.notes ?? [:]).keys)
    ids.formUnion((data.titleQualities ?? [:]).keys)
    if let feedback = data.recommendationFeedback {
      ids.formUnion(feedback.liked.union(feedback.disliked).union(feedback.dismissed.keys))
    }
    return ids
  }
}
