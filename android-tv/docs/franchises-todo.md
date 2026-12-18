# Franchise catalogue: entries not shipped yet

`core/src/main/resources/com/mehedee/myra/tv/core/franchise/franchises.json` holds only entries that the
spec marks ✅ (page checked) or 🔎 (id and name from a search result). The ❓ entries below are not in the
JSON. Resolve each id on themoviedb.org, then add it and raise `version`.

Source: franchise-catalogue.md (draft 0.1, 2026-12-18).

## Series ids (the spec has no ids; checked by search on 2026-12-18, so shipped)

Loki 84958, WandaVision 85271, The Mandalorian 82856, Andor 83867, Peacemaker 110492,
Monarch: Legacy of Monsters 202411. Each TMDB page name matched.

## Missing titles (❓)

- MCU films with no collection (The Incredible Hulk, Captain Marvel / The Marvels, Black Widow, Shang-Chi,
  Eternals, Thunderbolts*, The Fantastic Four: First Steps). They still join the MCU on the servers by
  keyword 180547 and company 420. Until their ids are listed, one that is not on the servers is not
  shown greyed.
- Sony's Spider-Man Universe: Morbius, Madame Web, Kraven the Hunter (explicit `films`).
- DCEU: Man of Steel, Batman v Superman, Justice League, Suicide Squad, Shazam!, The Flash, Black Adam,
  Blue Beetle. They join by keyword 229266 and company 9993 or 429 when on the servers.
- DC: the Burton and Schumacher Batman collection id. *The Suicide Squad* (2021) and *Peacemaker* belong to
  the DCEU first and the DCU later: decide whether `exclude` is needed once the film ids are known.
- Star Wars: Rogue One, Solo (explicit `films`). The story order skips them until then.
- MonsterVerse: keyword id for "monsterverse".
- The Conjuring: The Curse of La Llorona (explicit film). Story order differs (The Nun first).
- Fast & Furious: story order (Tokyo Drift after Fast & Furious 6).
- Transformers: Bumblebee and Rise of the Beasts may be in other collections.
- Hollywood series not checked: Creed, Lethal Weapon, Ghostbusters, Saw, Final Destination, Resident Evil,
  Twilight, Narnia, Ocean's.
- Bollywood not found: Race, Hera Pheri, Baaghi, Gadar, Raaz, Jawan (collection 964436 has one film).
- South Indian not checked: Vishwaroopam, Maari, Vada Chennai, Salaar, Kantara, Baahubali: The Epic
  (re-cut, explicit film, not counted).
- Korean: Seoul Station (explicit film; story order Seoul Station, Train to Busan, Peninsula).
- Anime not checked: Dragon Ball, Demon Slayer, One Piece, Pokémon, Naruto.
- Bangla not found: Kakababu, Hoichoi originals, Dhallywood franchises.

## Known limits of the data

- TMDB collection parts carry no running time, so a short or TV special that is not on the servers still
  appears as a greyed entry (Shrek has TV specials in collection 2150). On the servers, a film with a
  known running time under 40 minutes is dropped from the franchise and from every count.
- The story orders match titles by TMDB's own title and year. A title that TMDB renames falls to the end
  of the story order in release order.
