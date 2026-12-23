plugins {
    id("com.android.application")
    id("com.timilehinaregbesola.blood.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.timilehinaregbesola.blood.miniflux"
    ndkVersion = "29.0.14206865"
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
    sourceSets["androidTest"].assets.directories.add(rootProject.file("docs/fixtures").path)
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

dependencies {
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.ui:ui:1.13.0")
    implementation("androidx.compose.foundation:foundation:1.13.0")
}

blood {
    mutableBuffers.add("*")
    optimizeDebug.set(true)
}
