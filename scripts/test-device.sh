#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
serial=${1:-${ANDROID_SERIAL:-}}
if [ -z "$serial" ]; then
    echo 'Pass a serial from adb devices -l to scripts/test-device.sh' >&2
    exit 2
fi
device() { adb -s "$serial" "$@"; }
device get-state
device shell getprop ro.product.cpu.abilist | grep -q arm64-v8a || {
    echo 'Both samples currently require arm64-v8a' >&2
    exit 1
}
./gradlew assembleDebug assembleDebugAndroidTest --parallel
run_suite() {
    dir=samples/$1/build/outputs/apk
    device install --no-incremental --user 0 -r "$dir/debug/$1-debug.apk"
    device install --no-incremental --user 0 -r -t "$dir/androidTest/debug/$1-debug-androidTest.apk"
    result=$(device shell am instrument --user 0 -w "com.timilehinaregbesola.blood.$2.test/androidx.test.runner.AndroidJUnitRunner")
    printf '%s\n' "$result"
    printf '%s\n' "$result" | grep -q '^OK ([1-9][0-9]* tests*)'
}
run_suite probe probe
device shell am start --user 0 -W -n com.timilehinaregbesola.blood.probe/.MainActivity
run_suite mini-flux miniflux
device shell am start --user 0 -W -n com.timilehinaregbesola.blood.miniflux/.MainActivity
