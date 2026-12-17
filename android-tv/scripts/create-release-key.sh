#!/usr/bin/env bash
# Creates the Myra TV release key once, in ~/.config/myra-tv. It never overwrites one.
# The key is made in a temporary folder and linked into place, which fails if the file exists.
set -euo pipefail
umask 077

die() { printf 'create-release-key: %s\n' "$*" >&2; exit 1; }

dir="$HOME/.config/myra-tv"
keytool="${JAVA_HOME:+$JAVA_HOME/bin/}keytool"
command -v "$keytool" >/dev/null || die "keytool was not found. Set JAVA_HOME to a JDK 17."

mkdir -p "$dir"
chmod 700 "$dir"

lock="$dir/.create-key.lock"
mkdir "$lock" 2>/dev/null || die "another run holds $lock. If none is running, remove that folder."
work=""
cleanup() {
  [[ -z "$work" ]] || rm -rf "$work"
  rmdir "$lock"
}
trap cleanup EXIT

# The keystore comes last: when it is in place, its password and fingerprint are too.
files=(signing.properties cert-sha256.txt release.keystore)
for file in "${files[@]}"; do
  [[ ! -e "$dir/$file" ]] || die "$dir/$file already exists. A new key cannot update installed copies of Myra TV."
done
work="$(mktemp -d "$dir/.new-key.XXXXXX")"

# The password goes to keytool through the environment, never on a command line.
MYRA_KEY_PASSWORD="$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')"
export MYRA_KEY_PASSWORD

if ! output="$("$keytool" -genkeypair -keystore "$work/release.keystore" -storetype PKCS12 -alias myra-tv \
  -keyalg RSA -keysize 4096 -validity 10958 -dname "CN=Myra TV" \
  -storepass:env MYRA_KEY_PASSWORD -keypass:env MYRA_KEY_PASSWORD 2>&1)"; then
  die "keytool failed: $output"
fi

printf 'storeFile=release.keystore\nstorePassword=%s\nkeyAlias=myra-tv\nkeyPassword=%s\n' \
  "$MYRA_KEY_PASSWORD" "$MYRA_KEY_PASSWORD" >"$work/signing.properties"

# Prints the SHA-256 of the certificate in a keystore.
certificate() {
  "$keytool" -exportcert -keystore "$1" -alias myra-tv -storepass:env MYRA_KEY_PASSWORD |
    { if command -v sha256sum >/dev/null; then sha256sum; else shasum -a 256; fi; } |
    cut -d ' ' -f 1
}
certificate "$work/release.keystore" >"$work/cert-sha256.txt"
chmod 600 "$work"/*

linked=()
for file in "${files[@]}"; do
  if ! ln "$work/$file" "$dir/$file"; then
    ((${#linked[@]} == 0)) || rm -f "${linked[@]}"
    die "$dir/$file appeared while the key was being made. Nothing was replaced."
  fi
  linked+=("$dir/$file")
done

[[ "$(certificate "$dir/release.keystore")" == "$(cat "$dir/cert-sha256.txt")" ]] ||
  die "the new keystore does not match cert-sha256.txt"
unset MYRA_KEY_PASSWORD

printf 'Certificate SHA-256: %s\n' "$(cat "$dir/cert-sha256.txt")"
printf 'Back up %s now. Without it, installed copies of Myra TV can never be updated.\n' "$dir"
