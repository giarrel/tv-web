#!/usr/bin/env bash
# Trägt die neueste stabile GeckoView-Version und die dafür nötige Android-Plattform ein.
set -euo pipefail
cd "$(dirname "$0")/.."

base=https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview-arm64-v8a
current=$(grep -oP '^geckoviewVersion=\K.*' gradle.properties)
# Höchste Nummer statt "release": Dort kann auch ein Nachzügler für eine ältere Reihe stehen.
version=$(curl -fsSL --retry 3 "$base/maven-metadata.xml" | grep -oE '<version>[0-9.]+' | cut -d'>' -f2 | sort -V | tail -n 1)
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "Unerwartete Version: $version"; exit 1; }
# Nie zurück auf eine ältere Engine, deren Daten wären nicht kompatibel.
if [ "$(printf '%s\n' "$current" "$version" | sort -V | tail -n 1)" = "$current" ]; then
    echo "Bereits aktuell: $current"
    exit 0
fi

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
