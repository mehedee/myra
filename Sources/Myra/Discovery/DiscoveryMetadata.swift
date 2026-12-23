import Foundation

/// The Discovery v2 part of a TMDB details response (spec section 1). The details request appends
/// these blocks; no other TMDB request is added and only the TMDB id is sent.
struct TMDBDiscoveryDetails: Decodable, Sendable {
  struct Named: Decodable, Sendable {
    var id: Int?
    var name: String?
  }
  struct Keywords: Decodable, Sendable {
    var keywords: [Named]?
    var results: [Named]?
  }
  struct CastMember: Decodable, Sendable {
    var id: Int?
    var name: String?
    var character: String?
    var order: Int?
    var job: String?
  }
  struct Credits: Decodable, Sendable {
    var cast: [CastMember]?
    var crew: [CastMember]?
  }
  struct ReleaseDate: Decodable, Sendable {
    var certification: String?
    var type: Int?
  }
  struct ReleaseCountry: Decodable, Sendable {
    var country: String?
    var releaseDates: [ReleaseDate]?
    enum CodingKeys: String, CodingKey {
      case country = "iso_3166_1"
      case releaseDates = "release_dates"
    }
  }
  struct ContentRating: Decodable, Sendable {
    var country: String?
    var rating: String?
    enum CodingKeys: String, CodingKey {
      case rating
      case country = "iso_3166_1"
    }
  }
  struct Results<T: Decodable & Sendable>: Decodable, Sendable { var results: [T]? }
  struct Identified: Decodable, Sendable { var id: Int? }
  struct ExternalIDs: Decodable, Sendable {
    var imdbID: String?
    enum CodingKeys: String, CodingKey { case imdbID = "imdb_id" }
  }

  var tagline: String?
  var imdbID: String?
  var keywords: Keywords?
  var credits: Credits?
  var createdBy: [Named]?
  var releaseDates: Results<ReleaseCountry>?
  var contentRatings: Results<ContentRating>?
  var videos: Results<TrailerCandidate>?
  var recommendations: Results<Identified>?
  var similar: Results<Identified>?
  var externalIDs: ExternalIDs?

  enum CodingKeys: String, CodingKey {
    case tagline, keywords, credits, videos, recommendations, similar
    case imdbID = "imdb_id"
    case createdBy = "created_by"
    case releaseDates = "release_dates"
    case contentRatings = "content_ratings"
    case externalIDs = "external_ids"
  }

  /// `append_to_response` for the details request.
  static func append(for kind: EntertainmentKind) -> String {
    kind == .movie
      ? "videos,credits,keywords,release_dates,recommendations,similar"
      : "videos,credits,keywords,content_ratings,recommendations,similar,external_ids"
  }

  /// US certification only. Movies scan theatrical (3), then digital (4), then the rest.
  func certification(kind: EntertainmentKind) -> String? {
    func clean(_ value: String?) -> String? {
      guard let value = value?.trimmingCharacters(in: .whitespaces), !value.isEmpty else {
        return nil
      }
      return value
    }
    if kind == .series {
      return (contentRatings?.results ?? []).first { $0.country == "US" && clean($0.rating) != nil }
        .flatMap { clean($0.rating) }
    }
    guard let us = (releaseDates?.results ?? []).first(where: { $0.country == "US" }) else {
      return nil
    }
    let dates = us.releaseDates ?? []
    let ordered =
      dates.filter { $0.type == 3 } + dates.filter { $0.type == 4 }
      + dates.filter { $0.type != 3 && $0.type != 4 }
    return ordered.lazy.compactMap { clean($0.certification) }.first
  }

  /// The chosen YouTube key: an official Trailer, else a Trailer, else a Teaser.
  var trailerKey: String? {
    let usable = (videos?.results ?? []).filter {
      $0.site == "YouTube" && TrailerCandidate.youTubeURL(key: $0.key ?? "") != nil
    }
    let chosen =
      usable.first { $0.type == "Trailer" && $0.official == true }
      ?? usable.first { $0.type == "Trailer" } ?? usable.first { $0.type == "Teaser" }
    return chosen?.key
  }

  /// Copies the Discovery v2 fields into metadata built from the same response.
  func apply(to metadata: inout EntertainmentMetadata, kind: EntertainmentKind, now: Date = .now) {
    metadata.tagline = tagline.flatMap { $0.isEmpty ? nil : $0 }
    metadata.certification = certification(kind: kind)
    var seenKeywords = Set<Int>()
    let rawKeywords = (kind == .movie ? keywords?.keywords : keywords?.results) ?? []
    metadata.keywords = Array(
      rawKeywords.compactMap { item -> EntertainmentKeyword? in
        guard let id = item.id, seenKeywords.insert(id).inserted else { return nil }
        return EntertainmentKeyword(id: id, name: item.name ?? "")
      }.prefix(20))
    var seenPeople = Set<Int>()
    let rawDirectors: [Named] =
      kind == .movie
      ? (credits?.crew ?? []).filter { $0.job == "Director" }.map {
        Named(id: $0.id, name: $0.name)
      }
      : createdBy ?? []
    metadata.directors = Array(
      rawDirectors.compactMap { item -> EntertainmentPerson? in
        guard let id = item.id, seenPeople.insert(id).inserted else { return nil }
        return EntertainmentPerson(id: id, name: item.name ?? "")
      }.prefix(3))
    // Stable sort by billing order; a missing order goes last.
    let cast = (credits?.cast ?? []).enumerated().sorted {
      let left = $0.element.order ?? .max
      let right = $1.element.order ?? .max
      return left != right ? left < right : $0.offset < $1.offset
    }.map(\.element)
    metadata.cast = cast.prefix(8).compactMap { member in
      member.id.map {
        EntertainmentCastMember(id: $0, name: member.name ?? "", character: member.character)
      }
    }
    let key = trailerKey
    metadata.trailerKey = key
    if let key, let url = TrailerCandidate.youTubeURL(key: key) { metadata.trailerURL = url }
    metadata.tmdbRecommendationIds = Array(
      (recommendations?.results ?? []).compactMap(\.id).prefix(20))
    metadata.tmdbSimilarIds = Array((similar?.results ?? []).compactMap(\.id).prefix(20))
    let imdb = (kind == .movie ? imdbID : externalIDs?.imdbID) ?? imdbID
    metadata.imdbID = imdb.flatMap {
      $0.range(of: "^tt[0-9]{7,10}$", options: .regularExpression) == nil ? nil : $0
    }
    metadata.discoveryFetchedAt = now
  }
}

extension EntertainmentMetadata {
  /// The trailer web link from the stored key (spec 9.1), re-validated before use.
  var trailerWebURL: URL? {
    if let trailerKey, let url = TrailerCandidate.youTubeURL(key: trailerKey) { return url }
    return openableTrailerURL
  }

  /// A record from before Discovery v2: refetched by the normal background queue.
  var needsDiscoveryRefresh: Bool { discoveryFetchedAt == nil }
}

/// IMDb and Rotten Tomatoes ratings from the OMDb answer Myra already cached (spec 1.9). Display
/// only; never used in scores.
struct OMDbRatings: Equatable, Sendable {
  var imdb: Double?
  var rottenTomatoes: Int?

  var isEmpty: Bool { imdb == nil && rottenTomatoes == nil }

  private struct Payload: Decodable {
    struct Rating: Decodable {
      var source: String?
      var value: String?
      enum CodingKeys: String, CodingKey {
        case source = "Source"
        case value = "Value"
      }
    }
    var imdbRating: String?
    var ratings: [Rating]?
    enum CodingKeys: String, CodingKey {
      case imdbRating
      case ratings = "Ratings"
    }
  }

  static func parse(_ json: String) -> OMDbRatings? {
    guard let payload = try? JSONDecoder().decode(Payload.self, from: Data(json.utf8)) else {
      return nil
    }
    var result = OMDbRatings()
    if let text = payload.imdbRating, text != "N/A", let value = Double(text) {
      result.imdb = value
    }
    if let text = payload.ratings?.first(where: { $0.source == "Rotten Tomatoes" })?.value,
      let value = Int(text.replacingOccurrences(of: "%", with: ""))
    {
      result.rottenTomatoes = value
    }
    return result.isEmpty ? nil : result
  }
}
