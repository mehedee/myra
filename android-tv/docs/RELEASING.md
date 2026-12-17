# Releasing Myra TV

No Mac is needed. A Linux machine builds and publishes; an Android phone does the first install.

**Rule:** a TV release must never be the repository's "latest" release. The Mac app updates from
`releases/latest/download/appcast.xml`, so latest must stay a Mac `v*` release (now `v5.1.1`).
`release-tv.sh` writes releases through the GitHub REST API with `prerelease: true`,
`make_latest: "false"` and `draft: false`, and checks the result. If you edit a TV release by hand
on GitHub, never set it as latest.

## The build machine

Install: JDK 17, the Android SDK (platform 35 and build-tools), `git`, `gh` and `flock`.
An old `gh` is enough: the script uses only `gh api` and `gh release upload`.
Set `JAVA_HOME`, and set `ANDROID_HOME` or `sdk.dir` in `android-tv/local.properties`.
Run `gh auth login` once.

## The release key

The production build machine already has its key folder, `~/.config/myra-tv`. **Do not create a
new key.** Keep a copy of the whole folder in safe storage off that machine.

| File | Content |
| --- | --- |
| `release.keystore` | The signing key. |
| `store.pass` | The password. Keystore and key passwords are the same. |
| `signing.properties` | What Gradle reads: `storeFile`, `storePassword`, `keyAlias`, `keyPassword`. |
| `cert-sha256.txt` | The certificate fingerprint. Upper or lower case, with or without colons. |

Never put the folder in git. If you lose it, installed copies can never be updated: each TV must
remove Myra and install it again. On a new build machine, restore the folder.

If you sign an APK by hand with `apksigner`, do not pass both `--ks-pass file:store.pass` and
`--key-pass file:store.pass`. `apksigner` reads the second password from the next line of the same
file and fails. Pass `--ks-pass` only.

Only for a project that has no key yet: run `android-tv/scripts/create-release-key.sh`. It refuses
to run when a key file exists. It does not write `store.pass`.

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

- One run at a time: it holds `~/.config/myra-tv/release.lock` and a second run stops at once.
- It reads `tv-latest` again just before it replaces the files, and never replaces a newer version.
- If it stops while publishing, run the same command again from the same commit. It deletes
  half-uploaded files and an unreadable `version.json`, then uploads them again.
- If it prints `DANGER`, read the message. It tried to mark the previous Mac release as latest
  again. Confirm on GitHub that latest is a Mac `v*` release.

To test the script without GitHub: `android-tv/scripts/test-release-tv.sh` (needs `jq` and `python3`).

## The preview and 0.1.0

`tv-v0.1.0-preview.1` and `tv-latest` were published by hand as prereleases. `tv-latest/version.json`
says `versionCode` 1. Release 0.1.0 has `versionCode` 100, so the script replaces the three files on
`tv-latest` with 0.1.0. The `tv-v0.1.0-preview.1` release stays as it is.

A TV with the preview updates to 0.1.0 only if the preview was signed with the same key. Until 0.1.0
is published, **Check for updates** can report that the information could not be read, because the
preview's version name is not `MAJOR.MINOR.PATCH`.

## First install on the TV

A copy of Myra that was signed with another key (for example a debug build) cannot be updated.
Use **Settings → Back up to phone** (or **Export**) first, remove that copy, then install.

Download address:

    https://github.com/mehedee/myra/releases/download/tv-latest/MyraTV.apk

With the Downloader app on the TV:

1. Install **Downloader** (by AFTVnews) from the Play Store on the TV.
2. Open Settings → Apps → Security & restrictions → Unknown sources, and allow Downloader.
   Android can also ask for this at step 5.
3. Open Downloader and enter the download address above in the address field.
4. Wait for the download to finish.
5. Choose **Install**, then **Open**.
6. Delete the downloaded APK in Downloader, and turn its "unknown sources" permission off.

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
6. Android asks you to confirm. It refuses an APK signed with another key. If Myra was in the
   background, it shows **Waiting for confirmation** and asks when you return. **Continue** shows
   the question again.
