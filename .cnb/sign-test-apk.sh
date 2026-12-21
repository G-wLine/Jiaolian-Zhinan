#!/usr/bin/env bash
set -euo pipefail
umask 077
expected=cdacb1d77c5818b63a72c0518118277a3e6078ebfdc65d05d95abe191cbe9600
d=$(mktemp -d)
trap 'rm -rf -- "$d"' EXIT
: "${JIAOLIAN_TEST_STORE_B64:?Missing test keystore}"
: "${JIAOLIAN_TEST_STORE_PASS:?Missing test keystore password}"
printf %s "$JIAOLIAN_TEST_STORE_B64" | base64 -d > "$d/test.p12"
unset JIAOLIAN_TEST_STORE_B64
keytool -exportcert -storetype PKCS12 -keystore "$d/test.p12" -alias jiaolian-test -storepass:env JIAOLIAN_TEST_STORE_PASS > "$d/cert.der"
got=$(sha256sum "$d/cert.der" | cut -d " " -f1)
if [ "$got" != "$expected" ]; then echo "Unexpected test signing certificate" >&2; exit 9; fi
echo "Verified signing certificate: $got"
root=$PWD
(cd jiaolian-android && env -u JIAOLIAN_TEST_STORE_PASS gradle --no-daemon -I ../.cnb/unsigned.init.gradle :app:assembleDebug)
apk=$(find jiaolian-android/app/build/outputs/apk/debug -maxdepth 1 -name "*.apk" -print -quit)
test -n "$apk"
zipalign -f 4 "$apk" "$d/aligned.apk"
out="$root/local-test-output"
mkdir -p "$out"
ver=$(aapt dump badging "$apk" | awk -F "'" '/^package: / {print $4}')
test -n "$ver"
apksigner sign --ks "$d/test.p12" --ks-type PKCS12 --ks-key-alias jiaolian-test --ks-pass env:JIAOLIAN_TEST_STORE_PASS --out "$d/signed.apk" "$d/aligned.apk"
apksigner verify --print-certs "$d/signed.apk" > "$d/apkcert.txt"
grep -Fx "Signer #1 certificate SHA-256 digest: $expected" "$d/apkcert.txt"
mv "$d/signed.apk" "$out/Jiaolian-$ver-CNB-test.apk"
sha256sum "$out/Jiaolian-$ver-CNB-test.apk"
