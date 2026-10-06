#!/usr/bin/env bash
# Removes the app and its menu entry. Your sources, index and downloads are kept
# (~/.config/SamBD and ~/Downloads/SamBD); delete those by hand if you want.
set -euo pipefail
data="${XDG_DATA_HOME:-$HOME/.local/share}"
rm -rf "$data/sambd" "$HOME/.local/bin/sambd" "$data/applications/sambd.desktop" "$data/icons/hicolor/256x256/apps/sambd.png"
echo "SamBD removed. Data kept in ~/.config/SamBD."
