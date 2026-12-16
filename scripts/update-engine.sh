#!/usr/bin/env bash
# Trägt die neueste stabile GeckoView-Version und die dafür nötige Android-Plattform ein.
set -euo pipefail
cd "$(dirname "$0")/.."

base=https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview-arm64-v8a
version=$(curl -fsSL --retry 3 "$base/maven-metadata.xml" | grep -oE '<release>[0-9.]+' | cut -d'>' -f2)
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "Unerwartete Version: $version"; exit 1; }

aar=$(mktemp)
trap 'rm -f "$aar"' EXIT
curl -fsSL --retry 3 -o "$aar" "$base/$version/geckoview-arm64-v8a-$version.aar"
meta=$(unzip -p "$aar" META-INF/com/android/build/gradle/aar-metadata.properties)
value() { grep -oE "^$1=[0-9]+" <<< "$meta" | cut -d= -f2 || echo 0; }

set_property() { sed -i -E "s/^$1=.*/$1=$2/" gradle.properties; }
set_property geckoviewVersion "$version"
set_property compileSdkMajor "$(value minCompileSdk)"
set_property compileSdkMinor "$(value minCompileMinorSdk)"
grep -E '^(geckoview|compileSdk)' gradle.properties
