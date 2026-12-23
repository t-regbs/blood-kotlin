plugins { id("com.android.application") }

android {
    namespace = "example.multiplatform"
    compileSdk = 37
    ndkVersion = "29.0.14206865"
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

dependencies { implementation(project(":shared")) }
