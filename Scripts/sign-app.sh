#!/bin/zsh
set -euo pipefail

PROJECT_ROOT="${0:A:h:h}"
APP_PATH="${1:?Pass the built Myra.app path}"
CONTENTS="$APP_PATH/Contents"
WIDGET="$CONTENTS/PlugIns/MyraWidget.appex"
SPARKLE="$CONTENTS/Frameworks/Sparkle.framework"
SIGN_IDENTITY="${MYRA_SIGN_IDENTITY:--}"
SIGN_FLAGS=()
[[ "$SIGN_IDENTITY" == "-" ]] || SIGN_FLAGS=(--options runtime --timestamp)

sign_myra_code() {
  codesign --force "${SIGN_FLAGS[@]}" --sign "$SIGN_IDENTITY" "$@"
}

# Sign from the leaves up. A recursive re-sign of the app strips the widget's sandbox.
for helper in "$SPARKLE"/Versions/Current/{XPCServices/*.xpc,Autoupdate,Updater.app}; do
  sign_myra_code --preserve-metadata=entitlements "$helper"
done
sign_myra_code "$SPARKLE"
sign_myra_code "$CONTENTS/Frameworks/VLCKit.framework"
sign_myra_code "$CONTENTS/Helpers/myra-torrent-engine"
sign_myra_code --entitlements "$PROJECT_ROOT/Config/MyraWidget.entitlements" "$WIDGET"
sign_myra_code "$APP_PATH"
codesign --verify --deep --strict --verbose=2 "$APP_PATH"

sandbox=$(codesign -d --entitlements - --xml "$WIDGET" | plutil -extract 'com\.apple\.security\.app-sandbox' raw -o - -)
if [[ "$sandbox" != true ]]; then
  print -u2 "MyraWidget is missing its sandbox entitlement."
  exit 1
fi
