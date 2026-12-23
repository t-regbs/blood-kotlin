#!/bin/sh
set -eu
ROOT=$(CDPATH='' cd -P "$(dirname "$0")/.." && pwd)
SAMPLE="$ROOT/samples/multiplatform"
if [ "${BLOOD_USE_MAVEN_LOCAL:-0}" != 1 ]; then
    set -- "-PbloodRepository=${BLOOD_PLUGIN_REPO:-$ROOT/tooling/build/repository}" "$@"
fi
"$ROOT/gradlew" -p "$SAMPLE" --max-workers=3 --configuration-cache "$@" \
    :shared:desktopRun :shared:desktopTest :shared:runDebugExecutableMacosArm64 :shared:macosArm64Test \
    :shared:linkDebugFrameworkIosArm64 :shared:linkDebugFrameworkIosSimulatorArm64 \
    :shared:iosSimulatorArm64Test :shared:wasmJsNodeDevelopmentRun :shared:wasmJsNodeTest \
    :shared:bundleAndroidMainAar :app:assembleDebug
if [ -n "${BLOOD_TEST_SERIAL:-}" ]; then
    sh "$ROOT/scripts/check-apk-result.sh" "$SAMPLE/app/build/outputs/apk/debug/app-debug.apk" \
        example.multiplatform 'Blood result = 42'
fi
