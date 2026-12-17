# Releasing Myra TV

No Mac is needed. A Linux machine builds and publishes; an Android phone does the first install.

**Rule:** a TV release must never be the repository's "latest" release. The Mac app updates from
`releases/latest/download/appcast.xml`. `release-tv.sh` publishes prereleases with `--latest=false`
and checks the result. If you edit a TV release by hand on GitHub, never set it as latest.

## The build machine

Install: JDK 17, the Android SDK (platform 35 and build-tools), `git`, `gh` and `flock`.
Set `JAVA_HOME`, and set `ANDROID_HOME` or `sdk.dir` in `android-tv/local.properties`.
Run `gh auth login` once.

## Create the release key (once)

1. Run `android-tv/scripts/create-release-key.sh`.
2. Copy the whole `~/.config/myra-tv` folder to safe storage off this machine.

The folder holds `release.keystore`, `signing.properties` (passwords) and `cert-sha256.txt`.
Never put it in git. If you lose it, installed copies can never be updated: each TV must remove
Myra and install it again. On a new build machine, restore the folder; do not create a new key.

Without `signing.properties`, a local release build uses the debug key and Gradle warns.
Such a build cannot be published.

## Publish a release

1. Set `myraTvVersion` in `android-tv/gradle.properties`. Use `MAJOR.MINOR.PATCH`, with minor and
   patch below 100. It must be higher than the last release.
2. Add a `## <version>` section to `android-tv/CHANGELOG.md`.
3. Commit and push on `android-tv` or a `tv/*` branch.
4. Run `android-tv/scripts/release-tv.sh --dry-run <version>`. Read the output.
5. Run `android-tv/scripts/release-tv.sh <version>`.

The script tests, builds, checks the signing certificate, and writes `dist-tv/`. It then publishes
two releases: `tv-v<version>` (kept) and `tv-latest` (replaced each time). Each has `MyraTV.apk`,
`MyraTV.apk.sha256` and `version.json`.

If it stops while publishing, run the same command again from the same commit.

## First install on the TV

A copy of Myra that was signed with another key (for example a debug build) cannot be updated.
Use **Settings → Back up to phone** (or **Export**) first, remove that copy, then install.

Download address:

    https://github.com/mehedee/myra/releases/download/tv-latest/MyraTV.apk

With a downloader app on the TV:

1. Install a downloader app from the Play Store on the TV.
2. Let it install unknown apps when Android asks.
3. Enter the download address, then install the file.

With an Android phone and an ADB app:

1. On the TV, open Settings → System → About and press "Android TV OS build" seven times.
2. In Developer options, turn on USB debugging (and network debugging, if it is listed).
3. Put the phone and the TV on the same Wi-Fi.
4. Download the APK on the phone.
5. In the ADB app, connect to the TV's IP address, accept the prompt on the TV, and install the APK.
6. Turn debugging off again.

Then add sources from the phone setup page. To restore a backup, import the file there and choose
Merge. Backups hold no passwords or TMDB token, so enter those again.

## Back up the TV to a phone

Choose **Settings → Back up to phone**. Open the address on the phone, enter the code, and press
**Download backup**. The server runs only while that screen is open.

## How in-app updates work

1. Nothing is checked until you choose **Settings → About → Check for updates**.
2. Myra reads the `tv-latest` release and its `version.json`. It uses HTTPS and GitHub hosts only.
3. A higher `versionCode` is offered. `versionCode` is major×10000 + minor×100 + patch.
4. Choose Install. The first time, allow Myra under "Install unknown apps", then choose Install again.
5. Myra downloads the APK, checks its SHA-256, and hands it to Android. The downloaded file is deleted.
6. Android asks you to confirm. It refuses an APK signed with another key.
