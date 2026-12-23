import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("com.timilehinaregbesola.blood")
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
        it.binaries.framework {
            baseName = "BloodSample"
            binaryOption("bundleId", "example.shared.BloodSample")
        }
    }
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs { nodejs() }
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}
