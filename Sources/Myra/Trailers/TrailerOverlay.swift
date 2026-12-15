import SwiftUI
import WebKit

/// The trailer over the dimmed window: a 16:9 player with its title, Open in Browser and Close.
struct TrailerOverlay: View {
  @ObservedObject var controller: TrailerController
  let openSettings: () -> Void
  @AccessibilityFocusState private var focused: Bool

  var body: some View {
    if let current = controller.current {
      ZStack {
        Color.black.opacity(0.88).ignoresSafeArea()
          .contentShape(Rectangle())
          .onTapGesture { controller.close() }
          .accessibilityHidden(true)
        VStack(spacing: 12) {
          header(current)
          Color.black
            .aspectRatio(16.0 / 9.0, contentMode: .fit)
            .overlay { content(current) }
            .clipShape(RoundedRectangle(cornerRadius: 12))
        }
        .frame(maxWidth: 1180)
        .padding(.horizontal, 40)
        .padding(.vertical, 56)
      }
      .environment(\.colorScheme, .dark)
      .accessibilityElement(children: .contain)
      .accessibilityAddTraits(.isModal)
      .accessibilityLabel("\(current.title) trailer")
      .transition(.opacity)
    }
  }

  private func header(_ current: TrailerController.Presentation) -> some View {
    HStack(spacing: 10) {
      VStack(alignment: .leading, spacing: 2) {
        Text(current.title).font(.display(17)).lineLimit(1)
        Text("Trailer").font(.system(size: 12)).foregroundStyle(.white.opacity(0.7))
      }
      .accessibilityFocused($focused)
      .onAppear { focused = true }
      Spacer()
      switch current.state {
      case .playing, .external:
        Button("Open in Browser") { controller.openInBrowser() }.buttonStyle(PlaneButtonStyle())
      default: EmptyView()
      }
      Button {
        controller.close()
      } label: {
        Label("Close", systemImage: "xmark")
      }
      .buttonStyle(PlaneButtonStyle())
      .help("Close (Esc)")
      .accessibilityIdentifier("trailer.close")
    }
    .foregroundStyle(.white)
  }

  @ViewBuilder private func content(_ current: TrailerController.Presentation) -> some View {
    switch current.state {
    case .looking:
      VStack(spacing: 12) {
        ProgressView().tint(.white)
        Text("Finding the trailer…").foregroundStyle(.white.opacity(0.8))
      }
    case .playing(let key, _):
      TrailerWebView(key: key) { controller.playbackFailed($0) }
    case .external:
      message("This trailer is not on YouTube.", detail: nil) {
        Button("Open in Browser") { controller.openInBrowser() }
          .buttonStyle(PlaneButtonStyle(prominent: true))
      }
    case .missing:
      message(
        "No trailer found", detail: "TMDB does not list a trailer for this title."
      ) {
        Button("Search the Web") { controller.searchTheWeb() }
          .buttonStyle(PlaneButtonStyle(prominent: true))
      }
    case .needsToken:
      message(
        "Trailers need a TMDB token",
        detail: "Add your free TMDB read access token in Settings, then press Trailer again."
      ) {
        Button("Open Settings") {
          controller.close()
          openSettings()
        }
        .buttonStyle(PlaneButtonStyle(prominent: true))
        Button("Search the Web") { controller.searchTheWeb() }.buttonStyle(PlaneButtonStyle())
      }
    case .failed(let reason):
      message("The trailer could not be played here", detail: reason) {
        if controller.failedURL != nil {
          Button("Open in Browser") { controller.openInBrowser() }
            .buttonStyle(PlaneButtonStyle(prominent: true))
        }
        Button("Search the Web") { controller.searchTheWeb() }.buttonStyle(PlaneButtonStyle())
      }
    }
  }

  private func message<Actions: View>(
    _ title: String, detail: String?, @ViewBuilder actions: () -> Actions
  ) -> some View {
    VStack(spacing: 10) {
      Text(title).font(.display(18))
      if let detail {
        Text(detail).font(.system(size: 13)).foregroundStyle(.white.opacity(0.75))
          .multilineTextAlignment(.center).frame(maxWidth: 440)
      }
      HStack(spacing: 8) { actions() }.padding(.top, 6)
    }
    .foregroundStyle(.white)
    .padding(24)
  }
}

/// YouTube's own embedded player in a private web view: no cookies or history are kept, and links
/// inside it open in the browser.
struct TrailerWebView: NSViewRepresentable {
  let key: String
  let failed: (String) -> Void

  static let origin = "https://com.mehedee.myra"

  func makeCoordinator() -> Coordinator { Coordinator(failed: failed) }

  func makeNSView(context: Context) -> WKWebView {
    let configuration = WKWebViewConfiguration()
    configuration.websiteDataStore = .nonPersistent()
    configuration.preferences.isElementFullscreenEnabled = true
    configuration.mediaTypesRequiringUserActionForPlayback = []
    configuration.userContentController.add(WeakMessageHandler(context.coordinator), name: "myra")
    let view = WKWebView(frame: .zero, configuration: configuration)
    view.navigationDelegate = context.coordinator
    view.uiDelegate = context.coordinator
    view.underPageBackgroundColor = .black
    view.loadHTMLString(Self.page(key: key), baseURL: URL(string: Self.origin))
    context.coordinator.startTimeout()
    return view
  }

  func updateNSView(_ view: WKWebView, context: Context) {}

  static func dismantleNSView(_ view: WKWebView, coordinator: Coordinator) {
    coordinator.cancel()
    view.configuration.userContentController.removeAllScriptMessageHandlers()
    view.stopLoading()
    view.loadHTMLString("", baseURL: nil)
  }

  /// `key` is validated by `TrailerCandidate`, so it is safe inside the page.
  static func page(key: String) -> String {
    """
    <!doctype html><html><head><meta name="referrer" content="strict-origin-when-cross-origin">
    <style>html,body{margin:0;height:100%;background:#000;overflow:hidden}iframe{width:100%;height:100%;border:0}</style>
    </head><body><iframe id="p" title="Trailer" allow="autoplay; encrypted-media; fullscreen; picture-in-picture"
    referrerpolicy="strict-origin-when-cross-origin"
    src="https://www.youtube.com/embed/\(key)?autoplay=1&playsinline=1&rel=0&enablejsapi=1&origin=\(origin)"></iframe>
    <script>
    const post=m=>window.webkit.messageHandlers.myra.postMessage(m);
    function onYouTubeIframeAPIReady(){new YT.Player('p',{events:{
      onReady:()=>post({event:'ready'}),
      onStateChange:e=>post({event:'state',value:e.data}),
      onError:e=>post({event:'error',value:e.data})}})}
    </script><script src="https://www.youtube.com/iframe_api"></script></body></html>
    """
  }

  static func reason(code: Int) -> String {
    switch code {
    case 100: "The video was removed or is private."
    case 101, 150: "The owner allows this video only on YouTube."
    default: "YouTube could not play this video here (error \(code))."
    }
  }

  @MainActor
  final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate, WKScriptMessageHandler {
    private let failed: (String) -> Void
    private var timeout: Task<Void, Never>?

    init(failed: @escaping (String) -> Void) { self.failed = failed }

    func startTimeout() {
      timeout = Task { [weak self] in
        try? await Task.sleep(for: .seconds(15))
        guard !Task.isCancelled else { return }
        self?.failed("YouTube did not answer. Check the internet connection.")
      }
    }
    func cancel() { timeout?.cancel() }

    func userContentController(
      _ controller: WKUserContentController, didReceive message: WKScriptMessage
    ) {
      guard let body = message.body as? [String: Any], let event = body["event"] as? String else {
        return
      }
      timeout?.cancel()
      if event == "error" { failed(TrailerWebView.reason(code: body["value"] as? Int ?? 0)) }
    }

    func webView(
      _ webView: WKWebView, decidePolicyFor action: WKNavigationAction
    ) async -> WKNavigationActionPolicy {
      guard action.navigationType == .linkActivated, let url = action.request.url else {
        return .allow
      }
      if ["http", "https"].contains(url.scheme ?? "") { NSWorkspace.shared.open(url) }
      return .cancel
    }

    func webView(
      _ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration,
      for action: WKNavigationAction, windowFeatures: WKWindowFeatures
    ) -> WKWebView? {
      if let url = action.request.url, ["http", "https"].contains(url.scheme ?? "") {
        NSWorkspace.shared.open(url)
      }
      return nil
    }

    func webView(
      _ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!,
      withError error: Error
    ) {
      timeout?.cancel()
      failed(error.localizedDescription)
    }
  }

  /// The content controller keeps its handlers alive; this breaks the cycle.
  private final class WeakMessageHandler: NSObject, WKScriptMessageHandler {
    weak var target: Coordinator?
    init(_ target: Coordinator) { self.target = target }
    func userContentController(
      _ controller: WKUserContentController, didReceive message: WKScriptMessage
    ) {
      target?.userContentController(controller, didReceive: message)
    }
  }
}

/// Buttons on a colour plane, artwork or the player: white when prominent, glass otherwise.
struct PlaneButtonStyle: ButtonStyle {
  var prominent = false
  /// Text colour of the prominent button, normally the plane it sits on.
  var ink = Color.black
  var large = false
  @Environment(\.isEnabled) private var isEnabled

  func makeBody(configuration: Configuration) -> some View {
    configuration.label
      .font(.system(size: large ? 15 : 13, weight: prominent || large ? .semibold : .medium))
      .lineLimit(1)
      .padding(.horizontal, large ? 20 : 12)
      .frame(height: large ? 42 : 32)
      .foregroundStyle(prominent ? ink : .white)
      .background(
        prominent
          ? Color.white.opacity(configuration.isPressed ? 0.82 : 1)
          : Color.white.opacity(configuration.isPressed ? 0.30 : 0.16),
        in: RoundedRectangle(cornerRadius: large ? 10 : 8)
      )
      .contentShape(RoundedRectangle(cornerRadius: 8))
      .opacity(isEnabled ? 1 : 0.45)
  }
}
