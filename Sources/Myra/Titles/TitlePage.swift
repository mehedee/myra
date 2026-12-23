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

  var body: some View {
    GeometryReader { geometry in
      let narrow = geometry.size.width < 820
      ScrollView {
        VStack(alignment: .leading, spacing: 0) {
          Color.clear
            .frame(height: min(390, max(220, geometry.size.width * 0.32)))
            .overlay {
              FallbackArtworkView(
                title: title.displayName, candidates: HomeLayout.wideArt(title), pixels: 1600,
                showsName: false)
            }
            .clipShape(DiagonalShape(edge: .bottom, slant: 44))
            .accessibilityHidden(true)
          HStack(alignment: .top, spacing: 26) {
            Color.clear.frame(width: narrow ? 130 : 176, height: narrow ? 195 : 264)
              .overlay {
                FallbackArtworkView(
                  title: title.displayName, candidates: HomeLayout.posterArt(title))
              }
              .clipShape(RoundedRectangle(cornerRadius: 12))
              .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(.white.opacity(0.14)) }
              .background {
                RoundedRectangle(cornerRadius: 15).fill(MyraColor.content).padding(-4)
              }
              .padding(.top, -92)
            VStack(alignment: .leading, spacing: 10) {
              Text(title.displayName).font(.display(narrow ? 26 : 36)).lineLimit(3)
                .textSelection(.enabled)
                .accessibilityAddTraits(.isHeader)
              Text(TitleFacts.line(title)).font(.system(size: 14)).foregroundStyle(MyraColor.text2)
              actions.padding(.top, 4)
            }
            .padding(.top, 10)
          }
          .padding(.horizontal, HomeLayout.pageInset)
          let columns =
            narrow
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 30))
            : AnyLayout(HStackLayout(alignment: .top, spacing: 40))
          columns {
            releases.frame(maxWidth: .infinity, alignment: .topLeading)
            story.frame(maxWidth: narrow ? .infinity : 420, alignment: .topLeading)
          }
          .padding(HomeLayout.pageInset)
          .padding(.top, 8)
          MoreLikeThisShelf(titleID: title.id, coordinator: coordinator, store: store)
            .padding(.horizontal, HomeLayout.pageInset)
            .padding(.bottom, 30)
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
          let facts = TitlePlayback.facts(selected)
          Button {
            coordinator.playChosenVersion(selected.media)
          } label: {
            Label(
              (resume == nil ? "Play" : "Start over ·") + (facts.isEmpty ? "" : " \(facts)"),
              systemImage: resume == nil ? "play.fill" : "gobackward")
          }
          .buttonStyle(PageButtonStyle(prominent: resume == nil, large: true))
          .keyboardShortcut(resume == nil ? .defaultAction : nil)
          if !selected.media.entry.url.isFileURL {
            Button {
              coordinator.download(selected, title: title.displayName)
            } label: {
              Label(
                "Download\(facts.isEmpty ? "" : " \(facts)")", systemImage: "arrow.down.to.line")
            }
            .buttonStyle(PageButtonStyle(large: true))
          }
        }
      }
      FlowLayout(spacing: 8) {
        WatchlistToggle(titleID: title.id, store: store).buttonStyle(PageButtonStyle())
        Button {
          coordinator.playTrailer(for: title)
        } label: {
          Label("Trailer", systemImage: "play.fill")
        }
        .buttonStyle(PageButtonStyle())
        .accessibilityIdentifier("title.trailer")
        Button(store.personal.watched.contains(title.id) ? "Mark Unwatched" : "Mark Watched") {
          store.toggleWatched(title.id)
        }
        .buttonStyle(PageButtonStyle())
        Button("Details", action: showDetails).buttonStyle(PageButtonStyle())
      }
    }
  }

  private var releases: some View {
    VStack(alignment: .leading, spacing: 10) {
      HStack {
        Text(title.versions.count == 1 ? "Release" : "Releases").font(
          .system(size: 17, weight: .bold))
        Spacer()
        AlwaysUseMenu(title: title, store: store)
      }
      ReleaseList(
        versions: ranked, recommendedID: recommended?.id, selection: $selection,
        play: {
          if TitlePlayback.resumable($0) {
            coordinator.resumeVersion($0)
          } else {
            coordinator.playChosenVersion($0.media)
          }
        },
        download: { coordinator.download($0, title: title.displayName) })
    }
  }

  private var story: some View {
    VStack(alignment: .leading, spacing: 10) {
      Text("Story").font(.system(size: 17, weight: .bold))
      Text(
        title.metadata?.overview.nonEmpty
          ?? "No synopsis yet. Myra has not matched this title with TMDB."
      )
      .font(.system(size: 13.5)).lineSpacing(4).textSelection(.enabled)
      .foregroundStyle(title.metadata?.overview.nonEmpty == nil ? MyraColor.text2 : MyraColor.text)
      DiscoveryInfoSection(title: title, store: store).padding(.top, 6)
      if title.metadata?.cast?.isEmpty ?? true, let credits = title.metadata?.credits,
        !credits.isEmpty
      {
        Text("Cast").font(.system(size: 17, weight: .bold)).padding(.top, 12)
        Text(credits.map(\.name).joined(separator: " · "))
          .font(.system(size: 13.5)).lineSpacing(4).textSelection(.enabled)
      }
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
