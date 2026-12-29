#!/usr/bin/env bash
set -euo pipefail
die() { printf 'CNB Android dependency cache: %s\n' "$*" >&2; exit 1; }
cache=/opt/cnb-public-dependency-cache
[[ "${JIAOLIAN_OCI_IMAGE:-}" =~ ^docker\.cnb\.cool/g-wline/jiaolian-zhinan/dockerfile-caches@sha256:[0-9a-f]{64}$ ]] ||
  die 'exclusive public-repository image must be pinned by its full manifest digest'
[[ "${GRADLE_RO_DEP_CACHE:-}" == "$cache" && -r "$cache/seed-id" ]] || die 'read-only dependency image not detected'
[[ "$(cat "$cache/seed-id")" == 'public-maven-mirror-v2' ]] || die 'unsupported seed schema'
[[ -d "$cache/modules-2/files-2.1" ]] || die 'dependency artifacts missing'
compgen -G "$cache/modules-2/metadata-*" >/dev/null || die 'repository-specific Gradle metadata missing'
[[ -s "$ANDROID_HOME/platforms/android-34/android.jar" || -s "$ANDROID_HOME/platforms/android-34-ext7/android.jar" ]] || die 'Android 34 platform not installed'
command -v gradle >/dev/null && command -v aapt >/dev/null && command -v apksigner >/dev/null ||
  die 'required Android build commands missing'
[[ -d "${GRADLE_USER_HOME:-/dev/null}" && -z "$(find "$GRADLE_USER_HOME" -mindepth 1 -print -quit)" ]] ||
  die 'expected an independent empty Gradle home'
printf 'JIAOLIAN_PUBLIC_DEPENDENCIES_V1 %s %s\n' "$JIAOLIAN_OCI_IMAGE" "$(cat "$cache/seed-id")"
