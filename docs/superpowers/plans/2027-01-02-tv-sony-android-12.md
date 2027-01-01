# Myra TV for the Sony TV: implementation plan

**Goal:** Myra for Mac sends a finished library file to Myra TV, which reads it from disk and plays it.
**Spec:** `docs/superpowers/specs/2027-01-01-tv-sony-android-12-design.md`
**Execution:** TV work on `tv/sony-android-12`; Mac work on `feature/send-to-tv` from `master`. Mac and TV only share the two contracts below.

## Change from the spec

The APK is published in a public repository, so it must not contain the server addresses. The channels (name and root address) travel inside the library file instead. The first push is required anyway, so nothing else changes. There is no `channels.properties`.

"Newest first" sorts by the date the server lists for a file, because almost every file has the same first-indexed date.

## Global constraints

- No new dependency on either side. minSdk 26, target Android 12 (SQLite 3.32: no FTS5). macOS 14.
- Application ID `com.mehedee.myra.tv.sony`. Version 1.0.0.
- All times are epoch milliseconds (INTEGER). Text is UTF-8.
- Server addresses, library files and keys never enter git, logs or release assets.
- A push never changes `myra.db`, except the one-time import of personal data.

## Contract A: `library.db`, format 1

    PRAGMA user_version = 1; page_size 4096; journal_mode DELETE; VACUUMed.
    meta(key TEXT PRIMARY KEY, value TEXT)
      format="1", build=<lowercase UUID>, built=<ms>, zone=<IANA zone used to read server dates>,
      channels, titles, files = decimal counts
    channels(id INTEGER PRIMARY KEY, name TEXT NOT NULL, root TEXT NOT NULL UNIQUE, position INTEGER NOT NULL)
      root is the percent-encoded address and ends in "/".
    folders(id INTEGER PRIMARY KEY, channel INTEGER NOT NULL, path TEXT NOT NULL, modified INTEGER,
            checked INTEGER NOT NULL, artwork TEXT, tv INTEGER NOT NULL DEFAULT 0, UNIQUE(channel, path))
      path = percent-encoded folder address minus root; "" for the top folder, otherwise ends in "/".
      Every known folder has a row, also one without videos. modified = the date its PARENT lists for it, NULL if unknown.
      artwork = percent-encoded file name inside the folder, or a full address when it is elsewhere.
      tv = 1 when the TV read the folder itself. The Mac writes 0.
    titles(id INTEGER PRIMARY KEY, key TEXT NOT NULL UNIQUE, name TEXT NOT NULL, year TEXT, series INTEGER NOT NULL,
           sort TEXT NOT NULL, added INTEGER NOT NULL, rating REAL, poster TEXT, backdrop TEXT, overview TEXT,
           genres TEXT, language TEXT, runtime INTEGER, release TEXT, details TEXT)
      key = the grouping key ("movie|dune|2021"). name = the TMDB title, else the parsed name.
      poster/backdrop = full addresses. genres = JSON array of strings. release = yyyy-mm-dd.
      details = JSON {"seasonCounts": {...}, "episodes": {...}} as in EntertainmentMetadata; NULL if neither exists.
      added = newest files.added of the title.
    files(id INTEGER PRIMARY KEY, folder INTEGER NOT NULL, title INTEGER NOT NULL, leaf TEXT NOT NULL, name TEXT,
          size INTEGER, season INTEGER, episode INTEGER, added INTEGER NOT NULL)
      leaf = percent-encoded file name; address = root + path + leaf, byte for byte equal to the Mac's url.absoluteString.
      name = NULL when it equals the percent-decoded leaf. added = server date, else first discovered.
    channel_titles(channel, title, added, PRIMARY KEY(channel, added DESC, title)) WITHOUT ROWID
    search = FTS4(name, tokenize=unicode61 "remove_diacritics=1", prefix="2,3"); docid = titles.id
    Indexes: files_title ON files(title); files_folder ON files(folder, leaf);
             titles_added ON titles(added DESC); channel_titles_title ON channel_titles(title)

## Contract B: transfer, protocol 1

Plain HTTP on the home network. Service type `_myra-tv._tcp`. TXT: `id` = TV UUID, `v` = `1`.
Hex is lowercase. Base64 is standard with padding. Errors: status 4xx/5xx with `{"ok":false,"error":"<sentence for a person>","reason":"<code>"}`.
Reason codes: wrong_code, locked, not_pairing, not_paired, bad_signature, busy (a film plays), receiving (another transfer runs; the Mac waits and tries again), too_large, no_space, bad_checksum, bad_library, newer_format, already_imported, bad_request.

**GET /v1/hello** ->
`{"ok":true,"app":"myra-tv","protocol":1,"id":"<uuid>","name":"<TV name>","format":1,"nonce":"<32 hex>","pairing":true|false,"publicKey":"<base64 65-byte X9.63 P-256, only while pairing>"}`
A nonce works once and for 5 minutes.

**POST /v1/pair** `{"mac":"<uuid>","name":"<Mac name>","publicKey":"<base64 65 bytes>","proof":"<hex>"}` -> `{"ok":true,"proof":"<hex>"}`
- Z = ECDH P-256 shared secret (32-byte X coordinate).
- K = HKDF-SHA256(ikm = Z, salt = 6 ASCII digits of the code, info = "myra-tv-pair-1" || macPublic || tvPublic, 32 bytes)
- Mac proof = HMAC-SHA256(K, "mac"); TV proof = HMAC-SHA256(K, "tv"); stored key = HMAC-SHA256(K, "key").
- The Mac must check the TV proof before it stores the key. 5 wrong proofs: 30 s lock and a new code and key pair. The key pair changes after every success.

**Signed requests** carry `X-Myra-Mac`, `X-Myra-Nonce`, `X-Myra-SHA256` (hex of the exact body bytes), `X-Myra-Signature` =
HMAC-SHA256(key, METHOD "\n" PATH "\n" nonce "\n" sha256 "\n" build "\n" size); build and size are empty strings when the headers are absent.

**Encrypted bodies.** The body of both PUT requests is `iv || ciphertext`: a random 16-byte IV chosen by the Mac, then AES-256-CTR with the key HMAC-SHA256(key, "encrypt"). `X-Myra-SHA256` covers these bytes as sent, and the TV checks it before it decrypts. So a device that only pretends to be the TV, or listens, reads nothing.

- **GET /v1/status** -> `{"ok":true,"build":"<uuid or empty>","busy":bool,"personal":bool}` (`personal`: the import was already done)
- **PUT /v1/library** with `X-Myra-Build` (build), `X-Myra-Size` (uncompressed bytes), Content-Length; body = encrypted gzip of `library.db` -> `{"ok":true,"build":"<uuid>"}`. The same build again succeeds and changes nothing.
- **PUT /v1/personal** body = encrypted JSON `{"watchlist":[key],"watched":[key],"history":[{"url":"","seconds":0,"duration":0,"updated":<ms>}]}` -> `{"ok":true}`; 409 already_imported after the first time.

After a lost connection during /v1/library the Mac reads /v1/status: the build matching means success.
Limits: gzip 200 MB, database 600 MB, personal 20 MB.

**Test vector** (both sides must have it as a test):
HKDF/HMAC with Z = 32 bytes 0x01, code "482716", macPublic = 65 bytes 0x02, tvPublic = 65 bytes 0x03 -> see `contract-vector.json`, committed in both test folders.

## Tasks

1. **TV store** `data/library/`: LibraryFile (open, validate, queries), LibraryStore (builds folder, pointer, swap, rollback, carry-over), FolderWriter. Tests: every refusal, swap, rollback, interrupted write, carry-over.
2. **TV receiver** `data/receive/`: Pairing, TvReceiver (NanoHTTPD), Announcer (NSD). Tests: vector, wrong code lock, replayed nonce, tampered body, busy, repeat build, half transfer, personal once.
3. **Mac sender** `Sources/Myra/TV/`: TVLibraryBuilder, TVPairing, TVClient, TVSender (state), SendToTVSection. Tests: schema and values, address equality, vector, client against a local stub, lost-connection recovery.
4. **TV app on the store:** DiskLibrary, top tabs, Home, Channels, Film, Series, Search, Settings, First start.
5. **TV player bar.**
6. **TV checks:** FolderCheck (channel, series), ServerCheck worker. Tests use the 27 December cases.
7. **Removal** of the old indexer, catalogue, TMDB, franchises, recommendations, setup page, updater, and their tests.
8. **End to end:** the Mac builder and client send a real library to the real TV receiver running in a JVM test on localhost.
9. **Review and release:** QA, security and code review; then Myra 5.4.0 (build 25) and `tv-sony-v1.0.0`.

## Review focus

- Wi-Fi drops after the TV swapped but before it answered: the Mac says "sent", not "failed".
- A folder whose server lists no dates: it is read, not skipped for ever.
- A folder that fails half way through a check: the next check finds it again.
- A file address with `%`, `+`, `♥` or brackets plays and keeps its resume point.
- A title playing while the library is replaced: the resume point is still saved.
