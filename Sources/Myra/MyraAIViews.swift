import AppKit
import SwiftUI
import UniformTypeIdentifiers

/// An on-demand workspace. Playback and catalogue mutations remain explicit user actions.
struct MyraAIWorkspaceView: View {
  @ObservedObject var store: EntertainmentStore
  @ObservedObject private var ai: MyraAIStore
  let play: (EntertainmentTitle) -> Void
  @Environment(\.dismiss) private var dismiss
  @State private var feature: MyraAIFeature
  @State private var prompt = ""
  @State private var selectedIDs: Set<String>
  @State private var localMessage: String?
  @State private var appliedActions: Set<String> = []
  @State private var showingSettings = false
  @State private var requestTask: Task<Void, Never>?
  @State private var result: MyraAIResponse?
  /// View-side timing for the grounding footer only. Nothing here changes the request.
  @State private var runStartedAt: Date?
  @State private var firstWordsAt: Date?
  @State private var runFinishedAt: Date?
  @State private var contentHeight: CGFloat = 0

  init(
    store: EntertainmentStore, initialFeature: MyraAIFeature = .smartPick,
    initialTitle: EntertainmentTitle? = nil, initialPrompt: String = "",
    ai: MyraAIStore = .shared, play: @escaping (EntertainmentTitle) -> Void
  ) {
    self.store = store
    _prompt = State(initialValue: initialPrompt)
    self.ai = ai
    self.play = play
    let actions = MyraAskAction.actions(forTitle: initialTitle)
    _feature = State(
      initialValue: actions.contains { $0.feature == initialFeature }
        ? initialFeature : actions[0].feature)
    _selectedIDs = State(initialValue: initialTitle.map { [$0.id] } ?? [])
    contextTitle = initialTitle
  }

  /// The title the sheet was opened for, if any. It picks the three contextual actions.
  private let contextTitle: EntertainmentTitle?

  private var actions: [MyraAskAction] { MyraAskAction.actions(forTitle: contextTitle) }

  private var requiresTitles: Bool { [.explain, .summary, .similar].contains(feature) }

  private var canRun: Bool {
    guard !ai.isBusy, ai.settings.provider != .disabled,
      ai.settings.enabledFeatures.contains(feature), !store.catalogue.isEmpty
    else { return false }
    return !requiresTitles || !selectedIDs.isEmpty
  }

  /// The preview's Ask Myra sheet (`.sheet.ai`): one prompt row, the streamed answer, three
  /// recommendation cards and the grounding line, then Close and Ask Again in the footer.
  var body: some View {
    VStack(spacing: 0) {
      ScrollView {
        VStack(alignment: .leading, spacing: 0) {
          MyraAIPromptField(
            text: $prompt, label: "Your request or preferences",
            placeholder: "Ask for something to watch, a summary or a comparison",
            submit: { if canRun { run() } })
          actionChips.padding(.top, 12)
          answer.padding(.top, 14)
          if let response = result {
            recommendations(response).padding(.top, 12)
            if !response.tags.isEmpty {
              Text("Suggested tags: " + response.tags.joined(separator: " · "))
                .font(.ui(size: 12)).foregroundStyle(MyraColor.text2)
                .padding(.top, 10)
            }
            if !response.actions.isEmpty {
              VStack(alignment: .leading, spacing: 8) {
                Text("Review proposed changes").font(.ui(size: 13, weight: .semibold))
                Text("Nothing changes until you choose Apply. Review corrections before saving.")
                  .font(.ui(size: 11)).foregroundStyle(MyraColor.text2)
                ForEach(response.actions) { action in actionPreview(action) }
              }
              .padding(.top, 14)
            }
          }
          grounding.padding(.top, 12)
        }
        .padding(.horizontal, 22)
        .padding(.vertical, 20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
          GeometryReader { proxy in
            Color.clear.preference(key: MyraAISheetHeightKey.self, value: proxy.size.height)
          }
        }
      }
      // The sheet follows its content like the preview, growing as the answer arrives and
      // scrolling only past 560pt.
      .frame(height: min(max(contentHeight, 120), 560))
      .onPreferenceChange(MyraAISheetHeightKey.self) { contentHeight = $0 }
      footer
    }
    .frame(width: 600)
    .background(MyraColor.window)
    .onAppear {
      ai.refreshAvailability()
      ai.prewarm(feature: feature)
    }
    .onDisappear {
      requestTask?.cancel()
      ai.cancel()
    }
    .onChange(of: feature) { _, _ in
      localMessage = nil
      appliedActions.removeAll()
      result = nil
      ai.prewarm(feature: feature)
    }
    .onChange(of: ai.partialSummary) { _, partial in
      if !partial.isEmpty, firstWordsAt == nil, runStartedAt != nil { firstWordsAt = Date() }
    }
    .sheet(isPresented: $showingSettings) { MyraAISettingsWindow(ai: ai) }
  }

  /// The three contextual actions under the box. The chosen one decides how Myra answers.
  private var actionChips: some View {
    VStack(alignment: .leading, spacing: 8) {
      if let contextTitle {
        Text("About \(contextTitle.displayName)")
          .font(.ui(size: 12)).foregroundStyle(MyraColor.text2)
      }
      FlowLayout(spacing: 6) {
        ForEach(actions) { action in
          Button {
            feature = action.feature
          } label: {
            HomeChip(title: action.title, isOn: feature == action.feature)
          }
          .buttonStyle(.plain)
          .disabled(ai.isBusy)
          .help(action.feature.hint)
          .accessibilityAddTraits(feature == action.feature ? .isSelected : [])
        }
      }
    }
  }

  /// The `.answer` block: streamed text with the cursor while Myra writes, then the result.
  /// Before a run it shows what the chosen tool does; problems show here in orange.
  @ViewBuilder private var answer: some View {
    VStack(alignment: .leading, spacing: 8) {
      if let message = localMessage {
        Text(message).foregroundStyle(.orange)
      }
      if let message = ai.errorMessage {
        Text(message).foregroundStyle(.orange).textSelection(.enabled)
      }
      if let response = result {
        MyraAIAnswerText(text: response.summary)
      } else if ai.isBusy {
        MyraAIAnswerText(text: ai.partialSummary, streaming: true)
      } else if localMessage == nil, ai.errorMessage == nil {
        Text(feature.hint).foregroundStyle(MyraColor.text2)
        if !ai.settings.enabledFeatures.contains(feature) {
          Text("This tool is turned off. Turn it on in AI Settings.").foregroundStyle(.orange)
        }
      }
    }
    .font(.ui(size: 13))
    .lineSpacing(4)
    .frame(maxWidth: .infinity, minHeight: 48, alignment: .topLeading)
  }

  /// Three cards across, as the preview's `.recs` grid.
  private func recommendations(_ response: MyraAIResponse) -> some View {
    LazyVGrid(
      columns: Array(repeating: GridItem(.flexible(), spacing: 10, alignment: .top), count: 3),
      alignment: .leading, spacing: 10
    ) {
      ForEach(Array(response.recommendations.enumerated()), id: \.offset) {
        offset, recommendation in
        if let title = store.catalogue.first(where: { $0.id == recommendation.titleID }) {
          recommendationCard(
            title, reason: recommendation.reason, versionID: recommendation.versionID,
            index: offset)
        }
      }
    }
  }

  /// The `.grounding` line. Before a run it states where requests go; after, how the answer
  /// was made. The fixed-rule fallback and undo stay with it.
  @ViewBuilder private var grounding: some View {
    VStack(alignment: .leading, spacing: 6) {
      if let response = result {
        MyraAIGroundingFooter(
          items: MyraAIGroundingLine.footerItems(
            providerName: response.path == .deterministicFallback
              ? "Fixed-rule picks" : response.provider,
            pickCount: response.recommendations.count,
            timing: timingLabel, provider: ai.settings.provider))
        if response.path == .deterministicFallback {
          Text(
            "Answered by Myra's fixed-rule recommender because the on-device model did not answer."
              + (response.pathReason.map { " Reason: \($0)" } ?? ""))
        }
        Text(response.sourceNote)
        if ai.canUndo {
          Button("Undo Last Library Change") {
            do {
              try ai.undo(in: store)
              appliedActions.removeAll()
              localMessage = "Change undone."
            } catch { localMessage = error.localizedDescription }
          }
          .buttonStyle(MyraButtonStyle())
        }
      } else {
        // The provider status already says where requests go.
        MyraAIGroundingFooter(
          items: [ai.status, timingLabel].compactMap { $0 }.filter { !$0.isEmpty }
            + (ai.settings.provider.isCloud ? ["May incur charges"] : []))
      }
    }
    .font(.ui(size: 11))
    .foregroundStyle(MyraColor.text2)
  }

  /// The `.foot`: the tool and AI Settings on the left, Close and Ask on the right.
  private var footer: some View {
    HStack(spacing: 8) {
      Button("AI Settings…") { showingSettings = true }
        .buttonStyle(.plain)
        .foregroundStyle(MyraColor.text2)
      Spacer(minLength: 12)
      Button("Close") {
        ai.cancel()
        dismiss()
      }
      .buttonStyle(MyraButtonStyle())
      .keyboardShortcut(.cancelAction)
      if ai.isBusy {
        Button("Stop") {
          ai.cancel()
          requestTask?.cancel()
        }
        .buttonStyle(MyraButtonStyle(prominent: true))
      } else {
        Button(result == nil ? "Ask Myra" : "Ask Again") { run() }
          .buttonStyle(MyraButtonStyle(prominent: true))
          .disabled(!canRun)
          .keyboardShortcut(.return, modifiers: [.command])
      }
    }
    .font(.ui(size: 13))
    .padding(.horizontal, 22)
    .padding(.vertical, 12)
    .background(MyraColor.fill)
    .overlay(alignment: .top) { Rectangle().fill(MyraColor.line).frame(height: 1) }
  }

  private func recommendationCard(
    _ title: EntertainmentTitle, reason: String, versionID: String?, index: Int
  ) -> some View {
    let playbackTitle = Self.playbackTitle(title, versionID: versionID)
    let episodeLabel: String? = {
      guard let versionID, let version = title.versions.first(where: { $0.id == versionID }),
        let episode = version.episode
      else { return nil }
      return String(format: "S%d E%02d", version.season ?? 0, episode)
    }()
    let inWatchlist = store.personal.watchlist.contains(title.id)
    return MyraAIRecommendationCard(
      title: title,
      statusLine: MyraAIGroundingLine.recommendationStatus(
        runtimeMinutes: MyraAIContext.runtime(playbackTitle),
        kind: title.kind.rawValue.capitalized, episodeLabel: episodeLabel,
        inWatchlist: inWatchlist, watched: store.personal.watched.contains(title.id)),
      reason: reason,
      playLabel: playbackTitle.resumeVersion == nil ? "Play" : "Resume",
      inWatchlist: inWatchlist, index: index,
      play: { play(playbackTitle) },
      toggleWatchlist: { store.toggleWatchlist(title.id) })
  }

  /// The footer timing: "Thinking…", "First words in … s", then "Done in … s".
  private var timingLabel: String? {
    guard let started = runStartedAt else { return nil }
    return MyraAIGroundingLine.timingLabel(
      running: ai.isBusy,
      secondsToFirstWords: firstWordsAt.map { $0.timeIntervalSince(started) },
      totalSeconds: runFinishedAt.map { $0.timeIntervalSince(started) })
  }

  /// Keeps a timed episode recommendation attached to its validated media selection.
  static func playbackTitle(_ title: EntertainmentTitle, versionID: String?) -> EntertainmentTitle {
    guard let versionID, let version = title.versions.first(where: { $0.id == versionID }) else {
      return title
    }
    var selected = title
    selected.versions = [version]
    return selected
  }

  private func actionPreview(_ action: MyraAIAction) -> some View {
    VStack(alignment: .leading, spacing: 8) {
      Text(action.label).font(.ui(size: 13, weight: .bold))
      if !action.value.isEmpty { Text(action.value).textSelection(.enabled) }
      ForEach(action.titleIDs, id: \.self) { id in
        if let title = store.catalogue.first(where: { $0.id == id }) {
          Text(title.displayName).font(.ui(size: 10)).foregroundStyle(.secondary)
        }
      }
      if let year = action.year { Text("Year: \(year)").font(.ui(size: 10)) }
      if let kind = action.mediaKind { Text("Type: \(kind.rawValue)").font(.ui(size: 10)) }
      Button(appliedActions.contains(action.id) ? "Applied" : "Apply") {
        do {
          if action.kind == .play {
            guard let id = action.titleIDs.first,
              let title = store.catalogue.first(where: { $0.id == id })
            else { return }
            play(title)
          } else if action.kind == .showResults {
            selectedIDs = Set(action.titleIDs)
            localMessage = "Selected matching titles. Use their playback buttons above."
          } else {
            try ai.apply(action, to: store)
            appliedActions.insert(action.id)
            localMessage = "Change saved."
          }
        } catch { localMessage = error.localizedDescription }
      }.disabled(appliedActions.contains(action.id) || ai.isBusy)
    }.padding(12).frame(maxWidth: .infinity, alignment: .leading)
      .background(.quaternary.opacity(0.4), in: RoundedRectangle(cornerRadius: 8))
  }

  private func run() {
    localMessage = nil
    appliedActions.removeAll()
    let request = prompt
    result = nil
    runStartedAt = Date()
    firstWordsAt = nil
    runFinishedAt = nil
    requestTask = Task {
      await ai.execute(
        feature: feature, prompt: request, titles: store.catalogue,
        personal: store.personal, revision: store.projectionRevision,
        selectedIDs: selectedIDs.sorted(), subtitleText: nil, recapVersionID: nil)
      if !Task.isCancelled {
        result = ai.response
        if result != nil { runFinishedAt = Date() }
      }
    }
  }
}

/// One of the three contextual actions under the Ask Myra box. Each runs one existing AI feature,
/// so there is a single box and no tool picker: the choice depends on where Ask Myra was opened.
struct MyraAskAction: Identifiable, Equatable {
  let feature: MyraAIFeature
  let title: String

  var id: String { feature.rawValue }

  /// From Home or the menu: a pick for tonight, a question about the library, a new collection.
  /// From a title: more like it, a short summary, why it fits.
  static func actions(forTitle title: EntertainmentTitle?) -> [MyraAskAction] {
    if title != nil {
      return [
        .init(feature: .similar, title: "More like this"),
        .init(feature: .summary, title: "Short summary"),
        .init(feature: .explain, title: "Why this pick"),
      ]
    }
    return [
      .init(feature: .smartPick, title: "Pick for tonight"),
      .init(feature: .assistant, title: "Ask about my library"),
      .init(feature: .collection, title: "Make a collection"),
    ]
  }
}

/// The measured height of the Ask Myra sheet's content.
private struct MyraAISheetHeightKey: PreferenceKey {
  static let defaultValue: CGFloat = 0
  static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
    value = max(value, nextValue())
  }
}

struct MyraAISettingsWindow: View {
  var ai: MyraAIStore = .shared
  @StateObject private var accounts = AccountsModel()
  @Environment(\.dismiss) private var dismiss
  var body: some View {
    VStack {
      HStack {
        Text("AI Settings").font(.display(18))
        Spacer()
        Button("Done") { dismiss() }
      }
      ScrollView {
        VStack(alignment: .leading, spacing: 20) {
          MyraAISettingsSection(ai: ai, accounts: accounts)
        }
        .padding(2)
      }
    }.padding(20).frame(minWidth: 620, minHeight: 600)
      .task { await accounts.load() }
      .sheet(item: $accounts.editing) { account in
        AccountSheet(account: account, accounts: accounts) { changed in
          ai.clearCache()
          ai.refreshAvailability()
          Task { await accounts.load(changed) }
        }
      }
  }
}

struct MyraAISettingsSection: View {
  @ObservedObject private var ai: MyraAIStore
  @ObservedObject private var accounts: AccountsModel
  @State private var message: String?
  @State private var feedback = ""
  @State private var otherLanguage = false

  init(ai: MyraAIStore = .shared, accounts: AccountsModel) {
    self.ai = ai
    self.accounts = accounts
  }

  static let featureGroups: [(String, [MyraAIFeature])] = [
    ("Choosing", [.smartPick, .naturalSearch, .plan, .similar, .compare, .explain]),
    ("About a title", [.summary, .translate, .moodTags, .recap]),
    (
      "Your library", [.assistant, .action, .collection, .cleanup, .preferences, .insights]
    ),
  ]
  private static let languages: [(String, String)] = [
    ("en", "English"), ("bn", "Bengali"), ("hi", "Hindi"), ("fr", "French"), ("es", "Spanish"),
    ("ja", "Japanese"), ("ko", "Korean"),
  ]

  private var isOff: Bool { ai.settings.provider == .disabled }
  private var account: MyraAccount? {
    switch ai.settings.provider {
    case .openAI: .openAI
    case .claude: .claude
    default: nil
    }
  }
  private var usesOtherLanguage: Bool {
    otherLanguage || !Self.languages.contains { $0.0 == ai.settings.language }
  }

  var body: some View {
    SettingsGroup(
      title: "Provider",
      note: account == nil
        ? nil
        : "Your request and a short list of titles are sent. Video addresses, private paths and network passwords never are."
    ) {
      SettingsRow(title: "Use", detail: ai.status) {
        SettingsSelect(
          title: "Provider", selection: $ai.settings.provider,
          options: MyraAIProvider.allCases.map { SettingsOption(value: $0, title: $0.title) })
      }
      if let error = ai.errorMessage { SettingsInlineMessage(text: error, color: MyraColor.text) }
      if let account {
        AccountRow(account: account, accounts: accounts, showsDetail: false)
        SettingsRow(title: "Model") {
          HStack(spacing: 6) {
            TextField("Choose or type a model", text: $ai.settings.model)
              .textFieldStyle(.roundedBorder).labelsHidden().frame(width: 180)
              .accessibilityLabel("Model")
            if !ai.models.isEmpty {
              Menu("Models") {
                ForEach(ai.models, id: \.self) { model in
                  Button(model) { ai.settings.model = model }
                }
              }
              .fixedSize()
            }
          }
        }
        SettingsRow(title: "Connection", detail: "Lists models only. No answer is generated.") {
          Button("Test") { Task { await ai.testConnection() } }
            .buttonStyle(MyraButtonStyle()).disabled(ai.isBusy)
        }
        SettingsToggleRow(
          title: "Allow requests to \(ai.settings.provider.title)",
          detail: "Your account may be charged", isOn: $ai.settings.cloudConsent)
        SettingsToggleRow(title: "Include watch history", isOn: $ai.settings.shareHistory)
        SettingsToggleRow(
          title: "Allow subtitle text in recaps", isOn: $ai.settings.shareSubtitles)
      }
    }
    .onChange(of: ai.settings.provider) { _, _ in
      ai.settings.model = ""
      ai.refreshAvailability()
    }
    .onAppear {
      feedback = ai.settings.feedback
      ai.refreshAvailability()
    }
    if !isOff {
      SettingsGroup(title: "Features") {
        SettingsToggleRow(
          title: "Personalise from my history",
          detail: account == nil ? "Stays on this Mac" : "Uses your saved preferences",
          isOn: $ai.settings.personalize)
        ForEach(Self.featureGroups, id: \.0) { title, features in
          SettingsDisclosure(
            title: title,
            detail:
              "\(features.filter(ai.settings.enabledFeatures.contains).count) of \(features.count) on"
          ) {
            ForEach(features) { feature in
              SettingsToggleRow(
                title: feature.title,
                isOn: Binding(
                  get: { ai.settings.enabledFeatures.contains(feature) },
                  set: { on in
                    if on {
                      ai.settings.enabledFeatures.insert(feature)
                    } else {
                      ai.settings.enabledFeatures.remove(feature)
                    }
                  }))
            }
          }
        }
      }
      SettingsGroup(
        title: "What you like", note: "Saved as you type. Myra never adds to this by itself."
      ) {
        TextField(
          "For example: less horror, more mysteries, shorter movies", text: $feedback,
          axis: .vertical
        )
        .textFieldStyle(.plain)
        .font(.ui(size: 13))
        .lineLimit(3...6)
        .padding(12)
        .accessibilityLabel("What you like")
        // Saving restarts AI work in progress, so it waits for a pause in typing.
        .task(id: feedback) {
          guard feedback != ai.settings.feedback else { return }
          try? await Task.sleep(for: .milliseconds(600))
          if !Task.isCancelled { ai.saveFeedback(feedback) }
        }
        .onDisappear { if feedback != ai.settings.feedback { ai.saveFeedback(feedback) } }
      }
      SettingsGroup(
        title: "Limits",
        note: "Myra keeps these limits. They are not your provider’s billing limits."
      ) {
        SettingsRow(title: "Answer language") {
          HStack(spacing: 6) {
            if usesOtherLanguage {
              TextField("Code, such as de", text: $ai.settings.language)
                .textFieldStyle(.roundedBorder).labelsHidden().frame(width: 130)
                .accessibilityLabel("Language code")
            }
            SettingsSelect(
              title: "Answer language",
              selection: Binding(
                get: { usesOtherLanguage ? "other" : ai.settings.language },
                set: {
                  otherLanguage = $0 == "other"
                  if !otherLanguage { ai.settings.language = $0 }
                }),
              options: (Self.languages + [("other", "Other…")]).map {
                SettingsOption(value: $0.0, title: $0.1)
              })
          }
        }
        SettingsRow(title: "Requests each day") {
          SettingsSelect(
            title: "Requests each day", selection: $ai.settings.dailyRequestLimit,
            options: SettingsChoices.numbers(
              [5, 10, 20, 50, 100, 200, 500], current: ai.settings.dailyRequestLimit))
        }
        SettingsDisclosure(title: "Advanced", detail: "Answer length, cache") {
          SettingsRow(title: "Longest answer") {
            SettingsSelect(
              title: "Longest answer", selection: $ai.settings.maximumOutputTokens,
              options: SettingsChoices.numbers(
                [256, 640, 1200, 1920], current: ai.settings.maximumOutputTokens
              ) { "\($0) tokens" })
          }
          SettingsRow(
            title: "Used today",
            detail:
              "\(ai.requestsToday) requests, about \(ai.inputTokens + ai.outputTokens) tokens"
          ) {
            Button("Clear AI Cache") {
              ai.clearCache()
              message = "AI cache cleared."
            }
            .buttonStyle(MyraButtonStyle())
          }
          if let message { SettingsInlineMessage(text: message) }
        }
      }
    }
  }
}
