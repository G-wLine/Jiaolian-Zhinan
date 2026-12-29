#!/usr/bin/env bash
set -euo pipefail
umask 077
home=$(mktemp -d)
trap 'rm -rf -- "$home"' EXIT
export GRADLE_USER_HOME="$home"
bash .cnb/require-public-android-cache.sh
(
  cd jiaolian-android
  env -u CNB_TOKEN gradle --no-daemon --console=plain --offline --no-build-cache \
    -I ../.cnb/unsigned.init.gradle -I ../.cnb/fresh-release-tests.init.gradle \
    -I ../.cnb/release-timing.init.gradle :app:testReleaseUnitTest :app:assembleRelease
)
apk=jiaolian-android/app/build/outputs/apk/release/app-release-unsigned.apk
test -s "$apk"
if apksigner verify "$apk" >/dev/null 2>&1; then exit 1; fi
aapt dump badging "$apk" | sed -n '1p'
sha256sum "$apk"
