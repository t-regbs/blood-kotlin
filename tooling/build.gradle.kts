plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-gradle-plugin`
    `maven-publish`
}

group = "com.timiaregbesola.blood.android"
version = providers.gradleProperty("bloodVersion").orElse(libs.versions.blood).get()

repositories {
    google()
    mavenCentral()
}

kotlin { jvmToolchain(17) }

dependencies {
    // The consuming Gradle and Android plugins provide these APIs at runtime.
    compileOnly(libs.kotlin.stdlib)
    compileOnly(libs.kotlin.gradlePluginApi)
    compileOnly(libs.kotlin.gradlePlugin)
    compileOnly(libs.android.gradle.api)
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.testJunit)
}

tasks.test {
    val functional = providers.gradleProperty("functional").getOrElse("false").toBoolean()
    systemProperty("blood.functional", functional)
    if (functional) {
        dependsOn("publishAllPublicationsToStagingRepository")
        systemProperty("blood.repository", layout.buildDirectory.dir("repository").get().asFile.toURI())
        systemProperty("blood.version", project.version.toString())
        providers.gradleProperty("blood.executable").orNull?.let { systemProperty("blood.compiler", it) }
        // TestKit projects live outside the checkout. Let normal discovery skip stale local compilers.
        val bin = rootDir.resolve("../.tools/blood/bin")
        if (bin.resolve("blood").canExecute()) {
            environment("PATH", System.getenv("PATH") + File.pathSeparator + bin.canonicalPath)
        }
    }
}

gradlePlugin {
    plugins {
        create("bloodMultiplatform") {
            id = "com.timiaregbesola.blood"
            implementationClass = "com.timiaregbesola.blood.android.BloodMultiplatformPlugin"
            displayName = "Blood for Kotlin Multiplatform"
            description = "Compile shared Blood packages and generate common Kotlin and platform bindings."
        }
        create("bloodAndroid") {
            id = project.group.toString()
            implementationClass = "com.timiaregbesola.blood.android.BloodAndroidPlugin"
            displayName = "Blood for Android"
            description = "Compile Blood for Android and generate Kotlin and JNI bindings for Android apps and libraries."
        }
    }
}

tasks.register<Zip>("distributionZip") {
    dependsOn("publishAllPublicationsToStagingRepository")
    archiveFileName.set("blood-kotlin-${project.version}.zip")
    val groupPath = project.group.toString().replace('.', '/')
    from(layout.buildDirectory.dir("repository")) {
        include("$groupPath/*/${project.version}/**")
        include("${groupPath.substringBeforeLast('/')}/com.timiaregbesola.blood.gradle.plugin/${project.version}/**")
        into("repository")
    }
    from("../docs/installation.md") { rename { "README.md" } }
    from("../LICENSE")
}
publishing {
    repositories {
        maven {
            name = "staging"
            url = uri(layout.buildDirectory.dir("repository"))
        }
    }
}

apply(from = "central.gradle.kts")
