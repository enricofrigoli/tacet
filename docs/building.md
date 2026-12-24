# Building and testing

- [What you need](#what-you-need)
- [Build and install](#build-and-install)
- [Tests](#tests)
- [Tests on an emulator](#tests-on-an-emulator)
- [The release build](#the-release-build)
- [Libraries and checksums](#libraries-and-checksums)
- [Licences](#licences)
- [Good to know](#good-to-know)

## What you need

- Java 17
- The Android SDK with platform 37.2 and build tools
- A phone or an emulator with Android 16 or newer

Tell Gradle where the SDK is, either with the variable `ANDROID_HOME` or in a file `local.properties` in the project folder:

```
sdk.dir=/path/to/android/sdk
```

Gradle itself does not have to be installed. `./gradlew` downloads the right version and checks its checksum.

## Build and install

```
./gradlew installDebug
```

This installs the debug build on the connected phone. It is called **Tacet (test)**, has the package name `app.tacet.chat.debug` and lives next to
the real app, with its own keys and chats.

> [!WARNING]
> Use a debug build only for testing. Anyone who connects to the phone with USB debugging can read its files, and with them the
> list of what is stored. Real chats belong in a release build.

## Tests

```
./gradlew testDebugUnitTest
./gradlew lintRelease
```

The unit tests run on the computer, without a phone, a key or the internet. `TinyServer` plays the providers. The reports are in
`app/build/reports`.

Some tests measure how long hostile text takes. Run them without lint or another build at the same time, or a slow computer can fail them.

To run one class:

```
./gradlew testDebugUnitTest --tests '*OpenRouterClientTest'
```

GitHub runs the unit tests and lint and builds everything for each pull request (`.github/workflows/check.yml`).

## Tests on an emulator

The database, images, documents, the PDF export, sharing and Tinfoil's real server need Android. Use an emulator with Android 16 or newer that has
internet and was unlocked once since it started.

```
./gradlew assembleDebug assembleDebugAndroidTest
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5554 shell am instrument -w app.tacet.chat.debug.test/app.tacet.chat.EmulatorTests
```

The last line prints every test and ends with the number of failures. `EmulatorTests` is a small runner of our own, which saves the usual test
libraries.

> [!CAUTION]
> Never run `connectedDebugAndroidTest` while a phone with chats in the debug app is connected. Gradle uninstalls the app afterwards and
> deletes everything in it.

## The release build

```
./gradlew assembleRelease
```

The result is `app/build/outputs/apk/release/app-release-unsigned.apk`. Android installs it only after it was signed. For your own phone, this does all
of it:

```
tools/sign_release.sh
```

The script builds the app, signs it with your own key and installs it. The first run creates the key in `~/.tacet/release.p12` and asks for a password.
**Keep a copy of this file and its password.** Android installs an update only when it is signed with the same key. For the same reason, your own
build cannot replace an app from the release page, or the other way round. Export your chats before you change between them.

The release build is made smaller by R8 and contains code for ARM processors only. To try it on an emulator, include the other processor and use a
throwaway key:

```
TACET_KEY=/tmp/throwaway.p12 ANDROID_SERIAL=emulator-5554 tools/sign_release.sh -Pemulator
```

R8 can break an app without an error during the build, so look at the release build itself before you publish one.

How the published versions are made is in [Releases](releasing.md).

## Libraries and checksums

The versions are in `gradle/libs.versions.toml`. Gradle compares every file it downloads with `gradle/verification-metadata.xml` and stops when one has
changed. After you have changed a library on purpose, write the list again and look at the difference:

```
GRADLE_USER_HOME=/tmp/fresh-gradle ./gradlew --write-verification-metadata sha256 \
  testDebugUnitTest lintRelease assembleRelease assembleDebug assembleDebugAndroidTest
git diff gradle/verification-metadata.xml
```

The empty folder matters. Gradle does not check files that are already in its cache, so without it, the list can miss files that everybody else has
to download. Delete the folder afterwards.

The tool `aapt2` is a different file on Linux, macOS and Windows. Gradle writes down only the one for your computer. After an update of the Android
plugin, add the other two by hand.

Tinfoil's library comes from JitPack, because Tinfoil publishes it only there. `settings.gradle.kts` allows nothing else from JitPack.

Please ask in an issue before you add a library. Every one of them runs next to the API keys.

## Licences

**Settings > Licences** shows `app/src/main/assets/licences.json`. After a library has changed, create it again:

```
python3 tools/licences.py
```

The script asks Gradle for the libraries of the release build and collects their licences. It stops when it finds a text it does not know, so that a
person can look at it.

## Good to know

- Android's Gradle plugin 9 compiles Kotlin by itself. Do not add the plugin `org.jetbrains.kotlin.android`. The version of the Compose compiler
  plugin also decides the version of Kotlin.
- To look at the screens without a real key, write a small activity in `app/src/debug` that uses the real screens with a made-up provider. Do not
  commit it.
- `tools/check_zdr.py` tests an OpenRouter account. It asks for a real key at a hidden prompt, so run it yourself and never in an automatic job.
