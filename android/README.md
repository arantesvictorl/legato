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

A debug build is signed with the debug key of the machine that built it. Android will not install it over a released Legato, or the other way around: uninstall one before installing the other.

Every push that touches `android/` runs the tests and the debug build on GitHub Actions (`.github/workflows/android.yml`) and keeps the debug APK as an artifact of the run.

## Releases

The version lives in `version.properties`:

```properties
versionName=0.2.0
versionCode=2
```

`versionName` is what people see. `versionCode` is what Android compares, and it has to go up with every release.

To release:

1. Raise both values in `version.properties` and commit.
2. Push a tag with the same version, or run the workflow by hand.

```bash
git tag android-v0.2.0
git push origin android-v0.2.0
```

Or, on GitHub: Actions, "Android release", Run workflow. That releases the version in `version.properties` from the branch you pick and creates the tag for you. Publishing a release with the tag `android-v0.2.0` on the Releases page works as well: it creates the tag, and the workflow attaches the APK to that release.

The workflow (`.github/workflows/android-release.yml`) checks that the tag and the file agree, runs the tests, builds the signed APK, checks its signature and publishes `Legato-0.2.0.apk` in a release named "Legato for Android 0.2.0". Mac releases use `v*` tags and stay the repository's "latest" release. Android ones use `android-v*`.

### The signing key

Android only installs an update when it is signed with the same key as the app already on the phone. So every release is signed with one keystore, which the workflow reads from two repository secrets. Without them it stops and says so.

Create the keystore once:

```bash
keytool -genkeypair -v \
  -keystore legato.keystore -storetype PKCS12 \
  -alias legato -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=Legato"
```

It asks for a password. Then turn the file into text:

```bash
base64 -w 0 legato.keystore > legato.keystore.b64   # Linux
base64 -i legato.keystore -o legato.keystore.b64    # macOS
```

On GitHub, under Settings, Secrets and variables, Actions, add:

| Secret | Value |
|---|---|
| `ANDROID_KEYSTORE_B64` | the contents of `legato.keystore.b64` |
| `ANDROID_KEYSTORE_PASSWORD` | the password you typed |

Keep `legato.keystore` and its password somewhere safe, outside the repository. If they are lost, no new release can update the installed apps: everyone has to uninstall Legato and install it again.

To build a release on your own machine with the same key:

```bash
LEGATO_KEYSTORE_FILE=/path/to/legato.keystore LEGATO_KEYSTORE_PASSWORD=... ./gradlew :app:assembleRelease
```

Without those variables the release build falls back to the debug key.

## How the app updates itself

You install the APK from the Releases page once. After that:

1. About twice a day, and when you ask in the app, Legato reads the repository's list of releases on GitHub and looks for an `android-v*` release with an APK and a higher version than its own. This can be turned off in the app.
2. When there is one, it shows a notification and an Update button.
3. Update downloads the APK over HTTPS and checks it before Android sees it: it has to be Legato, a higher `versionCode`, and signed with the same key as the installed app.
4. Android installs it over the running app and the new version opens the next time you start Legato. Your settings and history stay.

The first time, Android asks you to allow Legato to install apps ("Install unknown apps", then "Allow from this source"). Legato opens that page for you; allow it, go back, and the update carries on. This happens once. Android may also show its own "Do you want to update this app?" confirmation. From Android 12 on it usually skips it, because the app is updating itself.

The check talks to `api.github.com` and the download comes from GitHub. Nothing about you is sent besides the request itself.
