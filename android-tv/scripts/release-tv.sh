#!/usr/bin/env bash
# Builds, signs and publishes a Myra TV release. See docs/RELEASING.md.
#
#   scripts/release-tv.sh [--dry-run] <version>
#
# The macOS app updates from the repository's "latest" release, so a TV release must never become
# that. Every release here is a prerelease with --latest=false, and the script checks afterwards.
set -euo pipefail

REPO="mehedee/myra"
ROLLING="tv-latest"
PACKAGE="com.mehedee.myra.tv"
LOCK="${MYRA_GRADLE_LOCK:-/tmp/myra-gradle.lock}"
CONFIG="$HOME/.config/myra-tv"

die() { printf 'release-tv: %s\n' "$*" >&2; exit 1; }
say() { printf '\n== %s\n' "$*"; }

dry_run=false
version=""
for argument in "$@"; do
  case "$argument" in
    --dry-run) dry_run=true ;;
    -*) die "unknown option $argument" ;;
    *) [[ -z "$version" ]] || die "give one version"; version="$argument" ;;
  esac
done
[[ "$version" =~ ^([0-9]{1,3})\.([0-9]{1,2})\.([0-9]{1,2})$ ]] ||
  die "usage: release-tv.sh [--dry-run] <major.minor.patch>"
code=$((10#${BASH_REMATCH[1]} * 10000 + 10#${BASH_REMATCH[2]} * 100 + 10#${BASH_REMATCH[3]}))
tag="tv-v$version"

# Runs a command that publishes, or only prints it in a dry run.
publish() {
  if "$dry_run"; then
    printf 'would run:'
    printf ' %q' "$@"
    printf '\n'
  else
    "$@"
  fi
}

sha256_of() {
  if command -v sha256sum >/dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d ' ' -f 1
}

cd "$(dirname "${BASH_SOURCE[0]}")/.."

say "Checking the working tree"
[[ -z "$(git status --porcelain)" ]] || die "the working tree is not clean"
branch="$(git symbolic-ref --quiet --short HEAD)" || die "HEAD is detached"
[[ "$branch" == android-tv || "$branch" == tv/* ]] || die "release from android-tv or a tv/* branch, not $branch"
declared="$(sed -n 's/^myraTvVersion=//p' gradle.properties)"
[[ "$declared" == "$version" ]] || die "gradle.properties has myraTvVersion=$declared, not $version"
[[ -f "$CONFIG/signing.properties" ]] || die "$CONFIG/signing.properties is missing. Run create-release-key.sh once."
[[ -f "$CONFIG/cert-sha256.txt" ]] || die "$CONFIG/cert-sha256.txt is missing"
notes="$(awk -v heading="## $version" '
  /^## / { on = ($0 == heading || index($0, heading " ") == 1); next }
  on' CHANGELOG.md)"
[[ -n "${notes//[[:space:]]/}" ]] || die "CHANGELOG.md has no '## $version' section"
head="$(git rev-parse HEAD)"

# "yes" or "no". Anything but a clear "not found" stops the script.
release_exists() {
  local output
  if output="$(gh api "repos/$REPO/releases/tags/$1" --silent 2>&1)"; then
    echo yes
  elif [[ "$output" == *"HTTP 404"* ]]; then
    echo no
  else
    die "could not ask GitHub about release $1: $output"
  fi
}

# Fails unless the repository's latest release is still a Mac release with its update feed.
check_latest() {
  local latest
  latest="$(gh api "repos/$REPO/releases/latest" --jq '.tag_name + " " + ([.assets[].name] | join(" "))')" ||
    die "COULD NOT CHECK the latest release. Check it on GitHub now: it must be a Mac v* release."
  [[ "${latest%% *}" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ && " $latest " == *" appcast.xml "* ]] ||
    die "DANGER: the latest release is '${latest%% *}', not a Mac release with appcast.xml.
Mac updates are broken until you mark the newest Mac v* release as latest on GitHub."
  printf 'Latest release is still %s.\n' "${latest%% *}"
}

publishing=false
screenshots_recorded=false
finish() {
  local status=$?
  trap - EXIT
  # The UI tests record screenshots over the committed ones. The tree was clean, so restore them.
  if "$screenshots_recorded"; then git checkout -q -- app/screenshots || status=1; fi
  # After a failed publish, still report what the Mac updater now sees.
  if "$publishing" && ((status != 0)); then (check_latest) || true; fi
  exit "$status"
}
trap finish EXIT

remote_tag=""
if ! "$dry_run"; then
  say "Checking GitHub"
  [[ "$(git remote get-url origin)" == *"$REPO"* ]] || die "origin is not $REPO"
  gh auth status >/dev/null 2>&1 || die "run 'gh auth login' first"
  check_latest
  remote_tag="$(git ls-remote origin "refs/tags/$tag" | cut -f 1)"
  [[ -z "$remote_tag" || "$remote_tag" == "$head" ]] ||
    die "$tag already exists on another commit. Raise myraTvVersion."
  rolling="$(release_exists "$ROLLING")"
  if [[ "$rolling" == yes ]]; then
    names="$(gh api "repos/$REPO/releases/tags/$ROLLING" --jq '.assets[].name')"
    if [[ $'\n'"$names"$'\n' == *$'\nversion.json\n'* ]]; then
      published="$(gh release download "$ROLLING" --repo "$REPO" --pattern version.json --output - |
        sed -n 's/.*"versionCode": *\([0-9][0-9]*\).*/\1/p')"
      [[ -n "$published" ]] || die "could not read the version that $ROLLING holds"
      ((published <= code)) || die "$ROLLING already holds versionCode $published, which is newer than $code"
    fi
  fi
fi
local_tag="$(git rev-parse -q --verify "refs/tags/$tag^{commit}" || true)"
[[ -z "$local_tag" || "$local_tag" == "$head" ]] || die "the local tag $tag is on another commit"

say "Running the tests and building the release APK"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[[ -n "$sdk" ]] || sdk="$(sed -n 's/^sdk\.dir=//p' local.properties 2>/dev/null || true)"
[[ -d "$sdk/build-tools" ]] || die "Android SDK not found. Set ANDROID_HOME or sdk.dir in local.properties."
tools="$sdk/build-tools/$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d -exec basename {} \; | sort -V | tail -n 1)"
apk="app/build/outputs/apk/release/app-release.apk"
rm -f "$apk"
gradle=(./gradlew)
if command -v flock >/dev/null; then gradle=(flock "$LOCK" ./gradlew); fi
screenshots_recorded=true
"${gradle[@]}" :core:test :data:testDebugUnitTest :player:testDebugUnitTest :app:testDebugUnitTest
"${gradle[@]}" :app:assembleRelease
git checkout -q -- app/screenshots
screenshots_recorded=false
[[ -z "$(git status --porcelain)" ]] || die "the build changed tracked files, so the APK would not match $tag"

say "Verifying the APK"
[[ -f "$apk" ]] || die "$apk was not built"
certificates="$("$tools/apksigner" verify --print-certs "$apk")"
printf '%s\n' "$certificates"
actual="$(printf '%s\n' "$certificates" | sed -n 's/.*certificate SHA-256 digest: *//p' | sort -u)"
expected="$(tr -d ' :\r\n' < "$CONFIG/cert-sha256.txt" | tr 'A-F' 'a-f')"
[[ -n "$expected" && "$actual" == "$expected" ]] ||
  die "the APK is not signed with the release key in cert-sha256.txt"
badging="$("$tools/aapt2" dump badging "$apk")"
package_line="${badging%%$'\n'*}"
[[ "$package_line" == *"name='$PACKAGE' versionCode='$code' versionName='$version'"* ]] ||
  die "unexpected APK: $package_line"

rm -rf dist-tv
mkdir -p dist-tv
cp "$apk" dist-tv/MyraTV.apk
sum="$(sha256_of dist-tv/MyraTV.apk)"
printf '%s  MyraTV.apk\n' "$sum" > dist-tv/MyraTV.apk.sha256
printf '{"versionName":"%s","versionCode":%d,"sha256":"%s","apk":"MyraTV.apk"}\n' \
  "$version" "$code" "$sum" > dist-tv/version.json
printf '%s\n' "$notes" > dist-tv/notes.md
cat dist-tv/version.json

say "Publishing Myra TV $version"
"$dry_run" || publishing=true
[[ -n "$local_tag" ]] || publish git tag "$tag" "$head"
publish git push origin "refs/tags/$tag"
assets=(dist-tv/MyraTV.apk dist-tv/MyraTV.apk.sha256 dist-tv/version.json)
exists=no
"$dry_run" || exists="$(release_exists "$tag")"
if [[ "$exists" == yes ]]; then
  # A run that stopped part way is finished here.
  publish gh release upload "$tag" "${assets[@]}" --repo "$REPO" --clobber
  publish gh release edit "$tag" --repo "$REPO" --prerelease --latest=false --notes-file dist-tv/notes.md
else
  publish gh release create "$tag" "${assets[@]}" --repo "$REPO" --verify-tag \
    --title "Myra TV $version" --notes-file dist-tv/notes.md --prerelease --latest=false
fi

rolling_notes="The newest Myra TV, currently $version. Myra on the TV updates from this release."
exists=no
"$dry_run" || exists="$(release_exists "$ROLLING")"
if [[ "$exists" == yes ]]; then
  # version.json goes last: until then the old checksum refuses the new APK instead of installing it.
  for asset in "${assets[@]}"; do
    publish gh release upload "$ROLLING" "$asset" --repo "$REPO" --clobber
  done
  publish gh release edit "$ROLLING" --repo "$REPO" --title "Myra TV (latest)" \
    --notes "$rolling_notes" --prerelease --latest=false
else
  if "$dry_run"; then
    printf 'if %s already exists, instead: upload its three assets with --clobber, then edit it with --prerelease --latest=false\n' "$ROLLING"
  fi
  publish gh release create "$ROLLING" "${assets[@]}" --repo "$REPO" --target "$head" \
    --title "Myra TV (latest)" --notes "$rolling_notes" --prerelease --latest=false
fi

say "Checking that Mac updates are unaffected"
if "$dry_run"; then
  printf 'would run: gh api repos/%s/releases/latest, and require a Mac v* release with appcast.xml\n' "$REPO"
  printf '\nDry run finished. Nothing was published. Files are in %s/dist-tv.\n' "$PWD"
else
  check_latest
  publishing=false
  printf '\nMyra TV %s is published.\n' "$version"
fi
