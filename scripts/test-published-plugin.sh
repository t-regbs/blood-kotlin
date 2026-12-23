#!/bin/sh
set -eu

ROOT=$(CDPATH='' cd -P "$(dirname "$0")/.." && pwd)
. "$ROOT/scripts/android-libraries.sh"
VERSION=${BLOOD_PLUGIN_VERSION:-0.1.0-dev}
REPO=${BLOOD_PLUGIN_REPO:-"$ROOT/tooling/build/repository"}
GROUP="$REPO/com/timilehinaregbesola/blood/android"
MARKER=com.timilehinaregbesola.blood.android.gradle.plugin
IMPLEMENTATION=blood-android-gradle-plugin
ANDROID_HOME=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
export ANDROID_HOME

fail() { printf '%s\n' "$*" >&2; exit 1; }
set --
if [ "${BLOOD_USE_MAVEN_LOCAL:-0}" = 1 ]; then
    set -- "-Psmoke.local=true"
else
    if [ ! -s "$GROUP/$MARKER/$VERSION/$MARKER-$VERSION.pom" ] ||
       [ ! -s "$GROUP/$IMPLEMENTATION/$VERSION/$IMPLEMENTATION-$VERSION.jar" ]; then
        [ -z "${BLOOD_PLUGIN_REPO:-}" ] || fail "Incomplete plugin repository at $REPO"
        "$ROOT/gradlew" -p "$ROOT/tooling" "-PbloodVersion=$VERSION" publishAllPublicationsToStagingRepository
    fi
    REPO=$(CDPATH='' cd -P "$REPO" && pwd)
    set -- "-Psmoke.repository=$REPO"
fi
if [ -n "${BLOOD_EXECUTABLE:-}" ]; then set -- "$@" "-Pblood.executable=$BLOOD_EXECUTABLE"; fi
TOOLS="$ANDROID_HOME/build-tools/37.0.0"
[ -x "$TOOLS/zipalign" ] && [ -x "$TOOLS/apksigner" ] || fail "Install Android Build Tools 37.0.0"

WORK=$(mktemp -d "${TMPDIR:-/tmp}/blood-consumer.XXXXXXXX")
trap 'rm -rf "$WORK"' EXIT
trap 'exit 1' HUP INT TERM
mkdir -p "$WORK/app/src"
printf '%s\n' 'org.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8' > "$WORK/gradle.properties"
cp -R "$ROOT/samples/probe/src/main" "$WORK/app/src/"
cat > "$WORK/settings.gradle.kts" <<'EOF'
pluginManagement {
    repositories {
        exclusiveContent {
            forRepository {
                if (providers.gradleProperty("smoke.local").isPresent) mavenLocal()
                else maven { url = uri(providers.gradleProperty("smoke.repository").get()) }
            }
            filter { includeGroup("com.timilehinaregbesola.blood.android") }
        }
        google()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "independent-probe"
include(":app")
EOF
cat > "$WORK/app/build.gradle.kts" <<EOF
plugins {
    id("com.android.application") version "9.4.1"
    id("com.timilehinaregbesola.blood.android") version "$VERSION"
}

android {
    namespace = "com.timilehinaregbesola.blood.probe"
    ndkVersion = "29.0.14206865"
    compileSdk = 37
    defaultConfig {
        minSdk = 28
        targetSdk = 37
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

blood { mutableBuffers.add("*") }
EOF

"$ROOT/gradlew" -p "$WORK" "$@" \
    --no-build-cache --parallel --max-workers=3 :app:assembleDebug :app:assembleRelease

LLVM="$ANDROID_HOME/ndk/29.0.14206865/toolchains/llvm/prebuilt"
for tool in "$LLVM"/*/bin/llvm-objdump; do
    [ ! -x "$tool" ] || { OBJDUMP=$tool; break; }
done
[ -n "${OBJDUMP:-}" ] || fail "Missing NDK 29.0.14206865 after build"

OUT="$WORK/app/build/outputs"
base=$(blood_library_name com.timilehinaregbesola.blood.probe.blood probe)
grep -Fq 'com.timilehinaregbesola.blood.probe.blood.Probe -> com.timilehinaregbesola.blood.probe.blood.Probe:' \
    "$OUT/mapping/release/mapping.txt" || fail "R8 removed or renamed the JNI class"
for variant in debug release; do
    apk="$OUT/apk/$variant/app-$variant.apk"
    "$TOOLS/apksigner" verify "$apk"
    "$TOOLS/zipalign" -c -P 16 4 "$apk"
    unzip -Z1 "$apk" > "$WORK/entries"
    unzip -p "$apk" 'classes*.dex' > "$WORK/classes.dex"
    for name in native_add native_multiply native_checked_divide native_scale native_fill_buffer; do
        LC_ALL=C grep -aFq "$name" "$WORK/classes.dex" || fail "Missing $name in $variant"
    done
    for lib in "lib$base.so" "lib${base}_jni.so"; do
        entry="lib/arm64-v8a/$lib"
        [ "$(grep -Fxc "$entry" "$WORK/entries")" = 1 ] || fail "Expected one $entry in $variant"
        unzip -p "$apk" "$entry" > "$WORK/$lib"
        "$OBJDUMP" -p "$WORK/$lib" > "$WORK/$lib.txt"
        awk '
            /elf64-littleaarch64/ { arm = 1 }
            $1 == "LOAD" { segments++; if (substr($NF, 4) + 0 < 14) bad = 1 }
            END { exit !(arm && segments && !bad) }
        ' "$WORK/$lib.txt" || fail "Bad ARM64 format or LOAD alignment in $variant $lib"
    done
    grep -Eq "NEEDED[[:space:]]+lib${base}[.]so$" "$WORK/lib${base}_jni.so.txt" || fail "Broken JNI dependency in $variant"
    if [ -n "${BLOOD_TEST_SERIAL:-}" ]; then
        sh "$ROOT/scripts/check-apk-result.sh" "$apk" com.timilehinaregbesola.blood.probe "Probe.multiply(6, 7) = 42"
    fi
    printf 'Verified %s APK (development signature) from com.timilehinaregbesola.blood.android:%s\n' "$variant" "$VERSION"
done
