#!/usr/bin/env bash
# Rebuilds the Windows app from WSL and replaces an installed portable copy.
# Usage: build/update-windows.sh [install-dir]   (default: /mnt/d/tdw/SamBD-win-x64)
# User data in %APPDATA%\SamBD is not touched. The previous app folder is kept as <install-dir>.previous.
set -euo pipefail
cd "$(dirname "$0")/.."

INSTALL=${1:-/mnt/d/tdw/SamBD-win-x64}
export PATH="$HOME/.dotnet:$PATH" DOTNET_CLI_TELEMETRY_OPTOUT=1

command -v powershell.exe >/dev/null || { echo "powershell.exe not found: run this from WSL." >&2; exit 1; }
[ -f "$INSTALL/SamBD.exe" ] || { echo "No SamBD.exe in $INSTALL" >&2; exit 1; }

./build/package-windows.sh
NEW=dist/SamBD-win-x64
[ -f "$NEW/SamBD.exe" ] || { echo "Build output is missing SamBD.exe" >&2; exit 1; }

WIN_INSTALL=$(wslpath -w "$INSTALL")
echo "Closing SamBD…"
powershell.exe -NoProfile -Command "\$p = Get-Process SamBD -ErrorAction SilentlyContinue | Where-Object { \$_.Path -like '$WIN_INSTALL*' }; if (\$p) { \$p | ForEach-Object { \$_.CloseMainWindow() | Out-Null }; \$p | ForEach-Object { \$_.WaitForExit(30000) | Out-Null }; \$p | Where-Object { -not \$_.HasExited } | Stop-Process -Force }" || true
# SamBD can take ~15 s to stop background index work; it is only force-stopped after 30 s.
# aria2c is started by SamBD with --stop-with-process; give it time to exit.
sleep 2

rm -rf "$INSTALL.previous"
cp -a "$INSTALL" "$INSTALL.previous"
rsync -a --delete "$NEW/" "$INSTALL/"

echo "Starting SamBD…"
powershell.exe -NoProfile -Command "Start-Process -FilePath '$WIN_INSTALL\\SamBD.exe' -WorkingDirectory '$WIN_INSTALL'"
echo "Updated $INSTALL ($(git describe --always --dirty)). Previous copy: $INSTALL.previous"
