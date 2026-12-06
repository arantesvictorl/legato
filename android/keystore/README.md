# Signing key

`legato.keystore` signs every Android build. Android only installs an update over an app signed
with the same key, and the in-app updater checks a downloaded APK against the installed
signature before installing it, so the key has to stay the same from one build to the next.

The key and its password (`legato-android`, alias `legato`) are in the repository on purpose:
the workflow signs builds with no setup, and a build from a laptop installs over one from CI.
The cost is that anyone can make an APK Android accepts as an update to Legato. They would still
have to get that file onto the phone, since the updater only downloads from this repository's
Releases page over HTTPS.

To keep the key private instead, create your own keystore, put it in repository secrets and
point `signingConfigs` in `app/build.gradle.kts` at it. Phones that already have Legato need to
uninstall it once, because the signature changes.
