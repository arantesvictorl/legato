# Legato for Android

The Android app, written in Kotlin with Jetpack Compose. It follows the Mac app: the same look, the same pill, and a bubble that appears while the keyboard is open and types what you say into the focused field.

Two Gradle modules:

- `core` is plain Kotlin with no Android in it: settings, text processing, history, the WAV format, the update check. It is a port of `Sources/LegatoCore` and its tests run on any machine with Java.
- `app` is the Android app.

## Build

You need JDK 17 or newer and the Android SDK (Android Studio installs both). The Gradle wrapper downloads the rest.

```bash
cd android
./gradlew :core:test            # unit tests, no Android SDK needed
./gradlew :app:assembleDebug    # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:installDebug     # onto a connected phone or emulator
```

Every build is signed with the key in [`keystore/`](keystore/README.md), so the signature of a build from your machine matches one from GitHub. Android still refuses to install a lower build number over a higher one, and a local build is build 0. To put yours over a published one, give it a higher number:

```bash
./gradlew :app:installDebug -Plegato.build=99999
```

A debug build does not look for updates on its own, so it is not replaced by the published one.

## Releases

There is nothing to do by hand. Every push to `main` (or to a `claude/**` or `ccr-**` working branch) that touches `android/` runs `.github/workflows/android.yml`: it runs the tests, builds the APK and publishes it as the one "Legato for Android" release, replacing the previous one. You can also start it from the Actions tab.

The version is `version.properties` plus the workflow's run number: with `version=0.1`, run 42 publishes `Legato-0.1.42.apk` under the tag `android-v0.1.42`. The run number is also the `versionCode` Android compares, so each published build is newer than the last. Raise `version` when you want a new major or minor number.

GitHub counts runs per workflow file. If `android.yml` is renamed, or the project moves to another repository, the count starts again at 1 and phones would refuse the "older" builds. Before that happens, set `buildOffset` in `version.properties` above the last published build number. Mac releases use `v*` tags and stay the repository's "latest" release.

## How the app updates itself

You install the APK from the Releases page once. After that:

1. About twice a day, and when you ask in the app, Legato reads the repository's list of releases on GitHub and looks for an `android-v*` release with an APK and a higher version than its own. This can be turned off in the app.
2. When there is one, it shows a notification and an Update button.
3. Update downloads the APK over HTTPS and checks it before Android sees it: it has to be Legato, a higher `versionCode`, and signed with the same key as the installed app.
4. Android installs it over the running app and the new version opens the next time you start Legato. Your settings and history stay.

The first time, Android asks you to allow Legato to install apps ("Install unknown apps", then "Allow from this source"). Legato opens that page for you; allow it, go back, and the update carries on. This happens once. Android may also show its own "Do you want to update this app?" confirmation. From Android 12 on it usually skips it, because the app is updating itself.

The check talks to `api.github.com` and the download comes from GitHub. Nothing about you is sent besides the request itself.
