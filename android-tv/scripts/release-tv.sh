#!/usr/bin/env bash
# Builds, signs and publishes a Myra TV release. See docs/RELEASING.md.
#
#   scripts/release-tv.sh [--dry-run] <version>
#
# The macOS app updates from the repository's "latest" release, so a TV release must never become
# that. Releases are written through the REST API as prereleases with make_latest=false, and the
# script checks afterwards. It needs only `gh api` and `gh release upload`, so an old gh works.
set -euo pipefail

REPO="mehedee/myra"
ROLLING="tv-latest"
PACKAGE="com.mehedee.myra.tv"
LOCK="${MYRA_GRADLE_LOCK:-/tmp/myra-gradle.lock}"
CONFIG="$HOME/.config/myra-tv"

die() { printf 'release-tv: %s\n' "$*" >&2; exit 1; }
say() { printf '\n== %s\n' "$*"; }
# Lowercase hex without colons, however the fingerprint was written.
fingerprint() { tr -d ' :\t\r' | tr 'A-F' 'a-f'; }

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

# One release at a time. Descriptor 9 holds the lock until this script ends.
command -v flock >/dev/null || die "flock was not found"
[[ -d "$CONFIG" ]] || die "$CONFIG/signing.properties is missing. Run create-release-key.sh once."
exec 9>>"$CONFIG/release.lock"
flock -n 9 || die "another release is running: it holds $CONFIG/release.lock"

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

# Prints the id of the release for a tag, or nothing when there is none.
release_id() {
  local output
  if output="$(gh api "repos/$REPO/releases/tags/$1" --jq .id 2>&1)"; then
    [[ "$output" =~ ^[0-9]+$ ]] || die "unexpected answer about release $1: $output"
    printf '%s\n' "$output"
  elif [[ "$output" != *"HTTP 404"* ]]; then
    die "could not ask GitHub about release $1: $output"
  fi
}

# One "id state name" line for each asset of a release.
assets_of() {
  gh api "repos/$REPO/releases/$1/assets?per_page=100" --jq '.[] | "\(.id) \(.state) \(.name)"' ||
    die "could not list the assets of release $1"
}

# Prints the versionCode that the release holds; nothing when it has no readable version.json.
published_code() {
  local assets asset state name json attempt
  assets="$(assets_of "$1")" || exit 1
  while read -r asset state name; do
    [[ "$name" == version.json && "$state" == uploaded ]] || continue
    json=""
    for attempt in 1 2 3; do
      json="$(gh api -H 'Accept: application/octet-stream' "repos/$REPO/releases/assets/$asset" </dev/null)" && break
      json=""
      ((attempt == 3)) || sleep 2
    done
    printf '%s\n' "$json" | sed -n 's/.*"versionCode": *\([0-9]\{1,9\}\)[^0-9].*/\1/p'
  done <<<"$assets"
}

# Sets published to what the rolling release holds, and stops if that is newer than this build.
refuse_newer() {
  published="$(published_code "$1")" || exit 1
  [[ -z "$published" ]] || ((10#$published <= code)) ||
    die "$ROLLING already holds versionCode $published, which is newer than $code"
}

# Deletes what a stopped upload left behind. A second argument names one more asset to delete.
remove_broken_assets() {
  local assets asset state name
  assets="$(assets_of "$1")" || exit 1
  while read -r asset state name; do
    [[ -n "$asset" ]] || continue
    [[ "$state" != uploaded || "$name" == "${2:-}" ]] || continue
    printf 'Removing the unusable asset %s (%s).\n' "$name" "$state"
    publish gh api -X DELETE "repos/$REPO/releases/assets/$asset" </dev/null
  done <<<"$assets"
}

# Reads the latest release. 0: a Mac release with its update feed. 1: something else. 2: unknown.
read_latest() {
  local output attempt id names
  for attempt in 1 2 3; do
    if output="$(gh api "repos/$REPO/releases/latest" \
      --jq '"\(.id) \(.tag_name) \([.assets[].name] | join(" "))"' 2>&1)"; then
      read -r id latest_tag names <<<"$output"
      [[ "$latest_tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ && " $names " == *" appcast.xml "* ]] || return 1
      latest_id="$id"
      return 0
    fi
    if [[ "$output" == *"HTTP 404"* ]]; then
      latest_tag="(none)"
      return 1
    fi
    ((attempt == 3)) || sleep 2
  done
  return 2
}

# Fails unless the latest release is still a Mac release. When it is not, and an earlier check saw
# one, that release is marked latest again.
mac_id=""
mac_tag=""
check_latest() {
  local status=0 wrong
  read_latest || status=$?
  case "$status" in
    0)
      mac_id="$latest_id"
      mac_tag="$latest_tag"
      printf 'Latest release is %s.\n' "$latest_tag"
      return
      ;;
    2) die "COULD NOT CHECK the latest release. Check it on GitHub now: it must be a Mac v* release." ;;
  esac
  wrong="$latest_tag"
  [[ -n "$mac_id" ]] || die "DANGER: the latest release is '$wrong', not a Mac release with appcast.xml.
Mac updates are broken until you mark the newest Mac v* release as latest on GitHub."
  if gh api -X PATCH "repos/$REPO/releases/$mac_id" -f make_latest=true >/dev/null && read_latest &&
    [[ "$latest_id" == "$mac_id" ]]; then
    die "DANGER: the latest release became '$wrong'. $mac_tag is marked latest again. Find out why before the next release."
  fi
  die "DANGER: the latest release is '$wrong' and marking $mac_tag latest did not work.
Mac updates are broken until you mark $mac_tag as latest on GitHub."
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
  gh api user --jq .login >/dev/null || die "run 'gh auth login' first"
  check_latest
  remote_tag="$(git ls-remote origin "refs/tags/$tag" | cut -f 1)"
  [[ -z "$remote_tag" || "$remote_tag" == "$head" ]] ||
    die "$tag already exists on another commit. Raise myraTvVersion."
  rolling="$(release_id "$ROLLING")"
  [[ -z "$rolling" ]] || refuse_newer "$rolling"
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
gradle=(flock "$LOCK" ./gradlew)
screenshots_recorded=true
"${gradle[@]}" :core:test :data:testDebugUnitTest :player:testDebugUnitTest :app:testDebugUnitTest 9>&-
"${gradle[@]}" :app:assembleRelease 9>&-
git checkout -q -- app/screenshots
screenshots_recorded=false
[[ -z "$(git status --porcelain)" ]] || die "the build changed tracked files, so the APK would not match $tag"

say "Verifying the APK"
[[ -f "$apk" ]] || die "$apk was not built"
certificates="$("$tools/apksigner" verify --print-certs "$apk")"
printf '%s\n' "$certificates"
actual="$(printf '%s\n' "$certificates" | sed -n 's/.*certificate SHA-256 digest: *//p' | fingerprint | sort -u)"
expected="$(fingerprint <"$CONFIG/cert-sha256.txt" | tr -d '\n')"
[[ "$expected" =~ ^[0-9a-f]{64}$ ]] || die "$CONFIG/cert-sha256.txt does not hold a SHA-256 fingerprint"
[[ "$actual" == "$expected" ]] || die "the APK is not signed with the release key in cert-sha256.txt"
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

# The flags that keep a release out of "latest". Never a draft.
not_latest=(-F prerelease=true -f make_latest=false -F draft=false)

# Creates or finishes the release of a tag, uploading the three assets.
# Arguments: tag, title, notes file, then extra fields for a new release.
publish_release() {
  local name="$1" title="$2" body="$3" id="" asset
  shift 3
  "$dry_run" || id="$(release_id "$name")"
  if [[ -z "$id" ]]; then
    publish gh api -X POST "repos/$REPO/releases" -f tag_name="$name" -f name="$title" \
      -F body=@"$body" "${not_latest[@]}" "$@" --silent
    "$dry_run" || id="$(release_id "$name")"
    "$dry_run" || [[ -n "$id" ]] || die "GitHub did not create the release $name"
  fi
  if ! "$dry_run"; then
    published=""
    if [[ "$name" == "$ROLLING" ]]; then
      # Another machine may have published since the first check.
      refuse_newer "$id"
    fi
    if [[ "$name" == "$ROLLING" && -z "$published" ]]; then
      remove_broken_assets "$id" version.json
    else
      remove_broken_assets "$id"
    fi
  fi
  # version.json goes last: until then the old checksum refuses the new APK instead of installing it.
  for asset in "${assets[@]}"; do
    publish gh release upload "$name" "$asset" --repo "$REPO" --clobber
  done
  # A dry run has no id to show.
  publish gh api -X PATCH "repos/$REPO/releases/${id:-RELEASE_ID}" -f name="$title" \
    -F body=@"$body" "${not_latest[@]}" --silent
}

! "$dry_run" || printf 'A dry run asks GitHub nothing. A real run reuses a release that exists instead of creating it.\n'
publish_release "$tag" "Myra TV $version" dist-tv/notes.md
printf 'The newest Myra TV, currently %s. Myra on the TV updates from this release.\n' "$version" \
  >dist-tv/rolling-notes.md
publish_release "$ROLLING" "Myra TV (latest)" dist-tv/rolling-notes.md -f target_commitish="$head"

say "Checking that Mac updates are unaffected"
if "$dry_run"; then
  printf 'would run: gh api repos/%s/releases/latest, and require a Mac v* release with appcast.xml\n' "$REPO"
  printf '\nDry run finished. Nothing was published. Files are in %s/dist-tv.\n' "$PWD"
else
  publishing=false
  check_latest
  printf '\nMyra TV %s is published.\n' "$version"
fi
