import SwiftUI

/// Settings > Library > Send to TV.
struct SendToTVSection: View {
  @ObservedObject var sender: TVSender
  @State private var address = ""
  @State private var code = ""

  var body: some View {
    SettingsGroup(
      title: "Send to TV",
      note: "Sends your library to Myra on a TV in your home. Nothing is sent until you press."
    ) {
      if sender.isBlocked {
        SettingsInlineMessage(
          text:
            "Myra is not allowed to use the local network. Allow it in System Settings > Privacy & Security > Local Network.",
          color: MyraColor.text)
      }
      if let tv = sender.tv {
        found(tv)
      } else {
        missing
      }
      message
    }
    .onAppear { sender.startBrowsing() }
    .onDisappear { sender.stopBrowsing() }
  }

  @ViewBuilder private var missing: some View {
    SettingsRow(
      title: sender.pairedNames.first.map { "\($0) not found" } ?? "No TV found",
      detail: "Open Myra on the TV. This Mac and the TV must be on the same network."
    ) {
      ProgressView().controlSize(.small).accessibilityLabel("Looking for a TV")
    }
    SettingsRow(title: "TV address", detail: "If the TV is not found, type the address it shows") {
      HStack(spacing: 6) {
        TextField("192.168.1.20:47820", text: $address)
          .textFieldStyle(.roundedBorder).frame(width: 170)
          .accessibilityLabel("TV address")
          .onSubmit(connect)
        Button("Connect", action: connect)
          .buttonStyle(MyraButtonStyle())
          .disabled(address.isEmpty || sender.phase == .connecting)
      }
    }
  }

  @ViewBuilder private func found(_ tv: TVSender.TV) -> some View {
    if case .sending(let step, let progress) = sender.phase {
      SettingsRow(title: step.title, detail: tv.name) {
        HStack(spacing: 8) {
          Group {
            if let progress {
              ProgressView(value: min(1, progress)).frame(width: 160)
            } else {
              ProgressView().controlSize(.small)
            }
          }
          .accessibilityLabel(step.title)
          Button("Cancel") { sender.cancel() }
            .buttonStyle(MyraButtonStyle())
        }
      }
    } else if tv.paired {
      SettingsRow(
        title: tv.name,
        detail: sender.lastSent.map {
          "Last sent " + $0.formatted(date: .abbreviated, time: .shortened)
        } ?? "Not sent yet"
      ) {
        Button("Send to TV") { sender.send() }.buttonStyle(MyraButtonStyle(prominent: true))
      }
      SettingsRow(title: "Forget this TV", detail: "You will need a new code to send again") {
        Button("Forget", role: .destructive) { sender.forget() }.buttonStyle(MyraButtonStyle())
          .accessibilityLabel("Forget \(tv.name)")
      }
    } else {
      SettingsRow(title: tv.name, detail: "Type the 6-digit code shown on the TV") {
        HStack(spacing: 6) {
          TextField("000000", text: $code)
            .textFieldStyle(.roundedBorder).frame(width: 90).monospacedDigit()
            .accessibilityLabel("Code shown on the TV")
            .onSubmit(pair)
            .onChange(of: code) { _, new in
              let digits = String(new.filter { "0"..."9" ~= $0 }.prefix(6))
              if digits != new { code = digits }
            }
          Button("Pair", action: pair)
            .buttonStyle(MyraButtonStyle(prominent: true))
            .disabled(code.count != 6 || sender.phase == .connecting)
        }
      }
    }
  }

  @ViewBuilder private var message: some View {
    switch sender.phase {
    case .sent: SettingsInlineMessage(text: "The TV has your library.")
    case .busy:
      retryRow("TV is busy", TVError.busy.localizedDescription)
    case .failed(let text):
      retryRow("Something went wrong", text)
    case .connecting: SettingsInlineMessage(text: "Connecting…")
    case .idle, .sending: EmptyView()
    }
  }

  private func retryRow(_ title: String, _ detail: String) -> some View {
    SettingsRow(title: title, detail: detail) {
      Button("Try Again") { Task { await sender.retry() } }.buttonStyle(MyraButtonStyle())
    }
  }

  private func connect() {
    guard !address.isEmpty else { return }
    Task { await sender.connect(address: address) }
  }

  private func pair() {
    guard code.count == 6 else { return }
    let typed = code
    code = ""
    Task { await sender.pair(code: typed) }
  }
}
