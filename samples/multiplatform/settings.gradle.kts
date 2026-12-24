pluginManagement {
    repositories {
        providers.gradleProperty("bloodRepository").orNull?.let { repository ->
            exclusiveContent {
                forRepository { maven { url = uri(repository) } }
                filter {
                    includeGroup("com.timilehinaregbesola.blood")
                    includeGroup("com.timilehinaregbesola.blood.android")
                }
            }
        }
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    versionCatalogs {
        create("libs") { from(files("../../gradle/libs.versions.toml")) }
    }
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "blood-multiplatform-sample"
include(":shared", ":androidApp", ":desktopApp", ":macosApp", ":webApp")
