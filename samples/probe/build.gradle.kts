plugins {
    id("com.android.application")
    id("com.timilehinaregbesola.blood.android")
}

android {
    namespace = "com.timilehinaregbesola.blood.probe"
    ndkVersion = "29.0.14206865"
    compileSdk = 37
    defaultConfig {
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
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
}

blood {
    mutableBuffers.add("*")
}
