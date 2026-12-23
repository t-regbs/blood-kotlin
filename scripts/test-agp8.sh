#!/bin/sh
set -eu
ROOT=$(CDPATH='' cd -P "$(dirname "$0")/.." && pwd)
. "$ROOT/scripts/android-libraries.sh"
ID=${BLOOD_PLUGIN_ID:-com.timilehinaregbesola.blood.android}
GROUP=${BLOOD_PLUGIN_GROUP:-$ID}
VERSION=${BLOOD_PLUGIN_VERSION:-0.1.0-dev}
REPO=${BLOOD_PLUGIN_REPO:-"$ROOT/tooling/build/repository"}
ANDROID_HOME=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
export ANDROID_HOME

fail() { printf '%s\n' "$*" >&2; exit 1; }
REPO=$(CDPATH='' cd -P "$REPO" && pwd) || fail "Stage the plugin with ./gradlew -p tooling publishAllPublicationsToStagingRepository"
WORK=$(mktemp -d "${TMPDIR:-/tmp}/blood-agp8.XXXXXXXX")
trap 'rm -rf "$WORK"' EXIT
trap 'exit 1' HUP INT TERM

mkdir -p "$WORK/gradle/wrapper"
cp "$ROOT/gradlew" "$WORK/"
cp "$ROOT/gradle/wrapper/gradle-wrapper.jar" "$WORK/gradle/wrapper/"
cat > "$WORK/gradle/wrapper/gradle-wrapper.properties" <<'EOF'
distributionUrl=https\://services.gradle.org/distributions/gradle-8.14.3-bin.zip
distributionSha256Sum=bd71102213493060956ec229d946beee57158dbd89d0e62b91bca0fa2c5f3531
networkTimeout=90000
EOF

cat > "$WORK/settings.gradle.kts" <<EOF
pluginManagement {
    repositories {
        exclusiveContent {
            forRepository { maven { url = uri(providers.gradleProperty("smoke.repository").get()) } }
            filter { includeGroup("$ID"); includeGroup("$GROUP") }
        }
        google()
        mavenCentral()
    }
}
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "blood-gradle8"
include(":app")
EOF
cat > "$WORK/build.gradle.kts" <<EOF
plugins {
    id("com.android.application") version "8.13.2" apply false
    id("com.android.library") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.3.21" apply false
    id("org.jetbrains.kotlin.multiplatform") version "2.3.21" apply false
    id("$ID") version "$VERSION" apply false
}
EOF
printf '%s\n' 'org.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8' > "$WORK/gradle.properties"

write_blood() {
    mkdir -p "$1/src"
    echo 'Workspace { members: ["."] }' > "$1/workspace.blood"
    cat > "$1/package.blood" <<EOF
Package {
    name: "$2"
    src: "src"
    ffi: Ffi { symbols: ["*"] }
}
EOF
    cat > "$1/src/lib.blood" <<EOF
namespace $2;
@export("$3")
pub fn $3(a: i32, b: i32) -> i32 { a + b }
EOF
}
assemble() {
    if [ -n "${BLOOD_EXECUTABLE:-}" ]; then set -- "$@" "-Pblood.executable=$BLOOD_EXECUTABLE"; fi
    "$WORK/gradlew" -p "$WORK" "-Psmoke.repository=$REPO" \
        --no-build-cache --max-workers=2 :app:assembleDebug "$@"
}
verify_apk() {
    apk="$WORK/app/build/outputs/apk/$1/app-$1.apk"
    unzip -Z1 "$apk" > "$WORK/entries"
    unzip -p "$apk" 'classes*.dex' > "$WORK/classes.dex"
    for lib in "lib$2.so" "lib${2}_jni.so"; do
        [ "$(grep -Fxc "lib/arm64-v8a/$lib" "$WORK/entries")" = 1 ] || fail "Missing or duplicated $lib in $apk"
    done
    LC_ALL=C grep -aFq "native_$3" "$WORK/classes.dex" || fail "Missing native_$3 in $apk"
}

APP="$WORK/app/src/main"
mkdir -p "$APP/kotlin"
mkdir -p "$APP/blood"
cat > "$APP/blood/calc.blood" <<'EOF'
@export("add")
pub fn add(a: i32, b: i32) -> i32 { a + b }
EOF
cat > "$WORK/app/build.gradle.kts" <<EOF
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("$ID")
}
kotlin { jvmToolchain(17) }
android {
    namespace = "example.legacy"
    ndkVersion = "29.0.14206865"
    compileSdk = 36
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig {
        minSdk = 28
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}
EOF
cat > "$APP/AndroidManifest.xml" <<'EOF'
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application><activity android:name=".MainActivity" android:exported="true" /></application>
</manifest>
EOF
cat > "$APP/kotlin/MainActivity.kt" <<'EOF'
package example.legacy
import example.legacy.blood.Calc

class MainActivity : android.app.Activity() {
    override fun onCreate(state: android.os.Bundle?) {
        super.onCreate(state)
        val result = Calc.add(2, 3)
        setContentView(android.widget.TextView(this).apply { text = "Blood result = $result" })
    }
}
EOF
assemble
app_library=$(blood_library_name example.legacy.blood calc)
verify_apk debug "$app_library" add
if [ -n "${BLOOD_TEST_SERIAL:-}" ]; then
    sh "$ROOT/scripts/check-apk-result.sh" "$WORK/app/build/outputs/apk/debug/app-debug.apk" example.legacy "Blood result = 5"
fi
echo "AGP 8.13.2 standalone Android app passed"

echo 'include(":shared")' >> "$WORK/settings.gradle.kts"
echo 'dependencies { implementation(project(":shared")) }' >> "$WORK/app/build.gradle.kts"
SHARED="$WORK/shared/src"
mkdir -p "$SHARED/androidMain/kotlin" "$SHARED/commonMain/kotlin"
write_blood "$SHARED/androidMain/blood" sharedcalc sum
cat > "$WORK/shared/build.gradle.kts" <<EOF
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.library")
    id("$ID")
}
kotlin {
    jvmToolchain(17)
    androidTarget()
    jvm()
}
android {
    namespace = "example.shared"
    compileSdk = 36
    ndkVersion = "29.0.14206865"
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig { minSdk = 28 }
}
EOF
echo 'package example.shared; const val seed = 40' > "$SHARED/commonMain/kotlin/Common.kt"
cat > "$SHARED/androidMain/kotlin/Shared.kt" <<'EOF'
package example.shared
import example.shared.blood.Sharedcalc

fun answer() = Sharedcalc.sum(seed, 2)
EOF
sed 's/Calc.add(2, 3)/Calc.add(2, example.shared.answer())/' "$APP/kotlin/MainActivity.kt" > "$WORK/Updated.kt"
mv "$WORK/Updated.kt" "$APP/kotlin/MainActivity.kt"
assemble :shared:jvmJar :shared:assembleRelease :app:assembleRelease
shared_library=$(blood_library_name example.shared.blood sharedcalc)
for variant in debug release; do
    verify_apk "$variant" "$app_library" add
    verify_apk "$variant" "$shared_library" sum
    if [ -n "${BLOOD_TEST_SERIAL:-}" ]; then
        sh "$ROOT/scripts/check-apk-result.sh" "$WORK/app/build/outputs/apk/$variant/app-$variant.apk" example.legacy "Blood result = 44"
    fi
done
aar="$WORK/shared/build/outputs/aar/shared-release.aar"
unzip -Z1 "$aar" > "$WORK/aar-entries"
for lib in "lib$shared_library.so" "lib${shared_library}_jni.so"; do
    grep -Fxq "jni/arm64-v8a/$lib" "$WORK/aar-entries" || fail "Missing $lib in $aar"
done
unzip -p "$aar" proguard.txt | grep -Fq 'example.shared.blood.Sharedcalc' || fail "Missing JNI keep rules in $aar"
mapping="$WORK/app/build/outputs/mapping/release/mapping.txt"
for binding in example.legacy.blood.Calc example.shared.blood.Sharedcalc; do
    grep -Fq "$binding -> $binding:" "$mapping" || fail "R8 renamed or removed $binding"
done
unzip -Z1 "$WORK/shared/build/libs/"*jvm*.jar > "$WORK/jvm-entries"
if grep -Eq '(^|/)blood/|\.so$' "$WORK/jvm-entries"; then
    fail "Android binding or native library leaked into the JVM target"
fi
echo "AGP 8.13.2 legacy KMP library passed Android debug, minified release and separate JVM target"

# AGP 8 also ships the dedicated Android KMP plugin. Reuse this build's pinned wrapper.
BLOOD_GRADLE_8="$WORK/gradlew" "$ROOT/scripts/test-kmp.sh"
BLOOD_SHARED=1 BLOOD_GRADLE_8="$WORK/gradlew" "$ROOT/scripts/test-kmp.sh"
