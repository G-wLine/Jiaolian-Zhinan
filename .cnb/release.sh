#!/usr/bin/env bash
set -euo pipefail
umask 077
expected=8cae20207118b5ac0cb535c380f73f1bf5b30d094cc1235b1b1b1230e1c855e0
: "${JIAOLIAN_RELEASE_STORE_B64:?Missing release keystore}"
: "${JIAOLIAN_RELEASE_STORE_PASS:?Missing release password}"
# Keep secrets out of the Gradle environment and workspace.
store=$JIAOLIAN_RELEASE_STORE_B64
pass=$JIAOLIAN_RELEASE_STORE_PASS
unset JIAOLIAN_RELEASE_STORE_B64 JIAOLIAN_RELEASE_STORE_PASS
(cd jiaolian-android && env -u CNB_TOKEN gradle --no-daemon -I ../.cnb/unsigned.init.gradle :app:testReleaseUnitTest :app:assembleRelease)
apk=jiaolian-android/app/build/outputs/apk/release/app-release-unsigned.apk
test -s "$apk"
d=$(mktemp -d)
trap 'rm -rf -- "$d"' EXIT
printf %s "$store" | base64 -d > "$d/company.jks"
unset store
export JLSIGN_PASS="$pass"
unset pass
keytool -exportcert -storetype JKS -keystore "$d/company.jks" -alias shanghai-bangjintong -storepass:env JLSIGN_PASS > "$d/company.der"
test "$(sha256sum "$d/company.der" | cut -d ' ' -f1)" = "$expected"
zipalign -f -p 4 "$apk" "$d/aligned.apk"
out="Jiaolian-1.0.38-147.apk"
apksigner sign --ks "$d/company.jks" --ks-type JKS --ks-key-alias shanghai-bangjintong --ks-pass env:JLSIGN_PASS --key-pass env:JLSIGN_PASS --out "$out" "$d/aligned.apk"
unset JLSIGN_PASS
zipalign -c -p 4 "$out"
apksigner verify --print-certs "$out" > "$d/verify"
grep -Fx "Signer #1 certificate SHA-256 digest: $expected" "$d/verify"
aapt dump badging "$out" > "$d/badging"
grep -F "package: name='com.example.jiaolian' versionCode='147' versionName='1.0.38'" "$d/badging"
sha256sum "$out"
python3 .cnb/commit-asset.py "$out"
