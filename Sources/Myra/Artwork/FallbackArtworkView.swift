import AppKit
import SwiftUI

/// Shows the first candidate that loads, moving on after a failure or a missing image.
/// The title card is shown while loading and whenever no candidate loads.
struct FallbackArtworkView: View {
  let title: String
  let candidates: [ArtworkCandidate]
  var loader: ArtworkLoader = .shared
  /// Longest side to decode. Posters and stills use the default; banners ask for more.
  var pixels = 640
  /// Whether a generated cover carries the title. Off where the name stands beside it.
  var showsName = true

  @State private var loaded: LoadedArtwork?

  var body: some View {
    ZStack {
      if let artwork = loaded ?? ArtworkImages.cached(candidates, pixels: pixels) {
        Image(nsImage: artwork.image)
          .resizable()
          .scaledToFill()
      } else {
        TitleCardView(title: title, showsName: showsName)
      }
    }
    .clipped()
    .task(id: candidates) {
      loaded = nil
      loaded = await ArtworkImages.load(candidates, pixels: pixels, loader: loader)
    }
  }
}
