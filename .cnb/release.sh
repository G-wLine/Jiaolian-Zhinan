#!/usr/bin/env bash
set -euo pipefail
umask 077
timed_sign() {
  local label=$1 started
  shift
  started=$(date +%s%3N)
  # Keep errexit enabled for the command, including nested verification steps.
  "$@"
  printf 'JIAOLIAN_SIGN_TIMING %s %dms\n' "$label" "$(( $(date +%s%3N) - started ))"
}
timed_sign check_version python3 .cnb/dual-release.py --check-version
test "$(git rev-parse HEAD)" = "$CNB_COMMIT"
read -r version code min_sdk package expected < <(python3 .cnb/release-meta.py)
out="Jiaolian-$version-$code.apk"
apk=jiaolian-prepared-unsigned.apk
# This job must not run Gradle. Fetch only an artifact whose provenance is verified by CNB.
timed_sign fetch_verified_unsigned python3 .cnb/dual-release.py --fetch-prepared
apk_metadata() {
  local badging
  badging=$(aapt dump badging "$1")
  grep -F "package: name='$package' versionCode='$code' versionName='$version'" <<<"$badging" >/dev/null
  grep -Fx "sdkVersion:'$min_sdk'" <<<"$badging" >/dev/null
}
verify_apk() {
  local verify
  zipalign -c -p 4 "$out"
  verify=$(apksigner verify --print-certs "$out")
  grep -Fx "Signer #1 certificate SHA-256 digest: $expected" <<<"$verify"
  test "$(grep -Ec '^Signer #[0-9]+ certificate SHA-256 digest:' <<<"$verify")" -eq 1
  apk_metadata "$out"
  python3 .cnb/apk-content.py "$apk" "$out"
}
emit_digest() {
  local digest
  digest=$(sha256sum "$out" | cut -d " " -f 1)
  printf "%s  %s\n" "$digest" "$out"
  printf "##[set-output jl_release_sha=%s]\n" "$digest"
}
timed_sign verify_unsigned_metadata apk_metadata "$apk"
if apksigner verify "$apk" >/dev/null 2>&1; then
  echo 'The prepared APK must be unsigned.' >&2
  exit 1
fi
lookup_started=$(date +%s%3N)
if python3 .cnb/dual-release.py --fetch-existing; then
  printf 'JIAOLIAN_SIGN_TIMING lookup_signed_apk %dms reused\n' "$(( $(date +%s%3N) - lookup_started ))"
  timed_sign verify_signed_apk verify_apk
  emit_digest
  exit 0
else
  rc=$?
  test "$rc" -eq 3
  printf 'JIAOLIAN_SIGN_TIMING lookup_signed_apk %dms missing\n' "$(( $(date +%s%3N) - lookup_started ))"
fi
: "${JIAOLIAN_RELEASE_STORE_B64:?Missing release keystore}"
: "${JIAOLIAN_RELEASE_STORE_PASS:?Missing release password}"
store=$JIAOLIAN_RELEASE_STORE_B64
pass=$JIAOLIAN_RELEASE_STORE_PASS
unset JIAOLIAN_RELEASE_STORE_B64 JIAOLIAN_RELEASE_STORE_PASS
d=$(mktemp -d)
trap 'rm -rf -- "$d"' EXIT
printf %s "$store" | base64 -d > "$d/company.jks"
unset store
export JLSIGN_PASS="$pass"
unset pass
cert_started=$(date +%s%3N)
keytool -exportcert -storetype JKS -keystore "$d/company.jks" -alias shanghai-bangjintong -storepass:env JLSIGN_PASS > "$d/company.der"
test "$(sha256sum "$d/company.der" | cut -d ' ' -f1)" = "$expected"
printf 'JIAOLIAN_SIGN_TIMING verify_certificate %dms\n' "$(( $(date +%s%3N) - cert_started ))"
timed_sign align zipalign -f -p 4 "$apk" "$d/aligned.apk"
timed_sign apksigner apksigner sign --v4-signing-enabled false --ks "$d/company.jks" --ks-type JKS --ks-key-alias shanghai-bangjintong --ks-pass env:JLSIGN_PASS --key-pass env:JLSIGN_PASS --out "$out" "$d/aligned.apk"
unset JLSIGN_PASS
timed_sign verify_signed_apk verify_apk
timed_sign upload_signed_commit_asset python3 .cnb/commit-asset.py "$out"
emit_digest
