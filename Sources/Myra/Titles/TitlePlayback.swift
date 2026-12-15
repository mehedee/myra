import Foundation

/// What a title's main button does: which release it starts and how the button reads.
struct TitleStart {
  let version: EntertainmentVersion
  let isResume: Bool
  /// "Resume S14 E9 · 11m left", "Play 2160p · 4.2 GB".
  let label: String
}

enum TitlePlayback {
  /// The release that plays for a set of equal files: the title's remembered resolution, then the
  /// preferred resolution, then the highest resolution with the smallest file.
  static func best(
    _ versions: [EntertainmentVersion], titleID: String, personal: EntertainmentPersonalData
  ) -> EntertainmentVersion? {
    BestVersionPicker.choose(
      versions: versions, titleQuality: personal.titleQualities?[titleID],
      preferredQuality: personal.preferences.preferredQuality)?.version
  }

  static func start(_ title: EntertainmentTitle, personal: EntertainmentPersonalData) -> TitleStart?
  {
    if title.kind == .movie {
      if let resume = title.resumeVersion {
        return TitleStart(
          version: resume, isResume: true,
          label: ["Resume", resolution(resume), left(resume)].joinedLabel)
      }
      guard let version = best(title.versions, titleID: title.id, personal: personal) else {
        return nil
      }
      return TitleStart(
        version: version, isResume: false,
        label: [
          "Play \(resolution(version) ?? "")".trimmingCharacters(in: .whitespaces), size(version),
        ]
        .compactMap { $0 }.joined(separator: " · "))
    }
    let outline = SeriesOutline(title: title)
    if let entry = outline.nextUp {
      return start(entry, titleID: title.id, personal: personal)
    }
    guard let file = title.resumeVersion ?? outline.otherFiles.first else { return nil }
    return TitleStart(version: file, isResume: file.progressSeconds >= 5, label: "Play")
  }

  static func start(
    _ entry: SeriesOutline.Entry, titleID: String, personal: EntertainmentPersonalData
  ) -> TitleStart? {
    if let played = entry.played, entry.progress != nil || resumable(played) {
      return TitleStart(
        version: played, isResume: true,
        label: "Resume \(entry.code)"
          + (entry.minutesLeft.map { " · \(MyraRecommender.duration($0)) left" } ?? ""))
    }
    guard let version = best(entry.versions, titleID: titleID, personal: personal) else {
      return nil
    }
    return TitleStart(version: version, isResume: false, label: "Play \(entry.code)")
  }

  static func resumable(_ version: EntertainmentVersion) -> Bool {
    version.progressSeconds >= 5
      && (version.duration == 0 || version.duration > version.progressSeconds + 10)
  }

  static func resolution(_ version: EntertainmentVersion) -> String? {
    let height = BestVersionPicker.height(of: version)
    return height > 0 ? "\(height)p" : nil
  }

  static func size(_ version: EntertainmentVersion) -> String? {
    version.media.entry.size.flatMap {
      $0 > 0 ? ByteCountFormatter.string(fromByteCount: $0, countStyle: .file) : nil
    }
  }

  static func left(_ version: EntertainmentVersion) -> String? {
    guard version.duration > 0 else { return nil }
    let minutes = max(1, Int(((version.duration - version.progressSeconds) / 60).rounded()))
    return "\(MyraRecommender.duration(minutes)) left"
  }

  /// "2160p · 4.2 GB", or whatever part of it is known.
  static func facts(_ version: EntertainmentVersion) -> String {
    [resolution(version), size(version)].compactMap { $0 }.joined(separator: " · ")
  }
}

extension [String?] {
  /// "Resume 1080p · 48m left": the first two parts read as one phrase.
  fileprivate var joinedLabel: String {
    let parts = compactMap { $0 }
    guard count > 1, self[1] != nil, parts.count > 1 else { return parts.joined(separator: " · ") }
    return ([parts[0] + " " + parts[1]] + parts.dropFirst(2)).joined(separator: " · ")
  }
}

extension AppCoordinator {
  /// Starts a title at once: resume, else the next episode, else the best release. The releases
  /// stay visible on the title's page, so playing never begins with a question.
  func start(_ title: EntertainmentTitle) {
    let current = entertainment.catalogue.first { $0.id == title.id } ?? title
    guard let start = TitlePlayback.start(current, personal: entertainment.personal) else { return }
    play(start)
  }

  func play(_ start: TitleStart) {
    trailers.close()
    if start.isResume {
      resumeVersion(start.version)
    } else {
      playChosenVersion(start.version.media)
    }
  }

  /// Where a file sits in its series, with the release of the neighbouring episodes to play. The
  /// resolution that is playing is kept when the next episode has it.
  func episodeContext(for media: GlobalSearchResult) -> EmbeddedPlayerModel.EpisodeContext? {
    let id = media.entry.url.absoluteString
    guard
      let title = entertainment.catalogue.first(where: {
        $0.kind == .series && $0.versions.contains { $0.id == id }
      })
    else { return nil }
    let outline = SeriesOutline(title: title)
    guard let entry = outline.entry(containing: id) else { return nil }
    let playing = entry.versions.first { $0.id == id }.map(BestVersionPicker.height) ?? 0
    func release(_ offset: Int) -> GlobalSearchResult? {
      guard let neighbour = outline.neighbour(of: id, offset: offset) else { return nil }
      return
        (neighbour.versions.first { playing > 0 && BestVersionPicker.height(of: $0) == playing }
        ?? TitlePlayback.best(
          neighbour.versions, titleID: title.id, personal: entertainment.personal))?
        .media
    }
    return .init(
      series: title.displayName,
      label: entry.info?.name == nil ? entry.code : "\(entry.code) · \(entry.name)",
      previous: release(-1), next: release(1))
  }

  /// Opens "Pick for Me" over the given titles. Ranked on this Mac; nothing is sent anywhere.
  func beginPick(from titles: [EntertainmentTitle], mood: MyraMood? = nil, scope: String) {
    let personal = entertainment.personal
    let feedback = personal.recommendationFeedback ?? .init()
    let context = MyraViewingContext(
      mood: mood, liked: feedback.liked, disliked: feedback.disliked,
      dismissed: feedback.activeDismissals(at: .now), seed: .random(in: .min ... .max))
    Task {
      let picks = await Task.detached(priority: .userInitiated) {
        MyraRecommender.recommend(
          titles: titles, personal: personal, context: context, limit: PickSession.limit)
      }.value
      pick = PickSession(scope: scope, picks: picks)
    }
  }

  /// Queues exactly the chosen release, through the same path as every other download.
  func download(_ version: EntertainmentVersion, title: String) {
    guard let settings else { return }
    let groups = GlobalDownloadManifestBuilder.groups(for: [version.media])
    guard let group = groups.first else { return }
    Task { await enqueueDownload(group.manifest, title: title, settings: settings) }
  }

  func playTrailer(for title: EntertainmentTitle) {
    trailers.open(title: title.displayName, year: title.year, titleID: title.id) { [weak self] id in
      try await self?.entertainment.findTrailer(titleID: id)
    } pausePlayer: { [weak self] in
      guard let player = self?.player, player.isPlaying else { return }
      player.togglePlayback()
    }
  }
}
