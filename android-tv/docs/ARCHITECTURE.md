# Myra TV for Sony: architecture

A personal build for an Android 12 Sony TV with little memory. The Mac builds the library; the TV stores and plays it.

## Modules

| Module | Holds |
| --- | --- |
| `core` | Pure Kotlin: directory listings, file-name grouping, title keys, best release. A port of the Swift code on `master`, which is the specification |
| `data` | `LibraryStore` and `LibraryFile` (the library on disk), `MyraLibrary` (personal data in Room), `TvReceiver` (takes a library from the Mac), `ServerCheck` |
| `player` | The Media3 player and its bar, VLC hand-off, Watch Next |
| `app` | Compose for TV screens |

`app` uses `data` and `player`; `data` uses `core`. `player` uses neither.

## Two databases

- `library.db` is made by the Mac and replaced as a whole. It is checked, then swapped by a rename, and the one before is kept. Folder checks on the TV change only the rows of that folder, and survive the next library from the Mac when they are newer.
- `myra.db` holds history, Watchlist, watched marks and settings. Only the TV writes it, apart from one import with the first library.

Both use the same keys: `movie|dune|2021` for a title and the file's address for history. The file format and the transfer protocol are Contracts A and B in `docs/superpowers/plans/2027-01-02-tv-sony-android-12.md`. `contract-vector.json` is the same file in the tests of both apps.

## Memory

- No list is held whole. Grids read pages of 40 titles and keep three.
- Pictures use at most 10% of the app's memory, and it is emptied when a film starts.
- The receiver listens only while Myra is in front. A transfer goes to disk in small parts and is refused during a film.
- `ServerCheck` runs at most every 6 hours and never reads a folder.

## Security

The receiver accepts only requests signed with a key that a 6-digit code on the TV made. The library and the
personal data are encrypted with that key (AES-256-CTR, then signed); the HTTP around them is not. The TV's answers are
not signed, so a device that pretends to be the TV can show a false message on the Mac, but it can read nothing. Someone who
controls the network in the minute of pairing could guess the short code; pair on a network you trust.
