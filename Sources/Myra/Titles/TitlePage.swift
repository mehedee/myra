import SwiftUI

/// A title's own page in the shell. Movies and series have different layouts because they answer
/// different questions: which release, and which episode.
struct TitlePage: View {
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var store: EntertainmentStore
  let titleID: String
  let askMyra: (MyraAIFeature, EntertainmentTitle) -> Void
  @State private var showsDetails = false
  @State private var resolved: EntertainmentTitle?

  var body: some View {
    Group {
      if let title = resolved {
        if title.kind == .movie {
          MoviePage(
            coordinator: coordinator, store: store, title: title,
            showDetails: { showsDetails = true })
        } else {
          SeriesPage(
            coordinator: coordinator, store: store, title: title,
            showDetails: { showsDetails = true })
        }
      } else {
        ContentUnavailableView(
          "This title is no longer in your library", systemImage: "film",
          description: Text("Its files may have moved. Refresh the library, or go back."))
      }
    }
    // Reading the title once per change keeps episode hovers from searching the whole catalogue.
    .onChange(of: store.projectionRevision, initial: true) { _, _ in
      resolved = store.catalogue.first { $0.id == titleID }
    }
    .task(id: titleID) { await store.refreshSeriesDetailsIfNeeded(titleID: titleID) }
    .sheet(isPresented: $showsDetails) {
      if let resolved {
        EntertainmentDetailView(
          title: resolved, store: store,
          play: { title in
            showsDetails = false
            // One chosen file plays exactly that file.
            if title.versions.count == 1, let only = title.versions.first {
              if TitlePlayback.resumable(only) {
                coordinator.resumeVersion(only)
              } else {
                coordinator.playChosenVersion(only.media)
              }
            } else {
              coordinator.start(title)
            }
          },
          trailer: { title in
            showsDetails = false
            coordinator.playTrailer(for: title)
          },
          aiAction: { feature, title in
            showsDetails = false
            askMyra(feature, title)
          })
      }
    }
  }
}

/// A movie: its picture, the release that will play, and every other release.
struct MoviePage: View {
  @ObservedObject var coordinator: AppCoordinator
  @ObservedObject var store: EntertainmentStore
  let title: EntertainmentTitle
  let showDetails: () -> Void
  @State private var selection = ""
  @Environment(\.myraAccent) private var accent

  private var ranked: [EntertainmentVersion] { BestVersionPicker.ranked(title.versions) }
  private var recommended: EntertainmentVersion? {
    TitlePlayback.best(title.versions, titleID: title.id, personal: store.personal)
  }
  private var selected: EntertainmentVersion? {
    title.versions.first { $0.id == selection } ?? recommended
  }

  @State private var choosingRelease = false

  var body: some View {
    GeometryReader { geometry in
      let narrow = geometry.size.width < 820
      let width = min(280, max(150, geometry.size.width * 0.235))
      ScrollView {
        VStack(alignment: .leading, spacing: narrow ? 24 : 36) {
          HStack(alignment: .center, spacing: narrow ? 24 : 44) {
            Color.clear.frame(width: width, height: width * 1.5)
              .overlay {
                FallbackArtworkView(
                  title: title.displayName, candidates: HomeLayout.posterArt(title), pixels: 900)
              }
              .clipShape(RoundedRectangle(cornerRadius: 14))
              .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(.primary.opacity(0.10)) }
              .shadow(color: .black.opacity(0.18), radius: 16, y: 8)
              .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: narrow ? 14 : 20) {
              VStack(alignment: .leading, spacing: 8) {
                Text(title.displayName).font(.display(narrow ? 32 : 44))
                  .textSelection(.enabled).accessibilityAddTraits(.isHeader)
                let facts = TitleFacts.line(title)
                if !facts.isEmpty {
                  Text(facts).font(.system(size: 14)).foregroundStyle(MyraColor.text2)
                }
              }
              Text(title.metadata?.overview.nonEmpty ?? "No synopsis available.")
                .font(.system(size: narrow ? 15 : 17)).lineSpacing(4)
                .fixedSize(horizontal: false, vertical: true).textSelection(.enabled)
                .frame(maxWidth: 650, alignment: .leading)
              actions
            }
            .frame(maxWidth: .infinity, alignment: .leading)
          }
          Divider()
          let columns =
            narrow
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 22))
            : AnyLayout(HStackLayout(alignment: .top, spacing: 44))
          columns {
            releases.frame(maxWidth: .infinity, alignment: .leading)
            VStack(alignment: .leading, spacing: 10) {
              DiscoveryInfoSection(title: title, store: store)
              if title.metadata?.cast?.isEmpty ?? true, let credits = title.metadata?.credits,
                !credits.isEmpty
              {
                VStack(alignment: .leading, spacing: 10) {
                  Text("Cast").font(.system(size: 17, weight: .bold))
                  Text(credits.map(\.name).joined(separator: " · "))
                    .font(.system(size: 15)).lineSpacing(4).textSelection(.enabled)
                }
              }
            }.frame(maxWidth: .infinity, alignment: .leading)
          }
          MoreLikeThisShelf(titleID: title.id, coordinator: coordinator, store: store)
        }
        .frame(maxWidth: 1100, alignment: .leading)
        .padding(narrow ? 24 : 44)
        .frame(maxWidth: .infinity)
        .background(alignment: .topTrailing) {
          if let url = title.metadata?.backdropURL {
            Color.clear.frame(width: geometry.size.width * 0.7, height: 300)
              .overlay {
                FallbackArtworkView(
                  title: title.displayName, candidates: [.image(.tmdbBackdrop, url)],
                  pixels: 1200, showsName: false)
              }.clipped()
              .mask(
                LinearGradient(colors: [.clear, .black], startPoint: .leading, endPoint: .trailing)
              )
              .mask(LinearGradient(colors: [.black, .clear], startPoint: .top, endPoint: .bottom))
              .opacity(0.23).allowsHitTesting(false).accessibilityHidden(true)
          }
        }
      }
    }
    .onChange(of: title.id, initial: true) { _, _ in selection = recommended?.id ?? "" }
    .onChange(of: store.personal.titleQualities?[title.id]) { _, _ in
      selection = recommended?.id ?? ""
    }
  }

  private var actions: some View {
    let resume = title.resumeVersion
    return VStack(alignment: .leading, spacing: 10) {
      FlowLayout(spacing: 8) {
        if let resume, let start = TitlePlayback.start(title, personal: store.personal) {
          Button {
            coordinator.play(start)
          } label: {
            Label(start.label, systemImage: "play.fill")
          }
          .buttonStyle(PageButtonStyle(prominent: true))
          .keyboardShortcut(.defaultAction)
          .help(resume.media.entry.name)
        }
        if let selected {
          Button {
            coordinator.playChosenVersion(selected.media)
          } label: {
            Label(
              resume == nil ? "Play" : "Start over",
              systemImage: resume == nil ? "play.fill" : "gobackward")
          }
          .buttonStyle(PageButtonStyle(prominent: resume == nil, large: true))
          .keyboardShortcut(resume == nil ? .defaultAction : nil)
          if !selected.media.entry.url.isFileURL {
            Button {
              coordinator.download(selected, title: title.displayName)
            } label: {
              Label(
                "Download", systemImage: "arrow.down.to.line")
            }
            .buttonStyle(PageButtonStyle(large: true))
          }
        }
        WatchlistToggle(titleID: title.id, store: store).buttonStyle(PageButtonStyle(large: true))
      }
      FlowLayout(spacing: 16) {
        Button {
          coordinator.playTrailer(for: title)
        } label: {
          Label("Trailer", systemImage: "play.fill")
        }
        .buttonStyle(QuietButtonStyle())
        .accessibilityIdentifier("title.trailer")
        Button(store.personal.watched.contains(title.id) ? "Mark Unwatched" : "Mark Watched") {
          store.toggleWatched(title.id)
        }
        .buttonStyle(QuietButtonStyle())
        Button("Details", action: showDetails).buttonStyle(QuietButtonStyle())
      }
    }
  }

  private var releases: some View {
    VStack(alignment: .leading, spacing: 10) {
      Text(ranked.count > 1 ? "Selected version" : "Playing from")
        .font(.system(size: 17, weight: .bold))
      if let selected {
        HStack(spacing: 12) {
          Text(TitlePlayback.resolution(selected) ?? "Unknown quality")
            .font(.system(size: 13, weight: .semibold)).foregroundStyle(accent.color)
            .padding(7).background(MyraColor.fill2, in: RoundedRectangle(cornerRadius: 7))
          VStack(alignment: .leading, spacing: 3) {
            Text(TitlePlayback.size(selected) ?? "Size unknown").fontWeight(.semibold)
            Text(ReleaseList.detail(selected)).foregroundStyle(MyraColor.text2)
          }
          if ranked.count > 1 {
            Button("Change") { choosingRelease = true }
              .buttonStyle(PageButtonStyle())
              .popover(isPresented: $choosingRelease) {
                VStack(alignment: .leading, spacing: 12) {
                  AlwaysUseMenu(title: title, store: store)
                  ScrollView {
                    ReleaseList(
                      versions: ranked, recommendedID: recommended?.id, selection: $selection,
                      play: {
                        choosingRelease = false
                        playRelease($0)
                      },
                      download: { coordinator.download($0, title: title.displayName) })
                  }
                  Button("Done") { choosingRelease = false }.keyboardShortcut(.defaultAction)
                }.padding(16).frame(width: 640, height: min(400, 120 + CGFloat(ranked.count) * 52))
              }
          } else if store.personal.titleQualities?[title.id] != nil {
            AlwaysUseMenu(title: title, store: store)
          }
        }
        .help(selected.media.entry.name)
        .contextMenu {
          Button("Play") { playRelease(selected) }
          if !selected.media.entry.url.isFileURL {
            Button("Download") { coordinator.download(selected, title: title.displayName) }
          }
          Button("Copy Link") {
            NSPasteboard.general.clearContents()
            NSPasteboard.general.setString(
              selected.media.entry.url.absoluteString, forType: .string)
          }
        }
      }
    }
  }

  private func playRelease(_ version: EntertainmentVersion) {
    if TitlePlayback.resumable(version) {
      coordinator.resumeVersion(version)
    } else {
      coordinator.playChosenVersion(version.media)
    }
  }
}

extension String {
  var nonEmpty: String? { isEmpty ? nil : self }
}

/// Add to or remove from the Watchlist. The caller chooses the button style.
struct WatchlistToggle: View {
  let titleID: String
  @ObservedObject var store: EntertainmentStore

  var body: some View {
    let saved = store.personal.watchlist.contains(titleID)
    Button {
      store.toggleWatchlist(titleID)
    } label: {
      Label("Watchlist", systemImage: saved ? "checkmark" : "plus")
    }
    .help(saved ? "Remove from Watchlist" : "Add to Watchlist")
    .accessibilityLabel(saved ? "Remove from Watchlist" : "Add to Watchlist")
    .accessibilityAddTraits(saved ? .isSelected : [])
  }
}

/// Buttons on neutral pages: the accent when prominent, graphite otherwise.
struct PageButtonStyle: ButtonStyle {
  var prominent = false
  var large = false
  @Environment(\.myraAccent) private var accent
  @Environment(\.isEnabled) private var isEnabled

  func makeBody(configuration: Configuration) -> some View {
    configuration.label
      .font(.system(size: prominent ? 14 : 13, weight: prominent ? .semibold : .medium))
      .lineLimit(1)
      .padding(.horizontal, prominent ? 20 : 13)
      .frame(height: prominent || large ? 42 : 32)
      .foregroundStyle(prominent ? accent.ink : MyraColor.text)
      .background(
        prominent
          ? accent.color.opacity(configuration.isPressed ? 0.8 : 1)
          : (configuration.isPressed ? MyraColor.fill2 : MyraColor.fill2.opacity(0.75)),
        in: RoundedRectangle(cornerRadius: prominent || large ? 10 : 8)
      )
      .contentShape(RoundedRectangle(cornerRadius: 8))
      .opacity(isEnabled ? 1 : 0.45)
  }
}
