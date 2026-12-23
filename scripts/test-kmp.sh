#!/bin/sh
set -eu

ROOT=$(CDPATH='' cd -P "$(dirname "$0")/.." && pwd)
REPO=${BLOOD_PLUGIN_REPO:-"$ROOT/tooling/build/repository"}
PLUGIN_ID=${BLOOD_PLUGIN_ID:-com.timilehinaregbesola.blood.android}
GROUP=${BLOOD_PLUGIN_GROUP:-$PLUGIN_ID}
if [ "${BLOOD_SHARED:-0}" = 1 ]; then PLUGIN_ID=com.timilehinaregbesola.blood; fi
VERSION=${BLOOD_PLUGIN_VERSION:-0.1.0-dev}
ANDROID_HOME=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
export ANDROID_HOME

gradle="$ROOT/gradlew"
agp=9.4.1
kotlin=2.4.20
sdk=37
android_target=android
extra_plugin=
app_plugin=
app_toolchain=
if [ -n "${BLOOD_GRADLE_8:-}" ]; then
    gradle=$BLOOD_GRADLE_8
    agp=8.13.2
    kotlin=2.3.21
    sdk=36
    android_target=androidLibrary
    extra_plugin="kotlin(\"android\") version \"$kotlin\" apply false"
    app_plugin='kotlin("android")'
    app_toolchain='kotlin { jvmToolchain(17) }'
fi

fail() { printf '%s\n' "$*" >&2; exit 1; }
WORK=$(mktemp -d "${TMPDIR:-/tmp}/blood-kmp.XXXXXXXX")
trap 'rm -rf "$WORK"' EXIT
trap 'exit 1' HUP INT TERM
mkdir -p "$WORK/app/src/main/kotlin"
for target in common android jvm; do
    mkdir -p "$WORK/shared/src/${target}Main/kotlin"
done
printf '%s\n' 'org.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8' > "$WORK/gradle.properties"
cat > "$WORK/settings.gradle.kts" <<EOF
pluginManagement {
    repositories {
        exclusiveContent {
            forRepository { maven { url = uri(providers.gradleProperty("smoke.repository").get()) } }
            filter {
                includeGroup("$PLUGIN_ID")
                includeGroup("$GROUP")
            }
        }
        google()
        mavenCentral()
    }
}
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "blood-kmp-consumer"
include(":shared", ":app")
EOF
cat > "$WORK/build.gradle.kts" <<EOF
plugins {
    id("com.android.application") version "$agp" apply false
    id("com.android.kotlin.multiplatform.library") version "$agp" apply false
    $extra_plugin
    kotlin("multiplatform") version "$kotlin" apply false
    id("$PLUGIN_ID") version "$VERSION" apply false
}
EOF
cat > "$WORK/shared/build.gradle.kts" <<EOF
plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("$PLUGIN_ID")
}
kotlin {
    jvmToolchain(17)
    $android_target {
        namespace = "example.shared"
        compileSdk = $sdk
        minSdk = 28
    }
    jvm()
}
EOF
cat > "$WORK/app/build.gradle.kts" <<EOF
plugins {
    id("com.android.application")
    $app_plugin
}
$app_toolchain
android {
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    namespace = "example.app"
    compileSdk = $sdk
    ndkVersion = "29.0.14206865"
    defaultConfig {
        minSdk = 28
        targetSdk = $sdk
        ndk { abiFilters += "arm64-v8a" }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}
dependencies { implementation(project(":shared")) }
EOF
cat > "$WORK/app/src/main/AndroidManifest.xml" <<'EOF'
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application><activity android:name=".MainActivity" android:exported="true" /></application>
</manifest>
EOF
cat > "$WORK/app/src/main/kotlin/MainActivity.kt" <<'EOF'
package example.app
class MainActivity : android.app.Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val result = example.shared.add(2, 3)
        setContentView(android.widget.TextView(this).apply { text = "Blood result = $result" })
    }
}
EOF
SRC="$WORK/shared/src"
gradle_consumer() {
    "$gradle" -p "$WORK" "-Psmoke.repository=$REPO" \
        --no-build-cache --max-workers=2 "$@"
}

if [ "${BLOOD_SHARED:-0}" = 1 ]; then
    source_set=commonMain
    echo 'blood { namespace.set("example.shared.blood") }' >> "$WORK/shared/build.gradle.kts"
    cat > "$SRC/commonMain/kotlin/Api.kt" <<'EOF'
package example.shared
fun add(a: Int, b: Int): Int = example.shared.blood.Probe.add(a, b)
EOF
else
    source_set=androidMain
    cat > "$SRC/commonMain/kotlin/Api.kt" <<'EOF'
package example.shared
expect fun add(a: Int, b: Int): Int
EOF
    cat > "$SRC/androidMain/kotlin/AndroidApi.kt" <<'EOF'
package example.shared
actual fun add(a: Int, b: Int): Int = example.shared.blood.Probe.add(a, b)
EOF
    cat > "$SRC/jvmMain/kotlin/JvmApi.kt" <<'EOF'
package example.shared
actual fun add(a: Int, b: Int): Int = a + b
EOF

    gradle_consumer :shared:jvmJar "-Pblood.executable=$WORK/missing-compiler"
    [ ! -d "$WORK/shared/build/intermediates/blood" ] || fail "Unexpected Blood outputs from JVM build"
    unzip -Z1 "$WORK"/shared/build/libs/shared-jvm*.jar > "$WORK/jvm.txt"
    grep -Fq 'example/shared/JvmApiKt.class' "$WORK/jvm.txt" || fail "Missing JVM implementation"
    if grep -Eq '/blood/|\.so$' "$WORK/jvm.txt"; then
        fail "Android bindings leaked into JVM"
    fi
fi

mkdir -p "$SRC/$source_set/blood"
cat > "$SRC/$source_set/blood/probe.blood" <<'EOF'
@export("add")
pub fn add(a: i32, b: i32) -> i32 { a + b }
EOF
set --
if [ -n "${BLOOD_EXECUTABLE:-}" ]; then set -- "-Pblood.executable=$BLOOD_EXECUTABLE"; fi
gradle_consumer "$@" :shared:jvmJar :shared:bundleAndroidMainAar :app:assembleDebug :app:assembleRelease
if [ "$source_set" = commonMain ]; then
    unzip -Z1 "$WORK"/shared/build/libs/shared-jvm*.jar > "$WORK/jvm.txt"
    grep -Fxq 'example/shared/blood/Probe.class' "$WORK/jvm.txt" || fail "Missing desktop Kotlin bindings"
    grep -Fq '/macos-arm64/libprobe_jni.dylib' "$WORK/jvm.txt" || fail "Missing desktop native library"
    if grep -Eq '\.so$' "$WORK/jvm.txt"; then fail "Android libraries leaked into JVM"; fi
fi

check_libs() {
    unzip -Z1 "$1" > "$WORK/entries"
    for lib in libprobe.so libprobe_jni.so; do
        entry="$2/arm64-v8a/$lib"
        [ "$(grep -Fxc "$entry" "$WORK/entries")" = 1 ] || fail "Expected one $entry in $1"
    done
}
aar="$WORK/shared/build/outputs/aar/shared.aar"
check_libs "$aar" jni
unzip -p "$aar" classes.jar > "$WORK/classes.jar"
unzip -Z1 "$WORK/classes.jar" > "$WORK/classes.txt"
grep -Fq 'example/shared/blood/Probe.class' "$WORK/classes.txt" || fail "Missing generated class in AAR"
unzip -p "$aar" proguard.txt > "$WORK/rules.txt"
grep -Fq 'example.shared.blood.Probe' "$WORK/rules.txt" || fail "Missing JNI consumer rules in AAR"
for variant in debug release; do
    check_libs "$WORK"/app/build/outputs/apk/"$variant"/*.apk lib
    unzip -p "$WORK"/app/build/outputs/apk/"$variant"/*.apk 'classes*.dex' > "$WORK/classes.dex"
    LC_ALL=C grep -aFq native_add "$WORK/classes.dex" || fail "Missing native_add in $variant"
    if [ -n "${BLOOD_TEST_SERIAL:-}" ]; then
        sh "$ROOT/scripts/check-apk-result.sh" "$WORK"/app/build/outputs/apk/"$variant"/*.apk example.app "Blood result = 5"
    fi
done
grep -Fq 'example.shared.blood.Probe -> example.shared.blood.Probe:' \
    "$WORK/app/build/outputs/mapping/release/mapping.txt" || fail "R8 removed or renamed the JNI class"
printf 'Verified KMP %s on AGP %s with JVM JAR, Android AAR, debug and minified release APKs from %s:%s\n' "$source_set" "$agp" "$PLUGIN_ID" "$VERSION"
