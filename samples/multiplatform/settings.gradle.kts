pluginManagement {
    val bloodRepository = providers.gradleProperty("bloodRepository").orNull
    repositories {
        exclusiveContent {
            forRepository {
                if (bloodRepository == null) mavenLocal() else maven { url = uri(bloodRepository) }
            }
            filter {
                includeGroup("com.timilehinaregbesola.blood")
                includeGroup("com.timilehinaregbesola.blood.android")
            }
        }
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "blood-multiplatform-sample"
include(":shared", ":androidApp", ":desktopApp", ":macosApp", ":webApp")
