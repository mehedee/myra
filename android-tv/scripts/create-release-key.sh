#!/usr/bin/env bash
# Creates the Myra TV release key once, in ~/.config/myra-tv. It never overwrites one.
set -euo pipefail
umask 077

die() { printf 'create-release-key: %s\n' "$*" >&2; exit 1; }

dir="$HOME/.config/myra-tv"
keystore="$dir/release.keystore"
keytool="${JAVA_HOME:+$JAVA_HOME/bin/}keytool"
command -v "$keytool" >/dev/null || die "keytool was not found. Set JAVA_HOME to a JDK 17."

for file in "$keystore" "$dir/signing.properties"; do
  [[ ! -e "$file" ]] || die "$file already exists. A new key cannot update installed copies of Myra TV."
done

mkdir -p "$dir"
chmod 700 "$dir"

# The password goes to keytool through the environment, never on a command line.
MYRA_KEY_PASSWORD="$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')"
export MYRA_KEY_PASSWORD

if ! output="$("$keytool" -genkeypair -keystore "$keystore" -storetype PKCS12 -alias myra-tv \
  -keyalg RSA -keysize 4096 -validity 10958 -dname "CN=Myra TV" \
  -storepass:env MYRA_KEY_PASSWORD -keypass:env MYRA_KEY_PASSWORD 2>&1)"; then
  die "keytool failed: $output"
fi

printf 'storeFile=release.keystore\nstorePassword=%s\nkeyAlias=myra-tv\nkeyPassword=%s\n' \
  "$MYRA_KEY_PASSWORD" "$MYRA_KEY_PASSWORD" > "$dir/signing.properties"

"$keytool" -exportcert -keystore "$keystore" -alias myra-tv -storepass:env MYRA_KEY_PASSWORD \
  | { if command -v sha256sum >/dev/null; then sha256sum; else shasum -a 256; fi; } \
  | cut -d ' ' -f 1 > "$dir/cert-sha256.txt"
unset MYRA_KEY_PASSWORD
chmod 600 "$keystore" "$dir/signing.properties" "$dir/cert-sha256.txt"

printf 'Certificate SHA-256: %s\n' "$(cat "$dir/cert-sha256.txt")"
printf 'Back up %s now. Without it, installed copies of Myra TV can never be updated.\n' "$dir"
