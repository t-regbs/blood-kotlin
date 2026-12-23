#!/bin/sh
set -eu
ROOT=$(CDPATH='' cd -P "$(dirname "$0")/.." && pwd)
REPO=${BLOOD_PLUGIN_REPO:-"$ROOT/tooling/build/repository"}
WORK=$(mktemp -d "${TMPDIR:-/tmp}/blood-desktop.XXXXXXXX")
trap 'rm -rf "$WORK"' EXIT
trap 'exit 1' HUP INT TERM

mkdir -p "$WORK/src/commonMain/blood" "$WORK/include/darwin"
include="${JAVA_HOME:-$(/usr/libexec/java_home)}/include"
cat "$include/jni.h" > "$WORK/include/jni.h"
cat "$include/darwin/jni_md.h" > "$WORK/include/darwin/jni_md.h"
cat > "$WORK/settings.gradle.kts" <<'EOF'
pluginManagement {
    repositories {
        maven { url = uri(providers.gradleProperty("bloodRepository").get()) }
        mavenCentral()
    }
}
rootProject.name = "desktop-link"
EOF
cat > "$WORK/build.gradle.kts" <<EOF
import com.timilehinaregbesola.blood.android.LinkBloodDesktop
plugins {
    kotlin("multiplatform") version "2.4.20"
    id("com.timilehinaregbesola.blood") version "${BLOOD_PLUGIN_VERSION:-0.1.0-dev}"
}
kotlin { jvm() }
val headers = layout.projectDirectory.dir("include")
tasks.named<LinkBloodDesktop>("linkBloodDesktop") { jniHeaders.set(headers) }
EOF
cat > "$WORK/src/commonMain/blood/probe.blood" <<'EOF'
@export("answer")
pub fn answer() -> i32 { 42 }
EOF

link() {
    "$ROOT/gradlew" -p "$WORK" "-PbloodRepository=$REPO" \
        --configuration-cache --max-workers=2 --console=plain "$@" linkBloodDesktop > "$WORK/log" 2>&1 ||
        { cat "$WORK/log"; exit 1; }
}
expect() { grep -Fxq "$1" "$WORK/log" || { cat "$WORK/log"; echo "Expected $1" >&2; exit 1; }; }
if [ -n "${BLOOD_EXECUTABLE:-}" ]; then set -- "-Pblood.executable=$BLOOD_EXECUTABLE" "$@"; fi
export MACOSX_DEPLOYMENT_TARGET=15.0
link "$@"
link "$@"
expect '> Task :linkBloodDesktop UP-TO-DATE'
expect 'Configuration cache entry reused.'
printf '\n#define BLOOD_LINK_TEST 1\n' >> "$WORK/include/darwin/jni_md.h"
link "$@"
expect '> Task :compileBloodHost UP-TO-DATE'
expect '> Task :linkBloodDesktop'
export MACOSX_DEPLOYMENT_TARGET=15.1
link "$@"
expect '> Task :compileBloodHost UP-TO-DATE'
expect '> Task :linkBloodDesktop'
otool -l "$(find "$WORK/build/generated" -name 'libprobe_jni.dylib')" | grep -Eq 'minos +15\.1$'
echo "Verified incremental desktop relinking after JNI header and deployment target changes"
