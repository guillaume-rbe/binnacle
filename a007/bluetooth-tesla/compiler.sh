#!/usr/bin/env bash
# Compile et signe BinnacleBluetooth.apk (sur FORGE). Rien n'est installé ni publié.
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/opt/jdk17}"; export PATH="$JAVA_HOME/bin:$PATH"
SDK="${ANDROID_HOME:-/opt/android-sdk}"; BT="$SDK/build-tools/36.0.0"
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
"$BT/aapt2" compile --dir "${1:-overlay}/res" -o "$T/res.zip"
"$BT/aapt2" link -o "$T/brut.apk" -I "$SDK/platforms/android-35/android.jar" \
    --manifest "${1:-overlay}/AndroidManifest.xml" --no-resource-deduping "$T/res.zip"
"$BT/zipalign" -f -p 4 "$T/brut.apk" "$T/aligne.apk"
"$BT/apksigner" sign --ks "${BINNACLE_KS:-$HOME/.android/binnacle-release.jks}" --ks-key-alias binnacle \
    --ks-pass "file:${BINNACLE_PASS:-$HOME/.android/binnacle-release.pass}" --v4-signing-enabled false \
    --out "${2:-BinnacleBluetooth.apk}" "$T/aligne.apk"
"$BT/apksigner" verify --min-sdk-version 29 "${2:-BinnacleBluetooth.apk}"
"$BT/aapt2" dump resources "${2:-BinnacleBluetooth.apk}"
