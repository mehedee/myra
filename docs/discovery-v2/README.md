# Discovery v2 on macOS

`spec.md` and `reference.py` are copied unchanged from the desktop branch (`disc/desktop-core`,
`desktop/docs/discovery-v2/`). The fixtures live in `Tests/MyraTests/Fixtures/discovery-v2/`.

Check the fixtures against the reference:

    python3 -I docs/discovery-v2/reference.py Tests/MyraTests/Fixtures/discovery-v2 --check

The Swift port is in `Sources/Myra/Discovery/`. `DiscoveryGoldenTests` compares it with `cases.json`.
