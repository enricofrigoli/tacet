#!/usr/bin/env bash
# Builds the release app, signs it with your own key and installs it on the phone. Run it in your own terminal, because
# it asks for the password. Anything you add to the command goes to Gradle.
# The first run creates the key. Back up the key file and its password: without both, no update can be installed.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."

key="${TACET_KEY:-$HOME/.tacet/release.p12}"
# The same places as in docs/building.md, in the order in which Gradle looks for them.
sdk="$(sed -n 's/^sdk\.dir=//p' local.properties 2>/dev/null || true)"
sdk="${sdk:-${ANDROID_HOME:-}}"
if [ ! -d "$sdk/build-tools" ]; then
    echo "The Android SDK was not found. Set ANDROID_HOME to its folder." >&2
    exit 1
fi
keytool="${JAVA_HOME:+$JAVA_HOME/bin/}keytool"
apksigner="$(ls -d "$sdk"/build-tools/*/apksigner | sort -V | tail -1)"
out=app/build/outputs/apk/release
signed="$out/tacet.apk"

if [ ! -t 0 ]; then
    echo "Run this in a terminal, so that nobody else sees the password." >&2
    exit 1
fi

echo "Building."
./gradlew assembleRelease --console=plain --quiet "$@"

if [ ! -e "$key" ]; then
    echo "Creating your signing key in $key"
    echo "Choose a long password and keep it in your password manager."
    mkdir -p "$(dirname "$key")"
    # The name in the certificate is readable in every copy of the app, so it says nothing about you.
    "$keytool" -genkeypair -keystore "$key" -storetype PKCS12 -alias tacet \
        -keyalg RSA -keysize 4096 -validity 18000 -dname "CN=Tacet"
fi

rm -f "$signed"
echo "Signing. The password is the one of your signing key."
"$apksigner" sign --ks "$key" --ks-key-alias tacet --v4-signing-enabled false \
    --out "$signed" "$out/app-release-unsigned.apk"
"$apksigner" verify --print-certs "$signed" | grep -E 'DN|SHA-256'
echo "Ready: $signed"

# Only a real phone counts, unless ANDROID_SERIAL names a device.
adb="$sdk/platform-tools/adb"
phone="${ANDROID_SERIAL:-}"
while [ -z "$phone" ]; do
    mapfile -t found < <("$adb" devices | awk '$2 == "device" && $1 !~ /^emulator-/ { print $1 }')
    if [ "${#found[@]}" -eq 1 ]; then
        phone="${found[0]}"
    elif [ "${#found[@]}" -eq 0 ]; then
        read -rp "Plug in the phone, unlock it, turn on USB debugging and press Enter. Ctrl+C skips the installation. "
    else
        read -rp "More than one phone is connected. Unplug the others and press Enter. "
    fi
done

echo "Installing. Your chats and keys stay on the phone."
if ! "$adb" -s "$phone" install -r "$signed" < /dev/null; then
    echo "Not installed. The app on the phone has not changed. Do not uninstall it, because that deletes your chats." >&2
    exit 1
fi
version="$("$adb" -s "$phone" shell dumpsys package app.tacet.chat < /dev/null | sed -n 's/.*versionName=//p' | tail -1)"
echo "Tacet $version is on the phone. You can turn USB debugging off again."
