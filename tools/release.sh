#!/usr/bin/env bash
# Build, test and publish a new app version; the phone downloads it from your relay and updates itself.
# Config (~/.lyfra): relay.url, deploy.token, signing.properties.
# Builds the version in android/VERSION (e.g. 0.5.3), then bumps its last number for the next release.
set -euo pipefail
cd "$(dirname "$0")/../android"
L="$HOME/.lyfra"
NAME=$(tr -d '[:space:]' < VERSION)
IFS=. read -r MA MI PA <<< "$NAME"
CODE=$(( MA * 1000000 + MI * 1000 + PA ))   # 0.5.3 -> 5003, the same rule as the GitHub release workflow
./gradlew testDebugUnitTest -q
./gradlew assembleRelease -q -PversionCode="$CODE" -PversionName="$NAME"
APK=app/build/outputs/apk/release/app-release.apk
# Keep this build's R8 mapping locally (never uploaded) so crash locations from the phone can be traced back.
mkdir -p "$L/mappings" && cp app/build/outputs/mapping/release/mapping.txt "$L/mappings/$CODE.txt" 2>/dev/null || true
SHA=$(sha256sum "$APK" | cut -d' ' -f1)
curl -fsS -X PUT "$(cat "$L/relay.url")/update/upload" \
  -H "Authorization: Bearer $(cat "$L/deploy.token")" -H "x-version-code: $CODE" -H "x-version-name: $NAME" -H "x-sha256: $SHA" \
  --data-binary @"$APK"
echo
echo "Published $NAME ($CODE)"
echo "$MA.$MI.$((PA + 1))" > VERSION
# If the phone happens to be on adb, install right away as well.
ADB="$HOME/Android/Sdk/platform-tools/adb"
if [ -x "$ADB" ]; then
  for p in $("$ADB" mdns services 2>/dev/null | awk '/_adb-tls-connect/{print $3}'); do timeout 8 "$ADB" connect "$p" >/dev/null 2>&1 || true; done
  S=$("$ADB" devices | awk -F'\t' 'NR>1 && $2=="device"{print $1}' | head -1)
  [ -n "$S" ] && timeout 240 "$ADB" -s "$S" install -r "$APK" >/dev/null && echo "Also installed over adb ($S)" || true
fi
