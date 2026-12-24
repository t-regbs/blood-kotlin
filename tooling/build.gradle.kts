plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-gradle-plugin`
    `maven-publish`
}

group = "com.timilehinaregbesola.blood.android"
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
    }
    val checkout = rootDir.resolve("../.tools/blood/bin/blood")
    val compiler = providers.gradleProperty("blood.executable").orNull ?: checkout.takeIf { it.canExecute() }?.canonicalPath
    if (compiler != null) systemProperty("blood.compiler", compiler)
}

gradlePlugin {
    plugins {
        create("bloodMultiplatform") {
            id = "com.timilehinaregbesola.blood"
            implementationClass = "com.timilehinaregbesola.blood.android.BloodMultiplatformPlugin"
            displayName = "Blood for Kotlin Multiplatform"
            description = "Compile shared Blood packages and generate common Kotlin and platform bindings."
        }
        create("bloodAndroid") {
            id = project.group.toString()
            implementationClass = "com.timilehinaregbesola.blood.android.BloodAndroidPlugin"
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
        include("${groupPath.substringBeforeLast('/')}/com.timilehinaregbesola.blood.gradle.plugin/${project.version}/**")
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
