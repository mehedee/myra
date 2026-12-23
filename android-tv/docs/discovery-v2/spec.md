# Myra Discovery v2 — cross-platform spec

Status: draft 1 (2026-12-22). Applies to macOS (Swift), Android TV (Kotlin) and desktop (C#).
Reference: `reference.py` computes every fixture value. Run `python3 -I reference.py fixtures --check`.
Terms in **bold** are defined once and reused exactly.

## 0. Conventions

1. Use IEEE-754 doubles. Evaluate each sum in the order written here. Do not reorder terms.
2. Compare strings by Unicode code point (Kotlin `compareTo`, C# `StringComparison.Ordinal`; identical for BMP text).
3. **titleKey** = display title (`metadata.title`, else file-derived `name`), lowercased with the invariant/root locale. No article stripping.
4. **now** is one instant per computation. All times are UTC instants.
5. AI is out of scope. Nothing in this spec sends personal data off the device.

## 1. Metadata additions

All new fields are optional and decode as absent/empty from older caches.

1. Request: the existing details call `GET /3/{movie|tv}/{id}` gains one `append_to_response`:
   - movie: `videos,credits,keywords,release_dates,recommendations,similar`
   - tv: `videos,credits,keywords,content_ratings,recommendations,similar,external_ids`
   No other TMDB request is added. The request carries only the TMDB id.
2. `tagline`: details `tagline`; empty string → absent.
3. `certification` (US only):
   - movie: in `release_dates.results` with `iso_3166_1 == "US"`, take the first non-empty `certification`, scanning entries of type 3, then 4, then all others, each in TMDB order.
   - tv: `content_ratings.results` entry with `iso_3166_1 == "US"`, non-empty `rating`.
   - Fallback: absent. Do not substitute another country's rating. The UI hides the badge.
4. `keywords`: `[{id, name}]` from `keywords.keywords` (movie) or `keywords.results` (tv). TMDB order, de-duplicated by id, at most 20.
5. `directors`: `[{id, name}]`. Movie: `credits.crew` where `job == "Director"`. TV: details `created_by`. TMDB order, de-duplicated by id, at most 3.
6. `cast`: `[{id, name, character}]` from `credits.cast`, stable-sorted by `order` ascending, first 8.
7. `trailerKey`: from `videos.results`, keep `site == "YouTube"` and key matching `^[A-Za-z0-9_-]{6,20}$`. Choose the first official `Trailer`, else the first `Trailer`, else the first `Teaser`. Else absent. The existing `trailerURL` is derived from it (section 9).
8. `tmdbRecommendationIds`, `tmdbSimilarIds`: `results[].id` of the appended first pages, TMDB order, at most 20 each.
9. OMDb (only if the user has an OMDb key and an IMDb id is known; uses the existing OMDb request): `imdbRating` (double, "N/A" → absent), `rottenTomatoes` (integer percent from the `Ratings` entry "Rotten Tomatoes"). Display only. Never used in scores.
10. Freshness: store `discoveryFetchedAt`. Metadata is fresh for 7 days (same as `LibraryIndex.metadataFreshness`, macOS). Stale metadata stays usable. A stale or pre-v2 record (no `discoveryFetchedAt`) is refetched by the normal background metadata queue, never in a burst on upgrade. After a failure, retry after 1 day.

## 2. Feedback model

1. **thumb** ∈ {`down`, `up`, `love`}. Stored as a new optional top-level personal-data map `thumbs: {titleId: thumb}`.
2. **effective thumb** of a title, first rule that applies:
   1. `thumbs[id]` if present (explicit thumbs win).
   2. `recommendationFeedback.liked` contains id → `up`; else `disliked` contains id → `down`.
   3. `ratings[id]` (stars): 1–2 → `down`, 3 → none, 4 → `up`, 5 → `love`.
   4. none.
3. Writing a thumb sets `thumbs[id]` and mirrors it for older app versions: `up`/`love` → add to `liked`, remove from `disliked`; `down` → the reverse. Clearing removes `thumbs[id]` and the id from both sets. Stars then apply again.
4. Migration is read-time only. Never rewrite, drop or merge `ratings`, `notes`, `liked`, `disliked`, `dismissed` or `schemaVersion`. Older apps ignore `thumbs` (Swift Codable and System.Text.Json ignore unknown keys; Kotlin uses `ignoreUnknownKeys = true`).
5. Profile import merges `thumbs` per id: the current profile wins.
6. **active dismissal**: `recommendationFeedback.dismissed[id]` with `now − dismissedAt < 18 h`.
   TV rule (Android TV): the dismissal lasts until the later of 18 h after `dismissedAt` or the next 05:00 local time after `dismissedAt`. It applies everywhere: Home rows, mood picks, More Like This and the Pick screen.

## 3. Taste profile v2

1. **completed**: the title's latest history record has `seconds / duration ≥ 0.9`. History is keyed by file URL; map each file to its title first, keep the record with the latest `updated`, ignore `seconds ≤ 0`.
2. **watched** = `personal.watched` ∪ completed titles.
3. **played**: the title has at least one history record with `seconds > 0`.
4. Weight per library title: `w = 1·[watched] + 0.5·[played] + T`, with T = 3 (`love`), 2 (`up`), −2 (`down`), 0 (none). Skip titles with `w == 0`.
5. Features per title (families): `genre` = TMDB genre name trimmed and lowercased; `keyword` = keyword id; `cast` = person id (first 8); `director` = person id. De-duplicate within a title. No metadata → no features.
6. `raw[family][feature] += w` for every feature.
7. Normalise per family: `affinity = raw / M`, where `M` = the largest `|raw|` in that family. Range −1…1. If `M == 0`, the family is empty.
8. **familyAffinity(c, F)**: take the affinities of c's features in F (missing → 0), sort descending, keep the first `min(3, n)`, return their mean; 0 if c has no features in F.
9. **taste(c)** = `0.45·genre + 0.25·keyword + 0.15·cast + 0.15·director` (familyAffinity values). Range −1…1.

## 4. Scoring

1. **excluded**: watched, effective thumb `down`, or active dismissal. Excluded titles never appear in rows or mood picks.
2. **effectiveRuntime**: `metadata.runtimeMinutes` if > 0, else 110 (movie) or 45 (series, per episode). Never drop a title for unknown runtime.
3. **weightedRating** (existing formula, macOS `HomeCatalogueEngine`, Android `CatalogueIndex`): `(v·R + 50·6.5) / (v + 50)` with v = voteCount, R = TMDB vote average; 0 without metadata.
4. **historySimilarity(c)** = max of `similarity(p, c)` over **positive** titles p ≠ c (watched or thumb `up`/`love`, and not `down`); 0 if none.
5. **recency(c)** = `clamp(1 − ageDays/180, 0, 1)`, `ageDays = (now − addedAt) / 86400 s`. **addedAt** = the title's latest `firstDiscovered`.
6. **personalScore(c)** = `0.40·((taste(c)+1)/2) + 0.30·historySimilarity(c) + 0.20·(weightedRating(c)/10) + 0.10·recency(c)` (+ `0.05·jitter(c)` when jitter is on).
7. **jitter(c)** = `FNV1a64(utf8(id), offset 0xcbf29ce484222325 XOR seed, prime 0x100000001b3) mod 1000 / 1000`, unsigned. The seed is the local evening's epoch day, as on Android. Fixtures set jitter off: the term is 0, not renormalised.
8. **standard tie-break** after any primary key: weightedRating desc, then titleKey asc, then id asc.
9. Mood picks keep the six-term v1 scorer (`0.35 mood + 0.20 taste + 0.15 timeFit + 0.10 dayPart + 0.10 rating + 0.10 jitter`, −0.5 avoided genre, −0.2 played within 3 days and not resumable). Changes:
   - taste term = `clamp(taste(c), 0, 1)`; remove the +0.05 liked-genre bonus (now inside taste).
   - Use effectiveRuntime. A title exceeds the budget only if effectiveRuntime > budget minutes.
   - Mood keyword match also accepts a TMDB keyword name equal to a mood keyword.
   - The mood **rating** term stays `clamp((R ?? 5)/10, 0, 1)`.
   - **resumable**: latest history record exists and the title is not completed.
   - Exclusions: section 4.1. Sort: score desc, then standard tie-break. Limit 8.

## 5. Match %

`match = floor(50 + 49·clamp((personalScore − 0.25)/0.5, 0, 1) + 0.5)`. Integer 50…99. Shown as "95% match".

## 6. Similarity

1. `J(X,Y) = |X∩Y| / |X∪Y|` (0 if the union is empty). `O(X,Y) = |X∩Y| / min(|X|,|Y|)` (0 if either is empty).
2. `similarity(a,b) = 0.35·J(genre) + 0.30·J(keyword) + 0.15·O(cast) + 0.10·O(director) + bonus`, capped at 1. `similarity(a,a) = 1`.
3. bonus = 0.10 when both have metadata, `a.kind == b.kind` (TMDB ids are per kind), and `b.tmdbId` is in `a.tmdbRecommendationIds` or `a.tmdbSimilarIds`. Not symmetric.
4. Candidates are library titles only. TMDB ids that are not in the library are ignored; never fetched.

## 7. Rows

1. Constants: **rowLength** 20, **minRowItems** 4, at most 5 genre rows. Fixtures also run (3, 2) and (3, 3).
2. **pool** = library titles that are not excluded. Build rows in this order. Keep one **used** set: a row takes only titles not in used, cuts to rowLength, is omitted if it has fewer than minRowItems, else adds its titles to used.
   1. "Top Picks for You": pool by personalScore desc, standard tie-break.
   2. Because rows. **Seeds**: titles that are watched or effective `love`, not `down`, ordered by latest history `updated` desc (none → last), then id asc; first 3. Candidates: pool minus the seed with `similarity(seed, c) ≥ 0.20`, by similarity desc, standard tie-break. Title: "Because you loved {seed}" if the seed is `love`, else "Because you watched {seed}".
   3. Genre rows: genres with affinity > 0, by affinity desc, then key asc. For each: pool titles with that genre, by personalScore. Title: "{Genre} for You", where Genre is the TMDB name as first found in library order. Stop after 5 shown rows; omitted rows do not count.
   4. "Short on Time": pool titles with effectiveRuntime ≤ 100, by personalScore.
3. More Like This (detail page, not a Home row): all library titles except the title itself, effective `down` and active dismissals (watched allowed), with `similarity(title, c) ≥ 0.10`, by similarity desc, standard tie-break, first 20.
4. Card **reason** (one line, first rule that applies):
   1. p = the positive title (≠ c) with the highest `similarity(p, c)`; ties → smaller id. If that value ≥ 0.30: "Because you liked {p}" when p is `up`/`love`, else "Because you watched {p}".
   2. The c genre with the highest affinity (ties → key asc); if ≥ 0.5: "You often watch {genre key}".
   3. weightedRating ≥ 7.5: "Rated {R} on TMDB", R = raw vote average to one decimal, `floor(R·10 + 0.5)/10`.
   4. `now − addedAt < 14 days`: "New in your library".
   5. Else "Unwatched in your library".

## 8. Sort and filter vocabulary

1. Sort keys (default direction; then the standard tie-break unless stated):
   - `recommended`: personalScore desc.
   - `match`: match desc, then personalScore desc.
   - `yourRating`: stars desc; titles without stars last.
   - `tmdbRating`: weightedRating desc, then voteCount desc, then titleKey, id.
   - `recentlyAdded`: addedAt desc.
   - `releaseDate`: `metadata.releaseDate` (ISO date) desc; missing last.
   - `runtime`: effectiveRuntime asc.
   - `title`: titleKey asc, then id asc.
2. Reverse flips only the primary key. Missing values stay last. Tie-breaks keep their direction (weightedRating desc, titleKey asc, id asc). For `title` reversed: titleKey desc, id asc.
3. Facets: AND across facets, OR within a facet. Empty facet = no filter.
   - `kind` {movie, series}; `genre` (case-insensitive name); `language` (`metadata.language`, ISO 639-1; no metadata fails); `yearFrom`/`yearTo` (inclusive, release year; no date fails when either is set); `quality` (any version's quality label: 2160p, 1080p, 720p, SD); `source` (any version's source name).
   - `runtimeMin`/`runtimeMax`: inclusive, on effectiveRuntime.
   - `minRating`: raw TMDB vote average ≥ value; no metadata fails.
   - `unwatchedOnly`: not watched (section 3.2).
4. Filtering never reorders; apply the sort after the filter.

## 9. Trailer launch contract

1. Web URL: `https://www.youtube.com/watch?v={trailerKey}`. Re-validate the key regex before use.
2. macOS and desktop: the in-app trailer player if present, else the default browser with the web URL.
3. Android TV: `ACTION_VIEW` with `vnd.youtube:{trailerKey}`. If no activity resolves, `ACTION_VIEW` with the web URL. If neither resolves, show "No app can play this trailer."
4. Launch only on a user action. No prefetch.

## 10. Fixtures

Files in `fixtures/`. Plain JSON, camelCase.

1. `library.json`: `titles[]` with `id`, `kind`, `name`, `addedAt`, `versions[{quality, source}]`, `metadata` (null or the section 1 fields plus `tmdbId`, `title`, `overview`, `rating`, `voteCount`, `releaseDate`, `language`, `runtimeMinutes`, `genres`). Ids are illustrative.
2. `personal.json`: `now` (2026-12-20T20:00:00Z, Sunday evening UTC), `timeZone`, `watched`, `history[{titleId, updated, seconds, duration}]` (already mapped to titles), `thumbs`, `recommendationFeedback`, `ratings`, `notes`.
3. `cases.json` (jitter off; compare doubles with tolerance 0.00005, everything else exactly):
   `effectiveThumbs`, `activeDismissals`, `effectiveWatched`, `excluded`, `tasteProfile` (`family:feature` → 4 dp), `tasteAffinity`, `similarity` pairs, `personalScore` (score + match for every title), `seeds`, `rows` (three parameter sets, with match and reason per item), `moreLikeThis`, `moodPicks`, `sorts`, `filters`, `jitterVectors`, `trailerUrls`.
4. Edge cases covered: stars vs explicit thumb (hereditary), like via legacy set (zodiac), stars-only love (arrival), completed by history only (whiplash), expired vs active dismissal (coco, tenet), unknown runtime (severance, ted-lasso, home-movie-2019), no metadata (home-movie-2019), future `addedAt`, a seed row omitted for too few candidates (whiplash), genre rows skipped after dedupe.
