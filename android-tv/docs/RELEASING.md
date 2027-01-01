# Releasing Myra TV for Sony

**Rule:** a TV release is never the repository's latest release. Myra for Mac updates from
`releases/latest/download/appcast.xml`.

1. Raise `myraTvVersion` in `android-tv/gradle.properties` and add a section to `android-tv/CHANGELOG.md`.
2. Run the tests: `./gradlew :core:test :data:testDebugUnitTest :player:testDebugUnitTest :app:testDebugUnitTest`.
3. Build: `./gradlew :app:assembleRelease`. The APK is in `app/build/outputs/apk/release/`.
4. Make sure that the APK holds no server address. The repository and its releases are public.
5. Publish `MyraTV-Sony.apk` and its `.sha256` as a release with the tag `tv-sony-v<version>` and `--latest=false`.
6. Replace both files in the latest Mac release too: `gh release upload <latest tag> MyraTV-Sony.apk
   MyraTV-Sony.apk.sha256 --clobber`. The site links that copy.

**Signing key.** Gradle uses `~/.config/myra-tv/signing.properties` (`storeFile`, `storePassword`, `keyAlias`,
`keyPassword`). Without it the APK is signed with this Mac's debug key, `~/.android/debug.keystore`. Android accepts an
update only with the same key, so keep a copy of the one in use. With another key the app must be removed first,
which deletes the history on the TV.

## Install

Turn on USB debugging or network debugging in the TV's developer options, then:

```sh
adb connect TV_ADDRESS:5555
adb install -r MyraTV-Sony.apk
```
