plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.blood.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.timilehinaregbesola.blood.miniflux"
    ndkVersion = libs.versions.ndk.get()
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig {
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

dependencies {
    implementation(libs.bundles.android.compose)
    androidTestImplementation(libs.bundles.android.test)
}

blood {
    mutableBuffers.add("*")
    optimizeDebug.set(true)
}
