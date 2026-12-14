#!/bin/bash
set -eu
cd "$(dirname "$0")"
# 版本固定在 app/build.gradle，构建不修改版本。
./gradlew :app:assembleDebug --no-daemon
cp app/build/outputs/apk/debug/app-debug.apk "../交联指南-Android-debug.apk"
