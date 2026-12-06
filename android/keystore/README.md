# Signing key

`legato.keystore` signs every Android build. Android only installs an update over an app signed
with the same key, and the in-app updater checks a downloaded APK against the installed
signature before installing it, so the key has to stay the same from one build to the next.

The key and its password (`legato-android`, alias `legato`) are in the repository on purpose:
the workflow signs builds with no setup.

What that costs: anyone can make an APK that Android accepts as an update to Legato. Installed
over the real one, it would keep everything Legato was granted, including the microphone and
the accessibility service. Such a file still has to reach the phone and be installed by hand:
the updater only downloads from this repository's Releases page over HTTPS. So only install
Legato APKs from that page.

To keep the key private instead, create your own keystore, put it in repository secrets and
point `signingConfigs` in `app/build.gradle.kts` at it. Phones that already have Legato need to
uninstall it once, because the signature changes.
