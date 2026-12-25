#!/usr/bin/env bash
# Installs the packaged Linux build into a new, empty home and checks that it works on a virtual X11 display:
# a file:// address (what file managers pass) plays, F toggles fullscreen, Picture in Picture keeps the video
# moving in its own window and gives it back, SIGTERM ends the app cleanly,
# the profile is written to ~/.config/Myra, and the uninstaller keeps it.
# Usage: build/smoke-linux.sh [package.tar.gz] [screenshot-folder]
# Needs Xvfb, openbox, xdotool, xwininfo, ffmpeg, libVLC and aria2. Your own profile and display are not used.
set -euo pipefail
cd "$(dirname "$0")/.."
package="$(realpath "${1:-dist/Myra-linux-x64.tar.gz}")"
shots="${2:-}"
[ -z "$shots" ] || { mkdir -p "$shots"; shots="$(realpath "$shots")"; }

for tool in xvfb-run openbox xdotool xwininfo ffmpeg aria2c; do
  command -v "$tool" >/dev/null || { echo "$tool is needed for this check." >&2; exit 2; }
done
if [ -z "${MYRA_SMOKE_INNER:-}" ]; then
  MYRA_SMOKE_INNER=1 exec xvfb-run -a -s "-screen 0 1280x800x24" "$PWD/build/smoke-linux.sh" "$package" $shots
fi

work="$(mktemp -d)"
app="" wm=""
cleanup() {
  [ -z "$app" ] || kill -KILL "$app" 2>/dev/null || true
  [ -z "$wm" ] || kill "$wm" 2>/dev/null || true
  rm -rf -- "$work"
}
trap cleanup EXIT
failures=0
check() { if "${@:2}"; then echo "PASS $1"; else echo "FAIL $1"; failures=$((failures + 1)); fi; }
wait_for() { local n; for ((n = 0; n < $1 * 5; n++)); do "${@:2}" && return 0; sleep 0.2; done; return 1; }

# A new user: no ~/.config, no profile, and a start folder that must stay empty.
export HOME="$work/new home"
export XDG_DATA_HOME="$HOME/.local/share"
unset XDG_CONFIG_HOME XDG_CACHE_HOME MYRA_DATA_DIR WAYLAND_DISPLAY
mkdir -p "$HOME" "$work/package" "$work/start" "$work/media"
ffmpeg -loglevel error -f lavfi -i testsrc=size=640x360:rate=24 -t 60 -c:v libx264 -preset ultrafast \
  -pix_fmt yuv420p "$work/media/Smoke Clip.mp4"
tar -C "$work/package" -xzf "$package"
"$work/package/Myra-linux-x64/install.sh"
if command -v desktop-file-validate >/dev/null; then
  check "the menu entry is valid" desktop-file-validate "$XDG_DATA_HOME/applications/myra.desktop"
fi

openbox >"$work/wm.log" 2>&1 & wm=$!
sleep 1
kill -0 "$wm" 2>/dev/null || { cat "$work/wm.log" >&2; echo "openbox did not start." >&2; exit 2; }
cd "$work/start"
"$HOME/.local/bin/myra" "file://$work/media/Smoke%20Clip.mp4" >"$work/app.log" 2>&1 & app=$!

window() { xdotool search --onlyvisible --name "$1" 2>/dev/null | head -1; }
has_window() { [ -n "$(window "$1")" ]; }
# Most of the player: the test picture's colour bars stand still, only its counter and gradient move.
frame() { ffmpeg -loglevel error -f x11grab -video_size 1000x450 -i "$DISPLAY+50,150" -frames:v 1 -f md5 - 2>/dev/null; }
moving() { local first; first="$(frame)"; sleep 1; [ "$first" != "$(frame)" ]; }
# xdotool counts the window frame twice under openbox, so positions come from xwininfo.
geometry() { eval "$(xwininfo -id "$1" | awk '/Absolute upper-left X/ {print "X=" $4} /Absolute upper-left Y/ {print "Y=" $4}
  /Width:/ {print "WIDTH=" $2} /Height:/ {print "HEIGHT=" $2}')"; }
player_in_front() { [ "$(xdotool getactivewindow 2>/dev/null)" = "$(window '^Smoke Clip')" ] && has_window '^Smoke Clip'; }
no_pip() { ! has_window '^Myra: Picture in Picture$'; }
pip_frame() { ( geometry "$(window '^Myra: Picture in Picture$')"
  ffmpeg -loglevel error -f x11grab -video_size "480x250" -i "$DISPLAY+$X,$Y" -frames:v 1 -f md5 - 2>/dev/null ); }
pip_moving() { local first; first="$(pip_frame)"; sleep 1; [ "$first" != "$(pip_frame)" ]; }
size() { xdotool getwindowgeometry "$(window '^Smoke Clip')" | awk '/Geometry/ {print $2}'; }
is_fullscreen() { [ "$(size)" = 1280x800 ]; }
is_windowed() { [ "$(size)" != 1280x800 ]; }
shot() { [ -z "$shots" ] || ffmpeg -loglevel error -y -f x11grab -video_size 1280x800 -i "$DISPLAY" -frames:v 1 "$shots/$1"; }
stopped() { ! kill -0 "$app" 2>/dev/null; }
# /proc names the real program even when it was started through the command link.
instances() { local count=0 p; for p in /proc/[0-9]*; do [ "$(readlink "$p/exe" 2>/dev/null)" = "$XDG_DATA_HOME/myra/Myra" ] && count=$((count + 1)); done; echo "$count"; }
no_leftovers() { ! pgrep -f "$XDG_DATA_HOME/myra/|$HOME/.config/Myra" >/dev/null; }

check "the main window opens" wait_for 30 has_window '^Myra$'
check "a file:// address opens the player" wait_for 20 has_window '^Smoke Clip'
if has_window '^Smoke Clip'; then
  check "the video plays inside the window" wait_for 10 moving
  shot linux-player.png
  xdotool windowactivate --sync "$(window '^Smoke Clip')" key f
  check "F enters fullscreen" wait_for 5 is_fullscreen
  sleep 1
  shot linux-fullscreen.png
  xdotool key f
  check "F leaves fullscreen" wait_for 5 is_windowed
  # The controls move between two windows on each change, so repeat it.
  for _ in 1 2 3 4 5 6; do xdotool key f; sleep 0.7; done
  check "repeated fullscreen changes keep the app running" kill -0 "$app"

  # Picture in Picture moves libVLC's native window, which only a real display can show.
  # A new profile also shows the welcome window, which can lie over the player.
  welcome="$(window '^Welcome to Myra$' || true)"
  if [ -n "$welcome" ]; then
    # "Skip for now", at the bottom left. Escape would reach the player and close it.
    xdotool windowactivate --sync "$welcome"
    geometry "$welcome"
    xdotool mousemove "$((X + 76))" "$((Y + HEIGHT - 41))" click 1
    sleep 1
  fi
  player="$(window '^Smoke Clip')"
  xdotool windowactivate --sync "$player"
  sleep 1
  geometry "$player"
  xdotool mousemove "$((X + WIDTH / 2))" "$((Y + HEIGHT / 2))" mousemove "$((X + WIDTH - 71))" "$((Y + 29))"
  sleep 0.5
  shot linux-before-pip.png
  xdotool click 1
  check "Picture in Picture opens its window" wait_for 5 has_window '^Myra: Picture in Picture$'
  if has_window '^Myra: Picture in Picture$'; then
    sleep 1
    check "the video plays in the small window" wait_for 10 pip_moving
    shot linux-pip.png
    geometry "$(window '^Myra: Picture in Picture$')"
    xdotool mousemove "$((X + WIDTH - 74))" "$((Y + HEIGHT - 23))" click 1
    check "Return closes the small window" wait_for 5 no_pip
    check "the player window comes back in front" wait_for 5 player_in_front
    check "the video plays in the player again" wait_for 10 moving
    shot linux-pip-returned.png
    check "Picture in Picture keeps the app running" kill -0 "$app"
  fi
fi

code=0; timeout 30 "$HOME/.local/bin/myra" "file://$work/media/Smoke%20Clip.mp4" >"$work/second.log" 2>&1 || code=$?
check "a second launch hands over its link and exits (exit $code)" [ "$code" = 0 ]
check "only one Myra process runs" [ "$(instances)" = 1 ]

kill -TERM "$app" 2>/dev/null || true
if wait_for 30 stopped; then
  code=0; wait "$app" || code=$?
  app=""
  check "SIGTERM ends the app cleanly (exit $code)" [ "$code" = 0 ]
else
  check "SIGTERM ends the app within 30 seconds" false
fi
check "no app or aria2 process is left" wait_for 5 no_leftovers
check "the profile is in ~/.config/Myra" [ -f "$HOME/.config/Myra/Myra.json" ]
check "nothing is written to the start folder" [ -z "$(ls -A "$work/start")" ]
"$work/package/Myra-linux-x64/uninstall.sh" >/dev/null
check "uninstall removes the app and keeps the profile" \
  [ ! -e "$XDG_DATA_HOME/myra" -a -f "$HOME/.config/Myra/Myra.json" ]

if [ "$failures" -gt 0 ]; then tail -20 "$work/app.log"; echo "$failures CHECK(S) FAILED"; exit 1; fi
echo "LINUX SMOKE TEST PASSED"
