import SwiftUI

/// The services Myra can use with the user's own key. Each keeps the Keychain item it always had.
enum MyraAccount: String, CaseIterable, Identifiable, Sendable {
  case tmdb, omdb, subtitles, openAI, claude

  var id: String { rawValue }
  var title: String {
    switch self {
    case .tmdb: "TMDB"
    case .omdb: "OMDb"
    case .subtitles: "OpenSubtitles"
    case .openAI: "OpenAI"
    case .claude: "Claude"
    }
  }

  var detail: String {
    switch self {
    case .tmdb: "Posters, descriptions, running times and trailers"
    case .omdb: "IMDb and Rotten Tomatoes ratings"
    case .subtitles: "Subtitle search inside Myra"
    case .openAI, .claude: "Cloud AI. Your account may be charged."
    }
  }

  var keyName: String { self == .tmdb ? "API Read Access Token" : "API key" }

  var help: String {
    switch self {
    case .tmdb:
      "Use the API Read Access Token, not the API key. Myra sends title details and provider IDs, never your video addresses."
    case .omdb:
      "Myra sends the title and year, or the IMDb ID, never your video addresses. For personal, noncommercial use."
    case .subtitles:
      "Used only when you search for subtitles online. Your account sets the download allowance. The username and password are optional."
    case .openAI, .claude:
      "Used only when you choose \(title) in the AI tab and ask for something."
    }
  }

  var keyPage: URL {
    switch self {
    case .tmdb: URL(string: "https://www.themoviedb.org/settings/api")!
    case .omdb: URL(string: "https://www.omdbapi.com/apikey.aspx")!
    case .subtitles: URL(string: "https://www.opensubtitles.com/en/consumers")!
    case .openAI: URL(string: "https://platform.openai.com/api-keys")!
    case .claude: URL(string: "https://platform.claude.com/settings/keys")!
    }
  }

  func read() throws -> SubtitleCredentials {
    switch self {
    case .tmdb: try SubtitleCredentials(apiKey: TMDBKeyStore.read())
    case .omdb: try SubtitleCredentials(apiKey: OMDbKeyStore.read())
    case .subtitles: try SubtitleCredentialStore.read()
    case .openAI: try SubtitleCredentials(apiKey: MyraAIKeyStore.read(.openAI))
    case .claude: try SubtitleCredentials(apiKey: MyraAIKeyStore.read(.claude))
    }
  }

  /// An empty key removes the saved one.
  func save(_ value: SubtitleCredentials) throws {
    switch self {
    case .tmdb: try TMDBKeyStore.save(value.apiKey)
    case .omdb: try OMDbKeyStore.save(value.apiKey)
    case .subtitles: try SubtitleCredentialStore.save(value)
    case .openAI: try MyraAIKeyStore.save(value.apiKey, provider: .openAI)
    case .claude: try MyraAIKeyStore.save(value.apiKey, provider: .claude)
    }
  }
}

/// "Connected" means a key is saved. Nothing is sent to check it.
enum AccountState: Equatable, Sendable {
  case checking, notSet, connected, unreadable

  init(reading read: () throws -> SubtitleCredentials) {
    do {
      self = try read().apiKey.isEmpty ? .notSet : .connected
    } catch {
      self = .unreadable
    }
  }

  var title: String {
    switch self {
    case .checking: "Checking…"
    case .notSet: "Not set"
    case .connected: "Connected"
    case .unreadable: "Could not read"
    }
  }

  var pill: StatusPill.Style {
    switch self {
    case .connected: .ok
    case .unreadable: .warn
    case .checking, .notSet: .neutral
    }
  }
}

/// The saved state of every account, shared by the tabs that mention one.
@MainActor
final class AccountsModel: ObservableObject {
  @Published private(set) var states: [MyraAccount: AccountState] = [:]
  @Published var editing: MyraAccount?

  func state(_ account: MyraAccount) -> AccountState { states[account] ?? .checking }

  /// A Keychain read can wait on a permission prompt, so it never runs on the main actor.
  func load() async {
    for account in MyraAccount.allCases { await load(account) }
  }

  func load(_ account: MyraAccount) async {
    // Tests draw this page too, and must never ask for the keys of the person running them.
    guard NSClassFromString("XCTestCase") == nil else {
      states[account] = .notSet
      return
    }
    states[account] = await Task.detached(priority: .userInitiated) {
      AccountState { try account.read() }
    }.value
  }
}

struct AccountRow: View {
  let account: MyraAccount
  @ObservedObject var accounts: AccountsModel
  var showsDetail = true

  var body: some View {
    let state = accounts.state(account)
    SettingsRow(title: account.title, detail: showsDetail ? account.detail : nil) {
      HStack(spacing: 10) {
        StatusPill(text: state.title, style: state.pill)
        Button(state == .notSet ? "Add…" : "Change…") { accounts.editing = account }
          .buttonStyle(MyraButtonStyle())
          .disabled(state == .checking)
          .accessibilityLabel("\(state == .notSet ? "Add" : "Change") \(account.title)")
      }
    }
  }
}

struct AccountsSettingsSection: View {
  @ObservedObject var accounts: AccountsModel

  var body: some View {
    SettingsGroup(title: "Film details") {
      AccountRow(account: .tmdb, accounts: accounts)
      AccountRow(account: .omdb, accounts: accounts)
    }
    SettingsGroup(title: "Subtitles") { AccountRow(account: .subtitles, accounts: accounts) }
    SettingsGroup(
      title: "Cloud AI",
      note:
        "All of these are optional. Keys and passwords are saved in your Mac’s Keychain, never in backups or exports."
    ) {
      AccountRow(account: .openAI, accounts: accounts)
      AccountRow(account: .claude, accounts: accounts)
    }
  }
}

/// Add, change or remove one account's key.
struct AccountSheet: View {
  let account: MyraAccount
  @ObservedObject var accounts: AccountsModel
  let changed: (MyraAccount) -> Void
  @Environment(\.dismiss) private var dismiss
  @State private var value = SubtitleCredentials()
  @State private var hadKey = false
  @State private var isBusy = true
  @State private var confirmRemove = false
  @State private var message: String?

  private var problem: String? {
    account == .tmdb ? MyraSettingsValidation.tokenMessage(value.apiKey) : nil
  }
  private var canSave: Bool {
    !isBusy && problem == nil
      && !value.apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
  }

  var body: some View {
    VStack(alignment: .leading, spacing: 14) {
      Text(account.title).font(.display(18)).accessibilityAddTraits(.isHeader)
      Text(account.help).font(.ui(size: 12)).foregroundStyle(MyraColor.text2)
        .fixedSize(horizontal: false, vertical: true)
      field(account.keyName) {
        SecureField(account.keyName, text: $value.apiKey)
      }
      if account == .subtitles {
        field("Username (optional)") { TextField("Username", text: $value.username) }
        field("Password (optional)") { SecureField("Password", text: $value.password) }
      }
      if let text = problem ?? message {
        Text(text).font(.ui(size: 12)).foregroundStyle(MyraColor.text)
          .fixedSize(horizontal: false, vertical: true)
      }
      Text("Saved in Keychain. Save does not contact \(account.title) to check the key.")
        .font(.ui(size: 11)).foregroundStyle(MyraColor.text2)
        .fixedSize(horizontal: false, vertical: true)
      Link("Get a key", destination: account.keyPage)
      HStack(spacing: 8) {
        if hadKey {
          Button("Remove…", role: .destructive) { confirmRemove = true }
            .buttonStyle(MyraButtonStyle()).disabled(isBusy)
        }
        Spacer()
        Button("Cancel") { dismiss() }.buttonStyle(MyraButtonStyle())
          .keyboardShortcut(.cancelAction)
        if account == .subtitles {
          Button("Save and Sign In") { signIn() }
            .buttonStyle(MyraButtonStyle())
            .disabled(!canSave || value.username.isEmpty || value.password.isEmpty)
            .help("Signs in to OpenSubtitles and shows your download allowance")
        }
        Button("Save") { if save(value) { dismiss() } }
          .buttonStyle(MyraButtonStyle(prominent: true))
          .keyboardShortcut(.defaultAction).disabled(!canSave)
      }
    }
    .textFieldStyle(.roundedBorder)
    .padding(22)
    .frame(width: 460)
    .task {
      let account = account
      do {
        value = try await Task.detached(priority: .userInitiated) { try account.read() }.value
        hadKey = !value.apiKey.isEmpty
      } catch {
        // Still offered: an item that cannot be read can often be replaced or removed.
        hadKey = true
        message = "The saved key could not be read. \(error.localizedDescription)"
      }
      isBusy = false
    }
    .confirmationDialog("Remove the \(account.title) key?", isPresented: $confirmRemove) {
      Button("Remove", role: .destructive) {
        if save(SubtitleCredentials()) { dismiss() }
      }
    } message: {
      Text("It is deleted from your Keychain. You can add it again later.")
    }
  }

  private func field<Field: View>(_ title: String, @ViewBuilder _ content: () -> Field)
    -> some View
  {
    VStack(alignment: .leading, spacing: 4) {
      Text(title).font(.ui(size: 12)).foregroundStyle(MyraColor.text2)
      content().labelsHidden().accessibilityLabel(title)
    }
  }

  @discardableResult private func save(_ new: SubtitleCredentials) -> Bool {
    do {
      try account.save(new)
      hadKey = !new.apiKey.isEmpty
      changed(account)
      return true
    } catch {
      message = error.localizedDescription
      return false
    }
  }

  private func signIn() {
    guard save(value) else { return }
    isBusy = true
    message = nil
    let submitted = value
    Task {
      defer { isBusy = false }
      do {
        let allowance = try await OpenSubtitlesService.shared.signIn(submitted)
        message =
          allowance.map { "Signed in. Your account allows \($0) downloads." } ?? "Signed in."
      } catch { message = "Saved, but signing in failed. \(error.localizedDescription)" }
    }
  }
}
