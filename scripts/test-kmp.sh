#!/bin/sh
set -eu

ROOT=$(CDPATH='' cd -P "$(dirname "$0")/.." && pwd)
. "$ROOT/scripts/android-libraries.sh"
REPO=${BLOOD_PLUGIN_REPO:-"$ROOT/tooling/build/repository"}
ANDROID_ID=${BLOOD_PLUGIN_ID:-com.timilehinaregbesola.blood.android}
GROUP=${BLOOD_PLUGIN_GROUP:-$ANDROID_ID}
VERSION=${BLOOD_PLUGIN_VERSION:-0.1.0-dev}
PLUGIN_ID=$ANDROID_ID
shared_plugin=
if [ "${BLOOD_SHARED:-0}" = 1 ]; then
    PLUGIN_ID=com.timilehinaregbesola.blood
    shared_plugin="id(\"$PLUGIN_ID\") version \"$VERSION\" apply false"
fi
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
mkdir -p "$WORK/app/src/main/kotlin" "$WORK/peer/src/main/blood"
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
                includeGroup("$ANDROID_ID")
                includeGroup("$GROUP")
            }
        }
        google()
        mavenCentral()
    }
}
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "blood-kmp-consumer"
include(":shared", ":peer", ":app")
EOF
cat > "$WORK/build.gradle.kts" <<EOF
plugins {
    id("com.android.application") version "$agp" apply false
    id("com.android.library") version "$agp" apply false
    id("com.android.kotlin.multiplatform.library") version "$agp" apply false
    $extra_plugin
    kotlin("multiplatform") version "$kotlin" apply false
    id("$ANDROID_ID") version "$VERSION" apply false
    $shared_plugin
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
cat > "$WORK/peer/build.gradle.kts" <<EOF
plugins {
    id("com.android.library")
    $app_plugin
    id("$ANDROID_ID")
}
$app_toolchain
android {
    namespace = "example.peer"
    compileSdk = $sdk
    ndkVersion = "29.0.14206865"
    defaultConfig { minSdk = 28 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
EOF
echo '<manifest/>' > "$WORK/peer/src/main/AndroidManifest.xml"
cat > "$WORK/peer/src/main/blood/probe.blood" <<'EOF'
@export("add")
pub fn add(a: i32, b: i32) -> i32 { a * b }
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
dependencies {
    implementation(project(":shared"))
    implementation(project(":peer"))
}
EOF
cat > "$WORK/app/src/main/AndroidManifest.xml" <<'EOF'
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application><activity android:name=".MainActivity" android:exported="true" /></application>
</manifest>
EOF
cat > "$WORK/app/src/main/kotlin/MainActivity.kt" <<'EOF'
package example.app
import example.peer.blood.Probe as Peer
import example.shared.add

class MainActivity : android.app.Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val result = listOf(add(2, 3), Peer.add(2, 3), Peer.add(3, 4), add(3, 4)).joinToString(",")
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
gradle_consumer "$@" :shared:jvmJar :shared:bundleAndroidMainAar :peer:assembleDebug :peer:assembleRelease \
    :app:assembleDebug :app:assembleRelease
if [ "$source_set" = commonMain ]; then
    unzip -Z1 "$WORK"/shared/build/libs/shared-jvm*.jar > "$WORK/jvm.txt"
    grep -Fxq 'example/shared/blood/Probe.class' "$WORK/jvm.txt" || fail "Missing desktop Kotlin bindings"
    grep -Fq '/macos-arm64/libprobe_jni.dylib' "$WORK/jvm.txt" || fail "Missing desktop native library"
    if grep -Eq '\.so$' "$WORK/jvm.txt"; then fail "Android libraries leaked into JVM"; fi
fi

objdump="$ANDROID_HOME/ndk/29.0.14206865/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-objdump"
shared=$(blood_library_name example.shared.blood probe)
peer=$(blood_library_name example.peer.blood probe)
[ "$shared" != "$peer" ] || fail "The two probe packages must have distinct library names"

check_libs() {
    archive=$1 prefix=$2
    shift 2
    for base do
        printf '%s\n' "$prefix/arm64-v8a/lib$base.so" "$prefix/arm64-v8a/lib${base}_jni.so"
    done | sort > "$WORK/expected"
    unzip -Z1 "$archive" | grep -E "^$prefix/.*\.so$" | sort > "$WORK/actual"
    diff -u "$WORK/expected" "$WORK/actual" || fail "Unexpected native libraries in $archive"
}
check_aar() {
    check_libs "$1" jni "$2"
    unzip -p "$1" classes.jar > "$WORK/classes.jar"
    unzip -Z1 "$WORK/classes.jar" > "$WORK/classes.txt"
    grep -Fxq "example/$3/blood/Probe.class" "$WORK/classes.txt" || fail "Missing generated class in $1"
    unzip -p "$1" proguard.txt > "$WORK/rules.txt"
    grep -Fq "example.$3.blood.Probe" "$WORK/rules.txt" || fail "Missing JNI consumer rules in $1"
}
check_linkage() {
    for lib in "lib$2.so" "lib${2}_jni.so"; do
        unzip -p "$1" "lib/arm64-v8a/$lib" > "$WORK/$lib"
        "$objdump" -p "$WORK/$lib" > "$WORK/$lib.txt"
        awk -v name="$lib" '$1 == "SONAME" && $2 == name { found = 1 } END { exit !found }' \
            "$WORK/$lib.txt" || fail "Wrong SONAME for $lib in $1"
    done
    needed=$(awk '$1 == "NEEDED" && $2 ~ /^libblood_/ { print $2 }' "$WORK/lib${2}_jni.so.txt")
    [ "$needed" = "lib$2.so" ] || fail "JNI dependency for $2 in $1 was '$needed'"
}
check_aar "$WORK/shared/build/outputs/aar/shared.aar" "$shared" shared
for variant in debug release; do
    check_aar "$WORK/peer/build/outputs/aar/peer-$variant.aar" "$peer" peer
    apk="$WORK/app/build/outputs/apk/$variant/app-$variant.apk"
    check_libs "$apk" lib "$shared" "$peer"
    check_linkage "$apk" "$shared"
    check_linkage "$apk" "$peer"
    unzip -p "$apk" 'classes*.dex' > "$WORK/classes.dex"
    LC_ALL=C grep -aFq native_add "$WORK/classes.dex" || fail "Missing native_add in $variant"
    if [ -n "${BLOOD_TEST_SERIAL:-}" ]; then
        sh "$ROOT/scripts/check-apk-result.sh" "$apk" example.app "Blood result = 5,6,12,7"
    fi
done
for binding in example.shared.blood.Probe example.peer.blood.Probe; do
    grep -Fq "$binding -> $binding:" "$WORK/app/build/outputs/mapping/release/mapping.txt" || fail "R8 removed or renamed $binding"
done
printf 'Verified KMP %s and Android libraries sharing probe.add on AGP %s in debug and minified release\n' "$source_set" "$agp"
