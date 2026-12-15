#!/bin/zsh
# Checks that Myra opens exactly one window when one version is installed over another, and that
# links reuse that window. Runs relabelled copies with their own bundle id and an empty profile, so
# the installed app and the personal library are never touched. A failure here means people who
# update would see no window.
#
#   zsh Scripts/check-upgrade-launch.sh <previous Myra.app> <new Myra.app>
set -euo pipefail
[[ $# -eq 2 ]] || { echo "usage: $0 <previous Myra.app> <new Myra.app>" >&2; exit 2; }

BUNDLE_ID="com.mehedee.MyraUpgradeCheck$RANDOM"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/myra-upgrade.XXXXXX")"
mkdir "$WORK/profile"
PID=""
FAILED=0
cleanup() {
  [[ -z "$PID" ]] || kill -9 "$PID" 2>/dev/null || true
  defaults delete "$BUNDLE_ID" 2>/dev/null || true
  echo "Copies left in $WORK; delete when finished."
}
trap cleanup EXIT

cat > "$WORK/windows.swift" <<'SWIFT'
import CoreGraphics
let pid = Int(CommandLine.arguments[1])!
let all = CGWindowListCopyWindowInfo([.optionOnScreenOnly], kCGNullWindowID) as! [[String: Any]]
let main = all.filter {
  let bounds = $0[kCGWindowBounds as String] as! [String: Any]
  return $0[kCGWindowOwnerPID as String] as? Int == pid && $0[kCGWindowLayer as String] as? Int == 0
    && (bounds["Width"] as! Double) >= 900
}
print(main.count)
SWIFT
xcrun swiftc "$WORK/windows.swift" -o "$WORK/windows"

install_copy() {  # <source app> <label>
  APP="$WORK/$2/Myra.app"
  mkdir "$WORK/$2"
  ditto "$1" "$APP"
  plutil -replace CFBundleIdentifier -string "$BUNDLE_ID" "$APP/Contents/Info.plist"
  # The widget would need its own matching identifier; it plays no part in opening the window.
  [[ ! -d "$APP/Contents/PlugIns" ]] || mv "$APP/Contents/PlugIns" "$WORK/$2/PlugIns"
  codesign --force --deep --sign - "$APP" 2>/dev/null
}
launch() {  # [url]
  open -g --env "MYRA_PROFILE_DIR=$WORK/profile" -a "$APP" "$@"
  sleep 6
  PID="$(pgrep -f "$APP/Contents/MacOS/Myra" | head -1)"
}
quit_app() {
  osascript -e "tell application id \"$BUNDLE_ID\" to quit" >/dev/null
  sleep 3
}
expect_one() {  # <description>
  local count="$("$WORK/windows" "$PID")"
  if [[ "$count" == 1 ]]; then echo "ok    $1"; else echo "FAIL  $1: $count windows"; FAILED=1; fi
}
LINK="myra://play?id=$(printf '0%.0s' {1..64})"

install_copy "$1" previous
launch
# The welcome sheet of an empty profile blocks quitting; it only shows on the very first launch.
kill -9 "$PID"; sleep 2
launch; expect_one "previous version"; quit_app

install_copy "$2" new
launch; expect_one "first launch after updating"; quit_app
launch; expect_one "second launch"
open -g -a "$APP" "$LINK"; sleep 2; open -g -a "$APP" "$LINK"; sleep 3
expect_one "two links while running"
kill -9 "$PID"; sleep 2
launch; expect_one "launch after a crash"; kill -9 "$PID"; sleep 2
launch "$LINK"; expect_one "launched by a link"
exit $FAILED
