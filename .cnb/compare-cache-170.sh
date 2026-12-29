#!/usr/bin/env bash
# Same checkout, toolchain, runner and tasks. No signing imports or asset writes.
set -euo pipefail
umask 077
[[ "$CNB_REPO_SLUG" == G-wLine/Jiaolian-Zhinan && "$CNB_BRANCH" == Android ]]
[[ "$CNB_BUILD_USER" == G-wLine && "$CNB_EVENT" == api_trigger_cache_compare_170 ]]
[[ "$(git rev-parse HEAD)" == "$CNB_COMMIT" && "$JL_APPROVED_COMMIT" == "$CNB_COMMIT" ]]
read -r version code _ < <(python3 .cnb/release-meta.py)
[[ "$code" == 170 && "$version" == 1.0.39 ]]
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
git archive --format=tar "$CNB_COMMIT" -- jiaolian-android .cnb > "$work/source.tar"
for mode in cached cold; do
  (
    unset CNB_TOKEN
    export GRADLE_USER_HOME="$work/$mode/home"
    mkdir -p "$GRADLE_USER_HOME" "$work/$mode/src"
    tar -xf "$work/source.tar" -C "$work/$mode/src"
    cd "$work/$mode/src"
    flags=()
    if [[ "$mode" == cached ]]; then
      bash .cnb/require-public-android-cache.sh
      flags+=(--offline)
    else
      unset GRADLE_RO_DEP_CACHE
    fi
    cd jiaolian-android
    start=$(date +%s%3N)
    gradle --no-daemon --console=plain --no-build-cache "${flags[@]}" \
      -I ../.cnb/unsigned.init.gradle -I ../.cnb/fresh-release-tests.init.gradle \
      -I ../.cnb/release-timing.init.gradle :app:testReleaseUnitTest :app:assembleRelease
    elapsed=$(( $(date +%s%3N)-start ))
    apk=app/build/outputs/apk/release/app-release-unsigned.apk
    digest=$(sha256sum "$apk" | cut -d ' ' -f1)
    count=$(python3 -c 'import glob,xml.etree.ElementTree as E
r=[E.parse(p).getroot() for p in glob.glob("app/build/test-results/testReleaseUnitTest/TEST-*.xml")]
c=[sum(int(x.get(k,0)) for x in r) for k in ("tests","failures","errors","skipped")]
assert c[0]>=192 and not any(c[1:]), c
print(c[0])')
    echo "JL170_BENCH $mode ms=$elapsed tests=$count sha256=$digest"
    echo "$digest" > "$work/$mode/digest"
  )
done
diff "$work/cached/digest" "$work/cold/digest"
