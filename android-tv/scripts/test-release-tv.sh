#!/usr/bin/env bash
# Runs release-tv.sh against a fake GitHub, fake Gradle and a temporary repository and HOME.
# Nothing leaves this machine. Needs git, flock, jq and python3.
set -euo pipefail

scripts="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(mktemp -d)"
trap 'rm -rf "$root"' EXIT

fail() { printf 'FAIL: %s\n' "$*"; sed 's/^/    /' "$root/out"; exit 1; }
pass() { printf 'ok    %s\n' "$*"; }

# An old gh: only `api` and `release upload`. Anything else is an error.
mkdir -p "$root/bin" "$root/sdk/build-tools/35.0.0"
cat >"$root/bin/gh" <<'PY'
#!/usr/bin/env python3
import json, os, re, subprocess, sys

path = os.environ["FAKE_STATE"]
state = json.load(open(path))
args = sys.argv[1:]
with open(path + ".log", "a") as log:
    log.write(" ".join(args) + "\n")

def save():
    json.dump(state, open(path, "w"))

def stop(message):
    print("gh: " + message, file=sys.stderr)
    save()
    sys.exit(1)

def new_id():
    state["next"] += 1
    return state["next"]

def by_tag(tag):
    return next((r for r in state["releases"] if r["tag_name"] == tag), None)

def by_id(number):
    return next((r for r in state["releases"] if r["id"] == int(number)), None)

def flip(release):
    if os.environ.get("FAKE_FLIP") and release["tag_name"].startswith("tv-"):
        state["latest"] = release["id"]

if args[:2] == ["release", "upload"]:
    release = by_tag(args[2])
    file = next(a for a in args[3:] if not a.startswith("-") and os.path.isfile(a))
    name = os.path.basename(file)
    release["assets"] = [a for a in release["assets"] if a["name"] != name]
    broken = os.environ.get("FAKE_STARTER") == args[2] + "/" + name
    release["assets"].append({"id": new_id(), "name": name, "state": "starter" if broken else "uploaded",
                              "body": "" if broken else open(file, "rb").read().decode("latin-1")})
    flip(release)
    if broken:
        stop("upload interrupted")
    save()
    sys.exit(0)

if args[0] != "api":
    stop("unknown command for this old gh: " + " ".join(args[:2]))

method, endpoint, fields, query, accept = None, None, {}, None, ""
rest = args[1:]
while rest:
    a = rest.pop(0)
    if a == "-X":
        method = rest.pop(0)
    elif a in ("-f", "-F"):
        key, value = rest.pop(0).split("=", 1)
        if a == "-F":
            if value.startswith("@"):
                value = open(value[1:]).read()
            elif value in ("true", "false"):
                value = value == "true"
        fields[key] = value
    elif a == "--jq":
        query = rest.pop(0)
    elif a == "-H":
        accept = rest.pop(0)
    elif a == "--silent":
        query = "empty"
    elif a.startswith("--"):
        stop("unknown flag " + a)
    else:
        endpoint = a.split("?")[0]
method = method or ("POST" if fields else "GET")

def answer(value):
    save()
    text = json.dumps(value)
    if query:
        sys.stdout.write(subprocess.run(["jq", "-r", query], input=text, capture_output=True, text=True, check=True).stdout)
    else:
        print(text)
    sys.exit(0)

repo = "repos/mehedee/myra"
if endpoint == "user":
    answer({"login": "tester"})
if endpoint == repo + "/releases/latest":
    release = by_id(state["latest"])
    answer(release) if release else stop("Not Found (HTTP 404)")
match = re.fullmatch(repo + r"/releases/tags/(.+)", endpoint)
if match:
    release = by_tag(match[1])
    answer(release) if release else stop("Not Found (HTTP 404)")
match = re.fullmatch(repo + r"/releases/(\d+)/assets", endpoint)
if match:
    answer([{k: a[k] for k in ("id", "name", "state")} for a in by_id(match[1])["assets"]])
match = re.fullmatch(repo + r"/releases/assets/(\d+)", endpoint)
if match:
    number = int(match[1])
    for release in state["releases"]:
        for asset in release["assets"]:
            if asset["id"] == number:
                if method == "DELETE":
                    release["assets"].remove(asset)
                    save()
                    sys.exit(0)
                if "octet-stream" not in accept:
                    stop("expected the asset content to be requested")
                save()
                sys.stdout.write(asset["body"])
                sys.exit(0)
    stop("Not Found (HTTP 404)")
if endpoint == repo + "/releases" and method == "POST":
    if fields.get("prerelease") is not True or fields.get("make_latest") != "false" or fields.get("draft") is not False:
        stop("a TV release must be a published prerelease with make_latest=false: %r" % fields)
    if by_tag(fields["tag_name"]):
        stop("Validation Failed (HTTP 422)")
    release = {"id": new_id(), "tag_name": fields["tag_name"], "assets": [], "prerelease": True}
    state["releases"].append(release)
    flip(release)
    answer(release)
match = re.fullmatch(repo + r"/releases/(\d+)", endpoint)
if match and method == "PATCH":
    release = by_id(match[1])
    if fields.get("make_latest") == "true":
        state["latest"] = release["id"]
    elif fields.get("make_latest") != "false" or fields.get("prerelease") is not True or fields.get("draft") is not False:
        stop("unexpected PATCH %r" % fields)
    answer(release)
stop("unknown request %s %s" % (method, endpoint))
PY

certificate=f21e7e4f1a1e3129d6809d41bf7ade8f1bebac66aff5c6fd37cff59802467794
cat >"$root/sdk/build-tools/35.0.0/apksigner" <<EOF2
#!/usr/bin/env bash
echo "Signer #1 certificate SHA-256 digest: $certificate"
EOF2
cat >"$root/sdk/build-tools/35.0.0/aapt2" <<'EOF2'
#!/usr/bin/env bash
v="$(sed -n 's/^myraTvVersion=//p' gradle.properties)"
IFS=. read -r a b c <<<"$v"
echo "package: name='com.mehedee.myra.tv' versionCode='$((a * 10000 + b * 100 + c))' versionName='$v'"
EOF2
chmod +x "$root/bin/gh" "$root/sdk/build-tools/35.0.0/"*

# A repository shaped like android-tv, with an origin whose address names mehedee/myra.
git init -q --bare "$root/mehedee/myra.git"
git init -q "$root/work"
cd "$root/work"
git config user.email test@example.invalid
git config user.name Test
git checkout -q -b tv/test
mkdir -p android-tv/scripts android-tv/app/screenshots
cp "$scripts/release-tv.sh" android-tv/scripts/
echo 'myraTvVersion=0.1.0' >android-tv/gradle.properties
printf '# Changelog\n\n## 0.1.0\n\n- First release.\n' >android-tv/CHANGELOG.md
: >android-tv/app/screenshots/keep
printf 'dist-tv/\napp/build/\n' >android-tv/.gitignore
cat >android-tv/gradlew <<'EOF2'
#!/usr/bin/env bash
# The release lock must not reach Gradle, whose daemon outlives the script.
if { : >&9; } 2>/dev/null; then echo "gradle inherited the release lock" >&2; exit 1; fi
[[ -z "${FAKE_GRADLE_SLEEP:-}" ]] || sleep "$FAKE_GRADLE_SLEEP"
mkdir -p app/build/outputs/apk/release
echo "apk $(sed -n 's/^myraTvVersion=//p' gradle.properties)" >app/build/outputs/apk/release/app-release.apk
EOF2
chmod +x android-tv/gradlew
git add .
git commit -qm Test
git remote add origin "$root/mehedee/myra.git"

export HOME="$root/home" ANDROID_HOME="$root/sdk" PATH="$root/bin:$PATH"
export MYRA_GRADLE_LOCK="$root/gradle.lock" FAKE_STATE="$root/state.json"
mkdir -p "$HOME/.config/myra-tv"
: >"$HOME/.config/myra-tv/signing.properties"
# Uppercase without colons, as on the build machine.
printf '%s\n' "$certificate" | tr 'a-f' 'A-F' >"$HOME/.config/myra-tv/cert-sha256.txt"

# What is on GitHub today: a Mac release as latest, and the TV preview on tv-latest.
seed() {
  cat >"$FAKE_STATE" <<'EOF2'
{"next": 100, "latest": 1, "releases": [
 {"id": 1, "tag_name": "v5.1.1", "assets": [{"id": 2, "name": "appcast.xml", "state": "uploaded", "body": "<rss/>"}]},
 {"id": 3, "tag_name": "tv-latest", "assets": [
  {"id": 4, "name": "MyraTV.apk", "state": "uploaded", "body": "preview"},
  {"id": 5, "name": "MyraTV.apk.sha256", "state": "uploaded", "body": "0  MyraTV.apk"},
  {"id": 6, "name": "version.json", "state": "uploaded", "body": "{\"versionName\":\"0.1.0-preview.1\",\"versionCode\":1,\"apk\":\"MyraTV.apk\"}"}]}
]}
EOF2
  : >"$FAKE_STATE.log"
  git push -q origin --delete tv-v0.1.0 2>/dev/null || true
  git tag -d tv-v0.1.0 >/dev/null 2>&1 || true
}
state() { jq -r "$1" "$FAKE_STATE"; }
asset() { state ".releases[] | select(.tag_name == \"$1\") | .assets[] | select(.name == \"$2\") | $3"; }
release() { bash android-tv/scripts/release-tv.sh "$@" >"$root/out" 2>&1; }

publishes() {
  [[ "$(state .latest)" == 1 ]] || fail "$1: latest moved"
  for tag in tv-v0.1.0 tv-latest; do
    [[ "$(asset "$tag" version.json .body)" == *'"versionCode":100,'* ]] || fail "$1: $tag does not hold 0.1.0"
    [[ "$(state ".releases[] | select(.tag_name == \"$tag\") | [.assets[] | select(.state == \"uploaded\")] | length")" == 3 ]] ||
      fail "$1: $tag does not have three complete assets"
  done
}

seed
release 0.1.0 || fail "first publish"
publishes "first publish"
pass "first publish; preview versionCode 1 on tv-latest replaced by 0.1.0 (100)"
show="$(cat "$root/out")"
grep -q -- '-f make_latest=false' "$FAKE_STATE.log" || fail "no make_latest=false"
! grep -Eq '^release (create|edit|download)|--latest' "$FAKE_STATE.log" || fail "used a command old gh lacks"
printf '%s\n' "$show" | sed -n '/== Publishing/,$p' | sed 's/^/      /'
printf '      gh calls:\n'
sed 's/^/        /' "$FAKE_STATE.log"

release 0.1.0 || fail "rerun"
publishes "rerun"
pass "rerun of the same version"

seed
if FAKE_STARTER=tv-latest/MyraTV.apk release 0.1.0; then fail "the interrupted upload reported success"; fi
[[ "$(asset tv-latest MyraTV.apk .state)" == starter ]] || fail "no starter asset to recover from"
release 0.1.0 || fail "starter recovery"
publishes "starter recovery"
grep -q 'Removing the unusable asset MyraTV.apk (starter)' "$root/out" || fail "starter asset not deleted"
pass "starter asset left by an interrupted upload is deleted and uploaded again"

seed
jq '(.releases[].assets[] | select(.id == 6) | .body) = "<garbage>"' "$FAKE_STATE" >"$root/t" && mv "$root/t" "$FAKE_STATE"
release 0.1.0 || fail "unreadable version.json"
publishes "unreadable version.json"
grep -q 'Removing the unusable asset version.json' "$root/out" || fail "version.json not deleted"
pass "unreadable version.json is replaced"

seed
jq '(.releases[].assets[] | select(.id == 6) | .body) = "{\"versionCode\":200}"' "$FAKE_STATE" >"$root/t" && mv "$root/t" "$FAKE_STATE"
if release 0.1.0; then fail "replaced a newer release"; fi
grep -q 'newer than 100' "$root/out" || fail "wrong refusal"
! grep -Eq '^release upload|-X (POST|DELETE)' "$FAKE_STATE.log" || fail "wrote before refusing"
pass "a newer tv-latest is refused before anything is written"

seed
FAKE_GRADLE_SLEEP=3 bash android-tv/scripts/release-tv.sh 0.1.0 >"$root/first" 2>&1 &
first=$!
sleep 1
if release 0.1.0; then fail "a second run was not refused"; fi
grep -q 'another release is running' "$root/out" || fail "wrong refusal"
printf '      %s\n' "$(cat "$root/out")"
wait "$first" || { cp "$root/first" "$root/out"; fail "the first run failed"; }
publishes "concurrent run"
pass "concurrent run refused; the first one finished"

seed
if FAKE_FLIP=1 release 0.1.0; then fail "a flipped latest reported success"; fi
grep -q "DANGER: the latest release became" "$root/out" || fail "no DANGER message"
[[ "$(state .latest)" == 1 ]] || fail "latest was not restored"
grep -q -- '-X PATCH repos/mehedee/myra/releases/1 -f make_latest=true' "$FAKE_STATE.log" || fail "no repair PATCH"
grep DANGER "$root/out" | sed 's/^/      /'
pass "latest flip detected, v5.1.1 marked latest again, exit status non-zero"

seed
jq '.latest = 3' "$FAKE_STATE" >"$root/t" && mv "$root/t" "$FAKE_STATE"
if release 0.1.0; then fail "ran while latest was already wrong"; fi
grep -q 'DANGER' "$root/out" || fail "no DANGER message"
! grep -q '^release upload' "$FAKE_STATE.log" || fail "published anyway"
pass "a latest release that is already wrong stops the run before publishing"

seed
release --dry-run 0.1.0 || fail "dry run"
[[ ! -s "$FAKE_STATE.log" ]] || fail "the dry run called gh"
pass "dry run accepts an uppercase fingerprint without colons and calls no gh"

printf 'All release-tv checks passed.\n'
