#!/usr/bin/env bash
set -euo pipefail
umask 077

# CLOCK_MONOTONIC includes elapsed time across child processes, unaffected by wall clock corrections.
monotonic_ns() { python3 -c 'import time; print(time.monotonic_ns())'; }
report_step() {
  local name="$1" start="$2" status="${3:-0}" end
  end=$(monotonic_ns)
  printf 'JIAOLIAN_TIMING_V1 %s %s EXIT_%s prepare-release\n' "$name" "$(((end-start)/1000000))" "$status"
}
script_start=$(monotonic_ns)
step=$(monotonic_ns)
python3 .cnb/dual-release.py --check-prepare
report_step release_notes_and_version_check "$step"

step=$(monotonic_ns)
test "$(git rev-parse HEAD)" = "$CNB_COMMIT"
report_step source_commit_check "$step"

step=$(monotonic_ns)
read -r version code min_sdk package expected < <(python3 .cnb/release-meta.py)
report_step read_release_metadata "$step"

work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
export GRADLE_USER_HOME="$work/gradle-home"
mkdir "$GRADLE_USER_HOME"
bash .cnb/require-public-android-cache.sh
gradle_start=$(monotonic_ns)
gradle_status=0
(cd jiaolian-android &&
  env -u CNB_TOKEN gradle --no-daemon --console=plain --offline --no-build-cache \
    -I ../.cnb/unsigned.init.gradle -I ../.cnb/fresh-release-tests.init.gradle \
    -I ../.cnb/release-timing.init.gradle \
    :app:testReleaseUnitTest :app:assembleRelease) || gradle_status=$?
gradle_end=$(monotonic_ns)
printf 'JIAOLIAN_TIMING_V1 gradle_total %s EXIT_%s gradle\n' "$(((gradle_end-gradle_start)/1000000))" "$gradle_status"
if ((gradle_status)); then exit "$gradle_status"; fi

step=$(monotonic_ns)
apk=jiaolian-android/app/build/outputs/apk/release/app-release-unsigned.apk
test -s "$apk"
badging=$(aapt dump badging "$apk")
grep -F "package: name='$package' versionCode='$code' versionName='$version'" <<<"$badging" >/dev/null
grep -Fx "sdkVersion:'$min_sdk'" <<<"$badging" >/dev/null
report_step apk_manifest_check "$step"

step=$(monotonic_ns)
# A prepared APK must not already have a valid signature.
if apksigner verify "$apk" >/dev/null 2>&1; then
  report_step apk_unsigned_check "$step" 1
  echo 'The prepared APK must be unsigned.' >&2
  exit 1
fi
report_step apk_unsigned_check "$step"

step=$(monotonic_ns)
candidate="$work/Jiaolian-$version-$code-prepared-$CNB_BUILD_ID.apk"
cp "$apk" "$candidate"
report_step stage_apk_file "$step"

step=$(monotonic_ns)
size=$(wc -c < "$candidate" | tr -d '[:space:]')
digest=$(sha256sum "$candidate" | cut -d ' ' -f 1)
# Stop before signing if the local release candidate and CNB do not agree.
if [[ "$code" == 170 && "$digest" != 526af079ea6c9c8c98e9a87f583aef9839144dee02aa407f3aaed62557d6ccd4 ]]; then
  echo "Unexpected unsigned 170 APK digest: $digest" >&2
  exit 1
fi
report_step apk_size_and_hash "$step"

step=$(monotonic_ns)
python3 .cnb/commit-asset.py "$candidate"
report_step upload_prepared_apk "$step"
printf 'JIAOLIAN_PREPARED_V1 %s %s %s %s %s\n' "$CNB_COMMIT" "$version" "$code" "$size" "$digest"
report_step prepare_script_total "$script_start"
