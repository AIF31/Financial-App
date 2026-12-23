# Pocket

Pocket is a local-first Android app for one person to budget declared funds across configurable Pockets and record expenses or refunds. It is Spanish-first and requires no account. Financial data stays on the device; network access is used only for exchange-rate lookup after the user enables online FX.

## Download and install

Pocket supports Android 8.0 (API 26) and newer.

**[Download Pocket 1.0.15 for Android](https://github.com/AIF31/Financial-App/releases/download/v1.0.15/Pocket-v1.0.15.apk)**

This is the latest published APK. The source on `main` can include changes that have not been released yet.

1. Open the download link on the Android device and save `Pocket-v1.0.15.apk`.
2. Open the downloaded APK from the browser notification or the device's **Downloads** folder.
3. If prompted, allow that browser or file manager to **Install unknown apps**, then return to the installer.
4. Tap **Install**, then **Open**.

Only install APKs from this repository's Releases page. For updates, install the newer APK over the existing app instead of uninstalling it. Uninstalling Pocket deletes its private data, so export and verify a `.pocketbackup` first.

See the [complete installation guide](Info/installing-pocket.md) for device-specific permission steps, troubleshooting, updates, and building from source. Other versions remain available on [GitHub Releases](https://github.com/AIF31/Financial-App/releases).

## Project information

Operational documentation is maintained outside the Android module under [`Info/`](Info/README.md). Start there for implementation decisions, Windows and Ubuntu setup, physical-device testing, release signing, recovery, and retained verification evidence.

## Contributor and agent workflow

Read [`Info/CHANGELOG.md`](Info/CHANGELOG.md) before starting work. For every repository change, update it under the current date with what changed, the verification actually performed, and any unresolved blockers.

After each code review, create or update a dated report in [`docs/audits/`](docs/audits/) with the review scope, findings, and verification limits. Update the relevant audit when findings are resolved, linking the fix and its verification. Keep these records current alongside the changelog.

Pull requests that change app, test, build, or project script files must increase `versionName` by one patch number (`n.n.n` to `n.n.n+1`) and `versionCode` by one. Documentation-only pull requests do not require a bump. The required Android checks job verifies this before merge. A version bump does not publish an APK; the download link above changes only when a release is published.

## Build and run

Windows and Ubuntu are supported development hosts. The project requires JDK 17 and an Android SDK with API 36. Follow the [Ubuntu setup and verification guide](Info/ubuntu-development.md) or the [Windows guide](Info/windows-android-studio-device-testing.md), then configure `JAVA_HOME` and `ANDROID_HOME` for your environment. Host tests and APK builds run without an emulator.

To install a debug build on a disposable test device:

```bash
./gradlew :app:installDebug
```

Online exchange-rate lookup needs a Banxico SIE API token. Put it in your user-level `~/.gradle/gradle.properties` as `POCKET_BANXICO_TOKEN=<token>`, or set an environment variable with that name. Never put it in the repository's `gradle.properties`. The token is compiled into `BuildConfig` and can be extracted from the APK. Without it, unsigned builds still succeed and online conversion reports that the provider is not configured. A signed release refuses to build without it.

Launch `Pocket` from the connected emulator or Android device. To run all host tests:

```bash
./gradlew :app:testDebugUnitTest
```

To build an installable debug APK:

```bash
./gradlew :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Release APKs require the project's signing credentials and are built by maintainers for distribution.

## License

Pocket is licensed under the [PolyForm Noncommercial License 1.0.0](LICENSE.md) (`PolyForm-Noncommercial-1.0.0`). Personal, educational, research, charitable, and other noncommercial uses are permitted under its terms. Commercial use is not permitted without a separate license from the copyright holder.

This is a source-available license, not an OSI-approved open-source license. Third-party dependencies remain subject to their own licenses.

## Release and device operations

Use [`Info/release-signing-and-recovery.md`](Info/release-signing-and-recovery.md) for signed builds, key backup, APK verification, and reinstall/restore procedures. Use [`Info/windows-android-studio-device-testing.md`](Info/windows-android-studio-device-testing.md) before running tests on Windows or a physical phone; device instrumentation can clear app data.

Device tests are configured on the `pixel6Api35` Gradle Managed Device:

```bash
./gradlew :app:pixel6Api35DebugAndroidTest
```

CI compiles these tests but doesn't run them. Run them on a development host with emulator acceleration before merging changes that affect the app; [`Info/ubuntu-development.md`](Info/ubuntu-development.md) has the full command.
