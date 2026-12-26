import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.blood.multiplatform)
}

blood { mutableBuffers.add("*") }

kotlin {
    jvmToolchain(17)
    android {
        namespace = "example.shared"
        compileSdk = 37
        minSdk = 28
    }
    jvm()
    macosArm64()
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.configureEach {
            freeCompilerArgs += "-Xoverride-konan-properties=minVersion.ios=17.4"
        }
        it.binaries.framework {
            baseName = "BloodSample"
            binaryOption("bundleId", "example.shared.BloodSample")
        }
    }
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs { nodejs() }
    sourceSets.commonTest.dependencies { implementation(libs.kotlin.test) }
}
