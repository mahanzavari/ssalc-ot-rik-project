# Publishing Android updates

The Android app checks the latest stable GitHub Release for this repository. It reads `update.json` and uses the release description as the in-app changelog.

1. Increase `versionCode` in `app/build.gradle.kts` for every release. Set `versionName` to the new `X.Y.Z`.
2. Set `minimum-supported-version-code.txt` to the oldest installed Android version code that may still use the dashboard. The floor must be between 1 and the new version code, inclusive.
3. Merge to `main`, then push tag `vX.Y.Z` pointing to the release commit. To supply your own changelog, save release notes in a GitHub draft for that tag before the workflow publishes. Otherwise GitHub generates the notes.
4. The Android release workflow signs the APK with the established release key and publishes the APK, its SHA-256 checksum, and `update.json` together. Confirm the release is the latest stable release.

For an **optional** update, keep the current support floor. An installation at or above the floor but below the new version code can choose «بعداً». The offer returns the next time the app enters the foreground.

For a **mandatory** update, raise the floor above the versions you need to retire. For example, with version code `8` and floor `6`, versions `1–5` must update, versions `6–7` can defer, and version `8` is current. Set the floor to `8` to require all earlier installations to update.

The in-app installer accepts a newer APK with the same package and signing certificates as the installed app. Existing installs without the updater need a one-time manual installation of a release APK. Use the same release signing key so Android can upgrade in place. Debug builds signed with a local debug key cannot install the production APK over themselves.

A failed check leaves the dashboard available when no validated release requires an update. A device that already cached a mandatory release continues to enforce that release offline until it installs a supported version or successfully fetches a newer release with a lower support floor. Android stops the running process when it replaces the package. The app attempts to restart the schedule watcher if it was running before the upgrade. Install between classes when possible because an active class connection can drop during installation.

## On-device checks

Use two APKs signed with the same test key and a test release repository when exercising installation end to end.

- Open the drawer from the right and select each theme. Reopen the app and confirm the selection, switch the system theme in Auto, and change the theme during an active class.
- For an optional release, choose «بعداً», rotate the device, and open the class editor. Background the app and return to check that the offer reappears once.
- For a mandatory release, check a cold launch, a return from the background, and a return with the class editor open. Back and taps outside must leave the update screen in place. After caching the release, repeat offline. On a clean install with no cache, repeat offline and confirm the dashboard opens after the check fails.
- Cancel a download, retry after reconnecting, deny and then grant permission to install from this source, and cancel the installer before retrying. Check that wrong-package, wrong-version and wrong-key APKs are rejected before the installer opens. After a successful install, verify the saved credentials, theme and schedule.
