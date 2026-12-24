plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "example.multiplatform"
    compileSdk = 37
    compileSdkMinor = 1
    ndkVersion = libs.versions.ndk.get()
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig {
        minSdk = 28
        targetSdk = 37
        ndk { abiFilters += "arm64-v8a" }
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.bundles.android.compose)
}
