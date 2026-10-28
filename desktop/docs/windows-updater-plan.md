# Windows in-app updater plan

Status: core implemented; Settings/menu UI and native Windows acceptance remain pending.
Published-feed checks remain disabled. No live URL or release key is configured.
The current update script builds locally and installs a portable Windows copy.
It does not check a release feed or download a published app update.

## Expected behaviour

1. Add Check for Updates to Settings and the application menu.
2. Offer daily background checks while Myra runs, with a saved opt-out and last-check time.
3. Show the new version, release notes, download progress and errors.
4. Require confirmation before installation and relaunch.
5. Preserve the profile, credentials, index, configured download paths and prior installation.

## Implementation approach

1. Keep the existing portable ZIP distribution for Windows x64. Evaluate a maintained .NET
   updater against this packaging before selecting a dependency. Sparkle's macOS integration
   cannot be reused by the Avalonia Windows app.
2. Publish a Windows-specific signed manifest. Include version, minimum Windows version,
   architecture, immutable archive URL, archive hash, signature and release-notes URL.
   Do not reuse the macOS DMG feed as a Windows package feed.
3. Embed the trusted public key in the build. Verify the manifest and archive before extraction.
   Reject incompatible packages, invalid signatures and ZIP entries that escape the staging folder.
4. Download and extract to a temporary staging folder. Use a separate helper for installation:
   wait for Myra to exit, retain the previous installation, replace app files, then relaunch.
   Account for locked files, read-only installation folders, interrupted updates and rollback.
5. Keep profile data outside installation replacement. Do not remove or rewrite `%APPDATA%\Myra`
   or download folders. Future schema changes need their own backup and downgrade checks.
6. Prepare signed release assets locally. Enable published-feed checks only when the release
   endpoint and signed Windows assets exist. Publishing remains a separate release step.

## Acceptance checks

1. Exercise manual checks, daily scheduling, disabled checks and saved preferences with a local fixture feed.
2. Reject tampered feeds and archives, older versions, wrong architectures and unsafe ZIP paths.
3. Test cancelled downloads, offline hosts and interrupted installation without changing the active app.
4. Run old-to-new installation and rollback on Windows 10 and 11 using disposable app copies and profiles.
5. Verify source, download, personal-library and credential records remain available after relaunch.

Linux updater packaging and macOS updater hosting are outside this Windows plan.

## Implemented core and UI contract

`Myra.Core.Updates.WindowsUpdateService` is exposed as `AppServices.Updates`.
It starts a daily check schedule while the app runs. A fifteen-minute timer checks
whether a day has elapsed. It does not install automatically.

1. Call `CheckNowAsync(token)` for a manual check, even when automatic checks are off.
2. Call `SetAutomaticChecks(bool)` to save the opt-out. Preferences and the last attempt
   time live in a separate `WindowsUpdates.json`. Shared settings remain unchanged.
3. Observe `INotifyPropertyChanged`, then read `State`, `Error`, `Release`,
   `ReleaseNotesUrl`, `Progress` and `ReadyDirectory`. Dispatch events to the UI thread.
   States are Idle, Checking, Available, Downloading, Ready, Installing and Error.
   `Progress` reports downloaded bytes. It does not infer a percentage from unsigned headers.
4. Call `DownloadAsync(token)` after the user chooses to download. Cancellation removes
   partial staging files and returns to Available. Network failures produce Error.
5. Request user confirmation, then call `InstallAndRelaunch(AppContext.BaseDirectory)`.
   Close Myra normally after this returns. The helper waits up to two minutes for exit.
   `CreateInstallCommand(installDirectory, processId)` exposes the same command separately.
6. `ChecksEnabled` is false in this build. A disabled manual check returns Idle with
   an explanatory `Error`; it does not claim that Myra is current.

Tests inject an explicit local feed and public key, settings path, staging root,
current version, Windows version and architecture. No test reads a live release feed.

## Signed Windows format

The JSON fields are `Version`, `MinimumWindowsVersion`, `Architecture`, `ArchiveUrl`,
`ArchiveSha256`, `ReleaseNotesUrl` and `Signature`. Versions use numeric .NET version
syntax, for example `5.0.0` and `10.0.19041`. Architecture is `x64` for current packages.
The ZIP must contain `Myra-win-x64/Myra.exe`, as existing packaging produces.

The signature uses ECDSA P-256 with SHA-256 and a base64-encoded 64-byte IEEE P1363
signature. This modern algorithm uses built-in .NET APIs on Windows and Linux.
It needs no NuGet package or additional native library. This is a separate Windows
key; Sparkle's Ed25519 key is not reused.

The signed message is the UTF-8 JSON array produced by `UpdateManifest.SignedBytes()`:
`["Myra.Windows.Update.v1", version, minimumWindowsVersion, architecture, archiveUrl,
archiveSha256, releaseNotesUrl]`. Use the signing tool to preserve exact serialization.
The signature authenticates the archive through its SHA-256 hash. Both checker and
helper verify the signature and archive hash before extraction.

Use an immutable, version-specific archive URL. Never replace a published archive.
HTTPS is required except for file URLs and loopback HTTP fixture URLs. Redirects are
rejected; configure the final immutable asset endpoint. `/latest/`, queries and
fragments are rejected for remote archives. Other server-side immutability rules
remain the publisher's responsibility.

`WindowsUpdateBuild` embeds the trusted public PEM key and feed configuration in source.
Before a future release, set its `TrustedPublicKey`, `FeedUri`, and `LiveChecksEnabled`.
Build the app and helper together. Do not load trust keys or live feed URLs from user
preferences or from the downloaded manifest. Until that publication step, the shipped
helper also refuses installation because it has no trusted release key.

## Local signing tool

Run from `desktop/` with the .NET 10 SDK:

```sh
dotnet run --project tools/Myra.UpdateTool -- keygen /secure/outside-repo/myra-windows-private.pem /secure/outside-repo/myra-windows-public.pem
dotnet run --project tools/Myra.UpdateTool -- sign /secure/outside-repo/myra-windows-private.pem dist/Myra-win-x64.zip 5.0.0 10.0.19041 x64 https://host.example/releases/v5.0.0/Myra-win-x64.zip https://host.example/releases/v5.0.0/notes manifest.json
```

For fixtures, replace the archive URL with an absolute `file:///.../Myra-win-x64.zip`
URL. Inject the public PEM and manifest file URI into the service. Fixture tests
create temporary key pairs and remove their files. Never commit a private key.
Keep the release private key outside this repository, in encrypted storage with an
offline backup. On Windows restrict its ACL to the release owner; on Unix keygen
creates it with mode 0600. Key generation refuses to overwrite either key file.

## Installer and recovery

The separate `Myra.UpdateTool.exe` is published as a self-contained single file.
It is copied from `tools/` into staging before launch, so it can rename the active
installation. A compiled helper avoids PowerShell execution-policy restrictions and
uses the same signature and extraction code as the app.

The helper copies the verified payload to a new sibling directory, then renames the
active installation to `<install>.previous` and moves the candidate into place.
Existing backups are retained with unique suffixes. A sibling lock prevents concurrent
swaps. A pending marker permits recovery after interruption. A retry restores the
previous tree before it attempts another swap. Failed replacement trees are retained
with `.failed-...` or `.interrupted-...` suffixes for diagnosis.

A failed relaunch restores the previous tree. Relaunch success means the child stays
running for five seconds; this is not an application health handshake. Locked-file
or access errors report the affected operation, retain the prior tree, and explain
how to close locking processes or fix folder permissions. Rollback failures identify
the backup path for manual recovery. The helper writes `update-error.txt` beside its
staging executable and shows a Windows error message.

If the helper is interrupted after renaming, rerun its saved command:
`Myra.UpdateTool.exe install STAGING INSTALL PARENT_PID` (use `0` after Myra exits).
If it cannot run, rename `<install>.previous` back manually. Never delete the backup
until the update has been verified. No profile migration or download cleanup occurs.
The installer rejects known profile/default download paths and their ancestors.
On Windows it also reads configured and recorded download paths from `Myra.json`
without saving that file. Conflicting installation paths cause a safe refusal.
Only an existing app installation containing `Myra.exe` can be replaced.

## Verification status

Linux fixtures cover manual/daily/disabled checks, saved opt-out and last-check time,
version and Windows/architecture compatibility, tampered manifests and archives,
helper revalidation, cancellation, offline timeout, traversal/absolute/drive/ADS and
reserved ZIP names, symlinks/case collisions, installation swap, interrupted recovery
and rollback after launch failure. ZIP extraction also limits entry count and total size.

Still required on disposable Windows 10 and 11 installations: actual process exit,
locked DLLs and aria2 shutdown, read-only ACLs, single-file helper startup, relaunch,
power interruption, and personal library/credential/download retention. Settings/menu
UI, publication and a real release key remain separate work. Do not run live checks
until signed Windows assets are published.
