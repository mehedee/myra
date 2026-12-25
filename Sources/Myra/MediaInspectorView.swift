import SwiftUI

struct MediaInspectorView: View {
  @ObservedObject var model: MediaInspectorModel
  @ObservedObject var library: LibraryController
  let play: (GlobalSearchResult) -> Void
  @State private var correction = ""
  @State private var correctionYear = ""
  @State private var correctionID = ""

  var body: some View {
    ScrollView {
      if let media = model.selected {
        VStack(alignment: .leading, spacing: 16) {
          HStack {
            Text("Information").font(.ui(size: 13, weight: .bold))
            Spacer()
            Button {
              model.close()
            } label: {
              Image(systemName: "xmark")
            }
            .buttonStyle(.plain).help("Close Information")
          }
          Text("Online Information").font(.ui(size: 13, weight: .bold))
          if model.isLoading { ProgressView("Loading from OMDb…") }
          if let error = model.metadataError {
            Text(error).font(.ui(size: 10)).foregroundStyle(.secondary)
            Button("Retry") { model.load(library: library) }
          }
          if let artwork = artwork(media) {
            AsyncImage(url: artwork) { image in
              image.resizable().scaledToFit()
            } placeholder: {
              RoundedRectangle(cornerRadius: 8).fill(.quaternary).frame(height: 150)
            }
            .frame(maxHeight: 240).clipShape(RoundedRectangle(cornerRadius: 8))
          }
          Text(MovieMetadata.available(model.metadata?.title) ?? model.identity.title)
            .font(.display(18)).textSelection(.enabled)
          if let rating = MovieMetadata.available(model.metadata?.imdbRating) {
            Label("IMDb \(rating) / 10", systemImage: "star.fill").foregroundStyle(.yellow)
          }
          if let plot = MovieMetadata.available(model.metadata?.plot) {
            Text(plot).textSelection(.enabled)
          }
          Button {
            play(media)
          } label: {
            Label("Play", systemImage: "play.fill")
          }
          .buttonStyle(.borderedProminent)
          if let metadata = model.metadata {
            field("Year", metadata.year)
            field("Released", metadata.released)
            field("Runtime", metadata.runtime)
            field("Genre", metadata.genre)
            field("Director", metadata.director)
            field("Cast", metadata.actors)
            field("Language", metadata.language)
            field("Country", metadata.country)
            field("Rated", metadata.rated)
            field("Awards", metadata.awards)
            if let id = metadata.imdbID,
              id.range(of: "^tt[0-9]{7,10}$", options: .regularExpression) != nil,
              let url = URL(string: "https://www.imdb.com/title/\(id)/")
            {
              Link("View on IMDb", destination: url)
            }
            Text("Metadata via OMDb • CC BY-NC 4.0").font(.ui(size: 10)).foregroundStyle(.secondary)
          }
          DisclosureGroup("Correct Match") {
            VStack(alignment: .leading, spacing: 8) {
              Text("Automatic filename matches may be incorrect. Enter a title/year or IMDb ID.")
                .font(.ui(size: 10)).foregroundStyle(.secondary)
              TextField("Title", text: $correction)
              TextField("Release year (optional)", text: $correctionYear)
              TextField("IMDb ID, e.g. tt0133093", text: $correctionID)
              Button("Look Up") {
                let year = correctionYear.trimmingCharacters(in: .whitespacesAndNewlines)
                let id = correctionID.trimmingCharacters(in: .whitespacesAndNewlines)
                model.identity = MediaIdentity(
                  title: correction.trimmingCharacters(in: .whitespacesAndNewlines),
                  year: year.isEmpty ? nil : year, imdbID: id.isEmpty ? nil : id)
                model.load(library: library)
              }
              .disabled(
                correction.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                  && correctionID.isEmpty)
            }.textFieldStyle(.roundedBorder).padding(.top, 8)
          }
          Divider()
          Text("Local Information").font(.ui(size: 13, weight: .bold))
          field("File name", media.entry.name)
          field("Category", media.categoryName)
          field(
            "Size",
            media.entry.size.map {
              Foundation.ByteCountFormatter.string(fromByteCount: $0, countStyle: .file)
            } ?? "Unavailable")
          field("Duration", model.technicalDetails["Duration"] ?? "Unavailable")
          field("FPS + Resolution", StreamDetailsPresentation.videoFormat(model.technicalDetails))
          if model.isProbing { ProgressView("Inspecting stream…") }
          field("Path", media.relativePath)
          if let modified = media.entry.modifiedAt {
            field("Modified", modified.formatted(date: .abbreviated, time: .shortened))
          }
          ForEach(model.technicalDetails.keys.sorted(), id: \.self) { key in
            if !["Duration", "Resolution", "Frame rate"].contains(key) {
              field(key, model.technicalDetails[key])
            }
          }
          if let error = model.technicalError {
            Text(error).foregroundStyle(.secondary).font(.ui(size: 10))
          }
        }
        .padding(16)
        .onAppear { resetCorrection() }
        .onChange(of: media.id) { _, _ in resetCorrection() }
      }
    }
    .frame(maxWidth: .infinity)
  }

  @ViewBuilder private func field(_ name: String, _ value: String?) -> some View {
    if let value = MovieMetadata.available(value) {
      VStack(alignment: .leading, spacing: 3) {
        Text(name).font(.ui(size: 10)).foregroundStyle(.secondary)
        Text(value).textSelection(.enabled).fixedSize(horizontal: false, vertical: true)
      }
    }
  }
  private func resetCorrection() {
    correction = model.identity.title
    correctionYear = model.identity.year ?? ""
    correctionID = ""
  }
  private func artwork(_ media: GlobalSearchResult) -> URL? {
    if let local = media.artworkURL { return local }
    guard let value = model.metadata?.poster, let url = URL(string: value), url.scheme == "https"
    else { return nil }
    return url
  }
}

enum StreamDetailsPresentation {
  static func videoFormat(_ details: [String: String]) -> String {
    let resolution = details["Resolution"]?.replacingOccurrences(of: "×", with: "x")
      .replacingOccurrences(of: " ", with: "")
    let fps = details["Frame rate"]?.replacingOccurrences(of: "fps", with: "")
      .trimmingCharacters(in: .whitespacesAndNewlines)
    if let resolution, let fps { return "\(resolution) @ \(fps)fps" }
    if let resolution { return resolution }
    if let fps { return "\(fps)fps" }
    return "Unavailable"
  }
}
